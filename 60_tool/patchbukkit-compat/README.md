# Minecraft 26.3 の PumpkinMC と PatchBukkit をビルドする

Dev では PumpkinMC と PatchBukkit を一つの EXE に組み込み、RPG のイベント登録とワールドの実行状態を共有します。上流の `0.2.2` タグがコミット `d6b55cfcb4ffbaa0edd3ca06e895aead71ce9c78` を指していることを検証し、`patches` 配下の `0001-*.patch` などを番号順に適用します。[PatchBukkit 0.2.2](https://github.com/Pumpkin-MC/PatchBukkit/releases/tag/0.2.2)

## 必要なツール

- Git、PowerShell 7、JDK 25
- x64 の Visual C++ Build Tools と Windows SDK。`cl.exe`、`link.exe`、`rc.exe` が使える開発者コマンドプロンプトまたは開発者 PowerShell で実行します。
- rustup の `1.99.1-x86_64-pc-windows-msvc`。スクリプトは `rustc -vV` のコミット `58cf8f9c3` も確認します。

## Dev の組込みサーバーをビルドする

作業先には十分な空き領域のある新しい短いパスを指定します。初回は Git、Gradle、Cargo の依存の取得にネットワーク接続が必要です。

`Build-PumpkinBuiltin.ps1` は Pumpkin の `0.2.2+26.3-26.60` タグ（`eda69440e6369c5f8a05c3f69fc809c40dab93a6`）と上記の PatchBukkit を別々に確認します。新しい作業先の `source` にホスト、`source/compat/PatchBukkit` に互換層を置きます。[Pumpkin の対象リリース](https://github.com/Pumpkin-MC/Pumpkin/releases/tag/0.2.2%2B26.3-26.60)

```powershell
./60_tool/patchbukkit-compat/Build-PumpkinBuiltin.ps1 `
    -BuildDirectory C:\build\ar-pumpkin-001 `
    -JavaHome 'C:\Program Files\AstralRecordControl\Java\jdk-25.0.4.1+1'
```

| パッチの置き場 | 対象 |
|---|---|
| `builtin/pumpkin` | ホストの組込みローダー・feature とワークスペースの `Cargo.lock` |
| `patches` | DLL 版と共通の PatchBukkit 修正 |
| `builtin/patchbukkit` | 共通修正後の互換層を、ホストのローカル Rust クレートに接続する差分 |

各置き場の番号順に適用します。別の確定済みセットを比較するときは、順に `-HostPatchDirectory`、`-PatchDirectory`、`-BridgeWorkspacePatchDirectory` で指定できます。ローカルの上流 Git チェックアウトはホストを `-HostCheckout`、互換層を `-UpstreamCheckout` で指定します。`-PrepareOnly` は両ソースと適用したパッチのコピーを残します。

通常ビルドでは `cargo metadata --locked` で `pumpkin-world` を含む各 Pumpkin クレートがホストの同じソースを参照していることを照合します。Java JAR の生成後に、ワークスペースのロックファイルと `-p pumpkin --bin pumpkin --features builtin-patchbukkit` でコンパイルします。Windows x64-v3 の release プロファイルは LTO 無効、codegen-units 16、debug 1、strip none です。

`output` に `pumpkin-X64-Windows.exe`、空の `plugins/patchbukkit.builtin`、組み込まれた `patchbukkit.jar` が生成されます。`build.json` には両方の上流コミット、3種類のパッチ、ホストの `Cargo.lock`、EXE・JAR・マーカーの SHA-256 を記録します。組込み版の検証・配置時はこの EXE とマーカーを組み合わせ、サーバーの `plugins` から外付け PatchBukkit DLL を退避します。

Dev の台帳は `10_Dev`、ポート `25567`、停止コマンド `stop` を使用します。EXE を交換した際は、`build.json` の SHA-256 と配置ファイルを照合し、既存の実行ファイル ID に新しいハッシュを登録します。[コントローラの登録手順](../control-deploy/README.md)

### Dev への反映と確認

1. コントローラから Dev を正常停止し、現在の EXE、互換層、`pumpkin.toml` とワールドを復旧できる状態にします。
2. `output/pumpkin-X64-Windows.exe` をサーバー直下、空の `output/plugins/patchbukkit.builtin` を `plugins` に配置します。旧 PatchBukkit DLL はサーバー外に退避します。起動時に EXE が展開する `plugins/data/patchbukkit/jassets/patchbukkit.jar` は `output/patchbukkit.jar` と同じ SHA-256 になります。
3. DEV-01 の Runner に、既存の実行ファイル ID と Java 25 を使って新しい EXE のハッシュを登録します。台帳の引数は空です。Java プラグインの JAR は `plugins/data/patchbukkit/patchbukkit-plugins`、各プラグインのデータは `plugins/data/patchbukkit/paper-runtime/plugins` に配置します。
4. コントローラから Dev を起動し、Minecraft の状態応答、RPG の起動ログ、スキルツリーのワールド名を確認します。管理パックの適用を完了した Java 26.3 クライアントで参加を確認します。旧 Dev は `99_Dev` から同じポートを使うため、切り替え時は起動中のサーバーを先に停止します。

## 互換層の DLL を単体で検証する

```powershell
./60_tool/patchbukkit-compat/Build-PatchBukkit.ps1 `
    -BuildDirectory C:\build\ar-pb-001 `
    -JavaHome 'C:\Program Files\AstralRecordControl\Java\jdk-25.0.4.1+1'
```

既に取得した公式 Git リポジトリを利用する場合は `-UpstreamCheckout <ローカルのパス>` を指定します。スクリプトはビルド先へ別のクローンを作り、コピー元に含まれるタグからソースを取り出します。パッチ適用だけを調べるときは `-PrepareOnly` を付けます。適用に失敗した場合は、その作業先の `source` と `patch-inputs` から再現できます。

Java 部分を上流の `gradlew.bat --no-daemon :patchbukkit:jar` で作成した後、`cargo +1.99.1 build --release --locked --target x86_64-pc-windows-msvc` を実行します。上流の Windows x64 リリースと同じ `-C target-cpu=x86-64-v3` を使用します。既存キャッシュを使う場合は、呼び出すシェルで `GRADLE_USER_HOME`、`CARGO_HOME`、`RUSTUP_HOME`、必要に応じて `CARGO_TARGET_DIR` を設定できます。

同じ `CARGO_TARGET_DIR` でこのスクリプトを並行実行すると、先行ビルドの Cargo 実行・成果物のコピー・ハッシュ記録が終わるまで後続ビルドが待機します。

`output` には `patchbukkit-X64-Windows.dll` と組み込んだ `patchbukkit.jar`、上流コミット・パッチと両成果物の SHA-256 を記録した `build.json` が出力されます。配布時はこのハッシュを使って展開先と照合できます。
