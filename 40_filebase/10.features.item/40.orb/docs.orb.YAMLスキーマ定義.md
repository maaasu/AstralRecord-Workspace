# Orb アイテム YAML スキーマ定義

オーブは装備加工・習得済みスキルの操作に使うアイテムです。`category` は `orb` 固定です。強化補助オーブは通常の強化オーブで開く強化画面から使用します。

## `orb.effect`

| キー | 型 | 必須 | デフォルト | 説明 |
|:--|:--|:--:|:--|:--|
| `type` | String | ○ | - | `ENHANCE` / `ENHANCE_BOOST` / `REPAIR` / `TRANSCENDENCE` / `ENCHANT` / `RUNE_ATTACH` / `RUNE_DETACH` / `SIGIL_ATTACH` / `SIGIL_DETACH` / `PET_REVIVE` / `NEXUS_FUSION` |
| `targetSlots[]` | List<String> | 条件 | emptyList | 強化対象スロット。`ENHANCE` で指定し、武器・防具・アクセサリを絞り込む |
| `rank` | Integer | 条件 | Null | `ENHANCE` では現在状態ランク、`TRANSCENDENCE` では`rankBasis`で指定したランクの条件 |
| `rankBasis` | String | × | TARGET | `TRANSCENDENCE`の比較基準。`TARGET`は次に到達するランク、`CURRENT`は使用前の現在ランク。強化・修理は常に現在ランク |
| `rankMode` | String | × | EXACT | `EXACT` は `rank` と一致、`AT_MOST` は対象ランクが `rank` 以下 |
| `chargeSaleValue` | Boolean | × | false | trueの場合、成立した操作1回につきitemの非負の`saleValue`と同額のゴールドを消費する。`ENHANCE` / `REPAIR` / `TRANSCENDENCE`だけで指定可能。他効果の実行時は無視する |
| `repairAmount` | Integer | 条件 | Null | `REPAIR` の固定回復量 |
| `repairFull` | Boolean | 条件 | false | `true` の場合は最大耐久まで全回復 |
| `enchantMasterId` | String | 条件 | Null | `OVERWRITE_RANDOM` / `FILL_ONE_EMPTY` / `FILL_ALL_EMPTY` / `REROLL_VALUE_RANDOM` で必須の候補マスタ参照。`enchant:<id>` 形式（例: `enchant:enchant001`）。`REMOVE_RANDOM` / `LOCK_FIRST` は不要 |
| `enchantOperation` | String | 条件 | Null | `ENCHANT` で必須。`OVERWRITE_RANDOM` / `FILL_ONE_EMPTY` / `FILL_ALL_EMPTY` / `REROLL_VALUE_RANDOM` / `REMOVE_RANDOM` / `LOCK_FIRST` |

強化は装備マスタの次レベルにある `successRate` と `failAction` を使用します。`chargeSaleValue: true` の強化・修理・状態変化は売り値と同額のゴールドを消費し、状態変化に必要な素材・通貨へ加算します。強化は成功・失敗を問わず成立した試行でオーブ1個とゴールドを一体消費します。残高不足または実行条件不成立なら装備・オーブ・ゴールドを変更しません。複数回使用は各回で再確認し、不足した時点で終了します。修理済み、条件外ランク、空き枠不足など実行不能な装備は一覧へ表示しません。

`ENHANCE_BOOST` はブラックストーンオーブ（`40a00043`）の補助効果です。1個で成功率に2ポイント加算し、1試行につき最大20個を併用できます。消費数は選択数、インベントリ所持数、成功率100%に必要な個数で制限されます。武器・防具・アクセサリーの強化に共通で使用します。

`FILL_ALL_EMPTY` は全空き枠を1個で埋めます。同一 `effectId` は重複せず、全枠分の未付与候補がない場合は無変更・無消費です。

`REROLL_VALUE_RANDOM` は未固定の付与済みエンチャントから一様ランダムに1枠を選び、参照マスタの同じ `effectId` / `status` / `type` の値幅で数値だけを再抽選します。効果・スロット・個体IDは維持し、`enchantMasterId` は使用したオーブの参照マスタへ更新します。数値は上がる場合も下がる場合もあり、同値になった場合も成立として1個消費します。すべての未固定効果を参照マスタへ解決できる場合だけ使用できます。

`REMOVE_RANDOM` は未固定の付与済みエンチャントを一様ランダムに1枠削除し、残りのスロット番号を詰めません。`LOCK_FIRST` は付与済みで未固定のうち最小の `slotIndex` を1枠固定します。空き枠と固定済みの枠は飛ばします。固定は解除できず、固定済みは上書き・数値再抽選・削除のランダム候補から除外しますが、枠と同一効果の重複判定では引き続き占有します。いずれも対象がなければ無変更・無消費、成立時はオーブ1個を消費します。

`RUNE_ATTACH` は対象装備を選択後、所持ルーンを1個選んで装着します。`RUNE_DETACH` は装着済みルーンを1個選んで取り外し、通常インベントリへ返却します。これら二種はオーブ自体を消費しません。

`SIGIL_ATTACH` は操作可能な習得済みスキルを選択後、対応するオーブと所持シジルを各1個、同一 transaction で消費して装着します。`SIGIL_DETACH` は対応するオーブを1個消費し、装着済みシジルを1個選んで取り外し、通常インベントリへ返却します。空き枠なし、非許可シジル、対象不在などの業務失敗では、オーブとシジルを消費しません。

`PET_REVIVE` は死亡した所有ペットの一覧を開き、復活に成功したときだけオーブを1個消費します。装備のrankやtargetSlotsは指定しません。ペットマスターの `rules.reviveOrbItemId` と一致するitem IDを使用し、施設の復活素材は併用しません。

`NEXUS_FUSION` はネクサスのオーブ（`40a00044`）の効果です。所持するネクサスの聖典を2冊選び、起源の重複がない場合に合成できます。合成が成立すると、素材側の聖典とオーブを各1個消費し、本体に両方の起源を引き継ぎます。
