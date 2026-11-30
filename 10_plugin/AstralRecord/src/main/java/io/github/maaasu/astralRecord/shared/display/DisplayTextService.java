package io.github.maaasu.astralRecord.shared.display;

import com.comphenix.protocol.ProtocolLibrary;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgId;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgResource;
import io.github.maaasu.astralRecord.feature.playersetting.service.PlayerSettingService;
import io.github.maaasu.astralRecord.feature.resourcepack.service.ResourcePackService;
import io.github.maaasu.astralRecord.infrastructure.util.ColorCodeUtil;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.HandlerList;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * 実体 TextDisplay を用いて、固定表示・追従表示・アニメーション表示を統一管理するサービスです。
 */
public final class DisplayTextService {

    private static final long UPDATE_INTERVAL_TICKS = 1L;
    private static final int MAX_DAMAGE_DISPLAYS = 80;
    private static final double DAMAGE_NUMBER_SPAWN_RADIUS = 0.75D;
    private static final TextColor JAVA_PACK_CRITICAL_COLOR = TextColor.color(0xFFC45C);
    private static final long FLOATING_FRAME_TICKS = 4L;
    private static final long FLOATING_ENTRANCE_TICKS = 8L;
    private static final long FLOATING_EXIT_TICKS = 12L;
    private static final int MAX_RESULTS_PER_VIEWER = 3;
    private static final long RESULT_FRAME_TICKS = 4L;
    private static final long RESULT_ENTRANCE_TICKS = 12L;
    private static final long RESULT_EXIT_TICKS = 12L;
    private static final long RESULT_REVEAL_TICKS = 36L;
    private static final int MAX_RESULT_LINES = 16;
    private static final int RESULT_HEADER_LINES = 3;
    private static final long PLAQUE_ENTRANCE_TICKS = 10L;
    private static final long PLAQUE_EXIT_TICKS = 10L;
    private static final long PLAQUE_GLINT_DELAY_TICKS = 2L;
    private static final long PLAQUE_GLINT_TICKS = 6L;
    // 統合版の互換版1パックが持つ登場から退場までの長さです。
    private static final long BEDROCK_PLAQUE_DURATION_TICKS = 120L;
    private static final int BEDROCK_PLAQUE_MAX_DURATION = 0xffff;
    private static final int BEDROCK_PLAQUE_DURATION_SHIFT = 5;
    private static final long ENCOUNTER_PLAQUE_PAGE_TICKS = 60L;
    private static final float PLAQUE_SCALE = 0.68F;
    // Java の TextDisplay は行間が10px、1pxが0.025ブロックで、本文の下端が原点です。
    private static final float PLAQUE_LINE_HEIGHT = 0.25F;
    // CENTER billboard のローカル負のZへ背景を置き、本文の手前に出さないようにします。
    private static final float PLAQUE_BACKGROUND_DEPTH = -0.012F;
    private static final Color TRANSPARENT = Color.fromARGB(0, 0, 0, 0);
    private static final Pattern RESULT_DIVIDER = Pattern.compile(Pattern.quote("&8" + DisplaySeparators.SECTION));

    private final ConcurrentHashMap<UUID, ManagedDisplayState> displays = new ConcurrentHashMap<>();
    private final AtomicLong displaySequence = new AtomicLong();
    private final ConcurrentHashMap<Integer, DamageNumberPacketAdapter.NumberDisplay> damageNumbers = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> bedrockResultDisplays = new ConcurrentHashMap<>();
    private final PlayerSettingService playerSettingService;
    private final ResourcePackService resourcePackService;
    private DamageNumberPacketAdapter damageNumberPacketAdapter;
    private Plugin plugin;
    private BukkitTask task;

    /**
     * 表示サービスを構成します。リスナー登録や実体の生成は開始時以降に行います。
     *
     * @param playerSettingService 閲覧者のダメージ数値サイズ設定の参照先
     * @param resourcePackService Javaのパック適用状態とエディションの参照先
     */
    public DisplayTextService(@NotNull PlayerSettingService playerSettingService,
                              @NotNull ResourcePackService resourcePackService) {
        this.playerSettingService = playerSettingService;
        this.resourcePackService = resourcePackService;
    }

    /**
     * 定期更新と、ダメージ数値のエディション・受信者別送信を開始します。
     *
     * @param plugin scheduler を起動するプラグイン
     */
    public void start(@NotNull Plugin plugin) {
        if (task != null) {
            return;
        }
        this.plugin = plugin;
        damageNumberPacketAdapter = new DamageNumberPacketAdapter(plugin, damageNumbers, bedrockResultDisplays,
                playerSettingService, resourcePackService);
        ProtocolLibrary.getProtocolManager().addPacketListener(damageNumberPacketAdapter);
        plugin.getServer().getPluginManager().registerEvents(damageNumberPacketAdapter, plugin);
        plugin.getServer().getOnlinePlayers().forEach(damageNumberPacketAdapter::trackViewer);
        task = plugin.getServer().getScheduler().runTaskTimer(plugin, (Runnable) this::tick, 1L, UPDATE_INTERVAL_TICKS);
    }

    /**
     * すべての TextDisplay を破棄して、定期更新とパケットリスナーを停止します。
     */
    public void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        for (ManagedDisplayState state : displays.values()) {
            destroyEntity(state);
        }
        displays.clear();
        damageNumbers.clear();
        bedrockResultDisplays.clear();
        if (damageNumberPacketAdapter != null) {
            ProtocolLibrary.getProtocolManager().removePacketListener(damageNumberPacketAdapter);
            HandlerList.unregisterAll(damageNumberPacketAdapter);
            if (plugin != null) damageNumberPacketAdapter.removeMarkers(plugin);
            damageNumberPacketAdapter = null;
        }
        plugin = null;
    }

    /**
     * 汎用 TextDisplay を生成します。
     *
     * @param anchor  表示基準位置
     * @param options 表示オプション
     * @return 管理ハンドル
     */
    public @NotNull ManagedTextDisplay create(@NotNull DisplayAnchor anchor, @NotNull DisplayTextOptions options) {
        return create(anchor, options, false);
    }

    private @NotNull ManagedTextDisplay create(
            @NotNull DisplayAnchor anchor,
            @NotNull DisplayTextOptions options,
            boolean damageDisplay
    ) {
        ManagedDisplayState state = new ManagedDisplayState(anchor, options, damageDisplay, displaySequence.incrementAndGet());
        displays.put(state.id, state);
        return new ManagedTextDisplay(state.id);
    }

    /**
     * ダメージ数値向けの浮遊表示を生成します。
     *
     * @param origin 表示起点
     * @param amount 表示ダメージ量
     * @param type HP ダメージの発生元に応じた表示種別
     * @param critical クリティカル演出扱いとするか
     * @return 管理ハンドル
     */
    public @NotNull ManagedTextDisplay spawnDamageNumber(
            @NotNull Location origin, double amount, @NotNull DamageNumberType type, boolean critical
    ) {
        pruneDamageDisplays();
        FloatingStyle style = switch (type) {
            case STANDARD -> critical ? FloatingStyle.CRITICAL : FloatingStyle.DAMAGE;
            case PET -> critical ? FloatingStyle.PET_CRITICAL : FloatingStyle.PET;
            case BURNING -> FloatingStyle.BURNING;
            case SHOCKED -> FloatingStyle.SHOCKED;
            case POISON -> FloatingStyle.POISON;
            case CONDITION -> FloatingStyle.CONDITION;
        };
        return spawnFloatingNumber(origin, amount, style);
    }

    /**
     * シールドダメージ向けの水色ダメージ数値を表示します。
     *
     * @param origin 表示起点
     * @param amount 表示するシールドダメージ量
     * @return 管理ハンドル
     */
    public @NotNull ManagedTextDisplay spawnShieldDamageNumber(@NotNull Location origin, double amount) {
        pruneDamageDisplays();
        return spawnFloatingNumber(origin, amount, FloatingStyle.SHIELD);
    }

    /**
     * HP 回復向けのハート・正符号付き黄緑色の数値を、穏やかに上昇させて表示します。
     *
     * @param origin 表示起点
     * @param amount 表示する実回復量
     * @return 管理ハンドル
     */
    public @NotNull ManagedTextDisplay spawnHealingNumber(@NotNull Location origin, double amount) {
        pruneDamageDisplays();
        return spawnFloatingNumber(origin, amount, FloatingStyle.HEALING);
    }

    /**
     * 回避成立時の浮遊表示を生成します。
     *
     * @param origin 表示起点
     * @return 管理ハンドル
     */
    public @NotNull ManagedTextDisplay spawnEvadedText(@NotNull Location origin) {
        pruneDamageDisplays();
        return spawnFloatingText(origin, PlayerMsgResource.getMessage(FloatingStyle.EVADE.messageId.getId()),
                FloatingStyle.EVADE, -1);
    }

    /**
     * 実量を3桁区切りの整数へ丸め、種別に対応するメッセージで表示します。
     * @param origin 表示起点
     * @param amount 表示する実量
     * @param style 色・記号・動きの種別
     * @return 管理ハンドル
     */
    private @NotNull ManagedTextDisplay spawnFloatingNumber(
            @NotNull Location origin, double amount, @NotNull FloatingStyle style
    ) {
        double nonNegativeAmount = Math.max(0.0D, amount);
        String text = PlayerMsgResource.format(style.messageId.getId(),
                String.format(Locale.ROOT, "%,.0f", nonNegativeAmount));
        long roundedAmount = Double.isFinite(nonNegativeAmount) ? Math.round(nonNegativeAmount) : -1;
        if (style.isDamageNumber()) {
            ThreadLocalRandom random = ThreadLocalRandom.current();
            double angle = random.nextDouble(2.0D * Math.PI);
            double radius = DAMAGE_NUMBER_SPAWN_RADIUS * Math.sqrt(random.nextDouble());
            origin = origin.clone().add(radius * Math.cos(angle), 0.0D, radius * Math.sin(angle));
        }
        return spawnFloatingText(origin, text, style, roundedAmount);
    }

    /**
     * TextDisplay 1 体だけを使う浮遊テキストを生成します。
     *
     * @param origin 表示起点
     * @param text 表示文字列
     * @param style 種別に応じた拡大率・上昇量・寿命
     * @param roundedAmount 統合版で表示する整数値。数値でない場合は負値
     * @return 管理ハンドル
     */
    private @NotNull ManagedTextDisplay spawnFloatingText(
            @NotNull Location origin, @NotNull String text, @NotNull FloatingStyle style, long roundedAmount
    ) {
        ManagedTextDisplay display = create(
                DisplayAnchor.fixed(origin),
                DisplayTextOptions.damage(text),
                true
        );

        double xDrift = ThreadLocalRandom.current().nextDouble(-0.32D, 0.32D) * style.drift;
        double zDrift = ThreadLocalRandom.current().nextDouble(-0.22D, 0.22D) * style.drift;
        display.requireState().floatingAnimation = new FloatingAnimation(style, xDrift, zDrift, roundedAmount);
        return display;
    }

    private void pruneDamageDisplays() {
        long damageDisplays = displays.values().stream()
                .filter(state -> state.damageDisplay && !state.destroyed)
                .count();
        if (damageDisplays < MAX_DAMAGE_DISPLAYS) {
            return;
        }

        long removeCount = damageDisplays - MAX_DAMAGE_DISPLAYS + 1;
        displays.values().stream()
                .filter(state -> state.damageDisplay && !state.destroyed)
                .sorted((left, right) -> Long.compare(left.sequence, right.sequence))
                .limit(removeCount)
                .forEach(state -> {
                    state.destroyed = true;
                    destroyEntity(state);
                    displays.remove(state.id);
                });
    }

    /**
     * 共通の登場・順次表示・退場演出でリザルトを6秒間ワールド上へ表示します。
     *
     * @param origin 表示基準座標
     * @param text   表示するリザルト本文
     * @return 管理ハンドル
     */
    public @NotNull ManagedTextDisplay spawnResultText(@NotNull Location origin, @NotNull String text) {
        return createResultText(origin, text, null, 120L);
    }

    /**
     * リザルトを拡大・上昇して登場させ、行を順に開示し、終了前にフェードアウトします。
     * 長い本文は空行で区切った参加者・報酬のブロックを保ち、最大16行のページへ分割します。
     * 個人表示は生成時から他者へ非表示とし、同じ閲覧者の古い結果を3件までに整理します。
     *
     * @param origin 最終的な表示基準位置
     * @param text 初期の結果本文。動的本文は返されたハンドルに設定できます
     * @param viewer 個人表示の閲覧者。nullの場合は共有表示
     * @param durationTicks 表示寿命。登場・退場を含む正のサーバーtick数
     * @return セッション終了時にも破棄できる管理ハンドル
     * @throws IllegalArgumentException 寿命が0以下の場合
     * @implNote Bukkitメインスレッドから呼び出します。Plugin停止時は全表示を回収します。
     */
    public @NotNull ManagedTextDisplay createResultText(
            @NotNull Location origin,
            @NotNull String text,
            @Nullable Player viewer,
            long durationTicks
    ) {
        return createResult(origin, text, viewer, durationTicks, null, 0L, false, 0, false);
    }

    /**
     * 対応パックでは報酬プレートを本人に表示し、複数ページにはそれぞれ表示時間を確保します。
     *
     * @param origin 表示基準位置
     * @param fallbackText 通常の結果本文
     * @param viewer 報酬の受取人
     * @param durationTicks 1ページの表示時間。通常表示では全体の表示寿命
     * @param mobDefeat モブ討伐の個人報酬ならtrue。統合版では背景を表示しません
     * @param plaqueLayout 対応パックの枠幅を指定して本文を作る処理
     * @return 表示の管理ハンドル
     * @throws IllegalArgumentException 寿命が0以下の場合
     * @implNote Bukkitメインスレッドから呼び出します。
     */
    public @NotNull ManagedTextDisplay createCombatRewardPlaque(
            @NotNull Location origin,
            @NotNull String fallbackText,
            @NotNull Player viewer,
            long durationTicks,
            boolean mobDefeat,
            @NotNull Function<CombatRewardPlaque.WidthMode, CombatRewardPlaque> plaqueLayout
    ) {
        return createRewardPlaque(origin, fallbackText, viewer, durationTicks, plaqueLayout, true, mobDefeat);
    }

    /**
     * 帰還時刻が決まっている戦績と報酬を、指定された寿命の中で本人に表示します。
     * @param origin 表示基準位置
     * @param fallbackText 非対応接続向けの初期本文
     * @param viewer リザルトを見るプレイヤー
     * @param durationTicks 帰還までの全体の表示寿命
     * @param plaqueLayout 対応パックの枠幅を指定して本文を作る処理
     * @return 表示の管理ハンドル
     * @throws IllegalArgumentException 寿命が0以下の場合
     * @implNote Bukkitメインスレッドから呼び出します。
     */
    public @NotNull ManagedTextDisplay createEncounterRewardPlaque(
            @NotNull Location origin,
            @NotNull String fallbackText,
            @NotNull Player viewer,
            long durationTicks,
            @NotNull Function<CombatRewardPlaque.WidthMode, CombatRewardPlaque> plaqueLayout
    ) {
        return createRewardPlaque(origin, fallbackText, viewer, durationTicks, plaqueLayout, false, false);
    }

    /**
     * 接続のパック対応状況で表示を選び、ページと既存アニメーションの寿命を設定します。
     * @param origin 表示基準位置
     * @param fallbackText 非対応接続用の本文
     * @param viewer リザルトを見るプレイヤー
     * @param durationTicks 表示時間
     * @param plaqueLayout 対応パックの枠幅を指定して本文を作る処理
     * @param extendPerPage ページ数に応じて表示寿命を延ばすか
     * @param mobDefeat モブ討伐の個人報酬ならtrue
     * @return 表示の管理ハンドル
     */
    private @NotNull ManagedTextDisplay createRewardPlaque(
            Location origin, String fallbackText, Player viewer, long durationTicks,
            Function<CombatRewardPlaque.WidthMode, CombatRewardPlaque> plaqueLayout,
            boolean extendPerPage, boolean mobDefeat
    ) {
        UUID viewerId = viewer.getUniqueId();
        boolean bedrock = resourcePackService.isBedrock(viewer.getName());
        boolean supported = bedrock ? resourcePackService.hasBedrockCombatRewardPlaque(viewerId)
                : resourcePackService.hasJavaCombatRewardPlaque(viewerId);
        CombatRewardPlaque.WidthMode widthMode = !bedrock || resourcePackService.hasBedrockCombatRewardPlaqueWidth(viewerId)
                ? CombatRewardPlaque.WidthMode.EXPAND : CombatRewardPlaque.WidthMode.FIXED;
        CombatRewardPlaque plaque = supported ? plaqueLayout.apply(widthMode) : null;
        long pageTicks = durationTicks;
        if (plaque != null) {
            if (extendPerPage) {
                durationTicks = Math.multiplyExact(durationTicks, plaque.pageCount());
            } else {
                pageTicks = Math.clamp(durationTicks / plaque.pageCount(), 1L, ENCOUNTER_PLAQUE_PAGE_TICKS);
            }
        }
        boolean bedrockPlaque = bedrock && plaque != null;
        int bedrockDuration = bedrockPlaque && durationTicks > BEDROCK_PLAQUE_DURATION_TICKS
                && durationTicks <= BEDROCK_PLAQUE_MAX_DURATION
                && resourcePackService.hasBedrockCombatRewardPlaqueTiming(viewerId) ? (int) durationTicks : 0;
        return createResult(origin, fallbackText, viewer, durationTicks, plaque, pageTicks, bedrockPlaque,
                bedrockDuration, bedrock && mobDefeat);
    }

    private @NotNull ManagedTextDisplay createResult(
            Location origin, String text, @Nullable Player viewer, long durationTicks,
            @Nullable CombatRewardPlaque plaque, long pageTicks, boolean bedrockPlaque,
            int bedrockDuration, boolean hideBedrockBackground
    ) {
        if (durationTicks <= 0L) {
            throw new IllegalArgumentException("Result duration must be positive.");
        }
        UUID viewerId = viewer == null ? null : viewer.getUniqueId();
        if (viewerId != null) {
            List<ManagedDisplayState> previous = displays.values().stream()
                    .filter(state -> !state.destroyed && state.resultAnimation != null
                            && viewerId.equals(state.resultAnimation.viewerId()))
                    .sorted(Comparator.comparingLong(state -> state.sequence))
                    .toList();
            for (int index = 0; index <= previous.size() - MAX_RESULTS_PER_VIEWER; index++) {
                ManagedDisplayState state = previous.get(index);
                state.destroyed = true;
                destroyEntity(state);
                displays.remove(state.id);
            }
        }
        // Javaクライアントが可変幅の本文を独自に折り返さないよう、余白行まで収めます。
        int lineWidth = plaque == null || bedrockPlaque ? 440 : Math.max(440, plaque.frameWidth() + 2);
        ManagedTextDisplay display = create(
                DisplayAnchor.fixed(origin),
                new DisplayTextOptions(text, new Vector(), Display.Billboard.CENTER,
                        lineWidth, 64.0F, (byte) 0xFF, false, true, false,
                        plaque == null && !hideBedrockBackground ? Color.fromARGB(176, 13, 21, 34) : TRANSPARENT,
                        (int) RESULT_FRAME_TICKS, 0,
                        false, 15, 15)
        );
        display.requireState().resultAnimation =
                new ResultAnimation(viewerId, durationTicks, plaque, pageTicks, bedrockPlaque,
                        bedrockDuration, hideBedrockBackground);
        return display;
    }

    private void tick() {
        for (ManagedDisplayState state : displays.values()) {
            if (state.destroyed) {
                displays.remove(state.id);
                continue;
            }
            tick(state);
        }
    }

    private void tick(@NotNull ManagedDisplayState state) {
        Location anchorLocation = state.anchor.resolve();
        if (anchorLocation == null || anchorLocation.getWorld() == null) {
            destroyEntity(state);
            return;
        }

        if (state.resultAnimation == null || state.resultAnimation.plaque() == null) refreshDynamicText(state);
        if (state.resultAnimation != null) {
            tickResult(state, anchorLocation);
            return;
        }
        if (state.floatingAnimation != null) {
            tickFloating(state, anchorLocation);
            return;
        }
        DisplayAnimationFrame frame = resolveFrame(state);
        Entity attachment = state.anchor.attachment();
        Vector attachedOffset = resolveAttachedOffset(state, frame);
        Location targetLocation = attachment != null
                ? attachment.getLocation()
                : anchorLocation.clone()
                        .add(state.options.offset())
                        .add(state.transformAnimation ? new Vector() : frame.offset());
        TextDisplay entity = ensureEntity(state, targetLocation);
        if (entity == null) {
            return;
        }

        applyOptionsIfNeeded(entity, state);
        applyFrame(entity, state, frame);
        if (attachment != null) {
            attachIfNeeded(entity, state, attachment, attachedOffset);
        } else {
            detachIfNeeded(entity);
            applyTranslationTransform(
                    entity,
                    state,
                    state.transformAnimation ? frame.offset() : new Vector(),
                    state.transformAnimation ? frame.durationTicks() : state.options.interpolationDuration()
            );
            teleportIfNeeded(entity, state, targetLocation);
        }

        if (!state.frames.isEmpty()) {
            state.animationAge++;
            if (state.destroyAfterAnimation && state.animationAge >= totalAnimationDuration(state.frames)) {
                state.destroyed = true;
                destroyEntity(state);
                displays.remove(state.id);
            }
        }
    }

    /**
     * 浮遊表示を種別ごとに拡大・上昇させ、終盤の文字と背景をフェードして回収します。
     * 変換と透過の更新は4tickごととし、ワールド側は1表示1実体と共通の表示数上限を維持します。
     * @param state 浮遊表示の管理状態
     * @param anchorLocation 表示起点
     */
    private void tickFloating(@NotNull ManagedDisplayState state, @NotNull Location anchorLocation) {
        FloatingAnimation animation = state.floatingAnimation;
        FloatingStyle style = animation.style();
        if (state.animationAge >= style.durationTicks) {
            state.destroyed = true;
            destroyEntity(state);
            displays.remove(state.id);
            return;
        }
        TextDisplay entity = ensureEntity(state, anchorLocation);
        if (entity == null) return;
        applyOptionsIfNeeded(entity, state);
        applyFrame(entity, state, new DisplayAnimationFrame(state.options.text(), new Vector(), 1L));
        if (style.isDamageNumber()) {
            // 初回追跡に開始時の大きさを送り、次のtickから補間します。
            if (state.animationAge > 0L && (state.animationAge - 1L) % FLOATING_FRAME_TICKS == 0L) {
                updateDamageNumberAnimation(entity, animation, state.animationAge);
            }
        } else if (state.animationAge % FLOATING_FRAME_TICKS == 0L) {
            double progress = state.animationAge / (double) style.durationTicks;
            double rise = 1.0D - Math.pow(1.0D - progress, 2.0D);
            double entrance = Math.min(1.0D, state.animationAge / (double) FLOATING_ENTRANCE_TICKS);
            double eased = 1.0D - Math.pow(1.0D - entrance, 3.0D);
            float scale = (float) (style.scale * (0.72D + 0.28D * eased)
                    + style.pop * Math.sin(entrance * Math.PI));
            // 次の補間区間の終点を送り、破棄時点までにフェードを完了させます。
            double fade = Math.clamp((state.animationAge - style.durationTicks
                    + FLOATING_EXIT_TICKS + FLOATING_FRAME_TICKS)
                    / (double) FLOATING_EXIT_TICKS, 0.0D, 1.0D);
            scale *= (float) (1.0D - fade * 0.08D);
            entity.setInterpolationDelay(0);
            entity.setInterpolationDuration((int) FLOATING_FRAME_TICKS);
            entity.setTransformation(new Transformation(
                    new Vector3f((float) (animation.xDrift() * (0.25D + rise)),
                            (float) (0.08D + style.rise * rise),
                            (float) (animation.zDrift() * (0.25D + rise))),
                    new Quaternionf(), new Vector3f(scale, scale, scale), new Quaternionf()));
            // TextDisplayは0〜3のopacityを特殊扱いするため、フェードの下限を4にします。
            entity.setTextOpacity((byte) Math.max(4L, Math.round(255.0D * (1.0D - fade))));
            entity.setBackgroundColor(Color.fromARGB((int) Math.round(64.0D * (1.0D - fade)), 8, 8, 16));
        }
        state.animationAge++;
    }

    /**
     * 次の補間区間の終点を送ります。着弾時に跳ね、少し伸びながら浮き、終盤に縮んで消えます。
     *
     * @param entity Java版と統合版のパックなし表示で使用する共有実体
     * @param animation 軌跡と種別
     * @param age 出現後の経過tick
     */
    private static void updateDamageNumberAnimation(TextDisplay entity, FloatingAnimation animation, long age) {
        FloatingStyle style = animation.style();
        long nextFrame = Math.min(age + FLOATING_FRAME_TICKS, style.durationTicks);
        double progress = nextFrame / (double) style.durationTicks;
        double rise = 1.0D - Math.pow(1.0D - progress, 2.0D);
        double exit = Math.clamp((nextFrame - style.durationTicks + FLOATING_EXIT_TICKS)
                / (double) FLOATING_EXIT_TICKS, 0.0D, 1.0D);
        double fade = exit * exit * (3.0D - 2.0D * exit);
        double pop = nextFrame <= FLOATING_ENTRANCE_TICKS
                ? Math.sin(Math.PI * nextFrame / FLOATING_ENTRANCE_TICKS) * style.pop : 0.0D;
        float scale = (float) ((style.scale + pop) * (1.0D - 0.38D * fade));
        float height = (float) (scale * (1.0D + pop * 0.16D));
        float depth = scale == 1.0F && height == 1.0F ? Math.nextUp(scale) : scale;
        entity.setInterpolationDelay(0);
        entity.setInterpolationDuration((int) (nextFrame - age));
        entity.setTransformation(new Transformation(
                new Vector3f((float) (animation.xDrift() * rise),
                        (float) (0.08D + style.rise * rise + pop * 0.20D),
                        (float) (animation.zDrift() * rise)),
                new Quaternionf(), new Vector3f(scale, height, depth), new Quaternionf()));
        // 0〜3は文字の透過指定として使えないため、回収直前の下限を4にします。
        entity.setTextOpacity((byte) Math.max(4L, Math.round(255.0D * (1.0D - fade))));
        entity.setBackgroundColor(Color.fromARGB((int) Math.round(64.0D * (1.0D - fade)), 8, 8, 16));
    }

    /**
     * 結果表示の本文・補間・透過を更新し、寿命や閲覧者の退出時に回収します。
     * 安定表示中は変換を再送しません。登場と退場は従来表示を4tickごと、Java版プレートを毎tick更新します。
     * @param state 結果表示の状態
     * @param anchorLocation 解決済みの表示座標
     */
    private void tickResult(@NotNull ManagedDisplayState state, @NotNull Location anchorLocation) {
        ResultAnimation animation = state.resultAnimation;
        Player viewer = animation.viewerId() == null ? null : Bukkit.getPlayer(animation.viewerId());
        if (state.animationAge >= animation.durationTicks()
                || (animation.viewerId() != null && (viewer == null || !viewer.isOnline()
                || !viewer.getWorld().equals(anchorLocation.getWorld())))) {
            state.destroyed = true;
            destroyEntity(state);
            displays.remove(state.id);
            return;
        }
        CombatRewardPlaque plaque = animation.plaque();
        if (animation.bedrockPlaque() && !animation.hideBedrockBackground()
                && animation.bedrockDuration() == 0 && state.animationAge > 0L
                && state.animationAge % BEDROCK_PLAQUE_DURATION_TICKS == 0L) {
            // 6秒を超える結果も、現行パックの再生単位で枠を更新します。
            destroyEntity(state);
        }
        TextDisplay entity = ensureEntity(state, anchorLocation);
        if (entity == null) return;
        applyOptionsIfNeeded(entity, state);
        if (plaque != null) {
            updatePlaqueBody(state, entity, animation, plaque);
            if (!animation.bedrockPlaque()) tickJavaPlaque(state, entity, animation, plaque);
            state.animationAge++;
            return;
        }
        if (!Objects.equals(state.resultFullText, state.options.text())) {
            state.resultFullText = state.options.text();
            state.resultPages = resultPages(state.resultFullText);
            state.resultPageIndex = -1;
        }
        long pageDuration = Math.min(120L, Math.max(40L,
                (animation.durationTicks() - RESULT_EXIT_TICKS) / state.resultPages.size()));
        int pageIndex = (int) (state.animationAge / pageDuration % state.resultPages.size());
        List<String> lines = state.resultPages.get(pageIndex);
        long pageAge = state.resultPages.size() == 1 ? state.animationAge : state.animationAge % pageDuration;
        long revealDuration = Math.min(RESULT_REVEAL_TICKS, Math.max(1L, lines.size() * 2L));
        int visibleLines = (int) Math.min(lines.size(), 1L + pageAge * lines.size() / revealDuration);
        boolean useFont = viewer != null && resourcePackService.hasManagedJavaPack(viewer.getUniqueId());
        int crestFrame = useFont ? (int) Math.min(2L, pageAge / RESULT_FRAME_TICKS) : -1;
        if (state.resultPageIndex != pageIndex || state.resultVisibleLines != visibleLines
                || state.resultCrestFrame != crestFrame) {
            entity.text(resultText(lines, visibleLines, crestFrame));
            state.resultPageIndex = pageIndex;
            state.resultVisibleLines = visibleLines;
            state.resultCrestFrame = crestFrame;
        }
        if (state.animationAge % RESULT_FRAME_TICKS == 0L) {
            double entrance = Math.min(1.0D, state.animationAge / (double) RESULT_ENTRANCE_TICKS);
            double eased = 1.0D - Math.pow(1.0D - entrance, 3.0D);
            double exit = Math.clamp((state.animationAge - animation.durationTicks() + RESULT_EXIT_TICKS)
                    / (double) RESULT_EXIT_TICKS, 0.0D, 1.0D);
            float scale = (float) (0.55D + 0.27D * eased + 0.08D * Math.sin(entrance * Math.PI));
            Vector offset = new Vector(0.0D, -0.24D * (1.0D - eased) + exit * 0.18D, 0.0D);
            if (!offset.equals(state.lastTransformOffset) || Float.compare(scale, state.lastResultScale) != 0) {
                entity.setInterpolationDelay(0);
                entity.setInterpolationDuration((int) RESULT_FRAME_TICKS);
                entity.setTransformation(new Transformation(
                        new Vector3f(0.0F, (float) offset.getY(), 0.0F), new Quaternionf(),
                        new Vector3f(scale, scale, scale), new Quaternionf()));
                state.lastTransformOffset = offset;
                state.lastResultScale = scale;
            }
            if (entrance < 1.0D || exit > 0.0D || state.animationAge == RESULT_ENTRANCE_TICKS) {
                double opacity = (0.25D + 0.75D * eased) * (1.0D - exit);
                entity.setTextOpacity((byte) Math.max(4, Math.round(255.0D * opacity)));
                if (!animation.hideBedrockBackground()) {
                    entity.setBackgroundColor(Color.fromARGB((int) Math.round(176.0D * opacity), 13, 21, 34));
                }
            }
        }
        state.animationAge++;
    }

    /**
     * ページや帰還残秒が変わったときだけ、行数を保ったまま本文を更新します。
     * @param state 表示の管理状態
     * @param entity 本文の実体
     * @param animation 表示寿命と対象エディション
     * @param plaque 固定レイアウトと現在の要約
     */
    private static void updatePlaqueBody(
            ManagedDisplayState state, TextDisplay entity, ResultAnimation animation, CombatRewardPlaque plaque
    ) {
        int page = animation.plaquePage(state.animationAge);
        // ページ切り替えまでに順次開示を終えられない場合は、先頭から全行を表示します。
        boolean reveal = !animation.bedrockPlaque() && animation.pageTicks() > plaque.revealDurationTicks();
        int visibleLines = reveal ? plaque.visibleLines(state.animationAge) : plaque.lineCount();
        String summary = plaque.summary();
        if (page == state.resultPageIndex && visibleLines == state.resultVisibleLines
                && summary.equals(state.lastPlaqueSummary)) return;
        entity.text(plaque.body(animation.bedrockPlaque(), page, visibleLines, summary));
        state.resultPageIndex = page;
        state.resultVisibleLines = visibleLines;
        state.lastPlaqueSummary = summary;
    }

    /**
     * Java版の本文と枠を同期し、登場・退場の姿勢とレア枠の一度の点灯を送ります。
     * @param state 表示の管理状態
     * @param entity 本文の実体
     * @param animation 表示寿命と閲覧者の設定
     * @param plaque 表示する討伐報酬
     */
    private static void tickJavaPlaque(
            ManagedDisplayState state, TextDisplay entity, ResultAnimation animation, CombatRewardPlaque plaque
    ) {
        long age = state.animationAge;
        TextDisplay background = state.plaqueBackground;
        if (background == null) return;
        boolean sparkle = isPlaqueGlintActive(plaque, age);
        int frame = sparkle ? 1 : 0;
        if (frame != state.resultCrestFrame) {
            background.text(plaque.frame(sparkle));
            state.resultCrestFrame = frame;
        }

        long durationTicks = animation.durationTicks();
        long exitStart = Math.max(0L, durationTicks - PLAQUE_EXIT_TICKS);
        if (age == 0L || (age > PLAQUE_ENTRANCE_TICKS && age <= exitStart)) return;
        applyPlaqueMotion(entity, age, durationTicks, 0, 1.0F);
        applyPlaqueMotion(background, age, durationTicks, plaque.lineCount() - 1, plaque.frameWidthScale());
    }

    /**
     * @param plaque 表示する討伐報酬
     * @param age 表示開始からの経過tick
     * @return 全行の開示と登場が終わり、レア枠が点灯する期間に限りtrue
     */
    private static boolean isPlaqueGlintActive(CombatRewardPlaque plaque, long age) {
        long start = Math.max(PLAQUE_ENTRANCE_TICKS, plaque.revealDurationTicks()) + PLAQUE_GLINT_DELAY_TICKS;
        return plaque.rare() && age >= start && age < start + PLAQUE_GLINT_TICKS;
    }

    /**
     * 本文と枠に同じ拡大・浮上・透過を適用し、枠は最初の行の背後に合わせます。
     * @param entity 本文または枠の実体
     * @param age 表示開始からの経過tick
     * @param durationTicks 表示寿命
     * @param frameOffsetLines 枠を最初の行へ上げる行数。本文の場合は0
     * @param widthScale 枠だけに適用する横方向の倍率。本文の場合は1
     */
    private static void applyPlaqueMotion(
            TextDisplay entity, long age, long durationTicks, int frameOffsetLines, float widthScale
    ) {
        double entrance = Math.min(1.0D, age / (double) PLAQUE_ENTRANCE_TICKS);
        double eased = 1.0D - Math.pow(1.0D - entrance, 3.0D);
        double exit = Math.clamp((age - durationTicks + PLAQUE_EXIT_TICKS) / (double) PLAQUE_EXIT_TICKS, 0.0D, 1.0D);
        double fade = exit * exit * (3.0D - 2.0D * exit);
        float scale = PLAQUE_SCALE * (float) (0.94D + 0.06D * eased);
        float lift = (float) (0.12D * (eased - 1.0D + fade)) + frameOffsetLines * PLAQUE_LINE_HEIGHT * scale;
        float depth = frameOffsetLines == 0 ? 0.0F : PLAQUE_BACKGROUND_DEPTH;
        // TextDisplayの文字透過度は0〜3が特殊値のため、4で止めてから回収します。
        byte opacity = (byte) Math.max(4L, Math.round(255.0D * (0.38D + 0.62D * eased) * (1.0D - fade)));
        // クライアントは透過度を符号付きbyteのまま補間するため、各tickの値をそのまま表示します。
        entity.setInterpolationDuration(0);
        entity.setTransformation(new Transformation(new Vector3f(0.0F, lift, depth),
                new Quaternionf(), new Vector3f(scale * widthScale, scale, scale), new Quaternionf()));
        entity.setTextOpacity(opacity);
    }

    /**
     * 開示済みの行を組み立て、パック適用時だけ見出しと区切りに紋章フォントを使います。
     * @param lines 現在ページの行
     * @param visibleLines 開示した行数
     * @param crestFrame 紋章フレーム。通常フォントの場合は負数
     * @return 表示する本文
     */
    private Component resultText(List<String> lines, int visibleLines, int crestFrame) {
        var legacy = LegacyComponentSerializer.legacySection();
        String revealed = String.join("\n", lines.subList(0, visibleLines))
                + "\n".repeat(lines.size() - visibleLines);
        if (crestFrame < 0) {
            return legacy.deserialize(ColorCodeUtil.translateAlternateColorCodes(revealed));
        }
        var text = Component.text().append(CombatHudGlyphs.crest(crestFrame), Component.space());
        // 通常の行は一括で変換し、既存本文内の色指定を保持します。
        String[] sections = RESULT_DIVIDER.split(revealed, -1);
        for (int index = 0; index < sections.length; index++) {
            if (index != 0) text.append(CombatHudGlyphs.DIVIDER);
            text.append(legacy.deserialize(ColorCodeUtil.translateAlternateColorCodes(sections[index])));
        }
        return text.build();
    }

    /**
     * 空行で区切った情報単位を保って本文をページ化し、全ページに見出しとページ番号を付けます。
     * @param text 見出し3行と、空行区切りの戦績・報酬本文
     * @return 高さを揃えたページ行。短い本文は空行だけを除去した1ページ
     */
    private @NotNull List<List<String>> resultPages(@NotNull String text) {
        List<String> allLines = text.lines().filter(line -> !line.isBlank()).toList();
        if (allLines.size() <= MAX_RESULT_LINES) return List.of(allLines);
        List<String> header = allLines.subList(0, RESULT_HEADER_LINES);
        String[] rawLines = text.split("\n", -1);
        int bodyStart = 0;
        int headerCount = 0;
        while (bodyStart < rawLines.length && headerCount < RESULT_HEADER_LINES) {
            if (!rawLines[bodyStart].isBlank()) headerCount++;
            bodyStart++;
        }
        int bodyLimit = MAX_RESULT_LINES - RESULT_HEADER_LINES - 1;
        List<List<String>> bodies = new ArrayList<>();
        List<String> body = new ArrayList<>();
        String remaining = String.join("\n", List.of(rawLines).subList(bodyStart, rawLines.length));
        for (String block : remaining.split("\n\s*\n")) {
            List<String> blockLines = block.lines().filter(line -> !line.isBlank()).toList();
            if (!body.isEmpty() && body.size() + blockLines.size() > bodyLimit) {
                bodies.add(List.copyOf(body));
                body.clear();
            }
            for (String line : blockLines) {
                if (body.size() == bodyLimit) {
                    bodies.add(List.copyOf(body));
                    body.clear();
                }
                body.add(line);
            }
        }
        if (!body.isEmpty()) bodies.add(List.copyOf(body));
        List<List<String>> pages = new ArrayList<>();
        for (int index = 0; index < bodies.size(); index++) {
            List<String> page = new ArrayList<>(header);
            page.addAll(bodies.get(index));
            while (page.size() < MAX_RESULT_LINES - 1) page.add("");
            page.add(PlayerMsgResource.format(PlayerMsgId.P_6562.getId(), index + 1, bodies.size()));
            pages.add(List.copyOf(page));
        }
        return List.copyOf(pages);
    }

    /**
     * 実体を取得または生成し、対象のダメージ数値を初回追跡より前に登録します。
     *
     * @param state 表示の管理状態
     * @param location 生成先
     * @return 有効な実体。ワールド未確定の場合はnull
     */
    private @Nullable TextDisplay ensureEntity(@NotNull ManagedDisplayState state, @NotNull Location location) {
        TextDisplay entity = state.entity;
        if (entity != null && entity.isValid() && entity.getWorld().equals(location.getWorld())
                && (state.plaqueBackground == null || state.plaqueBackground.isValid())) {
            return entity;
        }

        destroyEntity(state);
        World world = location.getWorld();
        if (world == null) {
            return null;
        }

        state.entity = world.spawn(location, TextDisplay.class, display -> {
            display.setPersistent(state.options.persistent());
            display.setGravity(false);
            display.setInvulnerable(true);
            display.setSilent(true);
            if (state.resultAnimation != null) {
                applyOptions(display, state.options);
                ResultAnimation animation = state.resultAnimation;
                CombatRewardPlaque plaque = animation.plaque();
                display.setAlignment(TextDisplay.TextAlignment.LEFT);
                display.setVisibleByDefault(state.resultAnimation.viewerId() == null);
                if (plaque == null) {
                    display.setTransformation(new Transformation(
                            new Vector3f(0.0F, -0.24F, 0.0F), new Quaternionf(),
                            new Vector3f(0.55F, 0.55F, 0.55F), new Quaternionf()));
                    display.setTextOpacity((byte) 64);
                    if (!animation.hideBedrockBackground()) {
                        display.setBackgroundColor(Color.fromARGB(44, 13, 21, 34));
                    }
                } else {
                    // 名札の行数を最初から固定し、ページを送っても枠の位置を保ちます。
                    updatePlaqueBody(state, display, animation, plaque);
                    if (!animation.bedrockPlaque()) {
                        applyPlaqueMotion(display, state.animationAge, animation.durationTicks(), 0, 1.0F);
                    }
                }
                UUID viewerId = state.resultAnimation.viewerId();
                Player viewer = viewerId == null ? null : Bukkit.getPlayer(viewerId);
                if (!animation.hideBedrockBackground() && viewer != null && resourcePackService.isBedrock(viewer.getName())) {
                    int layout = animation.bedrockPlaque() && plaque != null
                            ? plaque.bedrockLayout() | (animation.bedrockDuration() << BEDROCK_PLAQUE_DURATION_SHIFT)
                            : 0;
                    bedrockResultDisplays.put(display.getUniqueId(), layout);
                }
            } else if (state.floatingAnimation != null) {
                applyOptions(display, state.options);
                FloatingAnimation animation = state.floatingAnimation;
                FloatingStyle style = animation.style();
                float scale = style.scale * (style.isDamageNumber() ? 0.62F : 0.72F);
                float height = style.isDamageNumber() ? scale * 0.88F : scale;
                display.setTransformation(new Transformation(
                        new Vector3f(0.0F, 0.08F, 0.0F), new Quaternionf(),
                        new Vector3f(scale, height, scale), new Quaternionf()));
                if (style.isDamageNumber()) {
                    String text = ColorCodeUtil.translateAlternateColorCodes(state.options.text());
                    Component fallbackText = LegacyComponentSerializer.legacySection().deserialize(text);
                    display.text(fallbackText);
                    // 書式付きの子を畳み、専用フォントに重なる太字を外します。
                    Component javaPackText = fallbackText.compact().decoration(TextDecoration.BOLD, false);
                    if (style == FloatingStyle.CRITICAL) {
                        javaPackText = javaPackText.color(JAVA_PACK_CRITICAL_COLOR);
                    }
                    damageNumbers.put(display.getEntityId(), new DamageNumberPacketAdapter.NumberDisplay(
                            animation.roundedAmount(), style.bedrockCode, javaPackText));
                }
            }
        });
        if (state.resultAnimation != null && state.resultAnimation.viewerId() != null && plugin != null) {
            Player viewer = Bukkit.getPlayer(state.resultAnimation.viewerId());
            if (viewer != null) {
                CombatRewardPlaque plaque = state.resultAnimation.plaque();
                if (plaque != null && !state.resultAnimation.bedrockPlaque()) {
                    state.plaqueBackground = spawnPlaqueBackground(world, location, state, plaque);
                    viewer.showEntity(plugin, state.plaqueBackground);
                }
                viewer.showEntity(plugin, state.entity);
            }
        }
        state.lastLocation = location.clone();
        state.lastText = null;
        state.lastTransformOffset = null;
        state.lastResultScale = Float.NaN;
        state.resultCrestFrame = -1;
        state.lastAppliedOptions = state.resultAnimation != null && state.resultAnimation.plaque() != null
                ? state.options : null;
        return state.entity;
    }

    /**
     * Java版の枠を、表示中の時点に合わせて受取人だけに見える実体として生成します。
     * @param world 生成先のワールド
     * @param location 本文と共有する表示位置
     * @param state 表示の管理状態。討伐報酬プレートの設定が必要
     * @param plaque 枠の種類と大きさを決める報酬プレート
     * @return 枠の実体
     */
    private TextDisplay spawnPlaqueBackground(
            World world, Location location, ManagedDisplayState state, CombatRewardPlaque plaque
    ) {
        return world.spawn(location, TextDisplay.class, display -> {
            applyOptions(display, state.options.withShadowed(false));
            display.setVisibleByDefault(false);
            display.setPersistent(false);
            display.setGravity(false);
            display.setInvulnerable(true);
            display.setSilent(true);
            display.text(plaque.frame(isPlaqueGlintActive(plaque, state.animationAge)));
            applyPlaqueMotion(display, state.animationAge, state.resultAnimation.durationTicks(),
                    plaque.lineCount() - 1, plaque.frameWidthScale());
        });
    }

    /**
     * 見た目のオプションが変化した場合だけBukkit実体へ反映します。
     * 本文だけの更新では、アニメーション中の透過度・背景・補間を上書きしません。
     *
     * @param entity TextDisplay 実体
     * @param state 管理状態
     */
    private void applyOptionsIfNeeded(@NotNull TextDisplay entity, @NotNull ManagedDisplayState state) {
        if (state.options.equals(state.lastAppliedOptions)) {
            return;
        }
        if (state.lastAppliedOptions != null
                && state.options.withText(state.lastAppliedOptions.text()).equals(state.lastAppliedOptions)) {
            state.lastAppliedOptions = state.options;
            return;
        }
        applyOptions(entity, state.options);
        state.lastAppliedOptions = state.options;
    }

    private void refreshDynamicText(@NotNull ManagedDisplayState state) {
        Supplier<String> supplier = state.textSupplier;
        if (supplier == null) {
            return;
        }

        String text = supplier.get();
        if (Objects.equals(state.options.text(), text)) {
            return;
        }

        state.options = state.options.withText(text);
        if (!state.frames.isEmpty()) {
            List<DisplayAnimationFrame> updatedFrames = new ArrayList<>(state.frames.size());
            for (DisplayAnimationFrame frame : state.frames) {
                updatedFrames.add(new DisplayAnimationFrame(text, frame.offset(), frame.durationTicks()));
            }
            state.frames = List.copyOf(updatedFrames);
        }
    }

    private void applyOptions(@NotNull TextDisplay entity, @NotNull DisplayTextOptions options) {
        entity.setBillboard(options.billboard());
        entity.setLineWidth(options.lineWidth());
        entity.setViewRange(options.viewRange());
        entity.setTextOpacity(options.textOpacity());
        entity.setSeeThrough(options.seeThrough());
        entity.setShadowed(options.shadowed());
        entity.setDefaultBackground(options.defaultBackground());
        entity.setInterpolationDuration(options.interpolationDuration());
        entity.setTeleportDuration(options.teleportDuration());

        if (options.backgroundColor() != null) {
            entity.setBackgroundColor(options.backgroundColor());
        } else if (!options.defaultBackground()) {
            entity.setBackgroundColor(Color.fromARGB(0, 0, 0, 0));
        }

        if (options.brightnessBlock() != null && options.brightnessSky() != null) {
            entity.setBrightness(new Display.Brightness(options.brightnessBlock(), options.brightnessSky()));
        } else {
            entity.setBrightness(null);
        }
    }

    private void applyFrame(
            @NotNull TextDisplay entity,
            @NotNull ManagedDisplayState state,
            @NotNull DisplayAnimationFrame frame
    ) {
        String appliedText = ColorCodeUtil.translateAlternateColorCodes(frame.text());
        if (!Objects.equals(state.lastText, appliedText)) {
            entity.text(LegacyComponentSerializer.legacySection().deserialize(appliedText));
            state.lastText = appliedText;
        }
    }

    private void teleportIfNeeded(
            @NotNull TextDisplay entity,
            @NotNull ManagedDisplayState state,
            @NotNull Location targetLocation
    ) {
        if (state.lastLocation == null || !isSameLocation(state.lastLocation, targetLocation)) {
            entity.teleport(targetLocation);
            state.lastLocation = targetLocation.clone();
        }
    }

    private @NotNull Vector resolveAttachedOffset(
            @NotNull ManagedDisplayState state,
            @NotNull DisplayAnimationFrame frame
    ) {
        return state.anchor.attachmentOffset()
                .add(state.options.offset())
                .add(frame.offset());
    }

    private void attachIfNeeded(
            @NotNull TextDisplay entity,
            @NotNull ManagedDisplayState state,
            @NotNull Entity attachment,
            @NotNull Vector offset
    ) {
        Entity currentVehicle = entity.getVehicle();
        if (currentVehicle != null && !currentVehicle.equals(attachment)) {
            entity.leaveVehicle();
        }
        if (!attachment.getPassengers().contains(entity)) {
            attachment.addPassenger(entity);
        }
        applyAttachmentTransform(entity, state, offset);
        state.lastLocation = null;
    }

    private void detachIfNeeded(@NotNull TextDisplay entity) {
        if (entity.isInsideVehicle()) {
            entity.leaveVehicle();
        }
    }

    private void applyAttachmentTransform(
            @NotNull TextDisplay entity,
            @NotNull ManagedDisplayState state,
            @NotNull Vector offset
    ) {
        applyTranslationTransform(entity, state, offset, state.options.interpolationDuration());
    }

    /**
     * ローカル平行移動をクライアント補間付きで反映します。
     *
     * @param entity TextDisplay 実体
     * @param state 管理状態
     * @param offset ローカル移動量
     * @param durationTicks 補間時間
     */
    private void applyTranslationTransform(
            @NotNull TextDisplay entity,
            @NotNull ManagedDisplayState state,
            @NotNull Vector offset,
            long durationTicks
    ) {
        if (state.lastTransformOffset != null && state.lastTransformOffset.equals(offset)) {
            return;
        }
        entity.setInterpolationDelay(0);
        entity.setInterpolationDuration((int) Math.max(0L, Math.min(59L, durationTicks)));
        entity.setTransformation(new Transformation(
                new Vector3f((float) offset.getX(), (float) offset.getY(), (float) offset.getZ()),
                new Quaternionf(),
                new Vector3f(1.0F, 1.0F, 1.0F),
                new Quaternionf()
        ));
        state.lastTransformOffset = offset.clone();
    }

    private @NotNull DisplayAnimationFrame resolveFrame(@NotNull ManagedDisplayState state) {
        if (state.frames.isEmpty()) {
            return new DisplayAnimationFrame(state.options.text(), new Vector(), Long.MAX_VALUE);
        }

        long totalDuration = totalAnimationDuration(state.frames);
        long frameTick = state.loopAnimation && totalDuration > 0L
                ? state.animationAge % totalDuration
                : Math.min(state.animationAge, Math.max(0L, totalDuration - 1L));

        long cursor = 0L;
        for (DisplayAnimationFrame frame : state.frames) {
            cursor += frame.durationTicks();
            if (frameTick < cursor) {
                return frame;
            }
        }

        return state.frames.get(state.frames.size() - 1);
    }

    private long totalAnimationDuration(@NotNull List<DisplayAnimationFrame> frames) {
        long total = 0L;
        for (DisplayAnimationFrame frame : frames) {
            total += frame.durationTicks();
        }
        return total;
    }

    /**
     * 管理中の TextDisplay とダメージ数値実体の登録を削除し、表示状態を初期化します。
     *
     * <p>生成直後などに {@code isValid()} が一時的に false を返しても、
     * 実体への参照を失う前に削除を試みます。</p>
     *
     * @param state 削除対象の表示状態
     */
    private void destroyEntity(@NotNull ManagedDisplayState state) {
        if (state.plaqueBackground != null) {
            state.plaqueBackground.remove();
            state.plaqueBackground = null;
        }
        Entity entity = state.entity;
        if (entity != null) {
            entity.remove();
            damageNumbers.remove(entity.getEntityId());
            bedrockResultDisplays.remove(entity.getUniqueId());
        }
        state.entity = null;
        state.lastLocation = null;
        state.lastText = null;
        state.lastTransformOffset = null;
        state.lastResultScale = Float.NaN;
        state.lastAppliedOptions = null;
        state.resultPageIndex = -1;
        state.resultVisibleLines = -1;
    }

    private boolean isSameLocation(@NotNull Location current, @NotNull Location target) {
        if (!Objects.equals(current.getWorld(), target.getWorld())) {
            return false;
        }
        return Math.abs(current.getX() - target.getX()) < 1.0E-4D
                && Math.abs(current.getY() - target.getY()) < 1.0E-4D
                && Math.abs(current.getZ() - target.getZ()) < 1.0E-4D
                && Math.abs(current.getYaw() - target.getYaw()) < 0.01F
                && Math.abs(current.getPitch() - target.getPitch()) < 0.01F;
    }

    /**
     * 生成済み TextDisplay を操作する管理ハンドルです。
     */
    public final class ManagedTextDisplay {
        private final UUID id;

        private ManagedTextDisplay(@NotNull UUID id) {
            this.id = id;
        }

        /**
         * 表示文字列を差し替えます。
         *
         * @param text 新しい文字列
         */
        public void setText(@NotNull String text) {
            ManagedDisplayState state = requireState();
            state.options = state.options.withText(text);
            state.frames = List.of();
            state.animationAge = 0L;
            state.destroyAfterAnimation = false;
            state.textSupplier = null;
            state.transformAnimation = false;
        }

        /**
         * 表示文字列を毎 tick 再計算します。
         *
         * @param textSupplier 新しい表示文字列を返す supplier
         */
        public void setDynamicText(@NotNull Supplier<String> textSupplier) {
            ManagedDisplayState state = requireState();
            state.textSupplier = textSupplier;
        }

        /**
         * 表示基準位置を差し替えます。
         *
         * @param anchor 新しいアンカー
         */
        public void setAnchor(@NotNull DisplayAnchor anchor) {
            ManagedDisplayState state = requireState();
            state.anchor = anchor;
        }

        /**
         * 表示オプションを差し替えます。
         *
         * @param options 新しいオプション
         */
        public void setOptions(@NotNull DisplayTextOptions options) {
            ManagedDisplayState state = requireState();
            state.options = options;
        }

        /**
         * アニメーションを再生します。
         *
         * @param frames                 フレーム列
         * @param loopAnimation          ループ再生するか
         * @param destroyAfterAnimation  再生完了後に破棄するか
         */
        public void playAnimation(
                @NotNull List<DisplayAnimationFrame> frames,
                boolean loopAnimation,
                boolean destroyAfterAnimation
        ) {
            ManagedDisplayState state = requireState();
            state.frames = List.copyOf(frames);
            state.animationAge = 0L;
            state.loopAnimation = loopAnimation;
            state.destroyAfterAnimation = destroyAfterAnimation;
            state.transformAnimation = false;
        }

        /**
         * 座標 teleport を使わず、TextDisplay のローカル変換をクライアント補間して再生します。
         *
         * @param frames フレーム列
         * @param loopAnimation ループ再生するか
         * @param destroyAfterAnimation 再生完了後に破棄するか
         */
        public void playTransformAnimation(
                @NotNull List<DisplayAnimationFrame> frames,
                boolean loopAnimation,
                boolean destroyAfterAnimation
        ) {
            ManagedDisplayState state = requireState();
            state.frames = List.copyOf(frames);
            state.animationAge = 0L;
            state.loopAnimation = loopAnimation;
            state.destroyAfterAnimation = destroyAfterAnimation;
            state.transformAnimation = true;
        }

        /**
         * 表示を破棄します。
         */
        public void destroy() {
            ManagedDisplayState state = displays.remove(id);
            if (state == null) {
                return;
            }
            state.destroyed = true;
            destroyEntity(state);
        }

        private @NotNull ManagedDisplayState requireState() {
            ManagedDisplayState state = displays.get(id);
            if (state == null || state.destroyed) {
                throw new IllegalStateException("Display has already been destroyed.");
            }
            return state;
        }
    }

    private static final class ManagedDisplayState {
        private final UUID id = UUID.randomUUID();
        private final boolean damageDisplay;
        private final long sequence;
        private DisplayAnchor anchor;
        private DisplayTextOptions options;
        private List<DisplayAnimationFrame> frames = List.of();
        private boolean loopAnimation;
        private boolean destroyAfterAnimation;
        private boolean transformAnimation;
        private long animationAge;
        private boolean destroyed;
        private @Nullable TextDisplay entity;
        private @Nullable TextDisplay plaqueBackground;
        private @Nullable String lastText;
        private @Nullable Location lastLocation;
        private @Nullable Vector lastTransformOffset;
        private @Nullable DisplayTextOptions lastAppliedOptions;
        private @Nullable Supplier<String> textSupplier;
        private @Nullable ResultAnimation resultAnimation;
        private @Nullable FloatingAnimation floatingAnimation;
        private @Nullable String resultFullText;
        private List<List<String>> resultPages = List.of();
        private int resultPageIndex = -1;
        private int resultVisibleLines;
        private @Nullable String lastPlaqueSummary;
        private int resultCrestFrame = -1;
        private float lastResultScale = Float.NaN;

        private ManagedDisplayState(
                @NotNull DisplayAnchor anchor,
                @NotNull DisplayTextOptions options,
                boolean damageDisplay,
                long sequence
        ) {
            this.anchor = anchor;
            this.options = options;
            this.damageDisplay = damageDisplay;
            this.sequence = sequence;
        }
    }

    /**
     * @param viewerId 個人表示の閲覧者。共有表示の場合はnull
     * @param durationTicks 表示寿命
     * @param plaque 対応パック向けプレート。nullなら従来の表示
     * @param pageTicks 1ページの表示tick数
     * @param bedrockPlaque 統合版向けの報酬本文を使うか
     * @param bedrockDuration 統合版のクライアントへ渡す表示寿命。0なら従来の6秒
     * @param hideBedrockBackground 統合版のモブ討伐結果から背景と装飾を外すか
     */
    private record ResultAnimation(
            @Nullable UUID viewerId, long durationTicks, @Nullable CombatRewardPlaque plaque, long pageTicks,
            boolean bedrockPlaque, int bedrockDuration, boolean hideBedrockBackground
    ) {
        /**
         * @param age 結果全体の経過tick
         * @return 表示時間内に循環する、0始まりのページ番号
         */
        int plaquePage(long age) {
            return (int) (age / pageTicks % plaque.pageCount());
        }
    }

    /** HP ダメージの発生元に応じた数値表示の種別です。 */
    public enum DamageNumberType {
        STANDARD, PET, BURNING, SHOCKED, POISON, CONDITION
    }

    /** 浮遊表示だけの強弱・速度を管理し、汎用表示のアニメーションには適用しません。 */
    private enum FloatingStyle {
        DAMAGE(PlayerMsgId.P_6563, 0, 1.0F, 0.18F, 32L, 0.85D, 1.0D),
        CRITICAL(PlayerMsgId.P_6564, 1, 1.25F, 0.32F, 36L, 1.0D, 1.15D),
        SHIELD(PlayerMsgId.P_6565, 2, 0.95F, 0.14F, 32L, 0.75D, 0.8D),
        BURNING(PlayerMsgId.P_6568, 3, 1.0F, 0.10F, 32L, 0.88D, 0.58D),
        SHOCKED(PlayerMsgId.P_6569, 4, 1.0F, 0.14F, 32L, 0.88D, 0.58D),
        POISON(PlayerMsgId.P_6570, 5, 1.0F, 0.08F, 32L, 0.88D, 0.58D),
        CONDITION(PlayerMsgId.P_6571, 6, 1.0F, 0.10F, 32L, 0.88D, 0.58D),
        PET(PlayerMsgId.P_6572, 7, 1.0F, 0.22F, 32L, 0.92D, 0.85D),
        PET_CRITICAL(PlayerMsgId.P_6573, 8, 1.25F, 0.32F, 36L, 1.0D, 1.15D),
        HEALING(PlayerMsgId.P_6566, -1, 1.0F, 0.08F, 36L, 1.10D, 0.35D),
        EVADE(PlayerMsgId.P_6567, -1, 0.85F, 0.10F, 24L, 0.65D, 1.1D);

        private final PlayerMsgId messageId;
        private final int bedrockCode;
        private final float scale;
        private final float pop;
        private final long durationTicks;
        private final double rise;
        private final double drift;

        /** @return 閲覧者ごとのサイズ設定が適用されるダメージ数値ならtrue */
        private boolean isDamageNumber() {
            return bedrockCode >= 0;
        }

        FloatingStyle(
                PlayerMsgId messageId, int bedrockCode, float scale, float pop, long durationTicks, double rise,
                double drift
        ) {
            this.messageId = messageId;
            this.bedrockCode = bedrockCode;
            this.scale = scale;
            this.pop = pop;
            this.durationTicks = durationTicks;
            this.rise = rise;
            this.drift = drift;
        }
    }

    /**
     * @param style 表示種別
     * @param xDrift 横方向の移動幅
     * @param zDrift 奥行方向の移動幅
     * @param roundedAmount 統合版モデル用の整数値。数値でない場合は負値
     */
    private record FloatingAnimation(FloatingStyle style, double xDrift, double zDrift, long roundedAmount) { }
}
