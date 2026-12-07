package dev.astralrecord.dev2.feature.skill.effect;

import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.scripting.MeleeDualCrestPilot;
import dev.astralrecord.dev2.feature.scripting.MeleeDualCrestProgram;
import dev.astralrecord.dev2.feature.scripting.ScriptBundle;
import dev.astralrecord.dev2.feature.skill.SkillDefinition;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.graalvm.polyglot.Engine;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/** 両方の比較経路で、事前に習得・装備済みの同梱パッシブを使う。 */
final class DualCrestParityFixture {
    private DualCrestParityFixture() {}
    private record Rules(MeleeDualCrestProgram.Published published, MeleeDualCrestProgram.Plan plan) {}
    private static Rules rules;

    static final class TimedPlayer extends Player {
        long tick;
        TimedPlayer(PlayerConnection connection, GameProfile profile) { super(connection, profile); }
        @Override public long getAliveTicks() { return tick == 0 ? super.getAliveTicks() : tick; }
    }

    static SkillEffects.ConditionEvents events(TimedPlayer player, boolean bound) throws Exception {
        if (!bound) return null;
        var active = load();
        var crest = new SkillEffects.DualCrestEvents(player, active.published(), active::plan,
                () -> true, () -> true, () -> 0d);
        return new SkillEffects.ConditionEvents(null, () -> null, null, null, () -> false,
                () -> false, null, null, crest);
    }

    static void prime(SkillEffects.Cast cast, LivingEntity target) {
        if (cast.conditionEvents() == null) return;
        var player = (TimedPlayer) cast.player();
        player.tick = 10;
        CompiledMeleeDualCrestEffect.directHit(cast, target);
        assertTrue(CompiledMeleeDualCrestEffect.active(player));
        player.tick = 20;
        CompiledMeleeDualCrestEffect.directHit(cast, target);
        player.tick = 30;
    }

    private static synchronized Rules load() throws Exception {
        if (rules != null) return rules;
        var master = new MasterData(path -> JsonParser.parseString(switch (path) {
            case "master-data/health" -> """
                    {"lastSeedRunId":"aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa","lastSeedRunStatus":"SUCCEEDED",
                     "lastSucceededAt":"2026-12-07T00:00:00Z"}
                    """;
            case "master-data/runtime-filebase" -> "{\"schemaVersion\":1,\"files\":[]}";
            case "Mob?category=NPC" -> "[]";
            default -> "{\"generation\":\"fixture\",\"total\":0,\"items\":[]}";
        })).refresh();
        var bundle = ScriptBundle.readBundled();
        var entry = bundle.entries().stream().filter(value -> value.id().equals(MeleeDualCrestProgram.ID))
                .findFirst().orElseThrow();
        var row = JsonParser.parseString("""
                {"id":"melee_dual_crest","implementationId":"melee_dual_crest","maxLevel":1,
                 "resourceType":"ENERGY","resourceCost":2,"cooldownTicks":80,"passive":{"bindRequired":true},
                 "params":{"hitThreshold":3,"hitIntervalTicks":10,"crestDurationTicks":120,
                           "targetRange":7,"damageRatio":0.35}}
                """).getAsJsonObject();
        try (var engine = Engine.create()) {
            var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(5), Duration.ofSeconds(2), 100_000, 4096, 4096);
            var program = new MeleeDualCrestPilot(engine, limits, ignored -> {})
                    .load(new ScriptBundle(bundle.fingerprint(), List.of(entry)));
            program.validateMaster(row);
            var resolved = new SkillDefinition(row).resolve(new CharacterState.Skill(
                    MeleeDualCrestProgram.ID, 1, UUID.randomUUID(), 1, List.of()), ignored -> null);
            var plan = program.resolve(resolved);
            assertNotNull(plan);
            rules = new Rules(new MeleeDualCrestProgram.Published(master, bundle.fingerprint(), program), plan);
            return rules;
        }
    }
}
