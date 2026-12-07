# ボス専用ロジックの移植台帳

調査基準: `f781d7251`。以下はコードで確認した専用戦闘3系統・4モジュールであり、全ボスマスタの件数ではない。Dev2での有効化設定、Java版・統合版の実機再現、デプロイ状況は未確認。

| 対象 | ゲームプレイ | 接続条件 |
| --- | --- | --- |
| モルグラス `morgras` | [Slam](../src/main/java/dev/astralrecord/dev2/feature/challenge/MorgrasSlamFight.java): 叩き付け・根の直線・胞子・茨の輪・地震の予兆から命中判定まで。[Ritual](../src/main/java/dev/astralrecord/dev2/feature/challenge/MorgrasRitualFight.java): 儀式の開始・着弾・終了・中断、避難地点と地形、被ダメージ制限。儀式中はSlamを中断する。 | ダンジョン最終部屋。Slamは `astralrecord.boss.morgras.experimentalSlam` とマスタのバインド、Ritualは `astralrecord.boss.morgras.experimentalRitual` とチャンク処理を使用。 |
| サンバード `midgard_savanna_sunbird` | [ArenaFight](../src/main/java/dev/astralrecord/dev2/feature/challenge/sunbird/SunbirdArenaFight.java): 隕石の予兆・発射・着弾、瞬間移動、突進と攻撃局面の無敵。 | ボス挑戦、`astralrecord.boss.sunbird.experimentalMechanics`。 |
| セレネア `selenea_eclipse_witch` | [ChallengeFight](../src/main/java/dev/astralrecord/dev2/feature/challenge/selenea/SeleneaChallengeFight.java): 会場内の攻撃範囲、瞬間移動、戦闘局面と被ダメージ倍率。支援部屋・召喚体による補正や特殊な死亡処理は別の有効化条件。 | ボス挑戦の `vanaheim_boss_selenea_field`、`astralrecord.boss.selenea.experimentalMechanics`、辞書と有効な会場。設置完了後に稼働中の挑戦へ接続し、会場検証失敗時は通常ボスへ戻す。支援は `astralrecord.boss.selenea.experimentalSupport`。 |

各フラグはJVMシステムプロパティの明示的な true を要求し、未指定なら無効。既存のフラグと通常戦闘へのフォールバックを、移植だけで変更しない。IDは紐づけの確認用。スキル値・間隔・倍率の数値を台帳やスクリプトへ転記せず、API由来のJSONマスタ／既存設定との境界を維持する。

## 責務とライフサイクル

- [ChallengeCatalog](../src/main/java/dev/astralrecord/dev2/feature/challenge/ChallengeCatalog.java) は挑戦定義を読み込み、[ChallengeActions](../src/main/java/dev/astralrecord/dev2/core/ChallengeActions.java) は挑戦インスタンスからRun・マスタを解決し、対象モブに専用戦闘を接続する。[ChallengeRuns](../src/main/java/dev/astralrecord/dev2/feature/challenge/ChallengeRuns.java) が挑戦と参加者、死亡・帰還・終了を管理する。
- [CombatMob](../src/main/java/dev/astralrecord/dev2/feature/mob/CombatMob.java) がtickから専用戦闘を進め、攻撃許可・無敵や倍率を適用する。死亡・削除時には専用戦闘と表示を閉じる。ロジックをTypeScriptへ移しても、同じ挑戦・インスタンスの現参加者にだけ作用する制約と終了後の破棄をサーバー側で検証する。
- TypeScriptの対象は行動選択、局面遷移、予兆と着弾の順序、対象条件。契約にはルール版、Run／インスタンス／モブ識別子、サーバーtick、現在の参加者と座標、正規化した戦闘値、再現可能な乱数を使う。返すのは予兆・移動・着弾・無敵・中断などの型付き指示。インスタンス・地形・エンティティの所有、ダメージ・討伐の確定、報酬・保存はサーバーの境界に残し、旧Java戦闘ロジックの二重実行はしない。
- モデルとポーズ、HUD、音、パケット、パック適用判定と未適用時の表示は演出側。Java版と統合版で表現が違っても当たり判定は分岐させない。[SeleneaRoomPresentation](../src/main/java/dev/astralrecord/dev2/feature/challenge/selenea/SeleneaRoomPresentation.java) のような混在箇所はクラス名で一括分類せず、戦闘と表示の実処理を分ける。

## 同等性の検証

1. 同じマスタ・乱数・tick入力で、予兆→着弾、移動、対象、無敵／倍率、中断を置換前の記録と比較する。フラグなし・会場条件不一致の場合は通常戦闘を確認する。導入順はイベント境界が明確な [SunbirdCastQueue](../src/main/java/dev/astralrecord/dev2/feature/challenge/sunbird/SunbirdCastQueue.java) から。
2. 同じボスを二つの独立インスタンスで同時に開始し、片側だけで離脱・死亡・中断・終了を発生させる。もう一方に着弾、予兆、チャンクや支援部屋の変更が漏れず、終了したRunの遅延処理が残らないことを確認する。
3. Java版・統合版でパック適用／未適用を比較し、予兆の視認性と攻撃結果を別々に確認する。移行前後の実機結果が揃うまでは同等性を確定しない。
