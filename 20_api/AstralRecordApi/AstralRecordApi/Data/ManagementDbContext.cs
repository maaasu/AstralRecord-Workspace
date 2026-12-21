using AstralRecordApi.Data.Entities;
using Microsoft.EntityFrameworkCore;

namespace AstralRecordApi.Data;

/// <summary>プレイヤー識別と運営情報をゲームDBから独立して長期保持するコンテキストです。</summary>
public class ManagementDbContext(DbContextOptions<ManagementDbContext> options) : DbContext(options)
{
    public DbSet<ManagementPlayerEntity> Players => Set<ManagementPlayerEntity>();
    public DbSet<ManagedNetworkSettingsEntity> NetworkSettings => Set<ManagedNetworkSettingsEntity>();
    public DbSet<ManagedNetworkBanEntity> NetworkBans => Set<ManagedNetworkBanEntity>();
    public DbSet<NetworkManagementAuditEntity> NetworkAudits => Set<NetworkManagementAuditEntity>();
    public DbSet<PlayerAdminEditAuditEntity> PlayerAdminEditAudits => Set<PlayerAdminEditAuditEntity>();
    public DbSet<WebCredentialEntity> WebCredentials => Set<WebCredentialEntity>();
    public DbSet<WebCredentialLoginAttemptEntity> WebCredentialLoginAttempts => Set<WebCredentialLoginAttemptEntity>();
    public DbSet<WebTrustedBrowserEntity> WebTrustedBrowsers => Set<WebTrustedBrowserEntity>();
    public DbSet<WebLoginChallengeEntity> WebLoginChallenges => Set<WebLoginChallengeEntity>();
    public DbSet<ReleaseNoteEntity> ReleaseNotes => Set<ReleaseNoteEntity>();
    public DbSet<ReleaseNotificationOutboxEntity> ReleaseNotificationOutboxes => Set<ReleaseNotificationOutboxEntity>();

    protected override void OnModelCreating(ModelBuilder modelBuilder)
    {
        modelBuilder.Entity<PlayerAdminEditAuditEntity>(entity =>
        {
            entity.ToTable("player_admin_edit_audit", "dbo");
            entity.HasKey(x => x.OperationId);
            entity.Property(x => x.OperationId).HasColumnName("operation_id");
            entity.Property(x => x.EditSessionId).HasColumnName("edit_session_id");
            entity.Property(x => x.AccountId).HasColumnName("account_id");
            entity.Property(x => x.TargetUserUuid).HasColumnName("target_user_uuid");
            entity.Property(x => x.ActorUserUuid).HasColumnName("actor_user_uuid");
            entity.Property(x => x.Reason).HasColumnName("reason").HasMaxLength(500);
            entity.Property(x => x.Action).HasColumnName("action").HasColumnType("varchar(16)");
            entity.Property(x => x.RequestHash).HasColumnName("request_hash").HasColumnType("char(64)");
            entity.Property(x => x.BeforeJson).HasColumnName("before_json");
            entity.Property(x => x.AfterJson).HasColumnName("after_json");
            entity.Property(x => x.OccurredAtUtc).HasColumnName("occurred_at_utc");
            entity.Property(x => x.ProjectionStatus).HasColumnName("projection_status").HasColumnType("varchar(16)");
        });
        DonationMapping.Configure(modelBuilder);
        DonationDiscordMapping.Configure(modelBuilder);
        modelBuilder.Entity<WebLoginChallengeEntity>(entity =>
        {
            entity.ToTable("web_login_challenge", "dbo");
            entity.HasKey(challenge => challenge.ChallengeId);

            entity.Property(challenge => challenge.ChallengeId).HasColumnName("challenge_id");
            entity.Property(challenge => challenge.UserId).HasColumnName("user_id");
            entity.Property(challenge => challenge.LoginCodeHash).HasColumnName("login_code_hash").HasMaxLength(256);
            entity.Property(challenge => challenge.IssuedMcid).HasColumnName("issued_mcid").HasMaxLength(64);
            entity.Property(challenge => challenge.IssuedAt).HasColumnName("issued_at");
            entity.Property(challenge => challenge.ExpiresAt).HasColumnName("expires_at");
            entity.Property(challenge => challenge.ConsumedAt).HasColumnName("consumed_at");
            entity.Property(challenge => challenge.RevokedAt).HasColumnName("revoked_at");
            entity.Property(challenge => challenge.FailedAttempts).HasColumnName("failed_attempts");
            entity.Property(challenge => challenge.IssuedByServer).HasColumnName("issued_by_server").HasMaxLength(100);
            entity.Property(challenge => challenge.CreatedAt).HasColumnName("created_at");
            entity.HasIndex(challenge => challenge.LoginCodeHash)
                .IsUnique()
                .HasDatabaseName("UX_web_login_challenge_login_code_hash");
            entity.HasIndex(challenge => new { challenge.UserId, challenge.ExpiresAt })
                .HasDatabaseName("IX_web_login_challenge_user_expires");
            entity.HasIndex(challenge => new { challenge.ExpiresAt, challenge.ChallengeId })
                .HasDatabaseName("IX_web_login_challenge_expires_at");
        });

        modelBuilder.Entity<ReleaseNoteEntity>(entity =>
        {
            entity.ToTable("release_note", "dbo");
            entity.HasKey(note => note.ReleaseNoteId);

            entity.Property(note => note.ReleaseNoteId).HasColumnName("release_note_id");
            entity.Property(note => note.Slug).HasColumnName("slug").HasMaxLength(80);
            entity.Property(note => note.Version).HasColumnName("version").HasMaxLength(64);
            entity.Property(note => note.Title).HasColumnName("title").HasMaxLength(200);
            entity.Property(note => note.Summary).HasColumnName("summary").HasMaxLength(500);
            entity.Property(note => note.ReleaseUrl).HasColumnName("release_url").HasMaxLength(512);
            entity.Property(note => note.SourcePath).HasColumnName("source_path").HasMaxLength(260);
            entity.Property(note => note.ContentSha256).HasColumnName("content_sha256").HasMaxLength(64);
            entity.Property(note => note.PublishedAtUtc).HasColumnName("published_at_utc");
            entity.Property(note => note.IsPublished).HasColumnName("is_published");
            entity.Property(note => note.NotifyDiscord).HasColumnName("notify_discord");
            entity.Property(note => note.CreatedAtUtc).HasColumnName("created_at_utc");
            entity.Property(note => note.UpdatedAtUtc).HasColumnName("updated_at_utc");
            entity.HasIndex(note => note.Slug).IsUnique().HasDatabaseName("UX_release_note_slug");
            entity.HasIndex(note => new { note.IsPublished, note.PublishedAtUtc })
                .HasDatabaseName("IX_release_note_published_at");
        });

        modelBuilder.Entity<ReleaseNotificationOutboxEntity>(entity =>
        {
            entity.ToTable("release_notification_outbox", "dbo");
            entity.HasKey(outbox => outbox.OutboxId);

            entity.Property(outbox => outbox.OutboxId).HasColumnName("outbox_id");
            entity.Property(outbox => outbox.ReleaseNoteId).HasColumnName("release_note_id");
            entity.Property(outbox => outbox.Channel).HasColumnName("channel").HasMaxLength(50);
            entity.Property(outbox => outbox.Status).HasColumnName("status");
            entity.Property(outbox => outbox.AttemptCount).HasColumnName("attempt_count");
            entity.Property(outbox => outbox.NextAttemptAtUtc).HasColumnName("next_attempt_at_utc");
            entity.Property(outbox => outbox.LeaseUntilUtc).HasColumnName("lease_until_utc");
            entity.Property(outbox => outbox.LeaseToken).HasColumnName("lease_token");
            entity.Property(outbox => outbox.SentAtUtc).HasColumnName("sent_at_utc");
            entity.Property(outbox => outbox.DiscordMessageId).HasColumnName("discord_message_id").HasMaxLength(64);
            entity.Property(outbox => outbox.LastError).HasColumnName("last_error").HasMaxLength(2000);
            entity.Property(outbox => outbox.CreatedAtUtc).HasColumnName("created_at_utc");
            entity.Property(outbox => outbox.UpdatedAtUtc).HasColumnName("updated_at_utc");
            entity.HasOne(outbox => outbox.ReleaseNote)
                .WithMany(note => note.Notifications)
                .HasForeignKey(outbox => outbox.ReleaseNoteId)
                .OnDelete(DeleteBehavior.Cascade);
            entity.HasIndex(outbox => new { outbox.ReleaseNoteId, outbox.Channel })
                .IsUnique()
                .HasDatabaseName("UX_release_notification_outbox_note_channel");
            entity.HasIndex(outbox => new { outbox.Channel, outbox.Status, outbox.NextAttemptAtUtc })
                .HasDatabaseName("IX_release_notification_outbox_due");
        });

        modelBuilder.Entity<ManagedNetworkSettingsEntity>(entity =>
        {
            entity.ToTable("network_settings", "dbo");
            entity.HasKey(x => x.Id);
            entity.Property(x => x.Id).HasColumnName("id").ValueGeneratedNever();
            entity.Property(x => x.Revision).HasColumnName("revision").IsConcurrencyToken();
            entity.Property(x => x.SettingsJson).HasColumnName("settings_json");
            entity.Property(x => x.UpdatedAtUtc).HasColumnName("updated_at_utc");
            entity.Property(x => x.UpdatedBy).HasColumnName("updated_by");
        });
        modelBuilder.Entity<ManagedNetworkBanEntity>(entity =>
        {
            entity.ToTable("network_ban", "dbo");
            entity.HasKey(x => x.UserUuid);
            entity.Property(x => x.UserUuid).HasColumnName("user_uuid");
            entity.Property(x => x.Revision).HasColumnName("revision").IsConcurrencyToken();
            entity.Property(x => x.IsBanned).HasColumnName("is_banned");
            entity.Property(x => x.ExpiresAtUtc).HasColumnName("expires_at_utc");
            entity.Property(x => x.Reason).HasColumnName("reason").HasMaxLength(500);
            entity.Property(x => x.UpdatedAtUtc).HasColumnName("updated_at_utc");
            entity.Property(x => x.UpdatedBy).HasColumnName("updated_by");
        });
        modelBuilder.Entity<NetworkManagementAuditEntity>(entity =>
        {
            entity.ToTable("network_management_audit", "dbo");
            entity.HasKey(x => x.AuditId);
            entity.Property(x => x.AuditId).HasColumnName("audit_id");
            entity.Property(x => x.Operation).HasColumnName("operation").HasMaxLength(50);
            entity.Property(x => x.ActorUuid).HasColumnName("actor_uuid");
            entity.Property(x => x.TargetUuid).HasColumnName("target_uuid");
            entity.Property(x => x.BeforeJson).HasColumnName("before_json");
            entity.Property(x => x.AfterJson).HasColumnName("after_json");
            entity.Property(x => x.OccurredAtUtc).HasColumnName("occurred_at_utc");
        });
        modelBuilder.Entity<ManagementPlayerEntity>(entity =>
        {
            entity.ToTable("player", "dbo");
            entity.HasKey(user => user.PlayerUuid);

            entity.Property(user => user.PlayerUuid).HasColumnName("player_uuid");
            entity.Property(user => user.Mcid).HasColumnName("mcid").HasMaxLength(100);
            entity.Property(user => user.WebAdmin).HasColumnName("web_admin");
            entity.Property(user => user.IsProfilePublic).HasColumnName("is_profile_public");
            entity.Property(user => user.CreatedAt).HasColumnName("created_at");
            entity.Property(user => user.UpdatedAt).HasColumnName("updated_at");
            entity.Property(user => user.FirstWebLoginAt).HasColumnName("first_web_login_at");
            entity.Property(user => user.LastWebLoginAt).HasColumnName("last_web_login_at");
        });
        modelBuilder.Entity<WebCredentialEntity>(entity =>
        {
            entity.ToTable("web_credential", "dbo");
            entity.HasKey(x => x.PlayerUuid);
            entity.Property(x => x.PlayerUuid).HasColumnName("player_uuid");
            entity.Property(x => x.LoginId).HasColumnName("login_id").HasMaxLength(64);
            entity.Property(x => x.PasswordHash).HasColumnName("password_hash").HasMaxLength(512);
            entity.Property(x => x.Enabled).HasColumnName("enabled");
            entity.Property(x => x.SessionVersion).HasColumnName("session_version").IsConcurrencyToken();
            entity.Property(x => x.CreatedAtUtc).HasColumnName("created_at_utc");
            entity.Property(x => x.UpdatedAtUtc).HasColumnName("updated_at_utc");
            entity.HasIndex(x => x.LoginId).IsUnique().HasFilter("[login_id] IS NOT NULL");
        });
        modelBuilder.Entity<WebCredentialLoginAttemptEntity>(entity =>
        {
            entity.ToTable("web_credential_login_attempt", "dbo");
            entity.HasKey(x => x.LoginId);
            entity.Property(x => x.LoginId).HasColumnName("login_id").HasMaxLength(64);
            entity.Property(x => x.FailedAttempts).HasColumnName("failed_attempts");
            entity.Property(x => x.WindowStartedAtUtc).HasColumnName("window_started_at_utc");
            entity.Property(x => x.LockedUntilUtc).HasColumnName("locked_until_utc");
            entity.Property(x => x.Revision).HasColumnName("revision").IsConcurrencyToken();
        });
        modelBuilder.Entity<WebTrustedBrowserEntity>(entity =>
        {
            entity.ToTable("web_trusted_browser", "dbo");
            entity.HasKey(x => x.TrustedBrowserId);
            entity.Property(x => x.TrustedBrowserId).HasColumnName("trusted_browser_id");
            entity.Property(x => x.PlayerUuid).HasColumnName("player_uuid");
            entity.Property(x => x.SessionVersion).HasColumnName("session_version");
            entity.Property(x => x.TokenHash).HasColumnName("token_hash").HasMaxLength(128);
            entity.Property(x => x.CreatedAtUtc).HasColumnName("created_at_utc");
            entity.Property(x => x.LastUsedAtUtc).HasColumnName("last_used_at_utc");
            entity.Property(x => x.RevokedAtUtc).HasColumnName("revoked_at_utc");
            entity.HasIndex(x => x.TokenHash).IsUnique();
            entity.HasIndex(x => new { x.PlayerUuid, x.SessionVersion });
        });
    }
}
