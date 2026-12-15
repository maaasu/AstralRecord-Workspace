# Tag Catalog Code Generator

`40_filebase/76.shared.tag/v1.tags.yml` を正本として、API C# とマスタデータエディタ TypeScript のタグ定数・表示情報を生成します。同時に `40_filebase` の `tag`、`tags`、`requiredToolTags` を走査し、未定義タグと `appliesTo` 不一致を検出します。

リポジトリルートから `60_tool/dev/codegen-tags/generate.bat` を実行してください。整合性は `-Check` で確認します。移行時に旧 Paper 版の `MasterTagIds.java` を生成・照合する場合は `-IncludeLegacyPaper` を指定します。
