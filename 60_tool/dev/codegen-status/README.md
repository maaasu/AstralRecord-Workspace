# Status Catalog Code Generator

`40_filebase/75.shared.status/v1.status_types.yml` を検証し、Minestom のコマンド・画面で使うステータス一覧、API とマスタデータエディタ向けの型と表示メタデータを生成する .NET ツールです。

通常はリポジトリルートから`60_tool`配下のラッパースクリプトを実行します。

```powershell
.\60_tool\dev\codegen-status\generate.bat
```

生成物が YAML と一致するかは `-Check` で確認します。

```powershell
.\60_tool\dev\codegen-status\generate.bat -Check
```

移行時に旧 Paper 版の `StatusType.kt` を生成・照合する場合は `-IncludeLegacyPaper` を指定します。`-Check -IncludeLegacyPaper` は旧出力を含めて検査します。

検査ではschemaVersion、ID形式、カテゴリ参照、ID重複、小数桁範囲も確認します。生成物は管理対象ソースとしてGitへcommitし、直接編集しません。

装備・ツリー用の相対増加IDは、基本率として採用するカタログ行から生成します。
元IDに `_RELATIVE_INCREASE` を付け、通常会心率には攻撃元限定の2件も生成します。
既存のenum値の後に追加し、装備保存の50文字制限を検証します。API・エディタの候補と戦闘試算を同時に更新します。
