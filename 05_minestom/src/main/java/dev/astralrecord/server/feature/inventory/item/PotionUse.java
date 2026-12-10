package dev.astralrecord.server.feature.inventory.item;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import dev.astralrecord.server.core.PlayerSessions.Session;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.Entry;
import dev.astralrecord.server.shared.item.ItemAppearance;
import dev.astralrecord.server.infrastructure.master.MasterData;
import dev.astralrecord.server.shared.gui.GuiSound;
import dev.astralrecord.server.shared.hud.TitleYield;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.io.IOException;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BiConsumer;
import java.util.function.DoubleSupplier;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.PlayerHand;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.entity.attribute.AttributeModifier;
import net.minestom.server.entity.attribute.AttributeOperation;
import net.minestom.server.event.player.PlayerBlockInteractEvent;
import net.minestom.server.event.player.PlayerDeathEvent;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.event.player.PlayerTickEvent;
import net.minestom.server.event.player.PlayerUseItemEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.particle.Particle;
import net.minestom.server.sound.SoundEvent;
import net.minestom.server.tag.Tag;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.feature.inventory.BundleOpening;

/** 回復ポーションの待機・消費・回復を同じ接続とキャラクターの操作として扱う。 */
public final class PotionUse {
    private static final Key SLOW = Key.key("astralrecord", "potion_use_slow");
    private static final Tag<Attempt> PENDING = Tag.Transient("astralrecord:pending_potion");
    private static final Tag<Attempt> SAVING = Tag.Transient("astralrecord:saving_potion");
    private static final Tag<HashMap<Cooldown, Long>> COOLDOWNS = Tag.Transient("astralrecord:potion_cooldowns");
    private static final Title.Times COUNTDOWN = Title.Times.times(Duration.ZERO, Duration.ofMillis(1250), Duration.ZERO);
    private static final Title.Times RESULT = Title.Times.times(Duration.ZERO, Duration.ofMillis(850), Duration.ofMillis(250));
    private static final long TICK_NS = 50_000_000;
    private record Cooldown(UUID account, String item) {}
    private record Attempt(Session session, long generation, Cooldown key, Instance world, int slot, Entry entry,
                           MasterData.Snapshot masters, Pos origin, long start, double distanceSquared,
                           PotionRecovery plan, BossBar bar, Component name, Sound using, Sound finished, Particle particle) {}

    private final PlayerSessions sessions;
    private final MessageCatalog messages;
    private final BundleOpening.Held held;
    private final Function<Session, MasterData.Snapshot> definitions;
    private final BundleOpening.Settlement settle;
    private final Predicate<Player> eligible;
    private final ToDoubleFunction<Player> allowance, slowdown;
    private final BiConsumer<Player, List<PotionRecovery.Effect>> recover;
    private final DoubleSupplier roll;
    private final LongSupplier now;

    public PotionUse(PlayerSessions sessions, MessageCatalog messages, BundleOpening.Held held,
              Function<Session, MasterData.Snapshot> definitions, BundleOpening.Settlement settle,
              Predicate<Player> eligible, ToDoubleFunction<Player> allowance, ToDoubleFunction<Player> slowdown,
              BiConsumer<Player, List<PotionRecovery.Effect>> recover) {
        this(sessions, messages, held, definitions, settle, eligible, allowance, slowdown, recover,
                () -> ThreadLocalRandom.current().nextDouble(100), System::nanoTime);
    }

    public PotionUse(PlayerSessions sessions, MessageCatalog messages, BundleOpening.Held held,
              Function<Session, MasterData.Snapshot> definitions, BundleOpening.Settlement settle,
              Predicate<Player> eligible, ToDoubleFunction<Player> allowance, ToDoubleFunction<Player> slowdown,
              BiConsumer<Player, List<PotionRecovery.Effect>> recover, DoubleSupplier roll, LongSupplier now) {
        this.sessions = sessions;
        this.messages = messages;
        this.held = held;
        this.definitions = definitions;
        this.settle = settle;
        this.eligible = eligible;
        this.allowance = allowance;
        this.slowdown = slowdown;
        this.recover = recover;
        this.roll = roll;
        this.now = now;
    }

    public void register() {
        var events = MinecraftServer.getGlobalEventHandler();
        events.addListener(PlayerUseItemEvent.class, e -> {
            if (!e.isCancelled() && use(e.getPlayer(), e.getHand())) e.setCancelled(true);
        });
        events.addListener(PlayerTickEvent.class, e -> tick(e.getPlayer()));
        events.addListener(PlayerDeathEvent.class, e -> endLife(e.getPlayer()));
        events.addListener(PlayerDisconnectEvent.class, e -> endLife(e.getPlayer()));
    }

    public void registerBlockInteraction() {
        MinecraftServer.getGlobalEventHandler().addListener(PlayerBlockInteractEvent.class, e -> {
            if (!e.isCancelled() && !e.isBlockingItemUse() && use(e.getPlayer(), e.getHand())) {
                e.setBlockingItemUse(true);
                e.setCancelled(true);
            }
        });
    }

    public boolean use(Player player, PlayerHand hand) {
        if (hand != PlayerHand.MAIN || player.getOpenInventory() != null) return false;
        var session = sessions.gameplay(player);
        if (session == null || player.getInstance() == null || player.isDead()) return false;
        var entry = held.entry(player);
        if (entry == null || !"consumable".equalsIgnoreCase(entry.category())) return false;
        if (pending(player) || BundleOpening.pending(player) || session.inventoryOperationPending()
                || !eligible.test(player)) return true;
        var masters = definitions.apply(session);
        var model = masters.item(entry.itemId());
        PotionRecovery plan;
        try { plan = PotionRecovery.from(model); }
        catch (IOException unsupported) { return false; } // 別用途の消耗品は処理しない。
        if (!PotionRecovery.matches(entry, plan)) return true;
        var key = new Cooldown(session.character.accountId(), entry.itemId().toLowerCase(Locale.ROOT));
        var rawName = model.get("name") instanceof JsonPrimitive n && n.isString() ? n.getAsString() : null;
        var name = Component.text(ItemAppearance.plainName(model, entry.itemId(), rawName, null));
        long remaining = remaining(player, key);
        if (remaining > 0) {
            GuiSound.DENY.play(player);
            messages.sendSystem(player, session.language, "P_5264", name,
                    Component.text(String.format(Locale.ROOT, "%.1f秒", remaining / 1_000_000_000d)));
            return true;
        }
        var bar = BossBar.bossBar(Component.empty(), 0, BossBar.Color.GREEN, BossBar.Overlay.NOTCHED_20);
        double distance = Math.max(.2, finite(allowance.applyAsDouble(player)));
        var usage = model.get("consumable").getAsJsonObject().get("onUse");
        var cues = usage instanceof JsonObject row ? row : new JsonObject();
        var attempt = new Attempt(session, session.characterGeneration, key, player.getInstance(), player.getHeldSlot(),
                entry, masters, player.getPosition(), player.getAliveTicks(), distance * distance, plan, bar, name,
                drink(string(cues, "usingSound"), .7f, 1), drink(string(cues, "sound"), .8f, 1.15f),
                finishParticle(string(cues, "effect")));
        player.setTag(PENDING, attempt);
        double slow = Math.clamp(finite(slowdown.applyAsDouble(player)), 0, 100);
        if (slow > 0) player.getAttribute(Attribute.MOVEMENT_SPEED).addModifier(
                new AttributeModifier(SLOW, -slow / 100, AttributeOperation.ADD_MULTIPLIED_TOTAL));
        updateTitle(player, attempt, seconds(plan.waitTicks()));
        player.showBossBar(bar);
        player.playSound(attempt.using());
        return true;
    }

    public void tick(Player player) {
        var attempt = player.getTag(PENDING);
        if (attempt == null) return;
        if (!sameCharacter(player, attempt) || player.isDead() || player.getInstance() != attempt.world()) {
            cancel(player, false);
            return;
        }
        if (!eligible.test(player) || player.getOpenInventory() != null || player.getHeldSlot() != attempt.slot()
                || attempt.origin().distanceSquared(player.getPosition()) > attempt.distanceSquared()
                || !Entry.sameContents(attempt.entry(), held.entry(player))) {
            cancel(player, true);
            return;
        }
        long elapsed = player.getAliveTicks() - attempt.start();
        long remaining = attempt.plan().waitTicks() - elapsed;
        if (remaining > 0) {
            attempt.bar().progress((float) Math.clamp((double) elapsed / attempt.plan().waitTicks(), 0d, 1d));
            if (seconds(remaining) != seconds(remaining + 1)) updateTitle(player, attempt, seconds(remaining));
            return;
        }
        cancel(player, false);
        if (definitions.apply(attempt.session()) != attempt.masters() || attempt.session().inventoryOperationPending()) return;
        var selected = attempt.plan().select(roll);
        var expected = attempt.session().inventory.view();
        if (selected.isEmpty() || expected == null) return;
        player.setTag(SAVING, attempt);
        settle.save(player, expected, (before, operation) -> PotionRecovery.consume(before, attempt.entry(), attempt.plan()), () -> {
            if (!clearSaving(player, attempt) || !sameCharacter(player, attempt)) return;
            long cooldown = attempt.plan().cooldownTicks();
            if (cooldown != 0) {
                var expiries = player.getTag(COOLDOWNS);
                if (expiries == null) {
                    expiries = new HashMap<>();
                    player.setTag(COOLDOWNS, expiries);
                }
                expiries.put(attempt.key(), now.getAsLong() + Math.min(cooldown, Long.MAX_VALUE / TICK_NS / 2) * TICK_NS);
            }
            if (player.isDead() || player.getInstance() != attempt.world()) return;
            recover.accept(player, selected);
            player.playSound(attempt.finished());
            if (attempt.particle() != null) player.sendPacketToViewersAndSelf(new ParticlePacket(attempt.particle(),
                    player.getPosition().add(0, 1, 0), new Vec(.35, .45, .35), .02f, 16));
            TitleYield.before(player, RESULT);
            player.showTitle(Title.title(messages.component(attempt.session().language, "P_5268"),
                    messages.component(attempt.session().language, "P_5269", attempt.name()), RESULT));
        }, failure -> {
            if (clearSaving(player, attempt) && sameCharacter(player, attempt))
                messages.sendSystem(player, attempt.session().language, "P_5273");
        });
    }

    private void updateTitle(Player player, Attempt attempt, long seconds) {
        var language = attempt.session().language;
        var remaining = Component.text(seconds);
        attempt.bar().name(messages.component(language, "P_5267", attempt.name(), remaining));
        TitleYield.before(player, COUNTDOWN);
        player.showTitle(Title.title(messages.component(language, "P_5265", attempt.name()),
                messages.component(language, "P_5266", attempt.name(), remaining), COUNTDOWN));
    }

    private boolean sameCharacter(Player player, Attempt attempt) {
        var session = sessions.gameplay(player);
        return session == attempt.session() && session.characterGeneration == attempt.generation()
                && attempt.key().account().equals(session.character.accountId());
    }

    private void cancel(Player player, boolean notify) {
        var attempt = player.getTag(PENDING);
        if (attempt == null) return;
        player.removeTag(PENDING);
        player.getAttribute(Attribute.MOVEMENT_SPEED).removeModifier(SLOW);
        player.hideBossBar(attempt.bar());
        // キー操作メニューが表示を持っている間は、そのパネルを消さない。
        if (!TitleYield.holding(player)) player.clearTitle();
        if (notify) messages.sendSystem(player, attempt.session().language, "P_5263", attempt.name());
    }

    private void endLife(Player player) {
        cancel(player, false);
        player.removeTag(SAVING);
    }

    private static boolean clearSaving(Player player, Attempt attempt) {
        if (player.getTag(SAVING) != attempt) return false;
        player.removeTag(SAVING);
        return true;
    }

    public static boolean pending(Player player) { return player.hasTag(PENDING) || player.hasTag(SAVING); }

    private long remaining(Player player, Cooldown key) {
        var expiries = player.getTag(COOLDOWNS);
        if (expiries == null) return 0;
        long current = now.getAsLong();
        expiries.values().removeIf(expiry -> expiry - current <= 0);
        var expiry = expiries.get(key);
        return expiry == null ? 0 : expiry - current;
    }

    private static String string(JsonObject row, String name) {
        return row.get(name) instanceof JsonPrimitive p && p.isString() ? p.getAsString().strip() : "";
    }

    private static Sound drink(String configured, float volume, float pitch) {
        try {
            var key = Key.key(configured);
            if (!configured.isBlank() && "minecraft".equals(key.namespace()) && SoundEvent.fromKey(key) != null)
                return Sound.sound(key, Sound.Source.PLAYER, 1, 1);
        } catch (IllegalArgumentException invalid) {
            // マスターで未知の音は、パックを必要としない音に戻す。
        }
        return Sound.sound(Key.key("entity.generic.drink"), Sound.Source.PLAYER, volume, pitch);
    }

    private static Particle finishParticle(String configured) {
        if (configured.isBlank()) return null;
        try {
            return Particle.fromKey(configured.toLowerCase(Locale.ROOT));
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    private static long seconds(long ticks) { return 1 + (Math.max(1, ticks) - 1) / 20; }
    private static double finite(double value) { return Double.isFinite(value) ? value : 0; }
}
