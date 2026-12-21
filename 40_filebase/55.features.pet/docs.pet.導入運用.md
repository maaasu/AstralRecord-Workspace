# ペットマスターの導入と素材根拠

## 初期パッケージ

| 種類 | 卵item | 個体item | 孵化時の追加素材 |
|:--|:--|:--|:--|
| 犬 | 81a00001 | 80a00001 | フォレストキャップ（10a00076）128個 |
| 猫 | 81a00002 | 80a00002 | ブルーデューの花びら（10a00077）128個 |
| ニワトリ | 81a00003 | 80a00003 | ゴールドブルームの花びら（10a00074）128個 |

全種類で追加素材に加えて、アースハートの花びら（10a00084）32個、アースジェム（10a00085）16個を消費します。卵では種類と要求素材だけを閲覧でき、個体能力は孵化後に公開します。

## 採集素材の確認

ワールド `60.features.world/v1.verdia.yml` は `id: verdia`、表示名「豊穣の大地ヴェルディア」です。マスター上の採集系スポナーは `verdia_meadow_flora_spawner` / `verdia_forest_flora_spawner` / `verdia_waterside_flora_spawner` です。いずれも `gathering:verdia_earthheart_flower` を重み1で参照し、総重み100の最終枠になっています。

`42.features.gathering/harvesting/v1.verdia_earthheart_flower.yml` は `category: HARVESTING`、`level: 2`、`requiredToolTags: [HOE]` です。dropは `item:10a00084` が100%・1個、`item:10a00085` が5%・1個です。item側の表示名は `10.material/v1.10a00084.verdia_earthheart_petal.yml` と `v1.10a00085.verdia_earthlife_gem.yml` が正本です。

種別追加素材の採集オブジェクトもHARVESTING・level2・HOEであり、対応する素材を100%・1個ドロップします。

| 採集オブジェクト | 通常drop | 参照する採集スポナー |
|:--|:--|:--|
| verdia_forestlight_mushroom | 10a00076 | verdia_forest_flora_spawner |
| verdia_blue_dew_flower | 10a00077 | verdia_waterside_flora_spawner |
| verdia_goldwind_flower | 10a00074 | verdia_meadow_flora_spawner |

`20.equipment/v1.20a00072.cave_copper_hoe.yml` の洞窟銅のクワは `tag: HOE`、`GATHERING_LEVEL: 2` です。PluginのGatheringServiceは装備由来GATHERING_LEVELとオブジェクトlevel、tool tagを両方検証します。今回の素材にMININGの鉱石・採掘素材は含めていません。

アースジェム16個の期待採集量はluck補正を除いてアースハート320回です。アースハートの花びらの必要数は32個です。実際の所要時間はスポナーの現地配置・採集人数・luckによって変わるため、この値から時間を断定しません。

採集スポナーの実配置はPluginデータフォルダの `gathering_spawners.yml` に保存され、ワールドYAMLでは指定しません。保存ファイル名はGatheringSpawnerLocationRepositoryの定数で確認しています。リポジトリには配置ファイルがないため、現在のヴェルディア内の座標と配置数は未確認です。

## 育成と配合

個体の基礎サイズは孵化時に確定し、Lv1ではその0.5倍、Lv20では1.0倍に線形補間して以後固定します。犬・猫の首輪色と猫の毛柄は個体ごとに確定し、卵からは公開しません。全種が基本攻撃を持ち、ニワトリは犬・猫より弱い0.10倍/5秒です。自律索敵距離は召喚ペットの周囲8ブロック、追跡上限は主人から24ブロック、PET攻撃のHP/Shield由来脅威倍率は0.5です。

初期は成長度1、20、50でスキル枠を解放し、成長度100を上限とします。配合は双方20以上、同種のオスとメス、生存、24時間の配合待機終了を条件に、アースハートの花びら64個とアースジェム4個を消費します。野生のステータス上限はT4、配合上限はT10です。

成長度の必要経験値はAccountServiceのプレイヤー曲線から微小な個人hash加算だけを除いた同形です。基礎式の累積必要経験値はLv20で320,395、Lv50で4,988,910、Lv100で39,931,545になります。ログイン時間だけでは増えません。

獲得EXPはペット専用式を使います。初期係数は討伐`50 + 25 × 敵の実効レベル`、採集`20 + 10 × 採集マスターのlevel`で、切り捨て後に活動比率1と個体の成長補正を一度掛け、再び切り捨てます。プレイヤーの獲得EXP・EXP倍率・レベル差補正に依存しません。成長補正は5基礎能力を種族の全ティア範囲で正規化した平均から求め、最低個体で100%、最高個体で25%です。潜在能力・育成済み能力値は倍率に影響せず、能力の成長増分と必要EXP曲線は従来どおりです。孵化済み個体の説明に成長補正を表示します。

## 施設と復活用品

全種の `basicAttack` を必須とするAPIへ更新する際は、ニワトリの定義を含む更新済みペットマスターをMasterDataDBへ先に同期します。旧マスターのままでは新APIのマスター検証に失敗します。個体の外見追加は既存DetailsJsonを読み取り時に補完するため、個体の再生成は不要です。

`mob:pet_center` の右クリックは `PET_CENTER` を開き、孵化・配合・施設復活を提供します。施設復活はアースハートの花びら16個とアースジェム1個を消費します。復活用品の交換所は提供しません。イズンのオーブ `40a00020` の効果型は `PET_REVIVE` です。

NPCマスターはテンプレートです。拠点の実配置は既存運用に合わせ `/mob npc place pet_center` で行い、Pluginデータフォルダの `npc_locations.yml` へ保存します。リポジトリから現地座標は確認できないため、既存NPC座標を推測して追加しません。

卵とペットのBukkitアイコンはそれぞれEGGと種別SPAWN_EGGです。犬のWOLF_SPAWN_EGGは既存モブでも使用していますが、犬の個体を明確に示す用途から再利用します。復活オーブのTOTEM_OF_UNDYINGも、復活そのものを表すバニラの用途を優先して再利用します。新しいResource Packモデル参照は追加しません。
