package dev.astralrecord.dev2.infrastructure.api;

import java.io.IOException;
import java.nio.file.Path;
import java.util.UUID;

public final class SelfHealPilotTransport {
    private SelfHealPilotTransport() {}

    public static AstralApi connect(Path root, UUID account) throws IOException {
        return connect(root, account, false);
    }

    public static AstralApi connect(Path root, UUID account, boolean arcaneFlow) throws IOException {
        var common = new StorageTransportFixture();
        var learned = UUID.randomUUID();
        var flow = UUID.randomUUID();
        return common.connect(root, request -> {
            var path = request.uri().getPath();
            if (path.equals("/api/account-skills/" + account)) {
                var rows = new java.util.StringJoiner(",", "[", "]");
                rows.add("""
                        {"accountId":"%s","learnedSkillId":"%s","skillId":"wizard_self_heal","level":1}
                        """.formatted(account, learned));
                if (arcaneFlow) rows.add("""
                        {"accountId":"%s","learnedSkillId":"%s","skillId":"mage_arcane_flow","level":1}
                        """.formatted(account, flow));
                return new AstralApi.Reply(200, rows.toString());
            }
            if (path.equals("/api/skill-bind-presets")) {
                var rows = new java.util.StringJoiner(",", "[", "]");
                for (int index = 1; index <= 9; index++) rows.add("""
                        {"accountId":"%s","presetIndex":%d,"isSelected":%b,"isUnlocked":%b,"version":1,
                         "activeSkillSlots":%s,"passiveSkillSlots":%s}
                        """.formatted(account, index, index == 1, index <= 3,
                        index == 1 ? "[\"" + learned + "\"]" : "[]",
                        index == 1 && arcaneFlow ? "[\"" + flow + "\"]" : "[]"));
                return new AstralApi.Reply(200, rows.toString());
            }
            return common.send(request);
        });
    }
}
