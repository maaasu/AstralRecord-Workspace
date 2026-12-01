# Dungeon 設計

## 役割

Dungeon は、入場条件、道中、節目、boss、報酬、退出条件を一連の攻略単位として束ねます。

## 設計方針

- 想定人数、所要時間、失敗条件、再挑戦条件、主な報酬を定めます。
- 道中と boss に、事前準備した装備・消耗品・skill を確認する役割を持たせます。
- dungeon 外の進行必須品を、極端な低確率報酬だけに依存させません。
- 個別 dungeon のテーマや部屋構成は個別定義で扱います。
- `alda_origin_ruins` 以降の dungeon は、生成範囲144×144 block、10〜12部屋のアルダ始まりの遺跡を標準的な広さの基準とします。テーマや攻略意図で変える場合も、この規模との差を個別定義で説明できる範囲に留めます。
- 個別 dungeon の `recommendedLevel` は推奨プレイヤーレベル（攻略目安）として定義し、受付地点の TextDisplay へ表示します。設計メタデータの `progression` や Mob の実レベルを代用しません。
- `generation.roomTypes` は `STANDARD` / `SUPPORT_HALL` / `COLLAPSED` / `ORE_CHAMBER` を正の相対weightで指定します。省略時は `STANDARD` だけを使用します。
- `theme.lightMaterial` と `theme.decorations` で照明、木製support／beam、rubble、ore／accentを汎用設定します。中央導線、gate、player／Mob spawnを塞がないことをPluginが保証します。
- `theme.landscape: PLAINS` は低い崖・草・小花・立石を持つ屋外区画として生成します。外周と高さ上限は不可視BARRIERで閉じ、BSPの攻略順とゲートの通行制限を維持します。省略時は従来の屋内方式です。
- `encounter.ensureMobVariety: true` は各通常部屋の適格Mob IDを1体ずつ保証します。最初の戦闘部屋のlevel上限は先に適用し、残りは従来のweight抽選です。最小出現数は全poolの異なるMob ID数以上にします。省略時は従来の全個体抽選です。
- 個別調整が不要な dungeon は受付地点と Mob 参照だけの最小構成とし、生成寸法・Material・照明・部屋タイプ装飾・柱・人数には Plugin の安全な既定値を使います。
- `challenge.deathLimit` は0以上の死亡許容回数です。設定回数までは復帰可能で、次の死亡で挑戦終了となるため、難易度意図と合わせます。
- `challenge.timeLimitSeconds` は開始カウントダウン完了後から計測する制限時間です。省略時は600秒、明示した `null` は時間制限なしとします。緊急未踏査区画転送のダンジョン単位クールダウンは、時間制限を部屋数で割った秒数（時間制限なしでは既定600秒を使用）です。
- `clearRewards` はクリア時点で Dungeon world 内にいる参加者ごとに独立抽選されます。直接 item と loot table を利用でき、内部では設定確率の低い当選からsortします。実報酬GUIは確率を表示せず、設定数量・確率の確認はカルトグラフarchiveだけに限定します。
- 省略可能値の既定値はキーを省略した場合だけ使い、明示した型違い・境界外の死亡設定・確率・数量は補正せず load／公開を拒否します。
- クリア報酬は30秒以内に受け取らなければ破棄されるため、必須進行品を未受取のまま失う構成にしないでください。
- 固有防具の構成、製作素材の必要数、個体ごとのステータス付与は[ダンジョン固有防具](16-equipment.md#ダンジョン固有防具)に従って設計します。

## 初回入場

- 参加確定者には、待機ハブへの転送を要求する前に導入を一度表示します。生成枠の取得後、対応リソースパックを適用済みの Java 版には今回の配置計画をハブの中央タイトルへ段階表示します。統合版と非対応の Java 版には日本語で準備・生成中を案内します。
- ワールドの生成が完了したら、ハブでの演出を終え、同じサーバー tick で転送を要求します。参加者全員の到着と開始地点の準備が済んだ時点で、共通の10秒カウントダウンを始めます。対応する Java 版では同じ配置図を表示し、残り3秒で完成図に切り替えます。攻略制限時間の計測と Mob の生成はカウントダウン完了後に開始します。

## progression

標準攻略段階を記載します。準備コンテンツは `P-1` から `P`、道中と boss は `P`、更新報酬は `P` から `P+1` を基準にします。

## 正本参照

- database 登録先は [`40_filebase/config.yml`](../../../../40_filebase/config.yml) の `dungeon`
- [YAML スキーマ定義](../../../../40_filebase/65.features.dungeon/docs.dungeon.YAMLスキーマ定義.md)
- [Pluginのダンジョン生成・進行](../../../../10_plugin/AstralRecord/src/main/java/io/github/maaasu/astralRecord/feature/dungeon/service/DungeonService.java)
- 個別 dungeon YAML はモチーフ、攻略段階、参照 World/Mob が決まってから作成します。スキーマ例は本番データとして読み込みません。
