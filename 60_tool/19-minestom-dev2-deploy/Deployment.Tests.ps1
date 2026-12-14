#requires -Version 7.2
$ErrorActionPreference='Stop'
$module=Import-Module (Join-Path $PSScriptRoot 'MinestomDeployment.psm1') -Force -PassThru
$fixtureRoot=Join-Path ([IO.Path]::GetTempPath()) ('minestom-dev2-deploy-test-'+[guid]::NewGuid().ToString('N'))
$null=New-Item -ItemType Directory -Path $fixtureRoot
try {
    & $module {
        param($root)
        function Check($condition,[string]$text) { if (!$condition) { throw "試験失敗: $text" } }
        function Invoke-StatusFixture([string]$Motd,[scriptblock]$Probe,[int]$Online = 2) {
            $listener=[Net.Sockets.TcpListener]::new([Net.IPAddress]::Loopback,0)
            $listener.Start()
            $script:port=$listener.LocalEndpoint.Port
            $job=Start-ThreadJob -ArgumentList $listener,$Motd,$Online -ScriptBlock {
                param($listener,$motd,$online)
                $socket=$listener.AcceptTcpClient()
                try {
                    $stream=$socket.GetStream()
                    $request=[byte[]]::new(19)
                    $read=0
                    while($read -lt $request.Length){$n=$stream.Read($request,$read,$request.Length-$read); if(!$n){throw '接続終了'}; $read+=$n}
                    if ($request[0] -ne 16 -or $request[18] -ne 0) {throw 'Minecraft照会が不正です'}
                    $json=@{version=@{protocol=777};players=@{online=$online};description=@{text=$motd}} | ConvertTo-Json -Compress
                    $data=[Text.Encoding]::UTF8.GetBytes($json)
                    $stream.Write([byte[]]@(($data.Length+2),0,$data.Length)); $stream.Write($data)
                } finally { $socket.Dispose() }
            }
            try { & $Probe; $null=Receive-Job $job -Wait }
            finally { $listener.Stop(); Remove-Job $job -Force }
        }
        Invoke-StatusFixture 'AstralRecord dev | Minestom 26.3' {
            Check ((Get-MinestomStatus).Online -eq 2) 'dev MOTD の実プロトコル接続者数'
        }
        Invoke-StatusFixture 'AstralRecord dev | 参加受付準備中' {
            $status = Get-MinestomStatus -DuringStartup
            Check ($status.Preparing -and $status.Online -eq 0) 'dev MOTD の無人の準備中応答を待受中として識別'
        } -Online 0
        Invoke-StatusFixture 'AstralRecord Dev2 | Minestom 26.3' {
            Check ((Get-MinestomStatus).Online -eq 2) '実プロトコルの接続者数'
        }
        Invoke-StatusFixture 'AstralRecord dev | Minestom 26.3' {
            Check ((Get-MinestomStatus).Online -eq 2) 'dev MOTD の実プロトコル接続者数'
        }
        Invoke-StatusFixture 'AstralRecord dev | 参加受付準備中' {
            $status = Get-MinestomStatus -DuringStartup
            Check ($status.Preparing -and $status.Online -eq 0) 'dev MOTD の無人の準備中応答を待受中として識別'
        } -Online 0
        Invoke-StatusFixture 'AstralRecord Dev2 | Minestom 26.3' {
            Check ((Get-MinestomStatus -DuringStartup).Online -eq 2) '起動待ちで準備完了の応答を認識'
        }
        Invoke-StatusFixture 'AstralRecord Dev2 | 参加受付準備中' {
            $status = Get-MinestomStatus -DuringStartup
            Check ($status.Preparing -and $status.Online -eq 0) '無人の準備中応答を待受中として識別'
        } -Online 0
        Invoke-StatusFixture 'AstralRecord Dev2 | 参加受付準備中' {
            try { $null=Get-MinestomStatus -DuringStartup; throw '試験失敗: 参加者のいる準備中応答を拒否しない' }
            catch { if ($_.Exception.Message -notlike '*対象の Minestom Dev2 と確認できません*') { throw } }
        }
        Invoke-StatusFixture 'AstralRecord Dev2 | 参加受付準備中' {
            try { $null=Get-MinestomStatus; throw '試験失敗: 通常照会で参加受付準備中の応答を拒否しない' }
            catch { if ($_.Exception.Message -notlike '*対象の Minestom Dev2 と確認できません*') { throw } }
        }
        Invoke-StatusFixture 'Other Minecraft Server' {
            try { $null=Get-MinestomStatus -DuringStartup; throw '試験失敗: 起動待ちで他のサーバーの応答を拒否しない' }
            catch { if ($_.Exception.Message -notlike '*対象の Minestom Dev2 と確認できません*') { throw } }
        }
        Check ($null -eq (Get-MinestomStatus)) '停止中の応答'
        $identityDir=Join-Path $root 'identity'
        $null=[IO.Directory]::CreateDirectory($identityDir)
        $self=Get-Process -Id $PID
        [IO.File]::WriteAllText("$identityDir/owner",(@{pid=$PID;started=$self.StartTime.ToFileTimeUtc()} | ConvertTo-Json))
        Check (Test-OwnedMinestomStart $identityDir) '記録した起動 PID と時刻の一致'
        [IO.File]::WriteAllText("$identityDir/owner",(@{pid=$PID;started=1} | ConvertTo-Json))
        Check (!(Test-OwnedMinestomStart $identityDir)) 'PID 再利用を所有扱いしない'
        $self.Dispose()

        $sessionTarget=Join-Path $root 'save-session'
        $null=[IO.Directory]::CreateDirectory($sessionTarget)
        $sessionFile=Join-Path $sessionTarget '.minestom-save-session.json'
        $sessionId=[guid]::NewGuid().ToString('D')
        $script:listenerProcess=[pscustomobject]@{ Id=1234; StartedAtUtc=[DateTime]::UtcNow.AddSeconds(-5) }
        function script:Get-MinestomListenerProcess { return $script:listenerProcess }
        function Write-SessionFixture([long]$owner,[string]$state,$expires=[DateTime]::UtcNow.AddSeconds(40).ToString('o')) {
            $json=@{pid=$owner;state=$state;serverSessionId=$sessionId;updatedAtUtc=[DateTime]::UtcNow.ToString('o');expiresAtUtc=$expires} | ConvertTo-Json -Compress
            [IO.File]::WriteAllText($sessionFile,$json)
        }
        Check ($null -eq (Get-MinestomSaveSession $sessionTarget)) '状態ファイルなし'
        Write-SessionFixture 1234 'LIVE'
        $session=Get-MinestomSaveSession $sessionTarget
        Check ($session.State -ceq 'LIVE' -and $session.ServerSessionId -ceq $sessionId) '待受 PID と一致する LIVE'
        Write-SessionFixture 1235 'LIVE'
        Check ($null -eq (Get-MinestomSaveSession $sessionTarget)) '待受 PID の不一致'
        Write-SessionFixture 1234 'LIVE'
        [IO.File]::SetLastWriteTimeUtc($sessionFile,$script:listenerProcess.StartedAtUtc.AddSeconds(-1))
        Check ($null -eq (Get-MinestomSaveSession $sessionTarget)) 'PID が同じでもプロセス開始前の状態ファイルは無効'
        [IO.File]::WriteAllText($sessionFile,'{')
        Check ($null -eq (Get-MinestomSaveSession $sessionTarget)) '不正な状態ファイルは無効'
        Write-SessionFixture 1234 'LIVE' ([DateTime]::UtcNow.AddSeconds(-1).ToString('o'))
        Check ((Get-MinestomSaveSession $sessionTarget).State -ceq 'EXPIRED') '有効期限を過ぎた LIVE は有効と扱わない'
        Write-SessionFixture 1234 'LIVE' $null
        Check ((Get-MinestomSaveSession $sessionTarget).State -ceq 'EXPIRED') '有効期限のない LIVE は有効と扱わない'
        Write-SessionFixture 1234 'PENDING'
        Check ((Get-MinestomSaveSession $sessionTarget).State -ceq 'PENDING') '待受 PID と一致する PENDING'

        $script:launched=$false
        $script:saveSessionTimeoutSeconds=1
        function script:Test-MinestomWrapper { return $script:launched }
        function script:Get-MinestomStatus { return [pscustomobject]@{Online=0;Preparing=$false} }
        function script:Start-Process {
            param($FilePath,$ArgumentList,$WorkingDirectory,$WindowStyle,$RedirectStandardOutput,$RedirectStandardError,[switch]$PassThru)
            $script:launched=$true
            $dummy=[pscustomobject]@{ HasExited=$false }
            return ($dummy | Add-Member -MemberType ScriptMethod -Name Dispose -Value {} -PassThru)
        }
        try { Start-MinestomChecked $sessionTarget -RequireSaveSession; throw '試験失敗: 登録未確認で起動成功' }
        catch { if ($_.Exception.Message -notlike '*保存セッション登録を確認できません (PENDING*') { throw } }
        $script:launched=$false
        Write-SessionFixture 1234 'LIVE'
        Start-MinestomChecked $sessionTarget -RequireSaveSession
        # 期限直前に始めた照会が期限後に LIVE を返しても、配布を成功させない。
        $realSaveSession=${function:Get-MinestomSaveSession}
        function script:Get-MinestomSaveSession([string]$Target) { Start-Sleep -Milliseconds 1200; return [pscustomobject]@{ State='LIVE'; ServerSessionId=$sessionId } }
        $script:launched=$false
        try { Start-MinestomChecked $sessionTarget -RequireSaveSession; throw '試験失敗: 期限後の LIVE で起動成功' }
        catch { if ($_.Exception.Message -notlike '*保存セッション登録を確認できません (期限後に確認した LIVE*') { throw } }
        finally { Set-Item -Path function:script:Get-MinestomSaveSession -Value $realSaveSession }
        $script:saveSessionTimeoutSeconds=90

        $script:pendingStart=$false; $script:ownerMatch=$false
        $script:online=$null; $script:stops=0; $script:starts=0; $script:failStart=$false
        $script:failSaveSession=$false; $script:requireSaveSessionCalls=@()
        function script:Get-MinestomStatus { if ($null -ne $script:online) { return [pscustomobject]@{Online=$script:online} } }
        function script:Test-MinestomWrapper { return ($null -ne $script:online -or $script:pendingStart) }
        function script:Stop-MinestomSafely([string]$Target) {
            if ($script:online -ne 0) { throw '人数が変化しました' }
            $script:stops++; $script:online=$null
        }
        function script:Start-MinestomChecked([string]$Target,[string]$Transaction,[switch]$RequireSaveSession) {
            $script:requireSaveSessionCalls+=@($RequireSaveSession.IsPresent)
            if ($script:failStart) { $script:failStart=$false; throw '試験用起動失敗' }
            if ($script:failSaveSession -and $RequireSaveSession) {
                $script:ownerMatch=$true; $script:online=0
                throw '共有APIへの保存セッション登録を確認できません (PENDING)。'
            }
            $script:starts++; $script:online=0
        }
        function script:Test-OwnedMinestomStart([string]$directory) { return $script:ownerMatch }
        function script:Request-MinestomStop([string]$Target) {
            if (!$script:pendingStart -or !$script:ownerMatch) { throw '所有されていない起動を停止' }
            $script:pendingStart=$false; $script:stops++
        }
        $source=Join-Path $root 'source'
        $target=Join-Path $root '99_Dev'
        foreach($d in @("$source/target","$source/target/graal-compiler","$source/config/lang","$target/config/lang","$target/worlds")){ $null=[IO.Directory]::CreateDirectory($d) }
        foreach($rel in $script:files){
            $src=if($rel -eq 'server.jar' -or $rel -like 'graal-compiler/*'){"$source/target/$rel"}else{Join-Path $source $rel}
            [IO.File]::WriteAllText($src,"new:"+$rel)
            if ($rel -notlike 'graal-compiler/*') {
                [IO.File]::WriteAllText((Join-Path $target $rel),"old:"+$rel)
            }
        }
        [IO.File]::WriteAllText("$target/config/api.json",'keep')
        [IO.File]::WriteAllText("$target/worlds/terrain",'keep')
        $script:online=1
        try { Publish-DeploymentCore $source $target; throw '試験失敗: 有人配布を許可' }
        catch { if ($_.Exception.Message -notlike '*参加中*') { throw } }
        Check ($script:stops -eq 0 -and [IO.File]::ReadAllText("$target/server.jar") -ceq 'old:server.jar') '有人時の保全'

        $script:online=0; $script:failStart=$true
        try { Publish-DeploymentCore $source $target; throw '試験失敗: 起動失敗を検出できません' }
        catch { if ($_.Exception.Message -notlike '*試験用起動失敗*'){throw} }
        foreach($rel in $script:files){
            $dstPath = Join-Path $target $rel
            if ($rel -like 'graal-compiler/*') { Check (!(Test-Path -LiteralPath $dstPath)) "初回失敗後に新規ファイルを削除 $rel" }
            else { Check ([IO.File]::ReadAllText($dstPath) -ceq "old:$rel") "失敗後の復旧 $rel" }
        }
        Check ($script:online -eq 0 -and $script:starts -eq 1) '旧版の再起動'

        $script:failSaveSession=$true; $script:requireSaveSessionCalls=@(); $oldStops=$script:stops
        try { Publish-DeploymentCore $source $target; throw '試験失敗: 保存セッション未確認の配布を許可' }
        catch { if ($_.Exception.Message -notlike '*旧版に戻しました*保存セッション登録を確認できません*') { throw } }
        Check (($script:requireSaveSessionCalls -join ',') -ceq 'True,False') '配布の起動だけに保存セッション登録を要求'
        foreach($rel in $script:files){
            $dstPath = Join-Path $target $rel
            if ($rel -like 'graal-compiler/*') { Check (!(Test-Path -LiteralPath $dstPath)) "保存セッション未確認後に新規ファイルを削除 $rel" }
            else { Check ([IO.File]::ReadAllText($dstPath) -ceq "old:$rel") "保存セッション未確認後の復旧 $rel" }
        }
        Check ($script:stops -eq $oldStops+2 -and $script:online -eq 0 -and !(Test-Path "$target/.minestom-deploy")) '登録待ちの新版を停止して旧版を復旧'
        $script:failSaveSession=$false; $script:ownerMatch=$false

        $script:requireSaveSessionCalls=@()
        Publish-DeploymentCore $source $target
        Check (($script:requireSaveSessionCalls -join ',') -ceq 'True') '正常配布の起動でも保存セッション登録を要求'
        foreach($rel in $script:files){Check ([IO.File]::ReadAllText((Join-Path $target $rel)) -ceq "new:$rel") "正常配布 $rel"}
        Check ([IO.File]::ReadAllText("$target/config/api.json") -ceq 'keep' -and [IO.File]::ReadAllText("$target/worlds/terrain") -ceq 'keep') '個別設定・地形を保持'

        # 同じ成果物の再配布でも、登録待ちで失敗した自分の起動は止めて、配布前の稼働状態に戻す。
        $script:failSaveSession=$true; $script:requireSaveSessionCalls=@(); $oldStops=$script:stops; $oldStarts=$script:starts
        try { Publish-DeploymentCore $source $target; throw '試験失敗: 同一成果物で保存セッション未確認の配布を許可' }
        catch { if ($_.Exception.Message -notlike '*旧版に戻しました*保存セッション登録を確認できません*') { throw } }
        Check (($script:requireSaveSessionCalls -join ',') -ceq 'True,False') '同一成果物の再配布でも復旧時は登録を要求しない'
        Check ($script:stops -eq $oldStops+2 -and $script:starts -eq $oldStarts+1 -and $script:online -eq 0) '同一成果物で登録待ちの起動を停止して再起動'
        foreach($rel in $script:files){Check ([IO.File]::ReadAllText((Join-Path $target $rel)) -ceq "new:$rel") "同一成果物の保持 $rel"}
        Check (!(Test-Path "$target/.minestom-deploy")) '同一成果物の復旧後に退避データを消去'
        $script:failSaveSession=$false; $script:ownerMatch=$false
        $script:online=$null; $startCount=$script:starts
        Publish-DeploymentCore $source $target
        Check ($script:starts -eq $startCount) '停止状態の維持'
        Publish-DeploymentCore $source $target -StartIfStopped
        Check ($script:starts -eq $startCount+1) '明示時の起動'
        # 実行主体が異なる起動と、配布の中断後に管理者が編集したファイルを守る。
        function New-PendingFixture {
            $pending=Join-Path $target '.minestom-deploy'
            $null=[IO.Directory]::CreateDirectory($pending)
            $old=@(); $new=@()
            for($i=0;$i -lt $script:files.Count;$i++){
                $file=Join-Path $target $script:files[$i]
                [IO.File]::WriteAllText($file,"before-$i")
                [IO.File]::Copy($file,(Join-Path $pending "old$i"))
                $old+=(Get-FileHash $file).Hash
                $staged=Join-Path $pending "new$i";[IO.File]::WriteAllText($staged,"after-$i")
                $new+=(Get-FileHash $staged).Hash
            }
            [IO.File]::WriteAllText((Join-Path $pending 'plan'),(@{wasRunning=$false;files=$script:files;oldHashes=$old;newHashes=$new}|ConvertTo-Json -Compress))
            return $pending
        }
        $pending=New-PendingFixture
        $oldStops=$script:stops;$script:online=0
        Restore-DeploymentCore $target
        Check ($script:stops -eq $oldStops -and $script:online -eq 0) '自分が起動していない正常な旧版を保持'
        $script:online=$null
        $pending=New-PendingFixture
        [IO.File]::Copy("$pending/new0","$target/server.jar",$true)
        [IO.File]::WriteAllText("$target/config/lang/ja.json",'manual-edit')
        try { Restore-DeploymentCore $target; throw '試験失敗: 手修正を復旧で上書き' }
        catch { if ($_.Exception.Message -notlike '*どちらにも一致しない*'){throw} }
        Check ([IO.File]::ReadAllText("$target/config/lang/ja.json") -ceq 'manual-edit' -and [IO.File]::ReadAllText("$target/server.jar") -ceq 'after-0') '第三者編集で全体の復元前に停止'
        [IO.File]::Copy("$pending/old1","$target/config/lang/ja.json",$true)
        Restore-DeploymentCore $target
        Check ([IO.File]::ReadAllText("$target/server.jar") -ceq 'before-0' -and !(Test-Path $pending)) 'プロセス中断後に旧版を復旧'
        # 統合版の配布一覧に日本語・英語辞書と Graal コンパイラ JAR が含まれること、旧版復旧記録の互換性を確認する。
        Check (($script:files -join ',') -ceq 'server.jar,config/lang/ja.json,config/lang/en.json,Start-Minestom.ps1,graal-compiler/compiler.jar,graal-compiler/collections.jar,graal-compiler/word.jar,graal-compiler/truffle-compiler.jar') '統合後の配布一覧（ja.json / en.json / graal-compiler）'
        $prevPending=Join-Path $target '.minestom-deploy'
        $null=[IO.Directory]::CreateDirectory($prevPending)
        $prevOld=@(); $prevNew=@()
        for($i=0;$i -lt $script:previousFiles.Count;$i++){
            $file=Join-Path $target $script:previousFiles[$i]
            [IO.File]::WriteAllText($file,"prev-before-$i")
            [IO.File]::Copy($file,(Join-Path $prevPending "old$i"))
            $prevOld+=(Get-FileHash $file).Hash
            $staged=Join-Path $prevPending "new$i";[IO.File]::WriteAllText($staged,"prev-after-$i")
            $prevNew+=(Get-FileHash $staged).Hash
        }
        [IO.File]::WriteAllText((Join-Path $prevPending 'plan'),(@{wasRunning=$false;files=$script:previousFiles;oldHashes=$prevOld;newHashes=$prevNew}|ConvertTo-Json -Compress))
        [IO.File]::Copy("$prevPending/new0","$target/server.jar",$true)
        Restore-DeploymentCore $target
        Check ([IO.File]::ReadAllText("$target/server.jar") -ceq 'prev-before-0' -and !(Test-Path $prevPending)) '4ファイル旧planの復旧互換'
        foreach ($oldCount in @(4, 6, 7, 9, 13)) {
            $pending=Join-Path $target '.minestom-deploy'
            $null=[IO.Directory]::CreateDirectory($pending)
            $old=@(); $new=@()
            for($i=0;$i -lt $oldCount;$i++){
                $file=Join-Path $target $script:legacyFiles[$i]
                [IO.File]::WriteAllText($file,"before-$i")
                [IO.File]::Copy($file,(Join-Path $pending "old$i"))
                $old+=(Get-FileHash $file).Hash
                $staged=Join-Path $pending "new$i";[IO.File]::WriteAllText($staged,"after-$i")
                $new+=(Get-FileHash $staged).Hash
            }
            [IO.File]::WriteAllText((Join-Path $pending 'plan'),(@{wasRunning=$false;oldHashes=$old;newHashes=$new}|ConvertTo-Json -Compress))
            [IO.File]::Copy("$pending/new0","$target/server.jar",$true)
            $extraFile=if($oldCount -lt $script:legacyFiles.Count){Join-Path $target $script:legacyFiles[$oldCount]}else{Join-Path $target 'config/lang/en.json'}
            [IO.File]::WriteAllText($extraFile,'editor-change')
            Restore-DeploymentCore $target
            Check ([IO.File]::ReadAllText("$target/server.jar") -ceq 'before-0' -and
                [IO.File]::ReadAllText($extraFile) -ceq 'editor-change') "${oldCount}ファイル旧版の復旧"
        }
        $pending=New-PendingFixture
        [IO.File]::Copy("$pending/new0","$target/server.jar",$true)
        $script:ownerMatch=$true; $script:pendingStart=$true; $oldStops=$script:stops
        Restore-DeploymentCore $target
        Check ($script:stops -eq $oldStops+1 -and !$script:pendingStart -and [IO.File]::ReadAllText("$target/server.jar") -ceq 'before-0') '自分が開始した起動の待受前の通常停止・復旧'
        $script:ownerMatch=$false
        try { Publish-MinestomDeployment -Project $source -Target $target; throw '試験失敗: 任意ディレクトリへの公開操作' }
        catch { if ($_.Exception.Message -notlike '*限定しています*') {throw} }
        $locked=[IO.File]::Open("$target/server.jar",'Open','ReadWrite','None')
        try {
            try { Publish-DeploymentCore $source $target;throw '試験失敗: JARがロックされたまま配布' }
            catch { if ($_.Exception.Message -notlike '*配布に失敗*') {throw} }
        } finally { $locked.Dispose() }
        Check ([IO.File]::ReadAllText("$target/server.jar") -ceq 'before-0' -and !(Test-Path $pending)) 'ロック中ファイルを保持'

        # Dev API / リソースパック自動同期判定のテスト
        $syncRepo = Join-Path $root 'sync-repo'
        $syncTarget = Join-Path $root 'sync-target'
        $sharedPack = Join-Path $root 'shared-pack'
        foreach ($d in @("$syncRepo/20_api/src", "$syncRepo/20_api/bin", "$syncRepo/50_resourcepack/assets", "$syncRepo/50_resourcepack/dist", $syncTarget, $sharedPack)) {
            $null = [IO.Directory]::CreateDirectory($d)
        }
        [IO.File]::WriteAllText("$syncRepo/20_api/src/Program.cs", 'v1')
        [IO.File]::WriteAllText("$syncRepo/20_api/bin/temp.dll", 'ignored')
        [IO.File]::WriteAllText("$syncRepo/50_resourcepack/assets/tile.png", 'pack-v1')
        [IO.File]::WriteAllText("$syncRepo/50_resourcepack/dist/out.zip", 'ignored')
        $devCfg = Join-Path $root 'deploy-dev.local.json'
        $missingPlan = Get-Dev2CompanionSyncPlan -Repo $syncRepo -Target $syncTarget -DevConfigPath $devCfg
        Check ($missingPlan.Action -ceq 'Skip') '設定未存在時は Skip'
        [IO.File]::WriteAllText($devCfg, (@{ api = @{ resourcePackManifestFileName = 'manifest-dev.json'; resourcePackSharedDeployPath = $sharedPack } } | ConvertTo-Json -Depth 4))
        [IO.File]::WriteAllText("$sharedPack/manifest-dev.json", '{}')
        $fpBefore = Get-DirectoryContentFingerprint -Root "$syncRepo/20_api" -ExcludeDirectories @('bin')
        [IO.File]::WriteAllText("$syncRepo/20_api/bin/temp.dll", 'changed-ignored')
        $fpAfterIgnored = Get-DirectoryContentFingerprint -Root "$syncRepo/20_api" -ExcludeDirectories @('bin')
        Check ($fpBefore -ceq $fpAfterIgnored) '除外ディレクトリ配下の変更はフィンガープリントに影響しない'

        $invoked = [Collections.Generic.List[string]]::new()
        $r1 = Sync-Dev2CompanionArtifacts -Repo $syncRepo -Target $syncTarget -DevConfigPath $devCfg -Invoker { param($p) $invoked.Add($p.Action) }
        Check ($r1.Action -ceq 'ResourcePackOnly' -and $invoked.Count -eq 1) '初回は 20_api を基準記録しつつ ResourcePackOnly'
        $r2 = Sync-Dev2CompanionArtifacts -Repo $syncRepo -Target $syncTarget -DevConfigPath $devCfg -Invoker { param($p) $invoked.Add($p.Action) }
        Check ($r2.Action -ceq 'None' -and $invoked.Count -eq 1) '未変更時は None でスキップ'

        [IO.File]::WriteAllText("$syncRepo/50_resourcepack/assets/tile.png", 'pack-v2')
        $r3 = Sync-Dev2CompanionArtifacts -Repo $syncRepo -Target $syncTarget -DevConfigPath $devCfg -Invoker { param($p) $invoked.Add($p.Action) }
        Check ($r3.Action -ceq 'ResourcePackOnly' -and $invoked.Count -eq 2) 'リソースパックのみ変更時は ResourcePackOnly'

        Remove-Item -LiteralPath "$sharedPack/manifest-dev.json" -Force
        $r4 = Get-Dev2CompanionSyncPlan -Repo $syncRepo -Target $syncTarget -DevConfigPath $devCfg
        Check ($r4.Action -ceq 'ResourcePackOnly') 'manifest-dev.json 欠損時は ResourcePackOnly'
        [IO.File]::WriteAllText("$sharedPack/manifest-dev.json", '{}')

        [IO.File]::WriteAllText("$syncRepo/20_api/src/Program.cs", 'v2')
        try {
            $null = Sync-Dev2CompanionArtifacts -Repo $syncRepo -Target $syncTarget -DevConfigPath $devCfg -Invoker { param($p) throw 'simulated-failure' }
            throw '試験失敗: 同期失敗時に例外が出ない'
        } catch {
            if ($_.Exception.Message -notlike '*simulated-failure*') { throw }
        }
        $retryPlan = Get-Dev2CompanionSyncPlan -Repo $syncRepo -Target $syncTarget -DevConfigPath $devCfg
        Check ($retryPlan.Action -ceq 'ApiAndResourcePack') '失敗時は状態を更新せず次回再試行する'

        Write-Host 'Dev2 配布・通常起動・保存セッション確認・中断復旧・外部変更の保持・実プロトコル照会・自動同期判定の試験に成功しました。'
    } $fixtureRoot
} finally {
    $actual=(Resolve-Path -LiteralPath $fixtureRoot).ProviderPath
    $parent=[IO.Path]::GetFullPath([IO.Path]::GetTempPath()).TrimEnd('\','/')
    if ([IO.Path]::GetDirectoryName($actual) -eq $parent -and [IO.Path]::GetFileName($actual) -match '^minestom-dev2-deploy-test-[0-9a-f]{32}$') {
        Remove-Item -LiteralPath $actual -Recurse -Force
    }
}
