package dev.astralrecord.dev2.feature.history;

import java.util.UUID;

/** 履歴発生時点のプレイヤーとキャラクターの識別情報。 */
public record ActivityPlayerSnapshot(UUID userUuid, UUID accountId, String mcid, String accountName) {}
