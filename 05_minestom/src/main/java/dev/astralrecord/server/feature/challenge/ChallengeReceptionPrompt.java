package dev.astralrecord.server.feature.challenge;

import dev.astralrecord.server.feature.challenge.ChallengeCatalog.Definition;
import dev.astralrecord.server.shared.text.MessageCatalog;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;

/** 受付のモデルの上に表示する挑戦名と操作案内。 */
public final class ChallengeReceptionPrompt {
    private ChallengeReceptionPrompt() {}

    public static Component text(MessageCatalog messages, String language, Definition definition) {
        String key = switch (definition.type()) {
            case BOSS -> definition.recommendedLevel() > 0 ? "P_6544" : "P_6543";
            case DUNGEON -> "P_7035";
            default -> throw new IllegalArgumentException("受付表示に対応しない挑戦種別: " + definition.type());
        };
        var name = LegacyComponentSerializer.legacyAmpersand().deserialize(definition.name().replace('§', '&'));
        return messages.component(language, key, name, Component.text(definition.recommendedLevel()));
    }
}
