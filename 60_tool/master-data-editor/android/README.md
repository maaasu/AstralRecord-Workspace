# Android APK ビルド・署名手順

マスターデータエディタの Android 向けラッパー APK（Android 9 以降・タブレット向け）をビルド・署名する開発者向け手順です。タブレットからの接続・ペアリング・運用手順は [../ANDROID.md](../ANDROID.md) を参照してください。

## 必要環境

- Windows、JDK 17 以降、Android SDK Platform 36、Build Tools 36.0.0（[Android SDK 配布元](https://developer.android.com/studio#command-line-tools-only)）

## 署名付き APK の作成

初回配布時は作業ツリー外に専用キーストアを作成します。配布済み APK を更新する場合は同じ鍵を使い、`-VersionCode` を増やしてください（キーストアとパスワードは安全に保管し、リポジトリへコミットしないこと）。

```powershell
$signingDirectory = Join-Path $env:LOCALAPPDATA 'AstralRecord/android-signing'
New-Item -ItemType Directory -Force -Path $signingDirectory | Out-Null
$keystore = Join-Path $signingDirectory 'editor.p12'
& "$env:JAVA_HOME/bin/keytool.exe" -genkeypair -storetype PKCS12 -keystore $keystore `
    -alias astralrecord-editor -keyalg RSA -keysize 3072 -validity 10000 -dname 'CN=AstralRecord Master Editor'

./Publish-Android.ps1 -KeystorePath $keystore -VersionCode 1 -VersionName '1.0.0'
```

- SDK / JDK の場所は `-SdkRoot`・`-JavaHome` でも指定できます。
- 署名パスワードは実行時入力、または環境変数 `ASTRAL_ANDROID_KEYSTORE_PASSWORD`（鍵パスワードが別なら `ASTRAL_ANDROID_KEY_PASSWORD`）で渡します。
- 出力先は `../dist/android/AstralRecordMasterEditor.apk`（SHA-256 併出）。ADB 導入環境では `adb install -r <apk>` でもインストールできます。

### DPAPI 保存済みパスワードでの再ビルド

同じ Windows ユーザーに DPAPI 暗号化済みの `editor-password.dpapi` がある場合の例：

```powershell
$signingDirectory = Join-Path $env:LOCALAPPDATA 'AstralRecord/android-signing'
$password = Get-Content -Raw -LiteralPath (Join-Path $signingDirectory 'editor-password.dpapi') | ConvertTo-SecureString
$env:ASTRAL_ANDROID_KEYSTORE_PASSWORD = [Net.NetworkCredential]::new('', $password).Password
try {
    ./Publish-Android.ps1 -KeystorePath (Join-Path $signingDirectory 'editor.p12') -VersionCode 2 -VersionName '1.0.1'
} finally {
    Remove-Item Env:ASTRAL_ANDROID_KEYSTORE_PASSWORD
}
```
