package dev.astralrecord.server.feature.skill.effect.legacy;

import dev.astralrecord.server.feature.skill.scripting.program.ExeptStampProgram;
import dev.astralrecord.server.feature.skill.effect.SkillEffects.Cast;
import dev.astralrecord.server.shared.hud.TitleYield;
import java.time.Duration;
import java.util.function.Supplier;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.title.Title;
import net.minestom.server.entity.Player;
import net.minestom.server.tag.Tag;
import net.minestom.server.timer.TaskSchedule;
import dev.astralrecord.server.feature.skill.effect.SkillConditions;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledExeptStampEffect;

/** 発動時に承認済みの計画を固定し、跳躍・着地を既存Flightの寿命に従わせる。 */
public final class SwordsmanMigrationEffects {
    private static final Tag<Flight> STAMP = Tag.Transient("astralrecord.skill.exept_stamp");

    private SwordsmanMigrationEffects() {}

    private static final class Flight implements Supplier<TaskSchedule> {
        public final Cast cast;
        public final ExeptStampProgram.Plan plan;
        public boolean leftGround;
        public boolean previousSneaking;
        public boolean diving;
        public int elapsed;

        public Flight(Cast cast, ExeptStampProgram.Plan plan) {
            this.cast = cast;
            this.plan = plan;
            previousSneaking = cast.player().isSneaking();
        }

        @Override public TaskSchedule get() {
            Player player = cast.player();
            if (player.getTag(STAMP) != this) return TaskSchedule.stop();
            boolean present = cast.present();
            boolean inspect = present && elapsed < plan.timeout();
            boolean grounded = inspect && player.isOnGround();
            boolean sneaking = inspect && player.isSneaking();
            boolean blocked = inspect && !grounded && !diving && sneaking && !previousSneaking
                    && SkillConditions.movementBlocked(player);
            var next = CompiledExeptStampEffect.decide(plan, true, present, elapsed, leftGround,
                    previousSneaking, diving, grounded, sneaking, blocked);
            elapsed = next.elapsed();
            leftGround = next.leftGround();
            previousSneaking = next.previousSneaking();
            diving = next.diving();
            return switch (next.action()) {
                case KEEP -> TaskSchedule.nextTick();
                case DIVE -> { CompiledExeptStampEffect.dive(cast, plan); yield TaskSchedule.nextTick(); }
                case LAND -> { CompiledExeptStampEffect.land(cast, plan); yield finish(); }
                case FINISH -> finish();
                case SUPERSEDED -> TaskSchedule.stop();
            };
        }

        private TaskSchedule finish() {
            Player player = cast.player();
            player.removeTag(STAMP);
            // キー操作メニューが表示を持っている間は、そのパネルを消さない。
            if (player.isOnline() && !TitleYield.holding(player)) player.clearTitle();
            return TaskSchedule.stop();
        }
    }

    public static SkillEffects.Execution executeStamp(Cast cast, ExeptStampProgram program) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        Player player = cast.player();
        if (SkillConditions.movementBlocked(player)) return SkillEffects.Execution.ACCEPTED;
        var plan = program.resolve(cast.params());
        player.setVelocity(CompiledExeptStampEffect.launchVelocity(cast.forward(),
                player.getPosition().withPitch(0).direction(), plan));
        var flight = new Flight(cast, plan);
        player.setTag(STAMP, flight);
        var times = Title.Times.times(Duration.ZERO, Duration.ofMillis(50L * plan.timeout()), Duration.ZERO);
        TitleYield.before(player, times);
        player.showTitle(Title.title(Component.empty(),
                Component.text("空中でスニークすると急降下", NamedTextColor.YELLOW), times));
        cast.instance().scheduler().scheduleTask(flight, TaskSchedule.nextTick());
        return SkillEffects.Execution.ACCEPTED;
    }
}
