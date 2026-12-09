package dev.astralrecord.server.feature.challenge;

import java.util.List;
import dev.astralrecord.server.feature.challenge.ChallengeRuns.State;
import net.kyori.adventure.text.Component;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.metadata.display.AbstractDisplayMeta.BillboardConstraints;
import net.minestom.server.entity.metadata.display.BlockDisplayMeta;
import net.minestom.server.entity.metadata.display.TextDisplayMeta;
import net.minestom.server.entity.metadata.other.InteractionMeta;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;

/** 旧版のボス中止装置。地形に干渉しない表示とクリック先を1か所に管理する。 */
public final class ChallengeCancelMarker implements AutoCloseable {
    private final Entity interaction;
    private final Entity prompt;
    private final List<Entity> parts;

    private ChallengeCancelMarker(Entity interaction, Entity prompt, List<Entity> parts) {
        this.interaction = interaction;
        this.prompt = prompt;
        this.parts = List.copyOf(parts);
    }

    public static boolean canAttach(Instance requested, Instance current, State state) {
        return requested != null && requested == current && (state == State.RUNNING || state == State.RESULT);
    }

    /** 表示の失敗で戦闘開始・勝利報酬・会場解放を止めない。 */
    public static void bestEffort(Runnable presentation) {
        try {
            presentation.run();
        } catch (RuntimeException unavailable) {
            System.getLogger(ChallengeCancelMarker.class.getName()).log(System.Logger.Level.WARNING,
                    "挑戦の中止案内を更新できませんでした。", unavailable);
        }
    }

    public static ChallengeCancelMarker show(Instance instance, Pos center, Component text) {
        if (center == null || !instance.isChunkLoaded(center)) return null;
        var lower = block(Block.POLISHED_BLACKSTONE, new Vec(-.45, 0, -.45), new Vec(.9, .35, .9));
        var upper = block(Block.REDSTONE_BLOCK, new Vec(-.3, 0, -.3), new Vec(.6, .55, .6));
        var interaction = part(EntityType.INTERACTION);
        interaction.editEntityMeta(InteractionMeta.class, meta -> {
            meta.setWidth(1.8f);
            meta.setHeight(1.8f);
        });
        var prompt = prompt(text);
        var marker = new ChallengeCancelMarker(interaction, prompt, List.of(lower, upper, interaction, prompt));
        var positions = List.of(center, center.add(0, .35, 0), center.add(0, .35, 0), center.add(0, 2.25, 0));
        try {
            for (int i = 0; i < marker.parts.size(); i++) {
                var mounted = marker.parts.get(i).setInstance(instance, positions.get(i));
                if (mounted == null || !mounted.isDone()) throw new IllegalStateException("中止装置の配置が未完了です");
                mounted.join();
            }
            return marker;
        } catch (RuntimeException failure) {
            marker.close();
            throw failure;
        }
    }

    /** 帰還ブロックのクリックを奪わないようダンジョンには案内だけ載せる。 */
    public static ChallengeCancelMarker showHint(Instance instance, Pos center, Component text) {
        if (center == null || !instance.isChunkLoaded(center)) return null;
        var prompt = prompt(text);
        var marker = new ChallengeCancelMarker(null, prompt, List.of(prompt));
        try {
            var mounted = prompt.setInstance(instance, center.add(0, 2.25, 0));
            if (mounted == null || !mounted.isDone()) throw new IllegalStateException("中止案内の配置が未完了です");
            mounted.join();
            return marker;
        } catch (RuntimeException failure) {
            marker.close();
            throw failure;
        }
    }

    public boolean matches(Entity target) { return interaction != null && target == interaction && !interaction.isRemoved(); }

    private static Entity prompt(Component text) {
        var prompt = part(EntityType.TEXT_DISPLAY);
        prompt.editEntityMeta(TextDisplayMeta.class, meta -> {
            meta.setText(text);
            meta.setBillboardRenderConstraints(BillboardConstraints.CENTER);
            meta.setLineWidth(260);
            meta.setViewRange(48f);
            meta.setShadow(true);
            meta.setSeeThrough(false);
            meta.setUseDefaultBackground(false);
            meta.setBackgroundColor(0);
        });
        return prompt;
    }

    public void showResult(Component text) {
        prompt.editEntityMeta(TextDisplayMeta.class, meta -> meta.setText(text));
    }

    @Override public void close() {
        for (var part : parts) bestEffort(part::remove);
    }

    private static Entity block(Block block, Vec translation, Vec scale) {
        var part = part(EntityType.BLOCK_DISPLAY);
        part.editEntityMeta(BlockDisplayMeta.class, meta -> {
            meta.setBlockState(block);
            meta.setTranslation(translation);
            meta.setScale(scale);
        });
        return part;
    }

    private static Entity part(EntityType type) {
        var part = new Entity(type);
        part.setNoGravity(true);
        part.setHasPhysics(false);
        return part;
    }
}
