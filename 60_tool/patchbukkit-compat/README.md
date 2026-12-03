# PatchBukkit の互換修正をビルドする

AstralRecord Dev 用の PatchBukkit を Windows x64 でビルドします。上流の `0.2.2` タグがコミット `d6b55cfcb4ffbaa0edd3ca06e895aead71ce9c78` を指していることを検証し、`patches` 配下の `0001-*.patch` などを番号順に適用します。[PatchBukkit 0.2.2](https://github.com/Pumpkin-MC/PatchBukkit/releases/tag/0.2.2)

## 必要なツール

- Git、PowerShell 7、JDK 25
- x64 の Visual C++ Build Tools と Windows SDK。`cl.exe`、`link.exe`、`rc.exe` が使える開発者コマンドプロンプトまたは開発者 PowerShell で実行します。
- rustup の `1.99.1-x86_64-pc-windows-msvc`。スクリプトは `rustc -vV` のコミット `58cf8f9c3` も確認します。

## 実行

作業先には十分な空き領域のある新しい短いパスを指定します。初回は Git、Gradle、Cargo の依存の取得にネットワーク接続が必要です。

```powershell
./60_tool/patchbukkit-compat/Build-PatchBukkit.ps1 `
    -BuildDirectory C:\build\ar-pb-001 `
    -JavaHome 'C:\Program Files\AstralRecordControl\Java\jdk-25.0.4.1+1'
```

既に取得した公式 Git リポジトリを利用する場合は `-UpstreamCheckout <ローカルのパス>` を指定します。スクリプトはビルド先へ別のクローンを作り、コピー元に含まれるタグからソースを取り出します。パッチ適用だけを調べるときは `-PrepareOnly` を付けます。適用に失敗した場合は、その作業先の `source` と `patch-inputs` から再現できます。

Java 部分を上流の `gradlew.bat --no-daemon :patchbukkit:jar` で作成した後、`cargo +1.99.1 build --release --locked --target x86_64-pc-windows-msvc` を実行します。上流の Windows x64 リリースと同じ `-C target-cpu=x86-64-v3` を使用します。既存キャッシュを使う場合は、呼び出すシェルで `GRADLE_USER_HOME`、`CARGO_HOME`、`RUSTUP_HOME`、必要に応じて `CARGO_TARGET_DIR` を設定できます。

同じ `CARGO_TARGET_DIR` でこのスクリプトを並行実行すると、先行ビルドの Cargo 実行・成果物のコピー・ハッシュ記録が終わるまで後続ビルドが待機します。

`output` には `patchbukkit-X64-Windows.dll` と組み込んだ `patchbukkit.jar`、上流コミット・パッチと両成果物の SHA-256 を記録した `build.json` が出力されます。配布時はこのハッシュを使って展開先と照合できます。
