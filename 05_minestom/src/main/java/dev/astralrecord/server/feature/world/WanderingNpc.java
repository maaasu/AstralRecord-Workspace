package dev.astralrecord.server.feature.world;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityCreature;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;

/** NPC の本体と、別エンティティで実装している名前・判定を一緒に動かす。 */
final class WanderingNpc extends EntityCreature {
    record Settings(double radius, double speed) {
        static Settings read(JsonObject npc) {
            if (!(npc.get("idle_behavior") instanceof JsonPrimitive type) || !type.isString()
                    || !"WANDER".equalsIgnoreCase(type.getAsString())) return null;
            double radius = number(npc, "idle_wander_radius");
            double speed = number(npc, "idle_wander_speed");
            return radius > 0 && radius <= 64 && speed > 0 && speed <= 2
                    ? new Settings(radius, speed) : null;
        }

        private static double number(JsonObject npc, String key) {
            return npc.get(key) instanceof JsonPrimitive value && value.isNumber() ? value.getAsDouble() : 0;
        }
    }

    private static final int[] GOAL_DY = {0, 1, -1, 2, -2};
    private final Pos anchor;
    private final Settings settings;
    private List<Entity> attached = List.of();
    private List<Double> heights = List.of();
    private Pos lastAttachments;
    private final Cadence cadence = new Cadence();

    static final class Cadence {
        enum Decision { WAIT, STOP, WANDER, RETURN }
        private boolean walking;
        private boolean seen;
        private long nextChoice;
        private long plannedUntil;
        private long nextReturn = 600;

        Decision advance(long tick, boolean visible, boolean pathComplete, int pause) {
            if (!visible) {
                if (!walking) return Decision.WAIT;
                retry(tick, pause);
                return Decision.STOP;
            }
            if (!seen && !walking) {
                seen = true;
                retry(tick, pause);
                return Decision.WAIT;
            }
            seen = true;
            if (tick >= nextReturn) {
                nextReturn = tick + 600;
                retry(tick, pause);
                return Decision.RETURN;
            }
            if (walking) {
                if (!pathComplete && tick < plannedUntil) return Decision.WAIT;
                retry(tick, pause);
                return Decision.STOP;
            }
            return tick >= nextChoice ? Decision.WANDER : Decision.WAIT;
        }

        boolean isWalking() {
            return walking;
        }

        void begin(long tick) {
            walking = true;
            plannedUntil = tick + 100;
        }

        void retry(long tick, int pause) {
            walking = false;
            nextChoice = tick + Math.clamp(pause, 20, 60);
        }
    }

    WanderingNpc(EntityType kind, UUID id, Pos anchor, Settings settings) {
        super(kind, id);
        this.anchor = anchor;
        this.settings = settings;
        // Paper の速度指定は歩行の倍率。座標を飛ばさず Minestom の地上経路で移動する。
        getAttribute(Attribute.MOVEMENT_SPEED).setBaseValue(0.1 * settings.speed());
    }

    void followWith(List<Entity> parts) {
        attached = List.copyOf(parts);
        heights = attached.stream().map(part -> part.getPosition().y() - getPosition().y()).toList();
        lastAttachments = getPosition();
    }

    @Override public void update(long time) {
        var instance = getInstance();
        boolean visible = instance != null && !getViewers().isEmpty();
        if (!visible && !cadence.isWalking()) {
            super.update(time);
            if (lastAttachments != null && !getPosition().samePoint(lastAttachments)) updateAttachments();
            return;
        }
        var before = getPosition();
        long tick = getAliveTicks();
        var random = ThreadLocalRandom.current();
        int pause = random.nextInt(20, 61);
        boolean pathComplete = switch (getNavigator().getState()) {
            // isComplete() だけでは経路計算中にも true が返る。
            case INVALID, TERMINATED -> true;
            case FOLLOWING -> getNavigator().isComplete();
            default -> false;
        };
        switch (cadence.advance(tick, visible, pathComplete, pause)) {
            case STOP -> getNavigator().reset();
            case WANDER -> {
                if (!chooseGoal(instance, tick)) cadence.retry(tick, pause);
            }
            case RETURN -> {
                getNavigator().reset();
                var home = loadedGoal(instance, anchor);
                if (home != null && before.distanceSquared(home) > 1) startPath(home, tick);
            }
            case WAIT -> { }
        }
        super.update(time);
        // Entity.tick は重力・衝突を update より先に適用する。
        if (lastAttachments != null && !getPosition().samePoint(lastAttachments)) updateAttachments();
    }

    void updateAttachments() {
        var at = getPosition();
        lastAttachments = at;
        for (int i = 0; i < attached.size(); i++) {
            var part = attached.get(i);
            if (!part.isRemoved() && part.getInstance() == getInstance())
                part.refreshPosition(at.add(0, heights.get(i), 0));
        }
    }

    private boolean chooseGoal(Instance instance, long tick) {
        var random = ThreadLocalRandom.current();
        for (int attempt = 0; attempt < 6; attempt++) {
            double x = anchor.x() + random.nextDouble(-settings.radius(), settings.radius());
            double z = anchor.z() + random.nextDouble(-settings.radius(), settings.radius());
            var goal = loadedGoal(instance, new Pos(Math.floor(x) + .5, anchor.y(), Math.floor(z) + .5));
            if (goal == null || getPosition().distanceSquared(goal) < 1
                    || Math.abs(goal.x() - anchor.x()) > settings.radius()
                    || Math.abs(goal.z() - anchor.z()) > settings.radius()) continue;
            if (startPath(goal, tick)) return true;
        }
        return false;
    }

    boolean startPath(Pos goal, long tick) {
        if (!getNavigator().setPathTo(goal, .5, Math.min(64, settings.radius() * 2 + 4), 6, null)) return false;
        cadence.begin(tick);
        return true;
    }

    private static Pos loadedGoal(Instance instance, Pos at) {
        if (!instance.isChunkLoaded(at)) return null;
        var dimension = instance.getCachedDimensionType();
        int minY = dimension.minY();
        int maxY = minY + dimension.height();
        for (int dy : GOAL_DY) {
            var feet = at.withY(at.blockY() + dy);
            if (feet.y() <= minY || feet.y() + 1 >= maxY) continue;
            if (instance.getBlock(feet.add(0, -1, 0)).solid()
                    && free(instance.getBlock(feet)) && free(instance.getBlock(feet.add(0, 1, 0)))) return feet;
        }
        return null;
    }

    private static boolean free(Block block) {
        return block.equals(Block.AIR) || block.equals(Block.CAVE_AIR) || block.equals(Block.VOID_AIR);
    }
}
