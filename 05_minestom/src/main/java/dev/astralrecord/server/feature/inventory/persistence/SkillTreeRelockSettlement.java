package dev.astralrecord.server.feature.inventory.persistence;

import com.google.gson.JsonObject;
import dev.astralrecord.server.feature.economy.currency.GoldCurrency;
import dev.astralrecord.server.feature.skill.tree.view.SkillTreeViewEvaluation.RelockDraft;
import java.io.IOException;
import java.util.Objects;
import java.util.UUID;

/** スキル付与のないノードに限り、解除と支払いを一つのスナップショット案へ組み立てる。 */
public final class SkillTreeRelockSettlement {
    public record Plan(UUID operation, InventoryStore.View baseline, InventoryStore.View after, JsonObject sections) {
        public Plan { sections = sections.deepCopy(); }
        @Override public JsonObject sections() { return sections.deepCopy(); }

        /** 解除とゴールドの両方に対応する受領結果が揃うまで、ローカル表示に確定状態を渡さない。 */
        public InventoryStore.View confirm(JsonObject reply) throws IOException {
            try {
                var wanted = sections.getAsJsonObject("skillTree");
                var acknowledged = reply.getAsJsonObject("skillTree");
                if (!operation.toString().equalsIgnoreCase(reply.get("snapshotId").getAsString())
                        || !baseline.accountId().toString().equalsIgnoreCase(reply.get("accountId").getAsString())
                        || integer(acknowledged,"version") != integer(wanted,"targetVersion")
                        || integer(acknowledged,"clientRevision") != integer(wanted,"clientRevision"))
                    throw new IOException("スキルツリー解除の確定応答が一致しません");
                return InventoryStoreSnapshot.acknowledge(baseline,after,sections,reply);
            } catch (RuntimeException invalid) {
                throw new IOException("スキルツリー解除の確定応答が不正です",invalid);
            }
        }

        private static long integer(JsonObject json, String name) {
            if (!(json.get(name) instanceof com.google.gson.JsonPrimitive value) || !value.isNumber())
                throw new IllegalArgumentException("Invalid acknowledgement field: " + name);
            return value.getAsBigDecimal().longValueExact();
        }
    }

    private SkillTreeRelockSettlement() {}

    public static Plan prepare(InventoryStore.View baseline, RelockDraft draft, JsonObject runtimeAuthority,
                               UUID operation, long revision) throws IOException {
        Objects.requireNonNull(operation);
        if (!baseline.accountId().equals(draft.account()) || revision < 1 || draft.expectedVersion() < 1
                || draft.expectedVersion() == Integer.MAX_VALUE || runtimeAuthority == null
                || !draft.generation().equals(InventoryStore.text(runtimeAuthority,"definitionGenerationId")))
            throw new IOException("スキルツリー解除の保存条件が一致しません");
        // 残高不足ならこの時点で例外になり、解除だけのスナップショットは作らない。
        var after = GoldCurrency.change(baseline,-draft.goldCost(),operation);
        var sections = InventoryStoreSnapshot.payload(baseline,after);
        if (draft.goldCost() > 0 && !sections.has("inventories"))
            throw new IOException("スキルツリー解除のゴールド差分がありません");
        var tree = runtimeAuthority.deepCopy();
        tree.addProperty("accountId",draft.account().toString());
        tree.addProperty("expectedVersion",draft.expectedVersion());
        tree.addProperty("targetVersion",draft.expectedVersion() + 1);
        tree.addProperty("clientRevision",revision);
        tree.add("unlockedNodes",draft.remaining());
        sections.add("skillTree",tree);
        return new Plan(operation,baseline,after,sections);
    }
}
