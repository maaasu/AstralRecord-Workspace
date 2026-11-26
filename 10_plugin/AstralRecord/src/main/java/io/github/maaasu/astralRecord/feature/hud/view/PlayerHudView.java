package io.github.maaasu.astralRecord.feature.hud.view;

import io.github.maaasu.astralRecord.AstralRecord;
import io.github.maaasu.astralRecord.feature.hud.HudMsgId;
import io.github.maaasu.astralRecord.feature.skill.model.ActionRingCooldownEntry;
import io.github.maaasu.astralRecord.feature.skill.model.SkillCooldownHudEntry;
import io.github.maaasu.astralRecord.feature.hud.model.SidebarBuffPageState;
import io.github.maaasu.astralRecord.feature.boss.model.BossChallengeSidebarInfo;
import io.github.maaasu.astralRecord.feature.dungeon.model.DungeonSidebarInfo;
import io.github.maaasu.astralRecord.feature.buff.model.ActiveBuff;
import io.github.maaasu.astralRecord.feature.condition.model.ActiveCondition;
import io.github.maaasu.astralRecord.feature.condition.model.ConditionType;
import io.github.maaasu.astralRecord.feature.player.AstPlayerCache;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgResource;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import io.github.maaasu.astralRecord.feature.playerclass.view.ClassLevelDisplay;
import io.github.maaasu.astralRecord.feature.skilltree.model.SkillTreePointType;
import io.github.maaasu.astralRecord.feature.status.model.StatusSnapshot;
import io.github.maaasu.astralRecord.feature.status.model.ShieldRechargeState;
import io.github.maaasu.astralRecord.feature.status.model.StatusType;
import io.github.maaasu.astralRecord.infrastructure.util.ColorCodeUtil;
import io.github.maaasu.astralRecord.shared.challenge.ChallengeWaitingStatus;
import io.github.maaasu.astralRecord.shared.challenge.ParticipantNameLineFormatter;
import io.github.maaasu.astralRecord.feature.resourcepack.service.ResourcePackService;
import io.github.maaasu.astralRecord.shared.display.CombatHudGlyphs;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Player;
import org.bukkit.scoreboard.Criteria;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.HashMap;
import java.util.HashSet;
import java.util.function.Function;

public class PlayerHudView {
    private java.util.function.Function<Player, Component> questHudRenderer = ignored -> Component.empty();
    private java.util.function.Function<Player, List<ActionRingCooldownEntry>> ringCooldownProvider = ignored -> List.of();
    private final Map<UUID, RenderedRingCooldown> ringCooldowns = new HashMap<>();
    private Function<Player, DodgeChargeGlyphs.Display> dodgeChargeRenderer = ignored -> null;
    private final Set<UUID> dodgeChargeViewers = new HashSet<>();

    private record RenderedRingCooldown(List<ActionRingCooldownEntry> entries, int dodgeLayout, Component glyphs) {
    }

    public void setActionRingCooldownProvider(java.util.function.Function<Player, List<ActionRingCooldownEntry>> provider) {
        ringCooldownProvider = provider;
        ringCooldowns.clear();
    }

    /** @param renderer 現在のクエスト進捗を幅ゼロ字形へ変換するメインスレッド処理 */
    public void setQuestHudRenderer(java.util.function.Function<Player, Component> renderer) {
        questHudRenderer = renderer;
    }

    /**
     * 合成済みActionBarの末尾へ、画面固定HUDの幅ゼロ字形を付けます。
     * @param player 現在の接続
     * @param text 戦闘HUDや一時表示の合成済み本文
     */
    public void sendComposedActionBar(Player player, Component text) {
        UUID playerId = player.getUniqueId();
        DodgeChargeGlyphs.Display dodge = dodgeChargeRenderer.apply(player);
        if (dodge == null) {
            dodgeChargeViewers.remove(playerId);
        } else {
            dodgeChargeViewers.add(playerId);
        }
        sendComposedActionBar(player, text, dodge);
    }

    /**
     * @param renderer 表示できる接続のチャージ状態を描画するメインスレッド処理
     */
    public void setDodgeChargeRenderer(Function<Player, DodgeChargeGlyphs.Display> renderer) {
        dodgeChargeRenderer = renderer;
    }

    /**
     * ライフサイクルの遷移で保持済みのHUDを消去します。
     * @param player 現在の接続
     * @param hadProfileLayers 個人情報または現在地の表示があった場合はtrue
     */
    public void clearComposedActionBar(Player player, boolean hadProfileLayers) {
        boolean hadDodgeCharges = dodgeChargeViewers.remove(player.getUniqueId());
        if ((hadProfileLayers || hadDodgeCharges) && player.isOnline()) {
            sendComposedActionBar(player, Component.empty(), null);
        }
    }

    /**
     * @param player 現在の接続
     * @param text 合成済み本文
     * @param dodge ドッジチャージ表示。表示しない場合はnull
     */
    private void sendComposedActionBar(Player player, Component text, @Nullable DodgeChargeGlyphs.Display dodge) {
        UUID playerId = player.getUniqueId();
        JavaLocationHud location = javaLocations.get(playerId);
        int locationVersion = location == null ? 0 : resourcePackService.javaLocationHudVersion(playerId);
        Component overlay = location != null && locationVersion != 0
                && location.format() == LocationHudGlyphs.Format.forPack(locationVersion)
                ? location.component() : Component.empty();
        Component composed = text.append(questHudRenderer.apply(player)).append(overlay)
                .append(actionRingCooldown(player, playerId, dodge == null ? 0 : dodge.layout()));
        player.sendActionBar(dodge == null ? composed : composed.append(dodge.glyphs()));
    }

    /**
     * @param player 現在の接続
     * @param playerId キャッシュに使う接続UUID
     * @param dodgeLayout リングが避けるチャージの配置符号。チャージ非表示の場合は0
     * @return 幅ゼロのリングクールタイム表示
     */
    private Component actionRingCooldown(Player player, UUID playerId, int dodgeLayout) {
        List<ActionRingCooldownEntry> entries = ringCooldownProvider.apply(player);
        if (entries.isEmpty()) {
            ringCooldowns.remove(playerId);
            return Component.empty();
        }
        RenderedRingCooldown previous = ringCooldowns.get(playerId);
        if (previous == null || previous.dodgeLayout() != dodgeLayout || !previous.entries().equals(entries)) {
            previous = new RenderedRingCooldown(entries, dodgeLayout, ActionRingCooldownGlyphs.render(entries, dodgeLayout));
            ringCooldowns.put(playerId, previous);
        }
        return previous.glyphs();
    }

    private static final TextColor HEALTH_METER = TextColor.color(0xE35F73);
    private static final TextColor HEALTH_METER_PULSE = TextColor.color(0xFFB092);
    private static final TextColor MANA_METER = TextColor.color(0x68D8F5);
    private static final TextColor ENERGY_METER = TextColor.color(0xEBC165);
    private static final Component ACTION_BAR_GAP = Component.text("  ");
    private static final String OBJECTIVE_NAME = "astral_info";
    private static final int TRANSIENT_BAR_LENGTH = 28;
    private static final int COMPACT_TRANSIENT_BAR_LENGTH = 10;
    private static final int SIDEBAR_BAR_LENGTH = 10;
    private static final int SIDEBAR_LINE_LIMIT = 15;
    private static final int SIDEBAR_PROFILE_LINE_COUNT = 5;
    private static final int SKILL_TREE_POINT_LINE_COUNT = 1;
    private static final int BUFF_DISPLAY_LIMIT = 5;
    private static final String PARTICIPANT_CONTINUATION_PREFIX = "     ";
    private static final String SIDEBAR_BAR_CHAR = "▰";
    private final Map<UUID, SidebarBuffPageState> buffPages = new HashMap<>();
    private final Map<UUID, ProfileHudText> javaProfiles = new HashMap<>();
    private final Map<UUID, JavaLocationHud> javaLocations = new HashMap<>();
    private final ResourcePackService resourcePackService;
    private final BuffHudIcons buffHudIcons = new BuffHudIcons();

    /**
     * @param resourcePackService Java版のパック適用状態の参照先
     */
    public PlayerHudView(ResourcePackService resourcePackService) {
        this.resourcePackService = resourcePackService;
    }

    /**
     * 次回描画時の効果ページ切替を予約します。Bukkitメインスレッドから呼び出します。
     * @param playerId 表示対象のプレイヤーUUID
     * @param direction 前ページは負、次ページは正
     */
    public void moveBuffPage(UUID playerId, int direction) {
        buffPages.computeIfAbsent(playerId, ignored -> new SidebarBuffPageState()).move(direction);
    }

    /**
     * プレイヤーの効果ページと新規デバフ検出状態を破棄します。
     * @param playerId 対象プレイヤーUUID
     */
    public void clearBuffPage(UUID playerId) {
        buffPages.remove(playerId);
        ringCooldowns.remove(playerId);
    }

    /** プラグイン停止時にすべての効果ページ状態を破棄します。 */
    public void clearBuffPages() {
        buffPages.clear();
        ringCooldowns.clear();
    }

    /**
     * Java版のアクションバーへ重ねる個人情報を更新します。
     * @param playerId 対象プレイヤーUUID
     * @param profile 表示する2行。nullの場合は解除する
     * @return 解除時に表示中の個人情報があった場合はtrue
     */
    public boolean setJavaProfile(UUID playerId, @Nullable ProfileHudText profile) {
        if (profile == null) {
            return javaProfiles.remove(playerId) != null;
        }
        javaProfiles.put(playerId, profile);
        return false;
    }

    /**
     * 対応パックのJava接続へ、次のActionBarで合成する現在地情報を準備します。
     * @param player 表示対象
     * @param worldName 現在のワールド名
     * @param worldTime ワールド名の右に表示する時刻。表示しない場合はnull
     * @param areaName 現在のエリア名
     * @param areaLevel 現在のエリアレベル
     * @param showMspt whether to show MSPT
     * @param showPing whether to show ping
     * @param mspt サーバーの平均ティック時間
     * @param bossInfo 挑戦中のボス情報
     * @param dungeonInfo 挑戦中のダンジョン情報
     * @param showBuffInfo 通常バフの詳細を表示するならtrue
     * @param activeBuffs 現在有効な効果
     * @param equippedSkills 現在装備している発動スキルのCT一覧
     */
    public void renderJavaLocationHud(Player player, @Nullable String worldName, @Nullable String worldTime,
            @Nullable String areaName, int areaLevel,
            boolean showMspt, boolean showPing, double mspt, @Nullable BossChallengeSidebarInfo bossInfo,
            @Nullable DungeonSidebarInfo dungeonInfo, boolean showBuffInfo, List<ActiveBuff> activeBuffs,
            List<SkillCooldownHudEntry> equippedSkills) {
        UUID playerId = player.getUniqueId();
        int ping = showPing ? player.getPing() : 0;
        var performance = showMspt || showPing
                ? new LocationHudGlyphs.Performance(mspt, ping, msptTextColor(mspt), pingTextColor(ping), showMspt, showPing)
                : null;
        var page = buffPages.computeIfAbsent(playerId, ignored -> new SidebarBuffPageState());
        var format = LocationHudGlyphs.Format.forPack(resourcePackService.javaLocationHudVersion(playerId));
        var rows = LocationHudGlyphs.layout(worldName, worldTime, areaName, areaLevel, performance, bossInfo, dungeonInfo,
                page, activeBuffs, showBuffInfo, buffHudIcons, LocalDateTime.now(), equippedSkills, format);
        JavaLocationHud previous = javaLocations.get(playerId);
        if (previous == null || previous.format() != format || !previous.rows().equals(rows)) {
            javaLocations.put(playerId, new JavaLocationHud(rows, LocationHudGlyphs.render(rows, format), format));
        }
        removeSidebar(player);
    }

    /**
     * Minecraftの時刻を、0 tickを06:00とする24時間表記へ変換します。
     * @param worldTicks ワールド時刻のtick
     * @return 時と分を二桁ずつ表した時刻
     */
    public static String formatWorldTime(long worldTicks) {
        long minutes = (Math.floorMod(worldTicks, 24_000L) * 60L / 1_000L + 360L) % 1_440L;
        return String.format(Locale.ROOT, "%02d:%02d", minutes / 60L, minutes % 60L);
    }

    /**
     * 次回のActionBar送信から現在地HUDを除外します。
     * @param playerId 表示対象の接続UUID
     * @return 表示していた場合はtrue
     */
    public boolean clearJavaLocationHud(UUID playerId) {
        return javaLocations.remove(playerId) != null;
    }

    private record JavaLocationHud(List<LocationHudGlyphs.Row> rows, Component component, LocationHudGlyphs.Format format) {
    }

    /**
     * 一時表示に個人情報・バフ・状態異常を合成して同じアクションバー更新で送ります。
     * @param player 表示対象
     * @param combat 受付・詠唱など現在優先されるアクションバー本文
     * @param activeConditions 有効な状態異常
     */
    public void sendActionBar(Player player, Component combat, Collection<ActiveCondition> activeConditions) {
        UUID playerId = player.getUniqueId();
        if (resourcePackService.hasJavaHudV4(playerId)) {
            boolean vanillaTypeface = resourcePackService.hasJavaHudV5(playerId);
            boolean wideLayout = resourcePackService.hasJavaHudV6(playerId);
            BuffHudIcons.Line buffs = vanillaTypeface ? buffIcons(AstPlayerCache.get(player)) : BuffHudIcons.EMPTY;
            sendComposedActionBar(player, JavaProfileHud.compose(combat, javaProfiles.get(playerId),
                    conditionHudText(activeConditions), buffs, vanillaTypeface, wideLayout));
        } else {
            sendComposedActionBar(player, combat);
        }
    }

    /**
     * 構えなどの一時表示に含む職業リソースを、通常の戦闘補足行と同じ書体で整えます。
     *
     * @param player アクションバーの表示対象
     * @param resource 既存のラベル、現在値と上限を含む表示
     * @return 対応するJava版パックのときだけ整形した職業リソース
     */
    public Component styleJobResource(AstPlayer player, Component resource) {
        UUID playerId = player.getBukkit().getUniqueId();
        boolean readable = !player.isBedrock() && resourcePackService.hasReadableJavaHudTypeface(playerId);
        boolean vanilla = readable && resourcePackService.hasJavaHudV5(playerId);
        return JavaProfileHud.styleJobResource(resource, readable, vanilla);
    }

    public void renderActionBar(Player player, StatusSnapshot snapshot) {
        renderActionBar(player, snapshot, List.of(), null, 0.0D);
    }

    /**
     * 通常リソースと状態異常を同じアクションバーへ描画します。
     *
     * @param player 対象プレイヤー
     * @param snapshot 現在のステータス
     * @param activeConditions 現在有効な状態異常
     */
    public void renderActionBar(
        Player player,
        StatusSnapshot snapshot,
        Collection<ActiveCondition> activeConditions
    ) {
        renderActionBar(player, snapshot, activeConditions, null, 0.0D);
    }

    /**
     * 通常リソース・状態異常・シールドリチャージ残り時間を同じアクションバーへ描画します。
     *
     * @param player 対象プレイヤー
     * @param snapshot 現在のステータス
     * @param activeConditions 現在有効な状態異常
     * @param shieldRechargeState シールドリチャージ状態。通常時は {@code null}
     */
    public void renderActionBar(
        Player player,
        StatusSnapshot snapshot,
        Collection<ActiveCondition> activeConditions,
        ShieldRechargeState shieldRechargeState
    ) {
        renderActionBar(player, snapshot, activeConditions, shieldRechargeState, 0.0D, false, 0.0D, 0.0D);
    }

    /**
     * 通常リソース・状態異常・DPSを同じアクションバーへ描画します。
     *
     * @param player 対象プレイヤー
     * @param snapshot 現在のステータス
     * @param activeConditions 現在有効な状態異常
     * @param shieldRechargeState シールドリチャージ状態。通常時は {@code null}
     * @param currentDps 直近1秒の秒間与ダメージ
     */
    public void renderActionBar(
        Player player,
        StatusSnapshot snapshot,
        Collection<ActiveCondition> activeConditions,
        ShieldRechargeState shieldRechargeState,
        double currentDps
    ) {
        renderActionBar(player, snapshot, activeConditions, shieldRechargeState, currentDps, false, 0.0D, 0.0D);
    }

    /**
     * 通常リソース・ガード・状態異常・DPSを同じアクションバーへ描画します。
     *
     * @param player 対象プレイヤー
     * @param snapshot 現在のステータス
     * @param activeConditions 現在有効な状態異常
     * @param shieldRechargeState シールドリチャージ状態。通常時は {@code null}
     * @param currentDps 直近10秒の平均秒間与ダメージ
     * @param showGuard ガード要素を表示するか
     * @param currentGuard 現在ガード
     * @param maximumGuard 最大ガード
     */
    public void renderActionBar(
        Player player,
        StatusSnapshot snapshot,
        Collection<ActiveCondition> activeConditions,
        ShieldRechargeState shieldRechargeState,
        double currentDps,
        boolean showGuard,
        double currentGuard,
        double maximumGuard
    ) {
        renderActionBar(
            player,
            snapshot,
            activeConditions,
            shieldRechargeState,
            currentDps,
            showGuard,
            currentGuard,
            maximumGuard,
            snapshot.getMaxValue(StatusType.MAX_SHIELD)
        );
    }

    /**
     * 通常リソース・ガード・状態異常・DPSを同じアクションバーへ描画します。
     *
     * @param player 表示対象プレイヤー
     * @param snapshot 現在のステータス
     * @param activeConditions 現在有効な状態異常
     * @param shieldRechargeState シールドリチャージ状態。通常時は {@code null}
     * @param currentDps 直近10秒の平均秒間与ダメージ
     * @param showGuard ガード要素を表示するか
     * @param currentGuard 現在ガード
     * @param maximumGuard 最大ガード
     * @param shieldDisplayCapacity 通常Shieldまたは一時Shieldの現在の表示上限
     */
    public void renderActionBar(
        Player player,
        StatusSnapshot snapshot,
        Collection<ActiveCondition> activeConditions,
        ShieldRechargeState shieldRechargeState,
        double currentDps,
        boolean showGuard,
        double currentGuard,
        double maximumGuard,
        double shieldDisplayCapacity
    ) {
        renderActionBar(player, snapshot, activeConditions, shieldRechargeState, currentDps,
            showGuard, currentGuard, maximumGuard, shieldDisplayCapacity, false, 0.0D, 0.0D);
    }

    /**
     * 通常リソースと追加のガード・不死鳥リソースを同じアクションバーへ描画します。
     * @param player 表示対象
     * @param snapshot 現在ステータス
     * @param activeConditions 状態異常
     * @param shieldRechargeState シールド回復状態
     * @param currentDps 直近 DPS
     * @param showGuard ガードの表示可否
     * @param currentGuard 現在ガード
     * @param maximumGuard 最大ガード
     * @param shieldDisplayCapacity シールド表示上限
     * @param showPhoenix 不死鳥リソースの表示可否。trueでも現在値0以下なら表示しません
     * @param currentPhoenix 現在不死鳥リソース
     * @param maximumPhoenix 最大不死鳥リソース
     */
    public void renderActionBar(
        Player player,
        StatusSnapshot snapshot,
        Collection<ActiveCondition> activeConditions,
        ShieldRechargeState shieldRechargeState,
        double currentDps,
        boolean showGuard,
        double currentGuard,
        double maximumGuard,
        double shieldDisplayCapacity,
        boolean showPhoenix,
        double currentPhoenix,
        double maximumPhoenix
    ) {
        renderActionBar(player, snapshot, activeConditions, shieldRechargeState, currentDps,
                showGuard, currentGuard, maximumGuard, shieldDisplayCapacity,
                showPhoenix, currentPhoenix, maximumPhoenix, Component.empty());
    }

    /**
     * 既存のリソースに職業固有の追加表示を添えて描画します。
     * @param player 表示対象
     * @param snapshot 現在ステータス
     * @param activeConditions 状態異常
     * @param shieldRechargeState シールド回復状態
     * @param currentDps 直近DPS
     * @param showGuard ガード表示可否
     * @param currentGuard 現在ガード
     * @param maximumGuard 最大ガード
     * @param shieldDisplayCapacity シールド表示上限
     * @param showPhoenix 不死鳥表示可否
     * @param currentPhoenix 現在不死鳥リソース
     * @param maximumPhoenix 最大不死鳥リソース
     * @param additionalResource 職業固有の表示。表示しない場合は空Component
     */
    public void renderActionBar(
        Player player,
        StatusSnapshot snapshot,
        Collection<ActiveCondition> activeConditions,
        ShieldRechargeState shieldRechargeState,
        double currentDps,
        boolean showGuard,
        double currentGuard,
        double maximumGuard,
        double shieldDisplayCapacity,
        boolean showPhoenix,
        double currentPhoenix,
        double maximumPhoenix,
        Component additionalResource
    ) {
        renderActionBar(player, snapshot, activeConditions, shieldRechargeState, currentDps,
                showGuard, currentGuard, maximumGuard, shieldDisplayCapacity,
                showPhoenix, currentPhoenix, maximumPhoenix, additionalResource, true);
    }

    /**
     * 通常リソースと状態異常を余白で区切って表示し、補助情報のDPSはプレイヤー設定に従って省略します。
     * @param player 表示対象（メインスレッドから呼び出します）
     * @param snapshot 現在ステータス
     * @param activeConditions 有効な状態異常
     * @param shieldRechargeState シールド回復状態。回復中以外はnull
     * @param currentDps 直近10秒の平均DPS
     * @param showGuard ガード表示可否
     * @param currentGuard 現在ガード
     * @param maximumGuard 最大ガード
     * @param shieldDisplayCapacity シールドの表示上限
     * @param showPhoenix 不死鳥表示可否
     * @param currentPhoenix 現在不死鳥リソース
     * @param maximumPhoenix 最大不死鳥リソース
     * @param additionalResource 職業固有の追加表示
     * @param showDps DPS表示可否。falseの場合はDPS要素を作成しません
     */
    public void renderActionBar(
            Player player, StatusSnapshot snapshot, Collection<ActiveCondition> activeConditions,
            ShieldRechargeState shieldRechargeState, double currentDps, boolean showGuard,
            double currentGuard, double maximumGuard, double shieldDisplayCapacity,
            boolean showPhoenix, double currentPhoenix, double maximumPhoenix,
            Component additionalResource, boolean showDps
    ) {
        double maxHp = snapshot.getMaxValue(StatusType.MAX_HEALTH);
        double maxMp = snapshot.getMaxValue(StatusType.MAX_MANA);
        double maxEnergy = snapshot.getMaxValue(StatusType.MAX_ENERGY);
        UUID playerId = player.getUniqueId();
        AstPlayer astPlayer = AstPlayerCache.get(player);
        boolean pack = resourcePackService.hasManagedJavaPack(playerId)
                && (astPlayer == null || !astPlayer.isBedrock());
        boolean styledJavaHud = pack && resourcePackService.hasJavaProfileHud(playerId);
        boolean wideJavaMeter = styledJavaHud && resourcePackService.hasWideJavaCombatMeter(playerId);
        boolean readableTypeface = styledJavaHud && resourcePackService.hasReadableJavaHudTypeface(playerId);
        boolean expandedHud = readableTypeface && resourcePackService.hasJavaHudV4(playerId);
        boolean vanillaTypeface = expandedHud && resourcePackService.hasJavaHudV5(playerId);
        boolean wideLayout = vanillaTypeface && resourcePackService.hasJavaHudV6(playerId);
        TextColor healthMeter = pack && maxHp > 0.0D && snapshot.getCurrentHp() / maxHp <= 0.25D
                && (Bukkit.getCurrentTick() / 10 & 1) == 0 ? HEALTH_METER_PULSE : HEALTH_METER;
        Component additionalStats = Component.empty()
            .append(JavaProfileHud.styleStat(
                    guardActionText(showGuard, currentGuard, maximumGuard), styledJavaHud, readableTypeface, vanillaTypeface))
            .append(showPhoenix && currentPhoenix > 0.0D ? JavaProfileHud.styleStat(
                    separated(statText("PHOENIX", currentPhoenix, maximumPhoenix, NamedTextColor.GOLD)),
                    styledJavaHud, readableTypeface, vanillaTypeface)
                    : Component.empty())
            .append(JavaProfileHud.styleJobResource(additionalResource, readableTypeface, vanillaTypeface))
            .append(JavaProfileHud.styleStat(
                    shieldActionText(snapshot, shieldRechargeState, shieldDisplayCapacity),
                    styledJavaHud, readableTypeface, vanillaTypeface))
            .append(expandedHud ? Component.empty() : conditionActionText(activeConditions))
            .append(showDps ? JavaProfileHud.styleStat(dpsActionText(currentDps), styledJavaHud, readableTypeface, vanillaTypeface)
                    : Component.empty());
        Component hp = pack ? resourceGauge(CombatHudGlyphs.HEALTH, snapshot.getCurrentHp(), maxHp, healthMeter,
                    styledJavaHud, wideJavaMeter, readableTypeface)
                    : statText("HP", snapshot.getCurrentHp(), maxHp, NamedTextColor.RED);
        Component mp = pack ? resourceGauge(CombatHudGlyphs.MANA, snapshot.getCurrentMp(), maxMp, MANA_METER,
                    styledJavaHud, wideJavaMeter, readableTypeface)
                    : statText("MP", snapshot.getCurrentMp(), maxMp, NamedTextColor.AQUA);
        Component energy = pack ? resourceGauge(CombatHudGlyphs.ENERGY, snapshot.getCurrentEnergy(), maxEnergy, ENERGY_METER,
                    styledJavaHud, wideJavaMeter, readableTypeface)
                    : statText("ENG", snapshot.getCurrentEnergy(), maxEnergy, NamedTextColor.YELLOW);
        Component resourceGap = wideLayout ? JavaProfileHud.wideResourceGap(hp, mp, energy)
                : readableTypeface ? JavaProfileHud.READABLE_RESOURCE_GAP : ACTION_BAR_GAP;
        Component resources = Component.empty().append(hp).append(resourceGap)
                .append(mp).append(resourceGap).append(energy);
        if (readableTypeface) {
            ProfileHudText profile = expandedHud ? javaProfiles.get(playerId) : null;
            Component conditions = expandedHud ? conditionHudText(activeConditions) : Component.empty();
            BuffHudIcons.Line buffs = vanillaTypeface ? buffIcons(astPlayer) : BuffHudIcons.EMPTY;
            sendComposedActionBar(player, JavaProfileHud.arrangeCombat(resources, additionalStats, profile, conditions,
                    buffs, vanillaTypeface, wideLayout));
        } else {
            sendComposedActionBar(player, resources.append(additionalStats));
        }
    }

    private BuffHudIcons.Line buffIcons(@Nullable AstPlayer astPlayer) {
        return astPlayer == null || astPlayer.isBedrock()
                ? BuffHudIcons.EMPTY : buffHudIcons.render(astPlayer.getActiveBuffs());
    }

    /**
     * ドッジ受付中のアクションバーを描画します。
     *
     * @param player 対象プレイヤー
     * @param progressRemaining 残り受付割合（0.0-1.0）
     */
    public void renderDodgeWindowActionBar(Player player, double progressRemaining) {
        renderTransientActionBar(player, "DODGE", progressRemaining, NamedTextColor.GOLD,
                NamedTextColor.GREEN, TRANSIENT_BAR_LENGTH, Component.empty(), List.of());
    }

    /**
     * 壁張り付き中のアクションバーを描画します。
     *
     * @param player 対象プレイヤー
     * @param progressRemaining 残り時間割合（0.0-1.0）
     */
    public void renderWallClingActionBar(Player player, double progressRemaining) {
        renderTransientActionBar(player, "WALL", progressRemaining, NamedTextColor.AQUA,
                NamedTextColor.WHITE, TRANSIENT_BAR_LENGTH, Component.empty(), List.of());
    }

    /**
     * 短い回避受付バーと状態異常を表示します。
     * @param player 表示対象（メインスレッドから呼び出します）
     * @param progressRemaining 受付時間の残り割合
     * @param activeConditions 有効な状態異常
     */
    public void renderDodgeWindowActionBar(Player player, double progressRemaining,
            Collection<ActiveCondition> activeConditions) {
        renderTransientActionBar(player, "DODGE", progressRemaining, NamedTextColor.GOLD,
                NamedTextColor.GREEN, COMPACT_TRANSIENT_BAR_LENGTH, Component.empty(), activeConditions);
    }

    /**
     * 短い壁張り付きバーとHP・状態異常を同時に表示します。
     * @param player 表示対象（メインスレッドから呼び出します）
     * @param progressRemaining 張り付き時間の残り割合
     * @param snapshot 現在ステータス
     * @param activeConditions 有効な状態異常
     */
    public void renderWallClingActionBar(Player player, double progressRemaining,
            StatusSnapshot snapshot, Collection<ActiveCondition> activeConditions) {
        Component health = statText("HP", snapshot.getCurrentHp(), snapshot.getMaxValue(StatusType.MAX_HEALTH),
                NamedTextColor.RED).append(Component.text(" ", NamedTextColor.DARK_GRAY));
        renderTransientActionBar(player, "WALL", progressRemaining, NamedTextColor.AQUA,
                NamedTextColor.WHITE, COMPACT_TRANSIENT_BAR_LENGTH, health, activeConditions);
    }

    /**
     * HP、MP、ENG、Shield およびアカウント経験値を vanilla HUD へ描画します。
     *
     * @param player 対象プレイヤー
     * @param snapshot 現在のステータス
     * @param playerLevel アカウントプレイヤーレベル
     * @param experienceProgress 現在レベル内の経験値進捗（0.0-1.0）
     */
    public void renderBars(
        Player player,
        StatusSnapshot snapshot,
        int playerLevel,
        double experienceProgress
    ) {
        renderBars(
            player,
            snapshot,
            playerLevel,
            experienceProgress,
            snapshot.getMaxValue(StatusType.MAX_SHIELD)
        );
    }

    /**
     * HP、MP、ENG、Shield およびアカウント経験値を vanilla HUD へ描画します。
     *
     * @param player 表示対象プレイヤー
     * @param snapshot 現在のステータス
     * @param playerLevel アカウントプレイヤーレベル
     * @param experienceProgress 現在レベル内経験値の進捗（0.0-1.0）
     * @param shieldDisplayCapacity 通常Shieldまたは一時Shieldの現在の表示上限
     */
    public void renderBars(
        Player player,
        StatusSnapshot snapshot,
        int playerLevel,
        double experienceProgress,
        double shieldDisplayCapacity
    ) {
        setHealthBar(player, ratio(snapshot.getCurrentHp(), snapshot.getMaxValue(StatusType.MAX_HEALTH)));
        player.setFoodLevel((int) Math.round(ratio(snapshot.getCurrentEnergy(), snapshot.getMaxValue(StatusType.MAX_ENERGY)) * 20.0D));
        player.setSaturation(0.0F);
        setManaBar(player, ratio(snapshot.getCurrentMp(), snapshot.getMaxValue(StatusType.MAX_MANA)));
        player.sendExperienceChange((float) ratio(experienceProgress, 1.0D), Math.max(0, playerLevel));
        setArmorBar(player, ratio(
            snapshot.getCurrentShield(),
            shieldDisplayCapacity(snapshot, shieldDisplayCapacity)
        ));
    }

    /**
     * サイドバーを描画します。デバフを優先し、通常バフは表示設定が有効な場合に表示します。
     * 表示行数が15行を超えないよう、挑戦名と参加者を優先して任意情報・バフ・性能情報を調整します。
     *
     * @param player 対象プレイヤー
     * @param mspt 現在のMSPT
     * @param playerLevel アカウント単位のプレイヤーレベル
     * @param classExperienceProgress 現在クラスレベル内の経験値進捗（0.0-1.0）
     * @param classLevel 現在のクラスレベル
     * @param classLevelMax 現在クラスが最大レベルへ到達済みか
     * @param className 現在のクラス表示名
     * @param goldAmount 現在のゴールド所持量
     * @param showOnlineCount オンライン人数を表示する場合true
     * @param showPlayerDetails 対応パックを使用できない場合に個人情報を表示するか
     * @param skillTreeClassPointLabel スキルツリーワールドで表示する現在クラスの CP 表示名。通常は null
     * @param availableClassPoints スキルツリーワールドで表示する現在クラスの未使用 CP
     * @param availablePassivePoints スキルツリーワールドで表示する未使用 PP
     * @param worldName 現在のワールド表示名
     * @param worldTime ワールド名の右に表示する時刻。表示しない場合はnull
     * @param regionName 現在の地域表示名
     * @param regionLevel 現在の地域レベル
     * @param showMspt whether to show MSPT
     * @param showPing whether to show ping
     * @param bossInfo 挑戦中ボス情報。挑戦していない場合は null
     * @param dungeonInfo 挑戦中ダンジョン情報。挑戦していない場合は null
     * @param showBuffInfo バフ情報を表示するか
     * @param activeBuffs 獲得順の有効バフ一覧
     * @param rebirthOriginalLevel 転生前レベル。転生中でなければnull
     */
    public void renderSidebar(
        Player player,
        double mspt,
        int playerLevel,
        double classExperienceProgress,
        int classLevel,
        boolean classLevelMax,
        String className,
        long goldAmount,
        boolean showOnlineCount,
        boolean showPlayerDetails,
        @Nullable String skillTreeClassPointLabel,
        int availableClassPoints,
        int availablePassivePoints,
        @Nullable String worldName,
        @Nullable String worldTime,
        @Nullable String regionName,
        int regionLevel,
        boolean showMspt,
        boolean showPing,
        BossChallengeSidebarInfo bossInfo,
        DungeonSidebarInfo dungeonInfo,
        boolean showBuffInfo,
        List<ActiveBuff> activeBuffs,
        @Nullable Integer rebirthOriginalLevel
    ) {
        int ping = showPing ? player.getPing() : 0;
        int requiredChallengeLineCount = bossInfo != null
                ? bossInfo.requiredSidebarLineCount()
                : dungeonInfo != null ? dungeonInfo.requiredSidebarLineCount() : 0;
        boolean showSkillTreePoints = showPlayerDetails && skillTreeClassPointLabel != null;
        int baseLineCount = (worldName == null ? 0 : 1) + (regionName == null ? 0 : 2) + (showOnlineCount ? 1 : 0)
                + (showPlayerDetails ? SIDEBAR_PROFILE_LINE_COUNT : 0)
                + (showSkillTreePoints ? SKILL_TREE_POINT_LINE_COUNT : 0);
        int performanceLineCount = (showMspt ? 1 : 0) + (showPing ? 1 : 0);
        boolean reservePerformanceLines = performanceLineCount > 0 && !showPlayerDetails;
        if (reservePerformanceLines) {
            baseLineCount += performanceLineCount;
        }
        boolean hasDebuff = showPlayerDetails && activeBuffs.stream().anyMatch(buff -> buff.getType().isDebuff());
        int linesToReserve = hasDebuff
                ? Math.max(0, baseLineCount + requiredChallengeLineCount + 1 - SIDEBAR_LINE_LIMIT)
                : 0;
        boolean hideGold = linesToReserve >= 1;
        boolean hideClassExperience = linesToReserve >= 2;
        baseLineCount -= (hideGold ? 1 : 0) + (hideClassExperience ? 1 : 0);
        List<String> buffLines = buildBuffLines(
                player.getUniqueId(),
                activeBuffs,
                showBuffInfo,
                requiredChallengeLineCount,
                baseLineCount
        );

        List<String> lines = new ArrayList<>(SIDEBAR_LINE_LIMIT);
        if (showOnlineCount) {
            lines.add(ColorCodeUtil.AQUA + "オンライン" + ColorCodeUtil.GRAY + ": " + ColorCodeUtil.WHITE
                    + Bukkit.getOnlinePlayers().size() + "/" + Bukkit.getMaxPlayers());
        }
        if (worldName != null) {
            lines.add(ColorCodeUtil.BLUE + "ワールド" + ColorCodeUtil.GRAY + ": "
                    + ColorCodeUtil.toLegacyText(worldName, "不明")
                    + (worldTime == null ? "" : ColorCodeUtil.GRAY + " " + worldTime));
        }
        if (regionName != null) {
            lines.add(ColorCodeUtil.GREEN + "エリア" + ColorCodeUtil.GRAY + ": "
                    + ColorCodeUtil.toLegacyText(regionName, "不明"));
            lines.add(ColorCodeUtil.GOLD + "エリアレベル" + ColorCodeUtil.GRAY + ": "
                    + ColorCodeUtil.GOLD + "Lv." + Math.max(0, regionLevel));
        }
        if (showPlayerDetails) {
            lines.add(buildSeparator("player"));
            String playerLevelLine = ColorCodeUtil.GOLD + "レベル" + ColorCodeUtil.GRAY + ": " + "Lv."
                + (rebirthOriginalLevel == null
                    ? ColorCodeUtil.YELLOW + Integer.toString(playerLevel)
                    : ColorCodeUtil.AQUA + Integer.toString(playerLevel)
                        + ColorCodeUtil.GRAY + " (" + rebirthOriginalLevel + ")");
            lines.add(playerLevelLine);
            String classLevelText = ClassLevelDisplay.legacy(classLevel, classLevelMax);
            lines.add(ColorCodeUtil.DARK_AQUA + "クラス" + ColorCodeUtil.GRAY + ": " + className
                    + ColorCodeUtil.GRAY + " " + classLevelText);
            if (!hideClassExperience) {
                lines.add(buildExperienceBar("EXP", classExperienceProgress, ColorCodeUtil.AQUA));
            }
            if (!hideGold) {
                lines.add(ColorCodeUtil.GOLD + "Gold" + ColorCodeUtil.GRAY + ": " + ColorCodeUtil.WHITE
                        + String.format(Locale.ROOT, "%,d", Math.max(0L, goldAmount))
                        + ColorCodeUtil.YELLOW + ColorCodeUtil.BOLD + " G");
            }
            if (showSkillTreePoints) {
                lines.add(ColorCodeUtil.AQUA + skillTreeClassPointLabel + ColorCodeUtil.GRAY + ": "
                        + ColorCodeUtil.WHITE + Math.max(0, availableClassPoints)
                        + ColorCodeUtil.GRAY + " / " + ColorCodeUtil.LIGHT_PURPLE
                        + SkillTreePointType.PASSIVE_POINT.displayName() + ColorCodeUtil.GRAY + ": "
                        + ColorCodeUtil.WHITE + Math.max(0, availablePassivePoints));
            }
        }

        if (reservePerformanceLines) {
            addPerformanceLines(lines, showOnlineCount ? 1 : 0, mspt, ping, showMspt, showPing);
        }
        lines.addAll(buffLines);
        if (bossInfo != null) {
            appendBossInfo(lines, bossInfo);
        } else if (dungeonInfo != null) {
            appendDungeonInfo(lines, dungeonInfo);
        }

        if (showPlayerDetails && performanceLineCount > 0 && SIDEBAR_LINE_LIMIT - lines.size() >= performanceLineCount) {
            addPerformanceLines(lines, showOnlineCount ? 1 : 0, mspt, ping, showMspt, showPing);
        }

        if (lines.isEmpty()) {
            removeSidebar(player);
            return;
        }
        Scoreboard scoreboard = player.getScoreboard();
        if (scoreboard == Bukkit.getScoreboardManager().getMainScoreboard()) {
            scoreboard = Bukkit.getScoreboardManager().getNewScoreboard();
            player.setScoreboard(scoreboard);
        }

        Objective objective = scoreboard.getObjective(OBJECTIVE_NAME);
        if (objective == null) {
            objective = scoreboard.registerNewObjective(
                OBJECTIVE_NAME,
                Criteria.DUMMY,
                Component.text("ASTRAL RECORD", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD)
            );
            objective.setDisplaySlot(DisplaySlot.SIDEBAR);
        }

        updateSidebarLines(objective, lines);
    }

    /**
     * サイドバーの先頭、またはオンライン人数の直後へ、状態色付きの性能値を追加します。
     * @param lines サイドバー表示行
     * @param start 性能表示の挿入位置
     * @param mspt 現在のMSPT
     * @param ping 現在の通信遅延
     */
    private void addPerformanceLines(List<String> lines, int start, double mspt, int ping,
            boolean showMspt, boolean showPing) {
        var serializer = LegacyComponentSerializer.legacySection();
        if (showMspt) {
            lines.add(start++, ColorCodeUtil.GRAY + "MSPT: " + serializer.serialize(
                    Component.text(String.format(Locale.ROOT, "%.1f", mspt), msptTextColor(mspt))));
        }
        if (showPing) {
            lines.add(start, ColorCodeUtil.GRAY + "PING: " + serializer.serialize(
                    Component.text(ping + "ms", pingTextColor(ping))));
        }
    }

    /**
     * Proxyがヘッダーを所有しない場合のTABに有効なネットワークブーストと性能情報を表示します。
     * Bukkit が保持するヘッダーとフッターがともに同じ場合は再送しません。
     *
     * @param player 対象プレイヤー
     * @param mspt 現在のMSPT（平均値）
     * @param showMspt whether to show MSPT
     * @param showPing whether to show ping
     */
    public void renderTabList(Player player, double mspt, boolean showMspt, boolean showPing) {
        Component header = Component.text()
            .append(Component.text("ASTRAL RECORD", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD))
            .append(showMspt
                ? Component.newline().append(Component.text("[ MSPT: ", NamedTextColor.GRAY))
                    .append(Component.text(String.format("%.1f", mspt), msptTextColor(mspt)))
                    .append(Component.text(" ]", NamedTextColor.GRAY))
                : Component.empty())
            .build();
        Component footer = Component.empty();
        var plugin = AstralRecord.getInstance();
        var boosts = plugin == null ? null : plugin.getChannelBoostService();
        var boostRows = boosts == null ? List.<Component>of() : boosts.tabRows();
        if (!boostRows.isEmpty()) {
            footer = Component.text("✦ ACTIVE BOOSTS ✦", NamedTextColor.GOLD);
            for (Component row : boostRows) footer = footer.append(Component.newline()).append(row);
        }
        if (showPing) {
            int ping = player.getPing();
            if (!boostRows.isEmpty()) footer = footer.append(Component.newline())
                .append(Component.text("━━━━━━━━━━━━━━━━━━━━", NamedTextColor.DARK_GRAY))
                .append(Component.newline());
            footer = footer.append(Component.text("[ PING: ", NamedTextColor.GRAY))
                .append(Component.text(ping + "ms", pingTextColor(ping)))
                .append(Component.text(" ]", NamedTextColor.GRAY));
        }
        if (!header.equals(player.playerListHeader()) || !footer.equals(player.playerListFooter())) {
            player.sendPlayerListHeaderAndFooter(header, footer);
        }
    }

    private void appendBossInfo(List<String> lines, BossChallengeSidebarInfo info) {
        List<SidebarLineCandidate> candidates = new ArrayList<>();
        addOptionalCandidate(candidates, buildSeparator("boss"), 0, 100);
        addRequiredCandidate(candidates,
                ColorCodeUtil.RED + "ボス" + ColorCodeUtil.GRAY + ": "
                        + ColorCodeUtil.toLegacyText(info.bossDisplayName(), "ボス"),
                10);
        addWaitingStatusCandidate(candidates, info.waitingStatus(), 20);
        addOptionalCandidate(candidates,
                ColorCodeUtil.RED + "デス" + ColorCodeUtil.GRAY + ": "
                        + ColorCodeUtil.WHITE + info.deathCount() + "/" + info.deathLimit(),
                30, 20);
        addOptionalCandidate(candidates,
                ColorCodeUtil.GOLD + "時間" + ColorCodeUtil.GRAY + ": "
                        + ColorCodeUtil.WHITE + info.elapsedSeconds() + "/" + info.timeLimitSeconds() + "s",
                40, 30);
        addRequiredParticipantCandidates(
                candidates,
                formatParticipantInfoLines(info.participantNames(), info.waitingParticipantNames()),
                50
        );
        appendFittingChallengeLines(lines, candidates);
    }

    private void appendDungeonInfo(List<String> lines, DungeonSidebarInfo info) {
        List<SidebarLineCandidate> candidates = new ArrayList<>();
        addOptionalCandidate(candidates, buildSeparator("dungeon"), 0, 100);
        addRequiredCandidate(candidates,
                ColorCodeUtil.AQUA + "ダンジョン" + ColorCodeUtil.GRAY + ": "
                        + ColorCodeUtil.toLegacyText(info.dungeonDisplayName(), "ダンジョン"),
                10);
        addWaitingStatusCandidate(candidates, info.waitingStatus(), 20);
        addOptionalCandidate(candidates,
                ColorCodeUtil.RED + "デス" + ColorCodeUtil.GRAY + ": "
                        + ColorCodeUtil.WHITE + info.deathCount() + "/" + info.deathLimit(),
                30, 20);
        addOptionalCandidate(candidates,
                ColorCodeUtil.GOLD + "部屋" + ColorCodeUtil.GRAY + ": "
                        + ColorCodeUtil.WHITE + info.clearedRooms() + "/" + info.totalRooms(),
                35, 25);
        if (info.timeLimitSeconds() != null) {
            addOptionalCandidate(candidates,
                    ColorCodeUtil.GOLD + "時間" + ColorCodeUtil.GRAY + ": "
                            + ColorCodeUtil.WHITE + info.elapsedSeconds() + "/" + info.timeLimitSeconds() + "s",
                    40, 30);
        }
        addRequiredParticipantCandidates(
                candidates,
                formatParticipantInfoLines(info.participantNames(), info.waitingParticipantNames()),
                50
        );
        addOptionalCandidate(candidates, info.returnRemainingSeconds() >= 0L
                ? ColorCodeUtil.YELLOW + "帰還まで" + ColorCodeUtil.GRAY + ": "
                        + ColorCodeUtil.WHITE + info.returnRemainingSeconds() + "s"
                : ColorCodeUtil.GRAY + "攻略進行中", 60,
                info.returnRemainingSeconds() >= 0L ? 15 : 40);
        appendFittingChallengeLines(lines, candidates);
    }

    private void addWaitingStatusCandidate(
            List<SidebarLineCandidate> candidates,
            ChallengeWaitingStatus status,
            int order
    ) {
        if (!status.isVisible() || status.messageId() == null) {
            return;
        }
        addOptionalCandidate(candidates,
                ColorCodeUtil.YELLOW + "状態" + ColorCodeUtil.GRAY + ": "
                        + ColorCodeUtil.WHITE + PlayerMsgResource.getMessage(status.messageId().getId()),
                order,
                10);
    }

    private List<String> formatParticipantInfoLines(
            List<String> participantNames,
            Set<String> waitingParticipantNames
    ) {
        List<String> formattedLines = formatParticipantNames(participantNames, waitingParticipantNames);
        List<String> result = new ArrayList<>(formattedLines.size());
        for (int index = 0; index < formattedLines.size(); index++) {
            String prefix = index == 0
                    ? ColorCodeUtil.LIGHT_PURPLE + "参加者" + ColorCodeUtil.GRAY + ": "
                    : ColorCodeUtil.GRAY + PARTICIPANT_CONTINUATION_PREFIX + ColorCodeUtil.WHITE;
            result.add(prefix + formattedLines.get(index));
        }
        return result;
    }

    private List<String> formatParticipantNames(List<String> participantNames, Set<String> waitingParticipantNames) {
        return ParticipantNameLineFormatter.wrap(
                        participantNames,
                        ParticipantNameLineFormatter.MAX_SIDEBAR_PARTICIPANT_LINES
                ).stream()
                .map(line -> ColorCodeUtil.WHITE + String.join("、", line.stream()
                        .map(name -> {
                            String displayName = ColorCodeUtil.translateAlternateColorCodes(name);
                            return waitingParticipantNames.contains(name)
                                    ? ColorCodeUtil.GRAY + displayName + ColorCodeUtil.WHITE
                                    : displayName;
                        })
                        .toList()))
                .toList();
    }

    private void addRequiredCandidate(
            List<SidebarLineCandidate> candidates,
            String text,
            int order
    ) {
        candidates.add(new SidebarLineCandidate(text, order, 0, true));
    }

    private void addRequiredParticipantCandidates(
            List<SidebarLineCandidate> candidates,
            List<String> lines,
            int firstOrder
    ) {
        for (int index = 0; index < lines.size(); index++) {
            addRequiredCandidate(candidates, lines.get(index), firstOrder + index);
        }
    }

    private void addOptionalCandidate(
            List<SidebarLineCandidate> candidates,
            String text,
            int order,
            int priority
    ) {
        candidates.add(new SidebarLineCandidate(text, order, priority, false));
    }

    private void appendFittingChallengeLines(
            List<String> lines,
            List<SidebarLineCandidate> candidates
    ) {
        int availableLines = Math.max(0, SIDEBAR_LINE_LIMIT - lines.size());
        List<SidebarLineCandidate> selected = candidates.stream()
                .filter(SidebarLineCandidate::required)
                .collect(java.util.stream.Collectors.toCollection(ArrayList::new));
        int optionalLineCount = Math.max(0, availableLines - selected.size());
        candidates.stream()
                .filter(candidate -> !candidate.required())
                .sorted(Comparator.comparingInt(SidebarLineCandidate::priority)
                        .thenComparingInt(SidebarLineCandidate::order))
                .limit(optionalLineCount)
                .forEach(selected::add);
        selected.sort(Comparator.comparingInt(SidebarLineCandidate::order));
        for (SidebarLineCandidate candidate : selected) {
            if (lines.size() >= SIDEBAR_LINE_LIMIT) {
                break;
            }
            lines.add(candidate.text());
        }
    }

    private record SidebarLineCandidate(String text, int order, int priority, boolean required) {
    }

    /** 現在の空き行数でページを区切り、1行しかない場合は件数案内を効果行へ併記します。 */
    private List<String> buildBuffLines(
            UUID playerId,
            List<ActiveBuff> activeBuffs,
            boolean showBuffInfo,
            int challengeLineCount,
            int baseLineCount
    ) {
        int availableLines = Math.max(0, SIDEBAR_LINE_LIMIT - baseLineCount - challengeLineCount);
        boolean showSeparator = availableLines >= 2;
        int availableEntries = availableLines - (showSeparator ? 1 : 0);
        SidebarBuffPageState.Page page = buffPages.computeIfAbsent(playerId, ignored -> new SidebarBuffPageState())
                .select(activeBuffs, showBuffInfo, Math.min(BUFF_DISPLAY_LIMIT, availableEntries));
        int displayCount = page.buffs().size();
        if (displayCount == 0) {
            return List.of();
        }

        List<String> lines = new ArrayList<>(displayCount + 1);
        String pageLabel = PlayerMsgResource.format(HudMsgId.P_5660.getId(),
                page.totalCount(), page.pageIndex() + 1, page.pageCount());
        if (showSeparator) {
            lines.add(pageLabel);
        }
        LocalDateTime now = LocalDateTime.now();
        for (int index = 0; index < displayCount; index++) {
            ActiveBuff buff = page.buffs().get(index);
            String prefix = !showSeparator && index == 0 ? pageLabel + " " : "";
            lines.add(prefix + formatBuffLine(buff, page.startIndex() + index + 1, now));
        }
        return lines;
    }

    /** バフ・デバフの色分けと残り時間を一覧内の通し番号付きで表示します。 */
    private String formatBuffLine(ActiveBuff buff, int position, LocalDateTime now) {
        String color = buff.getType().isDebuff() ? ColorCodeUtil.RED : ColorCodeUtil.GREEN;
        String displayName = ColorCodeUtil.toLegacyText(buff.getType().getDisplayName(), buff.getType().getId());
        long remainingSeconds = Math.max(0L, Duration.between(now, buff.getExpiresAt()).toSeconds());
        return ColorCodeUtil.DARK_GRAY + position + ". " + color + ColorCodeUtil.BOLD + "◆ "
                + ColorCodeUtil.RESET + displayName + ColorCodeUtil.GRAY + " [" + ColorCodeUtil.YELLOW
                + formatRemaining(remainingSeconds) + ColorCodeUtil.GRAY + "]";
    }

    /** @return 効果または帰還までの残り時間 */
    static String formatRemaining(long remainingSeconds) {
        if (remainingSeconds < 60L) {
            return remainingSeconds + "s";
        }
        return String.format("%d:%02d", remainingSeconds / 60L, remainingSeconds % 60L);
    }

    private void setHealthBar(Player player, double ratio) {
        var maxHealth = player.getAttribute(Attribute.MAX_HEALTH);
        if (maxHealth != null && maxHealth.getBaseValue() != 20.0D) {
            maxHealth.setBaseValue(20.0D);
        }
        double health = Math.clamp(ratio * 20.0D, 0.5D, 20.0D);
        if (player.getHealth() != health) {
            player.setHealth(health);
        }
    }

    private void setManaBar(Player player, double ratio) {
        var maxAbsorption = player.getAttribute(Attribute.MAX_ABSORPTION);
        if (maxAbsorption != null && maxAbsorption.getBaseValue() != 20.0D) {
            maxAbsorption.setBaseValue(20.0D);
        }
        double absorption = Math.clamp(ratio * 20.0D, 0.0D, 20.0D);
        if (Double.compare(player.getAbsorptionAmount(), absorption) != 0) {
            player.setAbsorptionAmount(absorption);
        }
    }

    private void setArmorBar(Player player, double ratio) {
        var armor = player.getAttribute(Attribute.ARMOR);
        if (armor != null) {
            armor.setBaseValue(Math.clamp(ratio, 0.0D, 1.0D) * 20.0D);
        }
    }

    /**
     * AstralRecord が表示したサイドバーだけを解除します。
     *
     * @param player 対象プレイヤー
     */
    public void removeSidebar(Player player) {
        Objective objective = player.getScoreboard().getObjective(OBJECTIVE_NAME);
        if (objective != null) {
            objective.unregister();
        }
    }

    /**
     * 現在のobjectiveと比較し、削除行・変更行だけを反映します。
     * @param objective 更新対象のAstralRecord objective
     * @param lines 表示行。重複文字列は従来どおり後方の行のscoreを採用します
     */
    private void updateSidebarLines(Objective objective, List<String> lines) {
        Map<String, Integer> desiredScores = new LinkedHashMap<>();
        for (int index = 0; index < Math.min(lines.size(), SIDEBAR_LINE_LIMIT); index++) {
            desiredScores.put(lines.get(index), SIDEBAR_LINE_LIMIT - index);
        }
        for (String entry : objective.getScoreboard().getEntries()) {
            var score = objective.getScore(entry);
            if (score.isScoreSet() && !desiredScores.containsKey(entry)) {
                score.resetScore();
            }
        }
        for (var entry : desiredScores.entrySet()) {
            var score = objective.getScore(entry.getKey());
            if (!score.isScoreSet() || score.getScore() != entry.getValue()) {
                score.setScore(entry.getValue());
            }
        }
    }

    /**
     * 現在のクラスレベル内での経験値進捗をサイドバーのバーと割合へ変換します。
     * @param label バーの表示名
     * @param ratio 現在レベル内の進捗率
     * @param fillColor 進捗部分に使うlegacy色コード
     * @return 色と進捗率を含むサイドバー用テキスト
     */
    private String buildExperienceBar(String label, double ratio, String fillColor) {
        int progressPercent = (int) Math.round(Math.clamp(ratio, 0.0D, 1.0D) * 100.0D);
        int filledLength = (progressPercent * SIDEBAR_BAR_LENGTH) / 100;

        StringBuilder bar = new StringBuilder();
        bar.append(ColorCodeUtil.DARK_GRAY).append(label).append(" ");
        bar.append(fillColor);
        bar.repeat(SIDEBAR_BAR_CHAR, Math.max(0, filledLength));
        bar.append(ColorCodeUtil.DARK_GRAY);
        bar.repeat(SIDEBAR_BAR_CHAR, Math.max(0, SIDEBAR_BAR_LENGTH - filledLength));
        bar.append(ColorCodeUtil.WHITE).append(" ").append(progressPercent).append("%");

        return bar.toString();
    }

    private String buildSeparator(String label) {
        return ColorCodeUtil.DARK_AQUA + "◈─── " + label + " ───◈";
    }

    private NamedTextColor msptTextColor(double mspt) {
        if (mspt <= 25.0D) return NamedTextColor.GREEN;
        if (mspt <= 40.0D) return NamedTextColor.YELLOW;
        return NamedTextColor.RED;
    }

    private NamedTextColor pingTextColor(int ping) {
        if (ping < 50) return NamedTextColor.GREEN;
        if (ping < 100) return NamedTextColor.YELLOW;
        return NamedTextColor.RED;
    }

    private double ratio(double current, double max) {
        if (max <= 0.0D) {
            return 0.0D;
        }
        return Math.clamp(current / max, 0.0D, 1.0D);
    }

    /**
     * 明るい現在値と灰色の区切り・最大値でステータスを表示します。
     * @param label 項目名
     * @param current 現在値
     * @param max 最大値
     * @param color 項目名の色
     * @return 囲み付きのステータス表示
     */
    private Component statText(String label, double current, double max, NamedTextColor color) {
        return framed(Component.text(label + " ", color, TextDecoration.BOLD)
            .append(Component.text(String.format("%.0f", current), NamedTextColor.WHITE))
            .append(Component.text("/", NamedTextColor.GRAY))
            .append(Component.text(String.format("%.0f", max), NamedTextColor.GRAY)));
    }

    /**
     * 専用アイコンと現在値の間に空白を入れ、パックに対応する配置で10段階のゲージを描画します。
     * @param icon リソース種別の字形
     * @param current 現在値
     * @param max 最大値
     * @param color ゲージ色
     * @param styledJavaHud 新しいJava版専用書体を使う場合true
     * @param wideJavaMeter 横長ゲージの字形を利用できる場合true
     * @param readableTypeface 互換版3の字形を使う場合true
     * @return パック適用済みの接続向けの表示
     */
    private Component resourceGauge(TextComponent icon, double current, double max, TextColor color,
            boolean styledJavaHud, boolean wideJavaMeter, boolean readableTypeface) {
        int fill = CombatHudGlyphs.fill(current, max);
        if (styledJavaHud) {
            return JavaProfileHud.resource(icon, current, max, fill, color, wideJavaMeter, readableTypeface);
        }
        Component meter = CombatHudGlyphs.meter(fill).color(color);
        return icon.append(Component.space())
                .append(Component.text(String.format(Locale.ROOT, "%.0f", current), NamedTextColor.WHITE))
                .append(Component.text("/", NamedTextColor.GRAY))
                .append(Component.text(String.format(Locale.ROOT, "%.0f", max), NamedTextColor.GRAY))
                .append(Component.space())
                .append(meter);
    }

    /**
     * 明るい水色のSHと数値を表示し、リチャージ中は残り時間を併記します。
     * @param snapshot 現在ステータス
     * @param rechargeState リチャージ中の状態。リチャージしていない場合はnull
     * @param shieldDisplayCapacity 表示上限
     * @return 余白と囲みを含むSH表示。表示上限が正でなければ空
     */
    private Component shieldActionText(
        StatusSnapshot snapshot,
        ShieldRechargeState rechargeState,
        double shieldDisplayCapacity
    ) {
        double maxShield = shieldDisplayCapacity(snapshot, shieldDisplayCapacity);
        if (maxShield <= 0.0D) {
            return Component.empty();
        }
        Component shield = Component.text("SH ", NamedTextColor.AQUA, TextDecoration.BOLD)
            .append(Component.text(String.format("%.0f", snapshot.getCurrentShield()), NamedTextColor.WHITE))
            .append(Component.text("/", NamedTextColor.GRAY))
            .append(Component.text(String.format("%.0f", maxShield), NamedTextColor.GRAY));
        if (rechargeState != null) {
            double remainingSeconds = rechargeState.remainingMs(System.currentTimeMillis()) / 1000.0D;
            shield = shield
                .append(Component.text(" (RC ", NamedTextColor.GOLD, TextDecoration.BOLD))
                .append(Component.text(String.format("%.1fs", remainingSeconds), NamedTextColor.WHITE))
                .append(Component.text(")", NamedTextColor.GOLD, TextDecoration.BOLD));
        }
        return separated(framed(shield));
    }

    private double shieldDisplayCapacity(StatusSnapshot snapshot, double shieldDisplayCapacity) {
        return Math.max(0.0D, Math.max(snapshot.getCurrentShield(), shieldDisplayCapacity));
    }

    private Component guardActionText(boolean showGuard, double current, double maximum) {
        if (!showGuard || current < 0.0D) {
            return Component.empty();
        }
        return separated(statText("GUARD", current, maximum, NamedTextColor.AQUA));
    }

    private Component conditionActionText(Collection<ActiveCondition> activeConditions) {
        if (activeConditions.isEmpty()) {
            return Component.empty();
        }
        Component summary = Component.text("❖ ", NamedTextColor.DARK_GRAY);
        List<ActiveCondition> conditions = activeConditions.stream()
                .sorted(Comparator.comparingInt(condition -> conditionPriority(condition.type())))
                .limit(3)
                .toList();
        for (int index = 0; index < conditions.size(); index++) {
            if (index > 0) {
                summary = summary.append(Component.text("  ", NamedTextColor.DARK_GRAY));
            }
            summary = summary.append(conditionText(conditions.get(index)));
        }
        int hiddenCount = Math.max(0, activeConditions.size() - conditions.size());
        if (hiddenCount > 0) {
            summary = summary.append(Component.text("  +" + hiddenCount, NamedTextColor.GRAY));
        }
        return separated(framed(summary));
    }

    private Component conditionHudText(Collection<ActiveCondition> activeConditions) {
        long now = System.currentTimeMillis();
        List<ActiveCondition> conditions = activeConditions.stream()
                .filter(condition -> condition.expiresAtMs() > now)
                .sorted(Comparator.comparingInt(condition -> conditionPriority(condition.type())))
                .toList();
        int shown = Math.min(3, conditions.size());
        Component summary = Component.empty();
        for (int index = 0; index < shown; index++) {
            if (index > 0) {
                summary = summary.append(Component.text("  "));
            }
            ActiveCondition condition = conditions.get(index);
            long remaining = condition.expiresAtMs() - now;
            long seconds = (remaining - 1) / 1000 + 1;
            int icon = JavaProfileHud.FIRST_CONDITION_ICON + conditionIconIndex(condition.type());
            summary = summary.append(Component.text(Character.toString(icon), NamedTextColor.WHITE))
                    .append(Component.text(" " + seconds + "s", NamedTextColor.WHITE));
        }
        int hidden = conditions.size() - shown;
        return hidden == 0 ? summary : summary.append(Component.text("  +" + hidden, NamedTextColor.GRAY));
    }

    private int conditionIconIndex(ConditionType type) {
        return switch (type) {
            case BURNING -> 0;
            case FROZEN -> 1;
            case CHILLED -> 2;
            case SHOCKED -> 3;
            case POISON -> 4;
            case BLINDNESS -> 5;
            case WEAKNESS -> 6;
            case HEALING_INHIBITION -> 7;
        };
    }

    private Component conditionText(ActiveCondition condition) {
        long remainingSeconds = Math.max(0L,
                (condition.expiresAtMs() - System.currentTimeMillis() + 999L) / 1000L);
        NamedTextColor color = conditionColor(condition.type());
        return Component.text(conditionIcon(condition.type()) + " ", color, TextDecoration.BOLD)
                .append(Component.text(condition.type().displayName(), color, TextDecoration.BOLD))
                .append(Component.text(" " + remainingSeconds + "s", NamedTextColor.GRAY));
    }

    private String conditionIcon(ConditionType type) {
        return switch (type) {
            case BURNING -> "[火]";
            case FROZEN -> "[氷]";
            case CHILLED -> "[冷]";
            case SHOCKED -> "[雷]";
            case POISON -> "[毒]";
            case BLINDNESS -> "[盲]";
            case WEAKNESS -> "[衰]";
            case HEALING_INHIBITION -> "[阻]";
        };
    }

    /**
     * 白い項目名と単位、金色の値でDPSを表示します。
     * @param currentDps 表示するDPS
     * @return 余白と囲みを含むDPS表示
     */
    private Component dpsActionText(double currentDps) {
        String dps = formatOneDecimal(currentDps);
        return separated(framed(Component.text("DPS ", NamedTextColor.WHITE)
            .append(Component.text(dps, NamedTextColor.GOLD))
            .append(Component.text("/s", NamedTextColor.WHITE))));
    }

    /**
     * @param content 表示する項目
     * @return 灰色の括弧で囲んだ項目
     */
    private Component framed(Component content) {
        return Component.text("〚", NamedTextColor.GRAY)
                .append(content)
                .append(Component.text("〛", NamedTextColor.GRAY));
    }

    /**
     * @param content 表示する項目
     * @return 前に半角空白2つを加えた項目
     */
    private Component separated(Component content) {
        return ACTION_BAR_GAP.append(content);
    }

    private String formatOneDecimal(double value) {
        String raw = String.format(Locale.ROOT, "%.1f", value);
        return raw.endsWith(".0") ? raw.substring(0, raw.length() - 2) : raw;
    }

    private NamedTextColor conditionColor(ConditionType type) {
        return switch (type) {
            case BURNING -> NamedTextColor.RED;
            case FROZEN -> NamedTextColor.AQUA;
            case CHILLED -> NamedTextColor.BLUE;
            case SHOCKED -> NamedTextColor.YELLOW;
            case POISON -> NamedTextColor.DARK_PURPLE;
            case BLINDNESS -> NamedTextColor.DARK_GRAY;
            case WEAKNESS -> NamedTextColor.GRAY;
            case HEALING_INHIBITION -> NamedTextColor.LIGHT_PURPLE;
        };
    }

    private int conditionPriority(ConditionType type) {
        return switch (type) {
            case FROZEN -> 0;
            case SHOCKED -> 1;
            case BURNING -> 2;
            case POISON -> 3;
            case CHILLED -> 4;
            case BLINDNESS -> 5;
            case WEAKNESS -> 6;
            case HEALING_INHIBITION -> 7;
        };
    }

    /**
     * 一時受付バーに先頭の表示と状態異常を合成します。
     * @param player 表示対象
     * @param label 一時状態の表示名
     * @param progressRemaining 残り割合
     * @param labelColor 状態名の色
     * @param fillColor バーの色
     * @param barLength 受付バーの文字数
     * @param prefix 受付バーの前に表示する内容
     * @param activeConditions 有効な状態異常
     */
    private void renderTransientActionBar(Player player, String label, double progressRemaining,
            NamedTextColor labelColor, NamedTextColor fillColor, int barLength, Component prefix,
            Collection<ActiveCondition> activeConditions) {
        int filledLength = (int) Math.round(Math.clamp(progressRemaining, 0.0D, 1.0D) * barLength);
        Component bar = Component.text("[", NamedTextColor.DARK_GRAY);
        for (int i = 0; i < barLength; i++) {
            bar = bar.append(Component.text("=", i < filledLength ? fillColor : NamedTextColor.DARK_GRAY));
        }
        bar = bar.append(Component.text("]", NamedTextColor.DARK_GRAY));

        boolean expandedHud = resourcePackService.hasJavaHudV4(player.getUniqueId());
        Component combat = prefix.append(Component.text(label, labelColor, TextDecoration.BOLD))
                .append(Component.text(" ", NamedTextColor.DARK_GRAY))
                .append(bar);
        if (!expandedHud) {
            combat = combat.append(conditionActionText(activeConditions));
        }
        sendActionBar(player, combat, activeConditions);
    }
}
