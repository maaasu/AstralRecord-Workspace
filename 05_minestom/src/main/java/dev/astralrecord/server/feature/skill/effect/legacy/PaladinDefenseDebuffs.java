package dev.astralrecord.server.feature.skill.effect.legacy;

import java.util.Objects;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.event.Event;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.entity.EntitySpawnEvent;
import net.minestom.server.event.instance.RemoveEntityFromInstanceEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.tag.Tag;
import net.minestom.server.timer.TaskSchedule;
import dev.astralrecord.server.feature.skill.effect.SkillDamage;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;

/** ホーリースマッシュとシールドインパクトに限る、対象単位・発生元別の防御低下。 */
public final class PaladinDefenseDebuffs {
    public enum Source { HOLY_SMASH, SHIELD_IMPACT }

    private static final Tag<Slots> ACTIVE = Tag.Transient("astralrecord.skill.paladin_defense_debuffs");

    private record Visit(Instance realm) {}
    private record Effect(double multiplier) {}

    /** 命中前の滞在を固定し、同じEntity・同じInstanceに戻った場合も新しい滞在と区別する。 */
    public static final class Eligibility {
        private final LivingEntity target;
        private final Visit visit;

        private Eligibility(LivingEntity target, Visit visit) {
            this.target = target;
            this.visit = visit;
        }
    }

    /** 各発生元に1枠だけ。原子的な更新で同時適用や古い解除による上書きを避ける。 */
    private record Slots(Visit visit, Effect holy, Effect shield) {
        public Effect effect(Source source) { return source == Source.HOLY_SMASH ? holy : shield; }

        public Slots with(Source source, Effect effect) {
            return source == Source.HOLY_SMASH ? new Slots(visit, effect, shield) : new Slots(visit, holy, effect);
        }
    }

    private PaladinDefenseDebuffs() {}

    /** 最初の対象spawnより先に1回登録する。退出通知後、spawnが確定するまで新規付与を拒否する。 */
    public static void install(EventNode<Event> events) {
        events.addListener(EntitySpawnEvent.class, event -> {
            if (event.getEntity() instanceof LivingEntity target && !(target instanceof Player)) {
                target.updateTag(ACTIVE, slots -> target.getInstance() == event.getSpawnInstance()
                        ? new Slots(new Visit(event.getSpawnInstance()), null, null) : slots);
            }
        });
        events.addListener(RemoveEntityFromInstanceEvent.class, event -> {
            if (event.getEntity() instanceof LivingEntity target && !(target instanceof Player)) {
                target.updateTag(ACTIVE, slots ->
                        slots != null && slots.visit().realm() == event.getInstance() ? null : slots);
            }
        });
    }

    public static Eligibility capture(LivingEntity target, Instance realm) {
        var slots = target.getTag(ACTIVE);
        return slots != null && slots.visit().realm() == realm && target.getInstance() == realm
                ? new Eligibility(target, slots.visit()) : null;
    }

    /** 既存の非回避条件に加え、同じ滞在中の対象にのみ確定する。 */
    public static boolean apply(SkillEffects.Cast cast, LivingEntity target, Eligibility original, SkillDamage.Hit hit,
                         Source source, double reductionPercent, int durationTicks) {
        Objects.requireNonNull(source);
        var realm = cast.instance();
        if (original == null || original.target != target || original.visit.realm() != realm || hit.evaded()
                || durationTicks <= 0 || !Double.isFinite(reductionPercent)
                || !cast.present() || !cast.targeting().canHit(realm, target)) return false;
        var effect = new Effect(1 - Math.clamp(reductionPercent, 0, 100) / 100);
        var committed = target.updateAndGetTag(ACTIVE, slots -> {
            if (slots == null || slots.visit() != original.visit || target.getInstance() != realm
                    || target.isRemoved() || target.isDead()) return slots;
            return slots.with(source, effect);
        });
        if (committed == null || committed.visit() != original.visit || committed.effect(source) != effect) return false;
        realm.scheduler().scheduleTask(() -> target.updateTag(ACTIVE, slots ->
                slots != null && slots.visit() == original.visit && slots.effect(source) == effect
                        ? slots.with(source, null) : slots), TaskSchedule.tick(durationTicks), TaskSchedule.stop());
        return true;
    }

    /** 盾やHPに別途乗算せず、既存の防御量算出に1回だけ渡す。 */
    public static double multiplier(LivingEntity target) {
        var slots = target.getTag(ACTIVE);
        if (slots == null || slots.visit().realm() != target.getInstance() || target.isRemoved() || target.isDead()) return 1d;
        return (slots.holy() == null ? 1d : slots.holy().multiplier())
                * (slots.shield() == null ? 1d : slots.shield().multiplier());
    }
}
