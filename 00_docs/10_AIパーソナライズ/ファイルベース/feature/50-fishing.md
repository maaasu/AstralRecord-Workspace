# 釣りマスタ設計

釣りは魚（`44.features.fishing.fish`）、ワールドと竿の釣りレベル別抽選（`46.features.fishing.area`）、共通挙動（`47.features.fishing.rules`）に分ける。ファイル構造と数値境界は各カテゴリの JSON Schema と YAML スキーマ定義を正とする。

釣り場は拠点のノクス（`starlit_nox`）、アルネリア始まりの島（`arneria_island`）、ヴェルディア（`verdia`）、エリヴァ超大陸（`eriva_supercontinent`）の4ワールドに定義する。拠点のワールドファイル名は `v1.central_base.yml` だが、参照するIDは `starlit_nox`。ボス・建築・スキルツリー等のワールドは対象に含めない。

4ワールドのレベル1は共通で、川ダラ70％・川サケ30％。レベル2はヴェルディアだけに定義し、川ダラ40％・川サケ45％・彩りの熱帯魚15％を出現させる。各段階は `minLevel = maxLevel = 定義レベル` として保存する。竿以下の開始レベルが最も高い定義を選ぶため、レベル2の竿でもレベル1だけのワールドではレベル1を適用する。レベル3以上の竿はヴェルディアでレベル2、他の対象ワールドでレベル1となる。竿以下の定義がない場合は釣りを開始しない。

魚は確定釣果として素材アイテム1個を付与経路へ渡す。共通ルールは `default`、探索半径10、周囲の魚4～6、待機1200tick。最終釣果率は出現率だけでなく、魚の食いつき確率と釣り操作にも左右される。魚の素材は売却可能とし、共通報酬付与の容量・AFK制約に従う。

雑貨店で販売する釣り竿は木の釣り竿1種類だけで、釣りレベル1・キャスト距離5mを初期性能とする。デバッグ釣り竿は釣りレベル2・キャスト距離6mで、販売対象にしない。丈夫な釣り竿は既存IDの定義を残し、釣りレベル2・キャスト距離6mとするが販売しない。段階追加は釣りレベルを1ずつ、キャスト距離を5mから1mずつ伸ばす方針。装備のプレイヤーレベル要求と釣りレベルは別の値として扱う。

待機開始時の既存メッセージと、対戦・吊り下げ・解除後の既存ボスバーに適用レベルを表示する。下位定義を選んだ場合だけ竿レベルを併記する（例: `釣りLv.1（竿Lv.2）`）。新しい表示枠や毎tickのチャット通知は増やさない。

## 正本参照

- 魚の [YAML スキーマ定義](../../../../40_filebase/44.features.fishing.fish/docs.fishing-fish.YAMLスキーマ定義.md) と [JSON Schema](../../../../40_filebase/44.features.fishing.fish/schemas/fishing-fish.v1.schema.json)
- 釣り場の [YAML スキーマ定義](../../../../40_filebase/46.features.fishing.area/docs.fishing-area.YAMLスキーマ定義.md) と [JSON Schema](../../../../40_filebase/46.features.fishing.area/schemas/fishing-area.v1.schema.json)
- 共通挙動の [YAML スキーマ定義](../../../../40_filebase/47.features.fishing.rules/docs.fishing-rules.YAMLスキーマ定義.md) と [JSON Schema](../../../../40_filebase/47.features.fishing.rules/schemas/fishing-rules.v1.schema.json)
