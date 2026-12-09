package dev.astralrecord.server.feature.life.fishing.service;

import dev.astralrecord.server.feature.account.character.CharacterState;
import dev.astralrecord.server.feature.skill.effect.SkillBuffs;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.DoubleSupplier;
import java.util.function.Function;
import net.minestom.server.entity.Player;
import net.minestom.server.item.Material;

/** 読込済みセッションと表示中の主手だけを使用し、ゲーム tick に API 読み込みを持ち込まない。 */
public final class FishingPlayerContexts implements FishingService.Contexts {
    public record PlayerView(CharacterState character, UUID connection, UUID lease, String worldId,
                             String itemRevision, FishingGeneration generation, boolean ready) {}
    private final Function<Player, PlayerView> source;
    private final DoubleSupplier random;

    public FishingPlayerContexts(Function<Player, PlayerView> source, DoubleSupplier random) {
        this.source = Objects.requireNonNull(source);
        this.random = Objects.requireNonNull(random);
    }

    @Override public FishingService.Context current(Player player) {
        var view = ready(player);
        if (view == null
                || view.generation() == null || view.worldId() == null
                || !view.generation().revision().equals(view.itemRevision())) return null;
        var rod = heldRod(player,view.character());
        if (rod == null) return null;
        var stats = view.character().combat().fishingRod(player.getHeldSlot(),rod,random);
        if (stats == null) return null;
        var effective = SkillBuffs.values(player, Map.of("FISHING_LEVEL", (double) stats.level(),
                "CAST_DISTANCE", stats.castDistance(), "ATTACK", stats.rodAttack()));
        int level = (int) Math.clamp(effective.get("FISHING_LEVEL"), 0d, (double) Integer.MAX_VALUE);
        return new FishingService.Context(identity(view,rod),view.generation().catalog().find(view.worldId(),level),
                effective.get("CAST_DISTANCE"),effective.get("ATTACK"),true);
    }

    @Override public FishingService.Context live(Player player, FishingService.Launch launch) {
        var view = ready(player);
        if (view == null) return null;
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
