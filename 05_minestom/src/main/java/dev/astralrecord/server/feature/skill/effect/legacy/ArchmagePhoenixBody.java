package dev.astralrecord.server.feature.skill.effect.legacy;

import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import java.util.List;
import java.util.UUID;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.metadata.display.ItemDisplayMeta;
import net.minestom.server.instance.Instance;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.item.component.CustomModelData;
import net.minestom.server.component.DataComponents;

/** Javaの既存モデルと、Geyserが認識する統合版オウムの識別子を使う。 */
public final class ArchmagePhoenixBody implements AutoCloseable {
    private static final long BEDROCK_MARKER = 0x415250484F454E58L;
    private static final int[] WING_CYCLE = {0, 1, 0, 2};
    private final Entity javaBody = new Entity(EntityType.ITEM_DISPLAY);
    private final Entity bedrockBody = new Entity(EntityType.PARROT,
            new UUID(BEDROCK_MARKER, UUID.randomUUID().getLeastSignificantBits()));
    private final ItemDisplayMeta item = (ItemDisplayMeta) javaBody.getEntityMeta();
    private final Instance instance;
    private int frame = -1;

    public ArchmagePhoenixBody(Instance instance, Pos origin) {
        this.instance = instance;
        item.setDisplayContext(ItemDisplayMeta.DisplayContext.FIXED);
        item.setPosRotInterpolationDuration(2);
        try {
            configure(javaBody, origin);
            configure(bedrockBody, origin);
            update(origin, 0);
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        }
    }

    private void configure(Entity body, Pos origin) {
        body.setAutoViewable(false);
        body.setNoGravity(true);
        body.setHasPhysics(false);
        body.setInstance(instance, origin);
    }

    public void update(Pos position, long age) {
        if (instance.isChunkLoaded(position)) {
            if (javaBody.getInstance() == instance) javaBody.teleport(position);
            if (bedrockBody.getInstance() == instance) bedrockBody.teleport(position);
        }
        int next = WING_CYCLE[(int) ((age / 6) % WING_CYCLE.length)];
        if (frame != next) {
            frame = next;
            item.setItemStack(ItemStack.of(Material.PAPER)
                    .with(DataComponents.ITEM_MODEL, "astralrecord:archmage_phoenix")
                    .with(DataComponents.CUSTOM_MODEL_DATA, new CustomModelData(
                            List.of((float) frame), List.of(), List.of(), List.of())));
        }
        viewers(position);
    }

    private void viewers(Pos position) {
        for (var player : instance.getPlayers()) {
            boolean nearby = player.isOnline() && player.getPosition().distanceSquared(position) <= 32 * 32;
            boolean bedrock = BedrockInventoryBridge.isBedrock(player);
            if (nearby && bedrock && bedrockBody.getInstance() == instance) {
                if (!bedrockBody.getViewers().contains(player)) bedrockBody.addViewer(player);
            } else if (bedrockBody.getViewers().contains(player)) {
                bedrockBody.removeViewer(player);
            }
            if (nearby && !bedrock && javaBody.getInstance() == instance) {
                if (!javaBody.getViewers().contains(player)) javaBody.addViewer(player);
            } else if (javaBody.getViewers().contains(player)) {
                javaBody.removeViewer(player);
            }
        }
    }

    @Override public void close() {
        javaBody.remove();
        bedrockBody.remove();
    }
}
