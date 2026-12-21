-- 統合前の一度限りの差分解消。単一バッチ。呼出元が同じ接続で check-operations.sql を検査し、確定またはロールバックする。
-- SESSION_CONTEXT の AstralRecord.AlignRolesPlan が NULL なら計画のみ。表示するのは件数と照合用ハッシュだけ。
SET NOCOUNT ON;
SET XACT_ABORT ON;
SET ANSI_NULLS ON;
SET ANSI_PADDING ON;
SET ANSI_WARNINGS ON;
SET ARITHABORT ON;
SET CONCAT_NULL_YIELDS_NULL ON;
SET QUOTED_IDENTIFIER ON;
SET NUMERIC_ROUNDABORT OFF;

DECLARE @approved nvarchar(4000) = CONVERT(nvarchar(4000), SESSION_CONTEXT(N'AstralRecord.AlignRolesPlan'));
IF DB_NAME() <> N'ManagementDB'
    THROW 51400, N'実行先は統合前の ManagementDB に限ります。', 1;
IF @approved IS NOT NULL AND (@@TRANCOUNT <> 1 OR XACT_STATE() <> 1)
    THROW 51401, N'適用には呼出元が開始した単一のトランザクションが必要です。', 1;
IF @@TRANCOUNT = 1
BEGIN
    DECLARE @lock int;
    EXEC @lock=master.sys.sp_getapplock @Resource=N'AstralRecord:DbReset:AstralRecord',
        @LockMode=N'Exclusive', @LockOwner=N'Transaction', @LockTimeout=0, @DbPrincipal=N'public';
    IF @lock < 0 THROW 51402, N'ゲーム DB の復旧または移行が進行中です。', 1;
END;
IF EXISTS (SELECT 1 FROM dbo.schema_migration WITH (UPDLOCK,HOLDLOCK) WHERE migration_id=N'20261221_unify_operations')
    THROW 51403, N'運営データは既に統合済みです。Web 管理画面を使用してください。', 1;

DECLARE @prod nvarchar(max), @dev nvarchar(max), @prodRevision int, @devRevision int;
SELECT @prod=settings_json, @prodRevision=revision FROM dbo.network_settings WITH (UPDLOCK,HOLDLOCK) WHERE id=1;
SELECT @dev=settings_json, @devRevision=revision FROM ManagementDB_Dev.dbo.network_settings WITH (UPDLOCK,HOLDLOCK) WHERE id=1;
IF ISNULL(ISJSON(@prod),0) <> 1 OR ISNULL(ISJSON(@dev),0) <> 1 OR @prodRevision < 1 OR @devRevision < 1
    THROW 51404, N'両環境のネットワーク設定を初期化してから実行してください。', 1;

-- 配列の欠落、型不一致、キーの重複・大小文字違いは空配列とみなさない。
DECLARE @keys TABLE (role_name nvarchar(32) PRIMARY KEY);
INSERT @keys VALUES (N'authorityUsers'),(N'gameAdminUsers'),(N'builderUsers'),(N'whitelistUsers');
DECLARE @arrays TABLE (env varchar(4), role_name nvarchar(32), members nvarchar(max));
INSERT @arrays
SELECT source.env, k.role_name,
    CASE WHEN p.[type]=4 AND p.[key] COLLATE Latin1_General_100_BIN2=k.role_name AND DATALENGTH(p.[key])=DATALENGTH(k.role_name)
        THEN p.[value] END
FROM (VALUES ('Prod',@prod), ('Dev',@dev)) source(env,settings)
CROSS APPLY OPENJSON(source.settings) p
JOIN @keys k ON p.[key] COLLATE Latin1_General_100_CI_AS=k.role_name;
IF (SELECT COUNT(*) FROM @arrays) <> 8 OR EXISTS (SELECT 1 FROM @arrays WHERE members IS NULL)
    OR EXISTS (SELECT 1 FROM @arrays GROUP BY env,role_name HAVING COUNT(*) <> 1)
    THROW 51405, N'両環境の4種類のロール配列が必要です。キーの欠落・重複・表記を確認してください。', 1;

DECLARE @members TABLE (env varchar(4), role_name nvarchar(32), uuid uniqueidentifier);
INSERT @members
SELECT a.env,a.role_name,
    CASE WHEN j.[type]=1 AND DATALENGTH(j.[value])=72
        AND LOWER(j.[value]) COLLATE Latin1_General_100_BIN2=LOWER(CONVERT(nvarchar(36),TRY_CONVERT(uniqueidentifier,j.[value])))
        THEN TRY_CONVERT(uniqueidentifier,j.[value]) END
FROM @arrays a CROSS APPLY OPENJSON(a.members) j;
IF EXISTS (SELECT 1 FROM @members WHERE uuid IS NULL OR uuid='00000000-0000-0000-0000-000000000000')
    OR EXISTS (SELECT 1 FROM @members GROUP BY env,role_name,uuid HAVING COUNT(*)>1)
    OR EXISTS (SELECT 1 FROM @members GROUP BY env,role_name HAVING COUNT(*)>5000)
    OR EXISTS (SELECT 1 FROM @members WHERE role_name<>N'whitelistUsers' GROUP BY env,uuid HAVING COUNT(*)>1)
    THROW 51406, N'ロールの UUID、件数、重複、管理者とビルダーの兼任を確認してください。', 1;

DECLARE @admins TABLE (env varchar(4), uuid uniqueidentifier, PRIMARY KEY(env,uuid));
INSERT @admins SELECT 'Prod', player_uuid FROM dbo.player WITH (UPDLOCK,HOLDLOCK) WHERE web_admin=1;
INSERT @admins SELECT 'Dev', player_uuid FROM ManagementDB_Dev.dbo.player WITH (UPDLOCK,HOLDLOCK) WHERE web_admin=1;
IF NOT EXISTS (SELECT 1 FROM @admins WHERE env='Dev')
    OR EXISTS (SELECT env,uuid FROM @admins EXCEPT SELECT env,uuid FROM @members WHERE role_name=N'authorityUsers')
    OR EXISTS (SELECT env,uuid FROM @members WHERE role_name=N'authorityUsers' EXCEPT SELECT env,uuid FROM @admins)
    THROW 51407, N'Web 管理者がいないか、player.web_admin と authorityUsers が一致しません。各環境の本人確認が必要です。', 1;

-- 登録済みゲーム利用者、またはゲーム未登録でも Web ログイン済みの利用者だけを許可する。
IF EXISTS (
    SELECT 1 FROM @members m
    LEFT JOIN AstralRecord.dbo.[user] u WITH (UPDLOCK,HOLDLOCK) ON u.uuid=m.uuid
    LEFT JOIN dbo.player p WITH (UPDLOCK,HOLDLOCK) ON p.player_uuid=m.uuid
    WHERE m.env='Prod' AND (u.is_deleted=1 OR (u.uuid IS NULL AND p.first_web_login_at IS NULL)))
OR EXISTS (
    SELECT 1 FROM @members m
    LEFT JOIN AstralRecord_Dev.dbo.[user] u WITH (UPDLOCK,HOLDLOCK) ON u.uuid=m.uuid
    LEFT JOIN ManagementDB_Dev.dbo.player p WITH (UPDLOCK,HOLDLOCK) ON p.player_uuid=m.uuid
    WHERE m.env='Dev' AND (u.is_deleted=1 OR (u.uuid IS NULL AND p.first_web_login_at IS NULL)))
    THROW 51408, N'不明または削除済みの利用者がロールに含まれます。Web で照合してください。', 1;
IF EXISTS (SELECT role_name,uuid FROM @members WHERE env='Dev'
            EXCEPT SELECT role_name,uuid FROM @members WHERE env='Prod')
    THROW 51409, N'新規付与・昇格または役職変更が必要です。この操作は権限の削除だけを扱います。', 1;

DECLARE @remove TABLE (role_name nvarchar(32), uuid uniqueidentifier, PRIMARY KEY(role_name,uuid));
INSERT @remove SELECT role_name,uuid FROM @members WHERE env='Prod'
    EXCEPT SELECT role_name,uuid FROM @members WHERE env='Dev';
DECLARE @legacy TABLE (env varchar(4), uuid uniqueidentifier, PRIMARY KEY(env,uuid));
INSERT @legacy
SELECT u.env,u.uuid FROM (
    SELECT 'Prod' env,uuid FROM AstralRecord.dbo.[user] WITH (UPDLOCK,HOLDLOCK) WHERE is_deleted=0 AND permission=99
    UNION ALL
    SELECT 'Dev',uuid FROM AstralRecord_Dev.dbo.[user] WITH (UPDLOCK,HOLDLOCK) WHERE is_deleted=0 AND permission=99
) u WHERE NOT EXISTS (SELECT 1 FROM @members m WHERE m.env='Dev' AND m.uuid=u.uuid
                       AND m.role_name IN (N'authorityUsers',N'gameAdminUsers'));
IF EXISTS (SELECT 1 FROM @legacy WHERE uuid='00000000-0000-0000-0000-000000000000')
    THROW 51410, N'旧権限の対象にシステム UUID があるため操作を中止しました。', 1;

DECLARE @after nvarchar(max)=@prod;
IF EXISTS (SELECT 1 FROM @remove WHERE role_name=N'authorityUsers')
    SET @after=JSON_MODIFY(@after,'strict $.authorityUsers',JSON_QUERY(@dev,'$.authorityUsers'));
IF EXISTS (SELECT 1 FROM @remove WHERE role_name=N'gameAdminUsers')
    SET @after=JSON_MODIFY(@after,'strict $.gameAdminUsers',JSON_QUERY(@dev,'$.gameAdminUsers'));
IF EXISTS (SELECT 1 FROM @remove WHERE role_name=N'builderUsers')
    SET @after=JSON_MODIFY(@after,'strict $.builderUsers',JSON_QUERY(@dev,'$.builderUsers'));
IF EXISTS (SELECT 1 FROM @remove WHERE role_name=N'whitelistUsers')
    SET @after=JSON_MODIFY(@after,'strict $.whitelistUsers',JSON_QUERY(@dev,'$.whitelistUsers'));

DECLARE @plan nvarchar(max)=(SELECT
    N'align-dev-v1' AS operation, @@SERVERNAME AS instance_name,
    @prodRevision AS prod_revision, @devRevision AS dev_revision,
    @prod AS prod_settings, @dev AS dev_settings, @after AS result_settings,
    (SELECT env,uuid FROM @legacy ORDER BY env,uuid FOR JSON PATH) AS legacy_downgrades
    FOR JSON PATH, WITHOUT_ARRAY_WRAPPER);
DECLARE @digest nvarchar(64)=CONVERT(nvarchar(64),HASHBYTES('SHA2_256',@plan),2);
SELECT @digest AS plan_sha256, @prodRevision AS prod_revision, @devRevision AS dev_revision,
    (SELECT COUNT(*) FROM @remove WHERE role_name=N'authorityUsers') AS web_admin_removed,
    (SELECT COUNT(*) FROM @remove WHERE role_name=N'gameAdminUsers') AS game_admin_removed,
    (SELECT COUNT(*) FROM @remove WHERE role_name=N'builderUsers') AS builders_removed,
    (SELECT COUNT(*) FROM @remove WHERE role_name=N'whitelistUsers') AS whitelist_removed,
    (SELECT COUNT(*) FROM @admins WHERE env='Dev') AS web_admin_remaining,
    (SELECT COUNT(*) FROM @legacy WHERE env='Prod') AS prod_legacy_downgrades,
    (SELECT COUNT(*) FROM @legacy WHERE env='Dev') AS dev_legacy_downgrades;

IF @approved IS NULL RETURN;
IF DATALENGTH(@approved)<>128 OR @approved COLLATE Latin1_General_100_BIN2<>@digest
    THROW 51411, N'事前確認後に対象または設定が変わりました。計画を作成し直してください。', 1;
-- 同一セッションで承認を再利用しない。
EXEC sys.sp_set_session_context @key=N'AstralRecord.AlignRolesPlan', @value=NULL;
DECLARE @now datetime2(3)=SYSUTCDATETIME();
IF EXISTS (SELECT 1 FROM @remove)
BEGIN
    UPDATE dbo.network_settings SET settings_json=@after,revision=revision+1,updated_at_utc=@now,updated_by=NULL
    WHERE id=1 AND revision=@prodRevision;
    IF @@ROWCOUNT<>1 THROW 51412, N'本番ネットワーク設定が競合しました。', 1;
    INSERT dbo.network_management_audit(audit_id,operation,actor_uuid,target_uuid,before_json,after_json,occurred_at_utc)
        VALUES(NEWID(),N'settings.align-dev',NULL,NULL,@prod,@after,@now);
END;
DECLARE @removedAdmins int=(SELECT COUNT(*) FROM @remove WHERE role_name=N'authorityUsers');
IF @removedAdmins>0
BEGIN
    UPDATE p SET web_admin=0,updated_at=@now FROM dbo.player p JOIN @remove r ON p.player_uuid=r.uuid
    WHERE r.role_name=N'authorityUsers' AND p.web_admin=1;
    IF @@ROWCOUNT<>@removedAdmins THROW 51413, N'本番 Web 管理者の更新件数が一致しません。', 1;
END;
DECLARE @prodCount int=(SELECT COUNT(*) FROM @legacy WHERE env='Prod');
DECLARE @devCount int=(SELECT COUNT(*) FROM @legacy WHERE env='Dev');
IF @prodCount>0
BEGIN
    UPDATE u SET permission=0 FROM AstralRecord.dbo.[user] u JOIN @legacy r ON u.uuid=r.uuid
    WHERE r.env='Prod' AND u.permission=99 AND u.is_deleted=0;
    IF @@ROWCOUNT<>@prodCount THROW 51414, N'本番の旧権限の更新件数が一致しません。', 1;
END;
IF @devCount>0
BEGIN
    UPDATE u SET permission=0 FROM AstralRecord_Dev.dbo.[user] u JOIN @legacy r ON u.uuid=r.uuid
    WHERE r.env='Dev' AND u.permission=99 AND u.is_deleted=0;
    IF @@ROWCOUNT<>@devCount THROW 51415, N'Dev の旧権限の更新件数が一致しません。', 1;
END;
INSERT dbo.network_management_audit(audit_id,operation,actor_uuid,target_uuid,before_json,after_json,occurred_at_utc)
SELECT NEWID(),N'permission.align-dev.'+env,NULL,uuid,N'{"permission":99}',N'{"permission":0}',@now FROM @legacy;
IF @@ROWCOUNT<>@prodCount+@devCount THROW 51416, N'旧権限の監査件数が一致しません。', 1;
SELECT N'未確定。同じトランザクションで check-operations.sql を実行してください。' AS result;
