package dev.astralrecord.dev2.infrastructure.api;

import java.io.IOException;
import java.nio.file.Path;
import java.util.UUID;

public final class SelfHealPilotTransport {
    private SelfHealPilotTransport() {}

    public static AstralApi connect(Path root, UUID account) throws IOException {
        var common = new StorageTransportFixture();
        var learned = UUID.randomUUID();
        return common.connect(root, request -> {
            var path = request.uri().getPath();
            if (path.equals("/api/account-skills/" + account))
                return new AstralApi.Reply(200, """
                        [{"accountId":"%s","learnedSkillId":"%s","skillId":"wizard_self_heal","level":1}]
                        """.formatted(account, learned));
            if (path.equals("/api/skill-bind-presets")) {
                var rows = new java.util.StringJoiner(",", "[", "]");
                for (int index = 1; index <= 9; index++) rows.add("""
                        {"accountId":"%s","presetIndex":%d,"isSelected":%b,"isUnlocked":%b,"version":1,
                         "activeSkillSlots":%s,"passiveSkillSlots":[]}
                        """.formatted(account, index, index == 1, index <= 3,
                        index == 1 ? "[\"" + learned + "\"]" : "[]"));
                return new AstralApi.Reply(200, rows.toString());
            }
            return common.send(request);
        });
    }
}
