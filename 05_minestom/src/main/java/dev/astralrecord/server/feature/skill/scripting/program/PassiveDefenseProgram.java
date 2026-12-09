package dev.astralrecord.server.feature.skill.scripting.program;

import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import dev.astralrecord.server.infrastructure.scripting.ScriptRegistry;
import java.io.IOException;
import java.io.StringReader;
import java.math.BigDecimal;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** 準備ワーカーで宣言を検証して作る、一般防御の前処理。ゲーム側の評価は演算だけ。 */
public final class PassiveDefenseProgram {
    private static final Set<String> FIELDS = Set.of("schemaVersion", "operation", "phase", "sourceStat",
            "targetStat", "multiplier");
    private final double multiplier;

    private PassiveDefenseProgram(double multiplier) {
        this.multiplier = multiplier;
    }

    public static PassiveDefenseProgram parse(String json) throws IOException {
        if (json.length() > 1024) throw new IOException("Defense declaration is too large");
        try (var reader = new JsonReader(new StringReader(json))) {
            reader.setStrictness(Strictness.STRICT);
            reader.beginObject();
            var fields = new HashSet<String>();
            BigDecimal multiplier = null;
            while (reader.hasNext()) {
                String key = reader.nextName();
                if (!FIELDS.contains(key) || !fields.add(key)) throw new IOException("Unknown or repeated defense field");
                switch (key) {
                    case "schemaVersion" -> {
                        if (!BigDecimal.ONE.equals(number(reader))) throw new IOException("Unknown defense schema");
                    }
                    case "operation" -> text(reader, "add_nonnegative_scaled");
                    case "phase" -> text(reader, "incomingDefenseBeforeModifiers");
                    case "sourceStat" -> text(reader, "ATTACK");
                    case "targetStat" -> text(reader, "DEFENSE");
                    case "multiplier" -> multiplier = number(reader);
                    default -> throw new AssertionError(key);
                }
            }
            reader.endObject();
            if (reader.peek() != JsonToken.END_DOCUMENT || !fields.equals(FIELDS) || multiplier == null
                    || multiplier.signum() < 0 || multiplier.compareTo(BigDecimal.ONE) > 0)
                throw new IOException("Incomplete or out-of-range defense declaration");
            double scale = multiplier.doubleValue();
            if (!Double.isFinite(scale) || scale == 0d && multiplier.signum() != 0)
                throw new IOException("Defense multiplier cannot be represented");
            return new PassiveDefenseProgram(scale);
        } catch (IllegalStateException | NumberFormatException malformed) {
            throw new IOException("Malformed defense declaration", malformed);
        }
    }

    /** 現行セッションの習得・バインド等を確認したホストが、対象者にだけ渡すための照合値。 */
    public record Owner(UUID connection, UUID character, long generation) {
        public Owner {
            Objects.requireNonNull(connection);
            Objects.requireNonNull(character);
            if (generation < 0) throw new IllegalArgumentException("Negative character generation");
        }
    }

    /** 公開済み世代から一度取得し、同じマスターを使う戦闘計算だけで参照する。 */
    public static final class Published<M> {
        private final ScriptRegistry.Master<M> master;
        private final PassiveDefenseProgram program;
        private final Set<ScriptRegistry.Key> entries;

        public Published(ScriptRegistry.Prepared<M, PassiveDefenseProgram> active) {
            master = active.master();
            program = active.environment();
            entries = active.entries().keySet();
        }

        public boolean hasSkill(String id) {
            return entries.contains(new ScriptRegistry.Key(ScriptRegistry.Kind.SKILL, id));
        }

        public M masterSnapshot() { return master.snapshot(); }

        /**
         * eligibleOwner が null なら、現行の職業・習得・バインド条件を満たしていない。
         * 以前のマスターや対象者の確認結果を流用できない。呼び出し中にロックやI/Oは発生しない。
         */
        public double addition(ScriptRegistry.Master<M> combatMaster, Owner current, Owner eligibleOwner, double attack) {
            if (combatMaster != master) throw new IllegalStateException("Defense program and combat master differ");
            return additionForSnapshot(combatMaster.snapshot(), current, eligibleOwner, attack);
        }

        public double additionForSnapshot(M combatSnapshot, Owner current, Owner eligibleOwner, double attack) {
            if (combatSnapshot != master.snapshot()) throw new IllegalStateException("Defense program and combat snapshot differ");
            Objects.requireNonNull(current);
            if (!current.equals(eligibleOwner)) return 0d;
            if (!Double.isFinite(attack)) throw new IllegalArgumentException("Non-finite attack");
            return Math.max(0d, attack) * program.multiplier;
        }
    }

    private static BigDecimal number(JsonReader reader) throws IOException {
        if (reader.peek() != JsonToken.NUMBER) throw new IOException("Defense field must be numeric");
        return new BigDecimal(reader.nextString());
    }

    private static void text(JsonReader reader, String value) throws IOException {
        if (reader.peek() != JsonToken.STRING || !value.equals(reader.nextString()))
            throw new IOException("Unsupported defense operation, phase or stat");
    }
}
