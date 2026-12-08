# 味方回復陣の共通実行
新しい陣を追加する際は、Javaへの個別登録ではなく、TypeScriptの宣言を1つと、同じ実装IDを持つRESTマスターの `params.scriptBindingsV2.allyRecoveryCircle` を使う。既存の `params.scriptBinding`（自己回復）と同じ実装へ同居させない。旧JARは前者を参照しないため、未対応の能力名を後者に追加して旧JARの起動を止めない。

TypeScript側の `declareAllyRecoveryCircle` は承認された外部成果物のロード時だけ呼ぶ。キーは `capability: "shared-ally-recovery-circle-v1"`、`pool`、`art`。プールと演出は SHIELD/ENCHANTED_HIT、HP/HEART、ENG/END_ROD のいずれか。マスターと成果物が異なる場合や、信頼済み成果物・マスターが片方だけ更新された場合は公開しない。実行中の陣は発動した世代の計画を保持する。範囲、半径、量、持続、頻度は既存のRESTパラメータ（`range`, `radius`, `power`, `durationTicks`, `pulseTicks`）。ゲストから任意の処理は呼ばない。Javaは既存の `MagicCircles` を使い、別の陣レジストリを作らない。

`src/skills/archmage-{aegis,renewal,vigor}-circle.ts` は、この契約を使う移行候補。本変更では正本マスター・既定のカタログ・既存3種の経路切替を行わない。これら3種を切り替える工程では、スクリプトの承認先を世代別に準備し、試験用RESTで両方の起動順序と旧設定への復旧を確認してから、マスターと外部成果物を組み合わせる。新しいIDにJavaフォールバックはない。既存3種の旧Java経路は、正式な移行と検収後に削除する。既定配布で3種を必須とする前に、新旧JAR・RESTの組み合わせを一括検証すること。
