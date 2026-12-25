package dev.astralrecord.server.feature.combat;

import static dev.astralrecord.server.feature.player.setting.PlayerSettingKey.*;
import dev.astralrecord.server.feature.player.setting.PlayerSettings;

import dev.astralrecord.server.core.PlayerSessions.Session;
import dev.astralrecord.server.feature.challenge.hud.ChallengeHud;
import dev.astralrecord.server.feature.account.character.CharacterState;
import dev.astralrecord.server.feature.mob.CombatMob;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.ToLongFunction;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.entity.metadata.display.AbstractDisplayMeta.BillboardConstraints;
import net.minestom.server.entity.metadata.display.TextDisplayMeta;
import net.minestom.server.instance.Instance;
import net.minestom.server.network.packet.server.play.DestroyEntitiesPacket;
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;
import net.minestom.server.tag.Tag;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.core.ServerResourcePack;
import dev.astralrecord.server.feature.player.hud.BedrockQuestPanel;
import dev.astralrecord.server.feature.player.hud.LocationSidebar;
import dev.astralrecord.server.feature.player.DodgeChargeHud;

/** 実際に反映されたHPとダメージを攻撃者へ表示する。 */
public final class CombatDisplay {
    private static final Key HUD_FONT = Key.key("astralrecord", "combat_hud");
    private static final Key DETAILS_FONT = Key.key("astralrecord", "gameplay_hud_details");
    private static final Key DAMAGE_FONT = Key.key("astralrecord", "damage_number");
    private static final int DETAILS_HEART_ICON = 0xe900;
    private static final double INFINITE_HEALTH_THRESHOLD = 1_000_000_000d;
    private static final net.kyori.adventure.text.format.TextColor LOW_HEALTH = net.kyori.adventure.text.format.TextColor.color(0xff9b85);
    private static final Tag<State> STATE = Tag.Transient("astralrecord.combat_display");
    private static final Component GAP = Component.text("  ");
    private static final int REFRESH_TICKS = 10;
    /**
     * Java 版で、内容が前回と同じHUDを再送する間隔。Java 版のアクションバーは約60 tick表示され、
     * 40 tickを過ぎると薄れ始めるため、その前に送り直す。
     * 統合版はタイトルの表示時間やアクションリングの案内の影響を受けるため、従来どおり更新ごとに送る。
     */
    private static final int HUD_RESEND_TICKS = 15;
    private static final int NUMBER_TICKS = 32;
    private static final int NUMBER_FIRST_FRAME_TICK = 2;
    private static final int TARGET_TICKS = 80;
    private static final int MAX_NUMBERS = 12;
    private static final DamageNumberMotion NUMBER_MOTION = DamageNumberMotion.load();

    @FunctionalInterface
    public interface StatusRenderer {
        Component render(Player player, Session session, CharacterState character, Component details);
    }

    @FunctionalInterface
    public interface LocationRenderer {
        Component render(Player player, Session session, List<ChallengeHud.Row> challenges);
    }

    public record Vitals(double mana, double maxMana, double energy, double maxEnergy) {}

    public record ResourceHud(ServerResourcePack.Features features, Function<Player, Component> quest,
                       LocationRenderer location, StatusRenderer status,
                       Function<Player, Component> casting, ToLongFunction<Player> dodgeWindowTicks,
                       Function<Player, DodgeChargeHud.Display> dodge,
                       BiFunction<Player, Integer, Component> ringCooldown,
                       Function<Player, Vitals> vitals,
                       Predicate<Player> suppressActionBar) {
        public ResourceHud(ServerResourcePack.Features features, Function<Player, Component> quest,
                           LocationRenderer location, StatusRenderer status,
                           Function<Player, Component> casting, ToLongFunction<Player> dodgeWindowTicks,
                           Function<Player, DodgeChargeHud.Display> dodge,
                           BiFunction<Player, Integer, Component> ringCooldown) {
            this(features, quest, location, status, casting, dodgeWindowTicks, dodge, ringCooldown,
                    ignored -> null, ignored -> false);
        }
    }

    private final PlayerSessions sessions;
    private final Function<Player, Component> tracking;
    private final ResourceHud resourceHud;
    private final CombatDps dps;
    private final Function<Player, Map<String, Component>> sidebarRows;
    private final BedrockQuestPanel bedrockQuestPanel;
    private final Function<Player, List<ChallengeHud.Row>> challengeRows;

    public CombatDisplay(PlayerSessions sessions, Function<Player, Component> tracking, ResourceHud resourceHud, CombatDps dps,
                  Function<Player, Map<String, Component>> sidebarRows, BedrockQuestPanel bedrockQuestPanel,
                  Function<Player, List<ChallengeHud.Row>> challengeRows) {
        this.sessions = sessions;
        this.tracking = tracking;
        this.resourceHud = resourceHud;
        this.dps = dps;
        this.sidebarRows = sidebarRows;
        this.bedrockQuestPanel = bedrockQuestPanel;
        this.challengeRows = challengeRows;
    }

    public void tick(Player player) {
        Session session = sessions.get(player);
        CharacterState character = session == null ? null : session.character;
        if (!canShowHud(player, session, character)) {
            if (character == null) dps.clear(player.getUuid());
            reset(player);
            return;
        }
        if (player.getGameMode() == GameMode.SPECTATOR) {
            tickSpectator(player, session, character);
            return;
        }
        State state = state(player, session, character.accountId());
        if (state.challengeOnly) {
            state.challengeOnly = false;
            state.nextHudTick = 0;
            state.lastHud = null;
        }
        long now = player.getAliveTicks();
        if (!state.numbers.isEmpty() || state.inlineNumber) {
            if (PlayerSettings.enabled(player, DAMAGE_LOG_DISPLAY)) {
                if (!state.numbers.isEmpty()) state.tickNumbers(player, now);
            } else {
                state.inlineNumber = false;
                if (!state.numbers.isEmpty()) state.removeNumbers(player);
                state.nextHudTick = now;
            }
        }
        boolean bedrock = state.bedrock;
        boolean pack = session.guiPackReady && !bedrock;
        boolean hudPack = !bedrock && ServerResourcePack.isApplied(player);
        boolean actionBarSuppressed = resourceHud.suppressActionBar() != null
                && resourceHud.suppressActionBar().test(player);
        Component casting = resourceHud.casting().apply(player);
        boolean questHud = PlayerSettings.enabled(player, QUEST_HUD_DISPLAY);
        boolean ringCooldown = hudPack && resourceHud.features().actionRingCooldown()
                && PlayerSettings.enabled(player, ACTION_RING_COOLDOWN_DISPLAY);
        boolean ringCooldownCenter = ringCooldown
                && ServerResourcePack.javaActionRingCooldownCenterReady(player, resourceHud.features())
                && PlayerSettings.enabled(player, ACTION_RING_COOLDOWN_CENTER_DISPLAY);
        int ringCenterOpacity = ringCooldownCenter
                ? PlayerSettings.percentage(player, ACTION_RING_COOLDOWN_CENTER_OPACITY) : 0;
        int heldSlot = ringCooldown ? player.getHeldSlot() : state.lastRingHeldSlot;
        boolean castingActive = casting != Component.empty() && !casting.equals(Component.empty());
        boolean fixedProfile = hudPack && resourceHud.features().profile();
        long dodgeWindowTicks = fixedProfile && !castingActive ? resourceHud.dodgeWindowTicks().applyAsLong(player) : 0L;
        boolean showDps = !castingActive && PlayerSettings.enabled(player, COMBAT_DPS_DISPLAY);
        boolean fixedLocation = hudPack && resourceHud.features().locationHudVersion() != 0 && !session.reloading;
        boolean fallbackLocation = !fixedLocation && !session.reloading;
        boolean bedrockQuestReady = bedrock && bedrockQuestPanel != null && bedrockQuestPanel.ready(player);
        if (now < state.nextHudTick && now - state.lastHudSentAt < HUD_RESEND_TICKS
                && pack == state.lastHudUsedPack && hudPack == state.lastFeatureHudPack
                && dodgeWindowTicks == state.lastDodgeWindowTicks
                && fallbackLocation == state.lastFallbackLocation && bedrockQuestReady == state.lastBedrockQuestReady
                && questHud == state.lastQuestHud && showDps == state.lastShowDps
                && ringCooldown == state.lastRingCooldown
                && ringCooldownCenter == state.lastRingCooldownCenter
                && ringCenterOpacity == state.lastRingCenterOpacity
                && actionBarSuppressed == state.lastActionBarSuppressed
                && (!ringCooldown || heldSlot == state.lastRingHeldSlot)
                && (casting == state.lastCasting || casting.equals(state.lastCasting))) return;

        boolean fixedQuest = hudPack && resourceHud.features().questTracking();
        boolean bedrockQuest = bedrock && bedrockQuestPanel != null
                && bedrockQuestPanel.update(player, state.bedrockQuest, questHud && !session.reloading);
        var challenge = session.reloading ? List.<ChallengeHud.Row>of() : challengeRows.apply(player);
        if (fallbackLocation) {
            var rows = LocationSidebar.withChallenge(sidebarRows.apply(player), challenge);
            if (bedrock && questHud && !bedrockQuest) {
                rows = LocationSidebar.withQuest(rows, tracking.apply(player));
            }
            state.sidebar.show(player, rows);
        } else {
            state.sidebar.clear(player);
        }

        if (state.scriptActionBar != null && now >= state.scriptActionBarUntil) state.scriptActionBar = null;
        if (state.target != null && now >= state.targetUntil) state.target = null;
        double averageDps = dps.averageDps(player.getUuid(), character.accountId());
        Component details = castingActive ? casting : targetDetails(state, now, pack, fixedProfile);
        if (state.scriptActionBar != null) details = join(details, state.scriptActionBar);
        if (showDps) details = join(details, dpsText(averageDps, fixedProfile));
        if (dodgeWindowTicks > 0L) details = join(details, dodgeWindowText(dodgeWindowTicks));
        // 統合版ではクエスト追跡をサイドバーまたは専用パネルへ出し、アクションバーに混ぜない。
        if (!bedrock && questHud && !castingActive && !fixedQuest && !bedrockQuest) details = join(details, tracking.apply(player));

        Component hud;
        if (fixedProfile) {
            hud = resourceHud.status().render(player, session, character, details);
        } else if (castingActive) {
            hud = casting;
        } else {
            var vitals = resourceHud.vitals() == null ? null : resourceHud.vitals().apply(player);
            hud = join(fallbackVitals(player.getHealth(), player.getAttributeValue(Attribute.MAX_HEALTH), vitals, pack), details);
        }
        if (fixedQuest) hud = hud.append(resourceHud.quest().apply(player));
        if (fixedLocation) hud = hud.append(resourceHud.location().render(player, session, challenge));
        var dodge = hudPack && resourceHud.features().dodgeChargesHud()
                ? resourceHud.dodge().apply(player) : DodgeChargeHud.Display.EMPTY;
        if (ringCooldown) hud = hud.append(resourceHud.ringCooldown().apply(player, dodge.layout()));
        hud = hud.append(dodge.glyphs());
        // 統合版のスキル選択中は ActionRing がアクションバーを使用するため上書きしない。
        if (actionBarSuppressed) {
            state.lastHud = null;
        } else if (bedrock || !hud.equals(state.lastHud)
                || now - state.lastHudSentAt >= HUD_RESEND_TICKS) {
            player.sendActionBar(hud);
            state.lastHud = hud;
            state.lastHudSentAt = now;
        }
        state.lastHudUsedPack = pack;
        state.lastFeatureHudPack = hudPack;
        state.lastFallbackLocation = fallbackLocation;
        state.lastBedrockQuestReady = bedrockQuestReady;
        state.lastCasting = casting;
        state.lastDodgeWindowTicks = dodgeWindowTicks;
        state.lastQuestHud = questHud;
        state.lastShowDps = showDps;
        state.lastRingCooldown = ringCooldown;
        state.lastRingCooldownCenter = ringCooldownCenter;
        state.lastRingCenterOpacity = ringCenterOpacity;
        state.lastRingHeldSlot = heldSlot;
        state.lastActionBarSuppressed = actionBarSuppressed;
        state.nextHudTick = now + REFRESH_TICKS;
    }

    /** ダウンして観戦中の参加者には挑戦情報だけを表示する。 */
    private void tickSpectator(Player player, Session session, CharacterState character) {
        State previous = player.getTag(STATE);
        long now = player.getAliveTicks();
        boolean fixed = resourceHud.features().locationHudVersion() != 0 && ServerResourcePack.isApplied(player)
                && !BedrockInventoryBridge.isBedrock(player);
        if (!session.reloading && previous != null && previous.challengeOnly
                && previous.matches(player, session, character.accountId())
                && fixed == previous.lastFeatureHudPack
                && now < previous.nextHudTick && now - previous.lastHudSentAt < HUD_RESEND_TICKS) return;

        var challenge = session.reloading ? List.<ChallengeHud.Row>of() : challengeRows.apply(player);
        if (challenge.isEmpty()) {
            reset(player);
            return;
        }

        if (previous != null && !previous.challengeOnly) reset(player, false);
        State current = state(player, session, character.accountId());
        if (fixed) {
            current.sidebar.clear(player);
            Component hud = resourceHud.location().render(player, session, challenge);
            if (!hud.equals(current.lastHud) || now - current.lastHudSentAt >= HUD_RESEND_TICKS) {
                player.sendActionBar(hud);
                current.lastHud = hud;
                current.lastHudSentAt = now;
            }
        } else {
            current.sidebar.show(player, LocationSidebar.withChallenge(Map.of(), challenge));
            if (!current.challengeOnly || current.lastFeatureHudPack) player.sendActionBar(Component.empty());
        }
        current.challengeOnly = true;
        current.lastFeatureHudPack = fixed;
        current.nextHudTick = now + REFRESH_TICKS;
    }

    private static Component join(Component first, Component second) {
        if (first.equals(Component.empty())) return second;
        return second.equals(Component.empty()) ? first : Component.empty().append(first).append(GAP).append(second);
    }

    private static Component dpsText(double average, boolean fixedProfile) {
        String value = String.format(Locale.ROOT, "%.1f", average);
        if (value.endsWith(".0")) value = value.substring(0, value.length() - 2);
        Component text = Component.text("[", NamedTextColor.GRAY)
                .append(Component.text("DPS ", NamedTextColor.WHITE))
                .append(Component.text(value, NamedTextColor.GOLD))
                .append(Component.text("/s", NamedTextColor.WHITE))
                .append(Component.text("]", NamedTextColor.GRAY));
        return fixedProfile ? text.font(DETAILS_FONT) : text;
    }

    private static Component dodgeWindowText(long remainingTicks) {
        String seconds = String.format(Locale.ROOT, "%.2f", remainingTicks / 20.0);
        return Component.text("[", NamedTextColor.GRAY)
                .append(Component.text("DODGE ", NamedTextColor.WHITE))
                .append(Component.text(seconds, NamedTextColor.GREEN))
                .append(Component.text("s", NamedTextColor.WHITE))
                .append(Component.text("]", NamedTextColor.GRAY))
                .font(DETAILS_FONT);
    }

    private static Component targetDetails(State state, long now, boolean pack, boolean fixedProfile) {
        Hit hit = state.target;
        if (hit == null) return Component.empty();
        Component details = formatTargetSummary(hit.name(), hit.currentHealth(), hit.maximumHealth(), fixedProfile);
        if (state.inlineNumber && now < state.numberUntil) {
            details = details.append(Component.space()).append(number(hit.damage(), hit.critical(), pack));
        }
        return details;
    }

    /** 攻撃対象の名前とHPを、DPS表示やステータスHUDと同じ体裁で整形する。 */
    static Component formatTargetSummary(Component name, double currentHealth, double maximumHealth, boolean fixedProfile) {
        Component open = Component.text("[", NamedTextColor.GRAY);
        Component close = Component.text("]", NamedTextColor.GRAY);
        Component heart = fixedProfile
                ? Component.text(Character.toString(DETAILS_HEART_ICON), NamedTextColor.WHITE).font(DETAILS_FONT)
                : Component.text("♥", NamedTextColor.RED);
        Component health = targetHealthValues(currentHealth, maximumHealth, fixedProfile);
        if (fixedProfile) {
            open = open.font(DETAILS_FONT);
            close = close.font(DETAILS_FONT);
        }
        return Component.empty()
                .append(open)
                .append(name)
                .append(Component.space())
                .append(heart)
                .append(Component.space())
                .append(health)
                .append(close);
    }

    private static Component targetHealthValues(double current, double maximum, boolean fixedProfile) {
        Component text;
        if (maximum >= INFINITE_HEALTH_THRESHOLD) {
            text = Component.text(fixedProfile ? "INF" : "∞", NamedTextColor.GRAY);
        } else {
            boolean low = Double.isFinite(maximum) && maximum > 0d && current / maximum <= 0.25d;
            text = Component.text(groupedAmount(Math.max(0d, current), fixedProfile), low ? LOW_HEALTH : NamedTextColor.WHITE)
                    .append(Component.text("/", NamedTextColor.GRAY))
                    .append(Component.text(groupedAmount(Math.max(0d, maximum), fixedProfile), NamedTextColor.GRAY));
        }
        return fixedProfile ? text.font(DETAILS_FONT) : text;
    }

    static String groupedAmount(double value, boolean detailsFont) {
        String raw = amount(value);
        // gameplay_hud_details に '<' 字形がないため、StatusHud と同様に最小単位 '0.1' で表す。
        if (raw.startsWith("<")) return detailsFont ? "0.1" : raw;
        int dot = raw.indexOf('.');
        String integerPart = dot >= 0 ? raw.substring(0, dot) : raw;
        String fractionPart = dot >= 0 ? raw.substring(dot) : "";
        boolean negative = integerPart.startsWith("-");
        String digits = negative ? integerPart.substring(1) : integerPart;
        if (digits.length() <= 3) return raw;
        var formatted = new StringBuilder(raw.length() + digits.length() / 3);
        if (negative) formatted.append('-');
        int firstGroup = digits.length() % 3;
        if (firstGroup == 0) firstGroup = 3;
        formatted.append(digits, 0, firstGroup);
        for (int i = firstGroup; i < digits.length(); i += 3) {
            formatted.append(',').append(digits, i, i + 3);
        }
        return formatted.append(fractionPart).toString();
    }

    /** 呼び出しは命中対象のtick。確定した値を取り出してから攻撃者のtickへ渡す。 */
    public void hit(Player player, LivingEntity target, float damage, double finalDamage, boolean critical) {
        CombatMob mob = target instanceof CombatMob enemy ? enemy : null;
        hit(player, target, damage, finalDamage, critical, mob == null ? target.getHealth() : mob.currentHealth(),
                mob == null ? target.getAttributeValue(Attribute.MAX_HEALTH) : mob.maximumHealth());
    }

    public void hit(Player player, LivingEntity target, float damage, double finalDamage, boolean critical,
             double currentHealth, double maximumHealth) {
        Session session = sessions.get(player);
        CharacterState character = session == null ? null : session.character;
        long generation = session == null ? 0 : session.characterGeneration;
        Instance instance = target.getInstance();
        if (instance == null || player.getInstance() != instance || !canDisplay(player, session, character)) return;

        // 通常攻撃とスキルが共有する確定値を、表示用の処理を予約する前に一度だけ記録する。
        synchronized (session) {
            CharacterState current = session.character;
            if (sessions.gameplay(player) == session && session.characterGeneration == generation
                    && current != null && character.accountId().equals(current.accountId())) {
                dps.recordDamage(player.getUuid(), current.accountId(), finalDamage);
            }
        }
        if (!Float.isFinite(damage) || damage <= 0f) return;

        State previousDisplay = player.getTag(STATE);
        CombatMob mob = target instanceof CombatMob enemy ? enemy : null;
        Component name = mob == null ? target.get(DataComponents.CUSTOM_NAME) : mob.displayName();
        if (name == null) name = Component.translatable(target.getEntityType());
        Hit hit = new Hit(name, target.getPosition().add(0, target.getBoundingBox().height() + 0.3, 0),
                currentHealth, maximumHealth, damage, critical);
        player.scheduler().scheduleNextTick(() -> {
            CharacterState current = session.character;
            if (!sessions.isCurrent(player, session) || player.getInstance() != instance
                    || session.characterGeneration != generation
                    || (previousDisplay != null && player.getTag(STATE) != previousDisplay)
                    || !canDisplay(player, session, current)
                    || !character.accountId().equals(current.accountId())) return;

            State state = state(player, session, current.accountId());
            long now = player.getAliveTicks();
            state.target = hit;
            state.targetUntil = now + TARGET_TICKS;
            state.numberUntil = now + NUMBER_TICKS;
            state.inlineNumber = PlayerSettings.enabled(player, DAMAGE_LOG_DISPLAY)
                    && !showNumber(player, state, hit, session.guiPackReady, now);
            state.nextHudTick = now;
        });
    }

    public void leaveInstance(Player player) {
        State state = player.getTag(STATE);
        if (state == null) return;
        state.removeNumbers(player);
        state.sidebar.clear(player);
        if (bedrockQuestPanel != null) bedrockQuestPanel.clear(player, state.bedrockQuest);
        state.target = null;
        state.scriptActionBar = null;
        state.lastHud = null;
        state.lastHudSentAt = 0;
        state.nextHudTick = 0;
    }

    /** スクリプトからの一時通知をHUD中央の詳細欄へ統合し、常設HUDの上書き・点滅を防ぐ（アクションバー通知の正規入口）。 */
    public static void showScriptActionBar(Player player, Component message) {
        if (player == null || !player.isOnline()) return;
        State state = player.getTag(STATE);
        if (state == null) {
            player.sendActionBar(message);
            return;
        }
        state.scriptActionBar = message;
        state.scriptActionBarUntil = player.getAliveTicks() + 60L;
        state.nextHudTick = 0;
        state.lastHud = null;
    }

    /** 設定変更直後の次ティックでHUDを再描画させる。 */
    public static void invalidateHud(Player player) {
        State state = player.getTag(STATE);
        if (state == null) return;
        state.nextHudTick = 0;
        state.lastHud = null;
    }

    public void reset(Player player) {
        reset(player, true);
    }

    private void reset(Player player, boolean clearHud) {
        State state = player.getTag(STATE);
        if (state == null) return;
        player.removeTag(STATE);
        state.removeNumbers(player);
        state.sidebar.clear(player);
        if (bedrockQuestPanel != null) bedrockQuestPanel.clear(player, state.bedrockQuest);
        if (clearHud && player.isOnline()) player.sendActionBar(Component.empty());
    }

    private State state(Player player, Session session, UUID account) {
        State state = player.getTag(STATE);
        if (state != null && state.matches(player, session, account)) return state;

        reset(player, false);
        State replacement = new State(session, account, player.getInstance(), BedrockInventoryBridge.isBedrock(player));
        player.setTag(STATE, replacement);
        return replacement;
    }

    private boolean showNumber(Player player, State state, Hit hit, boolean pack, long now) {
        Pos origin = hit.origin();
        if (!state.instance.isChunkLoaded(origin)) return false;
        boolean bedrock = BedrockInventoryBridge.isBedrock(player);
        long payload = bedrock ? BedrockDamageNumber.payload(hit.damage(), hit.critical(),
                PlayerSettings.value(player, DAMAGE_NUMBER_SIZE)) : 0;
        if (state.numbers.size() == MAX_NUMBERS) removeNumber(player, state.numbers.removeFirst());

        int offset = state.numberSequence;
        state.numberSequence = (offset + 1) % 4;
        Pos position = origin.add(offset % 2 == 0 ? -0.16 : 0.16, (offset / 2) * 0.24, 0);
        if (!state.instance.isChunkLoaded(position)) position = origin;
        Entity display = new Entity(EntityType.TEXT_DISPLAY);
        display.setNoGravity(true);
        Entity sidecar = bedrock && payload >= 0 ? new Entity(EntityType.TEXT_DISPLAY) : null;
        if (bedrock) {
            display.editEntityMeta(TextDisplayMeta.class, meta -> meta.setText(number(hit.damage(), hit.critical(), false)));
            if (sidecar == null) {
                player.sendPackets(spawn(display, position, display.getUuid()), display.getMetadataPacket());
            } else {
                sidecar.setNoGravity(true);
                player.sendPackets(spawn(display, position, BedrockDamageNumber.original(display.getEntityId(), payload)),
                        display.getMetadataPacket(),
                        spawn(sidecar, position, BedrockDamageNumber.sidecar(display.getEntityId(), payload)),
                        sidecar.getMetadataPacket());
            }
            state.numbers.addLast(new NumberDisplay(display, sidecar, List.of(), 1, now,
                    hit.critical() ? 36 : NUMBER_TICKS));
        } else {
            state.numbers.addLast(showJavaNumber(player, hit, pack, position, display, now));
        }
        return true;
    }

    private static NumberDisplay showJavaNumber(Player player, Hit hit, boolean pack, Pos position,
                                                 Entity display, long now) {
        double size = switch (PlayerSettings.value(player, DAMAGE_NUMBER_SIZE)) {
            case "SMALL" -> .75;
            case "LARGE" -> 1.35;
            default -> 1;
        };
        double scale = size * (hit.critical() ? 1.3 : 1.0);
        var frames = NUMBER_MOTION.frames(hit.critical());
        display.editEntityMeta(TextDisplayMeta.class, meta -> {
            meta.setText(number(hit.damage(), hit.critical(), pack));
            meta.setBillboardRenderConstraints(BillboardConstraints.CENTER);
            meta.setScale(new Vec(scale * (frames.isEmpty() ? 1.0 : NUMBER_MOTION.initialScale())));
            meta.setBrightness(15, 15);
            meta.setBackgroundColor(0);
            meta.setShadow(true);
        });
        player.sendPackets(spawn(display, position, display.getUuid()), display.getMetadataPacket());
        int lifetime = frames.isEmpty() ? NUMBER_TICKS
                : NUMBER_FIRST_FRAME_TICK + frames.stream().mapToInt(DamageNumberMotion.Frame::ticks).sum() + 1;
        return new NumberDisplay(display, null, frames, scale, now, lifetime);
    }

    private static SpawnEntityPacket spawn(Entity display, Pos position, UUID id) {
        return new SpawnEntityPacket(display.getEntityId(), id, EntityType.TEXT_DISPLAY, position, 0, 0, Vec.ZERO);
    }

    private static void removeNumber(Player player, NumberDisplay display) {
        if (!player.isOnline()) return;
        int id = display.original.getEntityId();
        player.sendPacket(display.sidecar == null ? new DestroyEntitiesPacket(id)
                : new DestroyEntitiesPacket(List.of(id, display.sidecar.getEntityId())));
    }

    private static boolean canDisplay(Player player, Session session, CharacterState character) {
        return canShowHud(player, session, character) && player.getGameMode() != GameMode.SPECTATOR;
    }

    private static boolean canShowHud(Player player, Session session, CharacterState character) {
        return character != null && character.gameplay() && !session.joining && !session.transferring
                && player.isOnline() && player.isActive() && !player.isDead() && player.getInstance() != null;
    }

    private static Component fallbackVitals(double currentHealth, double maximumHealth, Vitals vitals, boolean pack) {
        Component line = health(currentHealth, maximumHealth, pack);
        if (vitals != null) {
            if (Double.isFinite(vitals.maxMana()) && vitals.maxMana() > 0d && Double.isFinite(vitals.mana())) {
                line = join(line, Component.text("MP", NamedTextColor.AQUA)
                        .append(Component.space()).append(values(Math.max(0d, vitals.mana()), vitals.maxMana())));
            }
            if (Double.isFinite(vitals.maxEnergy()) && vitals.maxEnergy() > 0d && Double.isFinite(vitals.energy())) {
                line = join(line, Component.text("EN", NamedTextColor.YELLOW)
                        .append(Component.space()).append(values(Math.max(0d, vitals.energy()), vitals.maxEnergy())));
            }
        }
        return line;
    }

    private static Component health(double current, double maximum, boolean pack) {
        Component indicator = pack ? glyph(0xe900, NamedTextColor.WHITE) : Component.text("HP", NamedTextColor.RED);
        Component line = Component.empty().append(indicator).append(Component.space()).append(values(current, maximum));
        if (!pack) return line;
        int fill = maximum > 0 ? (int) Math.round(Math.clamp(current / maximum, 0d, 1d) * 10) : 0;
        return line.append(Component.space()).append(glyph(0xe910 + fill, NamedTextColor.RED));
    }

    private static Component glyph(int codePoint, NamedTextColor color) {
        return Component.text(Character.toString(codePoint), color).font(HUD_FONT);
    }

    private static Component values(double current, double maximum) {
        return Component.text(amount(current) + "/" + amount(maximum), NamedTextColor.WHITE);
    }

    private static Component number(float damage, boolean critical, boolean pack) {
        String mark = critical ? "★ " : "";
        Component number = Component.text(mark + "−" + amount(damage), critical ? NamedTextColor.GOLD : NamedTextColor.WHITE);
        return pack ? number.font(DAMAGE_FONT) : number;
    }

    /** 分数のHPを残し、丸めで微小な変化を0と表示しない。 */
    public static String amount(double value) {
        if (Double.isFinite(value) && Math.abs(value) >= Long.MAX_VALUE / 10d) {
            return BigDecimal.valueOf(value).setScale(1, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
        }
        long tenths = Math.round(value * 10d);
        if (tenths == 0 && value > 0d) return "<0.1";
        return tenths % 10 == 0 ? Long.toString(tenths / 10) : (tenths / 10) + "." + (tenths % 10);
    }

    private static final class NumberDisplay {
        public final Entity original;
        public final Entity sidecar;
        public final List<DamageNumberMotion.Frame> frames;
        public final double scale;
        public final long expiresAt;
        public int nextFrame;
        public long nextFrameAt;

        public NumberDisplay(Entity original, Entity sidecar, List<DamageNumberMotion.Frame> frames,
                      double scale, long now, int lifetime) {
            this.original = original;
            this.sidecar = sidecar;
            this.frames = frames;
            this.scale = scale;
            this.expiresAt = now + lifetime;
            this.nextFrameAt = now + NUMBER_FIRST_FRAME_TICK;
        }

        public boolean advance(Player player, long now) {
            if (now >= expiresAt) {
                removeNumber(player, this);
                return true;
            }
            if (nextFrame < frames.size() && now >= nextFrameAt) {
                // 初期状態を描画した後、到達点間をクライアントで補間する。
                var frame = frames.get(nextFrame++);
                nextFrameAt = now + frame.ticks();
                original.editEntityMeta(TextDisplayMeta.class, meta -> {
                    meta.setTransformationInterpolationStartDelta(0);
                    meta.setTransformationInterpolationDuration(frame.ticks());
                    meta.setTranslation(new Vec(0, frame.rise(), 0));
                    meta.setScale(new Vec(scale * frame.scale()));
                    meta.setTextOpacity((byte) frame.opacity());
                });
                player.sendPacket(original.getMetadataPacket());
            }
            return false;
        }
    }

    private record Hit(Component name, Pos origin, double currentHealth, double maximumHealth,
                       float damage, boolean critical) {}

    private static final class State {
        public final Session session;
        public final UUID account;
        public final Instance instance;
        public final boolean bedrock;
        public final ArrayDeque<NumberDisplay> numbers = new ArrayDeque<>();
        public final LocationSidebar sidebar = new LocationSidebar();
        public final BedrockQuestPanel.State bedrockQuest = new BedrockQuestPanel.State();
        public Hit target;
        public long targetUntil;
        public Component scriptActionBar;
        public long scriptActionBarUntil;
        public long numberUntil;
        public long nextHudTick;
        public boolean challengeOnly;
        public boolean lastHudUsedPack;
        public boolean lastFeatureHudPack;
        public boolean lastFallbackLocation;
        public boolean lastBedrockQuestReady;
        public Component lastCasting = Component.empty();
        public long lastDodgeWindowTicks;
        /** 最後に送ったHUD。null は未送信、または観戦中の挑戦表示から戻った直後を表す。 */
        public Component lastHud;
        public long lastHudSentAt;
        public boolean lastQuestHud;
        public boolean lastShowDps;
        public boolean lastRingCooldown;
        public boolean lastRingCooldownCenter;
        public int lastRingCenterOpacity;
        public int lastRingHeldSlot;
        public boolean lastActionBarSuppressed;
        public int numberSequence;
        public boolean inlineNumber;

        public State(Session session, UUID account, Instance instance, boolean bedrock) {
            this.session = session;
            this.account = account;
            this.instance = instance;
            this.bedrock = bedrock;
        }

        public boolean matches(Player player, Session current, UUID accountId) {
            return session == current && account.equals(accountId) && instance == player.getInstance();
        }

        private void tickNumbers(Player player, long now) {
            numbers.removeIf(display -> display.advance(player, now));
        }

        private void removeNumbers(Player player) {
            for (NumberDisplay display : numbers) removeNumber(player, display);
            numbers.clear();
        }
    }
}
