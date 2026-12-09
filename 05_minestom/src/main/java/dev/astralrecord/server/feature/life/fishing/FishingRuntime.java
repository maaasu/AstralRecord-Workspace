package dev.astralrecord.server.feature.life.fishing;

import dev.astralrecord.server.feature.life.fishing.service.FishingCastController;
import dev.astralrecord.server.feature.life.fishing.service.FishingEffects;
import dev.astralrecord.server.feature.life.fishing.service.FishingService;
import dev.astralrecord.server.feature.life.fishing.service.FishingSession;
import dev.astralrecord.server.feature.life.fishing.service.MinestomFishingScene;
import java.util.function.BiConsumer;
import java.util.function.Predicate;
import java.util.random.RandomGenerator;
import net.minestom.server.entity.Player;
import net.minestom.server.event.Event;
import net.minestom.server.event.EventNode;

/** 任意の検証環境へ明示的に組み込む釣り機能。通常の起動では生成しない。 */
public final class FishingRuntime implements AutoCloseable {
    private final FishingCastController casts;
    private final FishingPacketGate packets;

    /** 保存先を組み込んだ検証起動。未確定の配送は成功通知に変換しない。 */
    public FishingRuntime(EventNode<Event> parent, FishingService.Contexts contexts, MinestomFishingScene.Combat combat,
                   FishingRewardQueue rewards, BiConsumer<Player, Throwable> failures, FishingEffects effects,
                   Predicate<Player> priorityInteraction, RandomGenerator random) {
        this(parent, contexts, combat, (player, caught) -> {
            try {
                rewards.enqueue(player, caught).whenComplete((result, failure) -> {
                    if (failure != null) failures.accept(player, failure);
                });
            } catch (RuntimeException failure) {
                failures.accept(player, failure);
            }
        }, effects, priorityInteraction, random);
    }

    public FishingRuntime(EventNode<Event> parent, FishingService.Contexts contexts, MinestomFishingScene.Combat combat,
                   BiConsumer<Player, FishingSession.Catch> catches, FishingEffects effects,
                   Predicate<Player> priorityInteraction, RandomGenerator random) {
        var service = new FishingService(contexts, (player, context) -> {
            throw new IllegalStateException("釣り場は着水したキャストから作成します");
        }, catches);
        casts = new FishingCastController(service, combat, random, effects);
        packets = new FishingPacketGate(casts, priorityInteraction);
        try {
            service.register(parent);
        } catch (RuntimeException failure) {
            try { casts.close(); }
            catch (RuntimeException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }

    public FishingPacketGate packets() { return packets; }

    @Override public void close() {
        try { packets.close(); }
        finally { casts.close(); }
    }
}
