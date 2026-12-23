package dev.astralrecord.server.feature.inventory;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.core.PlayerSessions.Session;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.Entry;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.View;
import dev.astralrecord.server.feature.inventory.item.BundleOpenWindow;
import dev.astralrecord.server.feature.inventory.item.BundleSettlement;
import dev.astralrecord.server.shared.gui.GuiSound;
import dev.astralrecord.server.shared.item.ItemAppearance;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.io.IOException;
import java.util.Locale;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.PlayerHand;
import net.minestom.server.event.player.PlayerDeathEvent;
import net.minestom.server.event.player.PlayerBlockInteractEvent;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.event.player.PlayerTickEvent;
import net.minestom.server.event.player.PlayerUseItemEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.particle.Particle;
import net.minestom.server.tag.Tag;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.feature.economy.currency.EconomySettlement;
import dev.astralrecord.server.feature.inventory.item.PotionUse;

/** 手持ちの固定報酬バンドルを開封し、同じ所持品保存の確定後にガイドを進める。 */
public final class BundleOpening {
    private static final Tag<Pending> PENDING = Tag.Transient("astralrecord:pending_bundle");
    private record Pending(Session session, UUID account, long generation, Instance world, Entry entry,
                           BundleSettlement.Definition definition, BundleOpenWindow window, BossBar bar, Sound cue, Burst burst) {}

    public record Burst(Particle particle, Vec offset, Vec spread, float speed, int count) {}

    @FunctionalInterface public interface Settlement {
        void save(Player player, View expected, EconomySettlement.LocalChange edit,
                  Runnable success, Consumer<Exception> failure);
    }

    private final PlayerSessions sessions;
    private final BiConsumer<Player, String> opened;
    private final MessageCatalog messages;
    private final BiConsumer<Player, String> notices;
    private final Held held;
    private final Master definitions;
    private final Settlement settlement;

    @FunctionalInterface public interface Held { Entry entry(Player player); }
    @FunctionalInterface public interface Master { JsonObject item(Session session, String id); }

    public BundleOpening(PlayerSessions sessions, MessageCatalog messages, Held held, Master definitions,
                  Settlement settlement, BiConsumer<Player, String> opened) {
        this(sessions, messages, held, definitions, settlement, opened, (player, key) ->
                messages.sendSystem(player, sessions.language(player), key));
    }

    public BundleOpening(PlayerSessions sessions, MessageCatalog messages, Held held, Master definitions,
                  Settlement settlement, BiConsumer<Player, String> opened, BiConsumer<Player, String> notices) {
        this.sessions = sessions;
        this.messages = messages;
        this.held = held;
        this.definitions = definitions;
        this.settlement = settlement;
        this.opened = opened;
        this.notices = notices;
    }

    public void register() {
        var events = MinecraftServer.getGlobalEventHandler();
        events.addListener(PlayerUseItemEvent.class, event -> {
            if (!event.isCancelled() && use(event.getPlayer(), event.getHand())) event.setCancelled(true);
        });
        events.addListener(PlayerTickEvent.class, event -> tick(event.getPlayer()));
        events.addListener(PlayerDisconnectEvent.class, event -> clear(event.getPlayer()));
        events.addListener(PlayerDeathEvent.class, event -> clear(event.getPlayer()));
    }

    /** ダンジョンの報酬チェスト・帰還口などが先に入力を処理する。 */
    public void registerBlockInteraction() {
        var events = MinecraftServer.getGlobalEventHandler();
        events.addListener(PlayerBlockInteractEvent.class, this::onBlock);
    }

    public void onBlock(PlayerBlockInteractEvent event) {
        if (!event.isCancelled() && !event.isBlockingItemUse() && use(event.getPlayer(), event.getHand())) {
            event.setBlockingItemUse(true);
            event.setCancelled(true);
        }
    }

    public boolean use(Player player, PlayerHand hand) {
        if (hand != PlayerHand.MAIN || player.getOpenInventory() != null) return false;
        var session = sessions.gameplay(player);
        if (session == null || player.getInstance() == null || player.isDead()) return false;
        Entry entry = held.entry(player);
        if (entry == null || !"bundle".equalsIgnoreCase(entry.category()) || entry.instanceId() != null) return false;
        if (pending(player) || PotionUse.pending(player) || session.inventoryOperationPending()) return true;
        var model = definitions.item(session, entry.itemId());
        BundleSettlement.Definition definition;
        try {
            definition = BundleSettlement.fixedDefinition(model);
        } catch (IOException invalid) {
            ServerExceptions.report("BundleOpening#use", invalid);
            notices.accept(player, "bundle_unavailable");
            return true;
        }
        String name = ItemAppearance.plainName(model, entry.itemId(), value(model, "name"), null);
        var title = messages.component(session.language, "bundle_opening", Component.text(name));
        var bar = BossBar.bossBar(title, 0f, BossBar.Color.YELLOW, BossBar.Overlay.PROGRESS);
        var window = new BundleOpenWindow(player.getPosition(), player.getAliveTicks(), definition.waitTicks());
        player.setTag(PENDING, new Pending(session, session.character.accountId(), session.characterGeneration,
                player.getInstance(), entry, definition, window, bar, sound(model), burst(model)));
        player.showBossBar(bar);
        messages.sendSystem(player, session.language, "bundle_opening", Component.text(name));
        return true;
    }

    public void tick(Player player) {
        var pending = player.getTag(PENDING);
        if (pending == null) return;
        if (!sameCharacter(player, pending) || player.isDead() || player.getInstance() != pending.world()
                || player.getOpenInventory() != null) {
            clear(player);
            return;
        }
        if (pending.window().moved(player.getPosition()) || !Entry.sameContents(pending.entry(), held.entry(player))) {
            clear(player);
            notices.accept(player, "bundle_cancelled");
            return;
        }
        long now = player.getAliveTicks();
        if (!pending.window().finished(now)) {
            pending.bar().progress(pending.window().progress(now));
            return;
        }
        clear(player);
        var current = pending.session().inventory.view();
        if (current == null) return;
        settlement.save(player, current, (before, operation) ->
                BundleSettlement.apply(before, pending.entry(), pending.definition(), operation), () -> {
            if (!sameCharacter(player, pending)) return;
            if (player.getInstance() == pending.world()) {
                if (pending.cue() != null) player.playSound(pending.cue());
                var burst = pending.burst();
                if (burst != null) player.sendPacketToViewersAndSelf(new ParticlePacket(burst.particle(),
                        player.getPosition().add(burst.offset()), burst.spread(), burst.speed(), burst.count()));
            }
            opened.accept(player, pending.entry().itemId());
        }, failure -> {
            if (sameCharacter(player, pending)) {
                GuiSound.DENY.play(player);
                notices.accept(player, "bundle_failed");
            }
        });
    }

    private boolean sameCharacter(Player player, Pending pending) {
        var now = sessions.gameplay(player);
        return now == pending.session() && now.characterGeneration == pending.generation()
                && pending.account().equals(now.character.accountId());
    }

    public static boolean pending(Player player) { return player.hasTag(PENDING); }

    private void clear(Player player) {
        var pending = player.getTag(PENDING);
        if (pending == null) return;
        player.removeTag(PENDING);
        player.hideBossBar(pending.bar());
    }

    private static Sound sound(JsonObject model) {
        if (!(model.getAsJsonObject("bundle").get("onUse") instanceof JsonObject use)
                || !(use.get("sound") instanceof JsonObject sound)) return null;
        String key = value(sound, "sound");
        if (key.isBlank()) return null;
        try {
            return Sound.sound(Key.key(key), Sound.Source.PLAYER,
                    decimal(sound, "volume", 1f, 4f), decimal(sound, "pitch", 1f, 2f));
        } catch (IllegalArgumentException invalid) {
            // 未知または不正なサウンドキーは無視する。
            return null;
        }
    }

    public static Burst burst(JsonObject model) {
        if (!(model.getAsJsonObject("bundle").get("onUse") instanceof JsonObject use)
                || !(use.get("particle") instanceof JsonObject row)) return null;
        String key = value(row, "particle").strip().toLowerCase(Locale.ROOT);
        if (key.isEmpty()) return null;
        try {
            var particle = Particle.fromKey(key);
            int count = (int) decimal(row, "count", 1f, 128f);
            return particle == null || count == 0 ? null : new Burst(particle,
                    new Vec(signedOffset(row, "originOffsetX"), signedOffset(row, "originOffsetY"),
                            signedOffset(row, "originOffsetZ")),
                    new Vec(decimal(row, "offsetX", 0f, 4f), decimal(row, "offsetY", 0f, 4f),
                            decimal(row, "offsetZ", 0f, 4f)), decimal(row, "extra", 0f, 2f), count);
        } catch (IllegalArgumentException invalid) {
            // 未知または不正なパーティクルキーは無視する。
            return null;
        }
    }

    private static float signedOffset(JsonObject row, String key) {
        if (!(row.get(key) instanceof JsonPrimitive field) || !field.isNumber()) return 0f;
        float number = field.getAsFloat();
        return Float.isFinite(number) ? Math.clamp(number, -4f, 4f) : 0f;
    }

    private static float decimal(JsonObject row, String key, float fallback, float max) {
        if (!(row.get(key) instanceof JsonPrimitive field) || !field.isNumber()) return fallback;
        float number = field.getAsFloat();
        return Float.isFinite(number) ? Math.clamp(number, 0f, max) : fallback;
    }

    private static String value(JsonObject row, String key) {
        return row != null && row.get(key) instanceof JsonPrimitive field && field.isString() ? field.getAsString() : "";
    }
}
