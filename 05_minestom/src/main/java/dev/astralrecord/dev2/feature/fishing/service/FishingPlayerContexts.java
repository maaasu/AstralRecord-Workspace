package dev.astralrecord.dev2.feature.fishing.service;

import dev.astralrecord.dev2.feature.character.CharacterState;
import java.util.Objects;
import java.util.UUID;
import java.util.function.DoubleSupplier;
import java.util.function.Function;
import java.util.function.Predicate;
import net.minestom.server.entity.Player;
import net.minestom.server.item.Material;

/** 読込済みセッションと表示中の主手だけを使用し、ゲーム tick に API 読み込みを持ち込まない。 */
public final class FishingPlayerContexts implements FishingService.Contexts {
    public record PlayerView(CharacterState character, UUID connection, UUID lease, String worldId,
                             String itemRevision, FishingGeneration generation, boolean ready) {}
    private final Function<Player, PlayerView> source;
    private final DoubleSupplier random;
    private final Predicate<UUID> recoveryPending;

    public FishingPlayerContexts(Function<Player, PlayerView> source, DoubleSupplier random) {
        this(source, random, account -> false);
    }

    public FishingPlayerContexts(Function<Player, PlayerView> source, DoubleSupplier random,
                                 Predicate<UUID> recoveryPending) {
        this.source = Objects.requireNonNull(source);
        this.random = Objects.requireNonNull(random);
        this.recoveryPending = Objects.requireNonNull(recoveryPending);
    }

    /** 復旧待ちのキャラクターが、実際に使える釣り竿を持つ入力だけを識別する。 */
    public boolean blockedByRecovery(Player player) {
        var view = ready(player);
        if (view == null || !recoveryPending.test(view.character().accountId())) return false;
        var rod = heldRod(player, view.character());
        return rod != null && view.character().combat().canHoldFishingRod(player.getHeldSlot(), rod);
    }

    @Override public FishingService.Context current(Player player) {
        var view = ready(player);
        if (view == null || recoveryPending.test(view.character().accountId())
                || view.generation() == null || view.worldId() == null
                || !view.generation().revision().equals(view.itemRevision())) return null;
        var rod = heldRod(player,view.character());
        if (rod == null) return null;
        var stats = view.character().combat().fishingRod(player.getHeldSlot(),rod,random);
        if (stats == null) return null;
        return new FishingService.Context(identity(view,rod),view.generation().catalog().find(view.worldId(),stats.level()),
                stats.castDistance(),stats.rodAttack(),true);
    }

    @Override public FishingService.Context live(Player player, FishingService.Launch launch) {
        var view = ready(player);
        if (view == null || recoveryPending.test(view.character().accountId())) return null;
        var rod = heldRod(player,view.character());
        // 持ち替えやリース変更は検出するが、投げた時点の乱数・マスターは引き直さない。
        var captured = launch.context();
        if (rod != null && !view.character().combat().canHoldFishingRod(player.getHeldSlot(),rod)) rod = null;
        return new FishingService.Context(identity(view,rod),captured.definition(),captured.castDistance(),
                captured.rodAttack(),rod != null);
    }

    private PlayerView ready(Player player) {
        var view = source.apply(player);
        return view != null && view.ready() && view.connection() != null && view.lease() != null
                && view.character() != null && view.character().gameplay()
                && player.getUuid().equals(view.character().playerId()) && player.getOpenInventory() == null ? view : null;
    }

    private static UUID heldRod(Player player, CharacterState character) {
        var item = character.hotbar().get(player.getHeldSlot() + 1);
        var stack = player.getItemInMainHand();
        return item != null && stack.material() == Material.FISHING_ROD && item.matches(stack) ? item.instanceId() : null;
    }

    private static FishingSession.Identity identity(PlayerView view, UUID rod) {
        return new FishingSession.Identity(view.character().playerId(),view.character().accountId(),
                view.connection(),view.lease(),rod);
    }
}
