using AstralRecordApi.Data.Entities;
using Microsoft.EntityFrameworkCore;

namespace AstralRecordApi.Data;

public class AstralRecordDbContext(DbContextOptions<AstralRecordDbContext> options) : DbContext(options)
{
    public DbSet<UserEntity> Users => Set<UserEntity>();
    public DbSet<PlayerSettingEntity> PlayerSettings => Set<PlayerSettingEntity>();
    public DbSet<SkillBindPresetEntity> SkillBindPresets => Set<SkillBindPresetEntity>();
    public DbSet<AccountLearnedSkillEntity> AccountLearnedSkills => Set<AccountLearnedSkillEntity>();
    public DbSet<AccountLearnedSkillSigilEntity> AccountLearnedSkillSigils => Set<AccountLearnedSkillSigilEntity>();
    public DbSet<AccountLearnedSkillOperationEntity> AccountLearnedSkillOperations => Set<AccountLearnedSkillOperationEntity>();
    public DbSet<AccountEntity> Accounts => Set<AccountEntity>();
    public DbSet<AccountDeleteReceiptEntity> AccountDeleteReceipts => Set<AccountDeleteReceiptEntity>();
    public DbSet<AccountClassProgressEntity> AccountClassProgresses => Set<AccountClassProgressEntity>();
    public DbSet<InventoryEntity> Inventories => Set<InventoryEntity>();
    public DbSet<InventoryEntryEntity> InventoryEntries => Set<InventoryEntryEntity>();
    public DbSet<PlayerAdminEditSessionEntity> PlayerAdminEditSessions => Set<PlayerAdminEditSessionEntity>();
    public DbSet<PlayerAdminEditDrainEntity> PlayerAdminEditDrains => Set<PlayerAdminEditDrainEntity>();
    public DbSet<PlayerAdminServerRuntimeEntity> PlayerAdminServerRuntimes => Set<PlayerAdminServerRuntimeEntity>();
    public DbSet<PlayerAdminEditOperationEntity> PlayerAdminEditOperations => Set<PlayerAdminEditOperationEntity>();
    public DbSet<PetInstanceEntity> PetInstances => Set<PetInstanceEntity>();
    public DbSet<AccountPetStateEntity> AccountPetStates => Set<AccountPetStateEntity>();
    public DbSet<PetOperationEntity> PetOperations => Set<PetOperationEntity>();
    public DbSet<EquipmentInstanceEntity> EquipmentInstances => Set<EquipmentInstanceEntity>();
    public DbSet<EquipmentLoadoutEntity> EquipmentLoadouts => Set<EquipmentLoadoutEntity>();
    public DbSet<EquipmentLoadoutSlotEntity> EquipmentLoadoutSlots => Set<EquipmentLoadoutSlotEntity>();
    public DbSet<EquipmentInstanceStatRollEntity> EquipmentInstanceStatRolls => Set<EquipmentInstanceStatRollEntity>();
    public DbSet<EquipmentInstanceEnchantEntity> EquipmentInstanceEnchants => Set<EquipmentInstanceEnchantEntity>();
    public DbSet<EquipmentNexusRegistrationEntity> EquipmentNexusRegistrations => Set<EquipmentNexusRegistrationEntity>();
    public DbSet<EquipmentNexusOperationEntity> EquipmentNexusOperations => Set<EquipmentNexusOperationEntity>();
    public DbSet<EquipmentOrbOperationEntity> EquipmentOrbOperations => Set<EquipmentOrbOperationEntity>();
    public DbSet<EquipmentInstanceRuneEntity> EquipmentInstanceRunes => Set<EquipmentInstanceRuneEntity>();
    public DbSet<PlayerMailStateEntity> PlayerMailStates => Set<PlayerMailStateEntity>();
    public DbSet<PlayerMailDeliveryEntity> PlayerMailDeliveries => Set<PlayerMailDeliveryEntity>();
    public DbSet<AccountMobRecordEntity> AccountMobRecords => Set<AccountMobRecordEntity>();
    public DbSet<AccountDungeonRecordEntity> AccountDungeonRecords => Set<AccountDungeonRecordEntity>();
    public DbSet<AccountSkillTreeStateEntity> AccountSkillTreeStates => Set<AccountSkillTreeStateEntity>();
    public DbSet<AccountSkillTreeUnlockedNodeEntity> AccountSkillTreeUnlockedNodes => Set<AccountSkillTreeUnlockedNodeEntity>();
    public DbSet<AccountWaystoneUnlockEntity> AccountWaystoneUnlocks => Set<AccountWaystoneUnlockEntity>();
    public DbSet<AccountGuideStepProgressEntity> AccountGuideStepProgresses => Set<AccountGuideStepProgressEntity>();
    public DbSet<AccountGuideCompletionRewardEntity> AccountGuideCompletionRewards => Set<AccountGuideCompletionRewardEntity>();
    public DbSet<AccountQuestStateEntity> AccountQuestStates => Set<AccountQuestStateEntity>();
    public DbSet<AccountQuestActiveEntity> AccountQuestActives => Set<AccountQuestActiveEntity>();
    public DbSet<AccountQuestObjectiveProgressEntity> AccountQuestObjectiveProgresses => Set<AccountQuestObjectiveProgressEntity>();
    public DbSet<AccountQuestCompletionEntity> AccountQuestCompletions => Set<AccountQuestCompletionEntity>();
    public DbSet<AccountQuestCooldownEntity> AccountQuestCooldowns => Set<AccountQuestCooldownEntity>();
    public DbSet<LoginBonusClaimEntity> LoginBonusClaims => Set<LoginBonusClaimEntity>();
    public DbSet<MarketAccountStateEntity> MarketAccountStates => Set<MarketAccountStateEntity>();
    public DbSet<MarketListingEntity> MarketListings => Set<MarketListingEntity>();
    public DbSet<MarketListingCreateReceiptEntity> MarketListingCreateReceipts => Set<MarketListingCreateReceiptEntity>();
    public DbSet<MarketListingSourceEntity> MarketListingSources => Set<MarketListingSourceEntity>();
    public DbSet<MarketTransactionEntity> MarketTransactions => Set<MarketTransactionEntity>();
    public DbSet<MarketWebPurchaseEntity> MarketWebPurchases => Set<MarketWebPurchaseEntity>();
    public DbSet<MarketPriceSnapshotEntity> MarketPriceSnapshots => Set<MarketPriceSnapshotEntity>();
    public DbSet<TradeCommitEntity> TradeCommits => Set<TradeCommitEntity>();
    public DbSet<PlayerStateSnapshotEntity> PlayerStateSnapshots => Set<PlayerStateSnapshotEntity>();
    public DbSet<SkillTreeDefinitionGenerationEntity> SkillTreeDefinitionGenerations => Set<SkillTreeDefinitionGenerationEntity>();
    public DbSet<SkillTreeServerRuntimeEntity> SkillTreeServerRuntimes => Set<SkillTreeServerRuntimeEntity>();
    public DbSet<SkillTreeOperationEntity> SkillTreeOperations => Set<SkillTreeOperationEntity>();
    public DbSet<SkillTreeServerPlayerViewEntity> SkillTreeServerPlayerViews => Set<SkillTreeServerPlayerViewEntity>();
    public DbSet<SkillTreeMigrationOperationEntity> SkillTreeMigrationOperations => Set<SkillTreeMigrationOperationEntity>();
    public DbSet<SkillTreeAccountSessionEntity> SkillTreeAccountSessions => Set<SkillTreeAccountSessionEntity>();
    public DbSet<WebLoginChallengeEntity> WebLoginChallenges => Set<WebLoginChallengeEntity>();
    public DbSet<ReleaseNoteEntity> ReleaseNotes => Set<ReleaseNoteEntity>();
    public DbSet<ReleaseNotificationOutboxEntity> ReleaseNotificationOutboxes => Set<ReleaseNotificationOutboxEntity>();

    public DbSet<AccountBenefitsEntity> AccountBenefits => Set<AccountBenefitsEntity>();
    public DbSet<AccountBenefitOperationEntity> AccountBenefitOperations => Set<AccountBenefitOperationEntity>();
    public DbSet<ChannelBoostEntity> ChannelBoosts => Set<ChannelBoostEntity>();
    public DbSet<ChannelBoostOperationEntity> ChannelBoostOperations => Set<ChannelBoostOperationEntity>();
    public DbSet<ChannelBoostEventEntity> ChannelBoostEvents => Set<ChannelBoostEventEntity>();
    public DbSet<ChannelBoostCursorEntity> ChannelBoostCursors => Set<ChannelBoostCursorEntity>();
    public DbSet<AstraldShopPurchaseEntity> AstraldShopPurchases => Set<AstraldShopPurchaseEntity>();
    public DbSet<WebMailCurrencyClaimEntity> WebMailCurrencyClaims => Set<WebMailCurrencyClaimEntity>();

    protected override void OnModelCreating(ModelBuilder modelBuilder)
    {
        modelBuilder.Entity<PlayerAdminEditSessionEntity>(entity =>
        {
            entity.ToTable("player_admin_edit_session", "dbo");
            entity.HasKey(x => x.EditSessionId);
            entity.Property(x => x.EditSessionId).HasColumnName("edit_session_id");
            entity.Property(x => x.UserUuid).HasColumnName("user_uuid");
            entity.Property(x => x.AccountId).HasColumnName("account_id");
            entity.Property(x => x.ActorUserUuid).HasColumnName("actor_user_uuid");
            entity.Property(x => x.Reason).HasColumnName("reason").HasMaxLength(500);
            entity.Property(x => x.Status).HasColumnName("status").HasColumnType("varchar(32)");
            entity.Property(x => x.Revision).HasColumnName("revision");
            entity.Property(x => x.ExpectedServerCount).HasColumnName("expected_server_count");
            entity.Property(x => x.ItemCatalogHash).HasColumnName("item_catalog_hash").HasColumnType("char(64)");
            entity.Property(x => x.ClassCatalogHash).HasColumnName("class_catalog_hash").HasColumnType("char(64)");
            entity.Property(x => x.CreatedAtUtc).HasColumnName("created_at_utc");
            entity.Property(x => x.UpdatedAtUtc).HasColumnName("updated_at_utc");
            entity.Property(x => x.ExpiresAtUtc).HasColumnName("expires_at_utc");
            entity.Property(x => x.CompletedAtUtc).HasColumnName("completed_at_utc");
            entity.HasIndex(x => x.UserUuid).IsUnique()
                .HasFilter("[status] IN ('DRAINING','READY','APPLYING','RECOVERY_REQUIRED')")
                .HasDatabaseName("UX_player_admin_edit_session_active_user");
        });
        modelBuilder.Entity<PlayerAdminEditDrainEntity>(entity =>
        {
            entity.ToTable("player_admin_edit_drain", "dbo");
            entity.HasKey(x => new { x.EditSessionId, x.ServerId });
            entity.Property(x => x.EditSessionId).HasColumnName("edit_session_id");
            entity.Property(x => x.ServerId).HasColumnName("server_id").HasMaxLength(64);
            entity.Property(x => x.ServerSessionId).HasColumnName("server_session_id");
            entity.Property(x => x.Saved).HasColumnName("saved");
            entity.Property(x => x.Offline).HasColumnName("offline");
            entity.Property(x => x.AckId).HasColumnName("ack_id");
            entity.Property(x => x.AcknowledgedAtUtc).HasColumnName("acknowledged_at_utc");
        });
        modelBuilder.Entity<PlayerAdminServerRuntimeEntity>(entity =>
        {
            entity.ToTable("player_admin_server_runtime", "dbo");
            entity.HasKey(x => x.ServerId);
            entity.Property(x => x.ServerId).HasColumnName("server_id").HasMaxLength(64);
            entity.Property(x => x.ServerSessionId).HasColumnName("server_session_id");
            entity.Property(x => x.Role).HasColumnName("role").HasColumnType("varchar(16)");
            entity.Property(x => x.Enabled).HasColumnName("enabled");
            entity.Property(x => x.ItemCatalogHash).HasColumnName("item_catalog_hash").HasColumnType("char(64)");
            entity.Property(x => x.ClassCatalogHash).HasColumnName("class_catalog_hash").HasColumnType("char(64)");
            entity.Property(x => x.RegisteredAtUtc).HasColumnName("registered_at_utc");
            entity.Property(x => x.LastSeenUtc).HasColumnName("last_seen_utc");
        });
        modelBuilder.Entity<PlayerAdminEditOperationEntity>(entity =>
        {
            entity.ToTable("player_admin_edit_operation", "dbo");
            entity.HasKey(x => x.OperationId);
            entity.Property(x => x.OperationId).HasColumnName("operation_id");
            entity.Property(x => x.EditSessionId).HasColumnName("edit_session_id");
            entity.Property(x => x.RequestHash).HasColumnName("request_hash").HasColumnType("char(64)");
            entity.Property(x => x.Action).HasColumnName("action").HasColumnType("varchar(16)");
            entity.Property(x => x.ResponseJson).HasColumnName("response_json");
            entity.Property(x => x.BeforeJson).HasColumnName("before_json");
            entity.Property(x => x.AfterJson).HasColumnName("after_json");
            entity.Property(x => x.CreatedAtUtc).HasColumnName("created_at_utc");
            entity.Property(x => x.AuditProjectedAtUtc).HasColumnName("audit_projected_at_utc");
        });
        PetMapping.Configure(modelBuilder);
        modelBuilder.Entity<WebMailCurrencyClaimEntity>(entity =>
        {
            entity.ToTable("web_mail_currency_claim", "dbo");
            entity.HasKey(x => x.OperationId);
            entity.Property(x => x.OperationId).HasColumnName("operation_id");
            entity.Property(x => x.ActorUserUuid).HasColumnName("actor_user_uuid");
            entity.Property(x => x.AccountId).HasColumnName("account_id");
            entity.Property(x => x.MailId).HasColumnName("mail_id").HasMaxLength(200);
            entity.Property(x => x.RequestHash).HasColumnName("request_hash").HasMaxLength(64);
            entity.Property(x => x.CurrencyRewardsJson).HasColumnName("currency_rewards_json");
            entity.Property(x => x.HasNonCurrencyRewards).HasColumnName("has_non_currency_rewards");
            entity.Property(x => x.Status).HasColumnName("status").HasMaxLength(16);
            entity.Property(x => x.Reason).HasColumnName("reason").HasMaxLength(100);
            entity.Property(x => x.ResponseJson).HasColumnName("response_json");
            entity.Property(x => x.CreatedAt).HasColumnName("created_at").HasPrecision(3);
            entity.Property(x => x.UpdatedAt).HasColumnName("updated_at").HasPrecision(3);
            entity.HasIndex(x => new { x.AccountId, x.MailId }).IsUnique().HasFilter("[status] <> 'REJECTED'");
            entity.HasIndex(x => new { x.AccountId, x.Status, x.CreatedAt });
        });
        modelBuilder.Entity<AstraldShopPurchaseEntity>(entity =>
        {
            entity.ToTable("astrald_shop_purchase", "dbo");
            entity.HasKey(x => x.OperationId);
            entity.Property(x => x.OperationId).HasColumnName("operation_id");
            entity.Property(x => x.ActorUserUuid).HasColumnName("actor_user_uuid");
            entity.Property(x => x.AccountId).HasColumnName("account_id");
            entity.Property(x => x.ItemId).HasColumnName("item_id").HasMaxLength(64);
            entity.Property(x => x.ChannelId).HasColumnName("channel_id").HasMaxLength(64);
            entity.Property(x => x.RequestHash).HasColumnName("request_hash").HasMaxLength(64);
            entity.Property(x => x.PricePaidAstrald).HasColumnName("price_paid_astrald");
            entity.Property(x => x.EffectType).HasColumnName("effect_type").HasMaxLength(64);
            entity.Property(x => x.EffectValue).HasColumnName("effect_value");
            entity.Property(x => x.DurationSeconds).HasColumnName("duration_seconds");
            entity.Property(x => x.Status).HasColumnName("status").HasMaxLength(16);
            entity.Property(x => x.Reason).HasColumnName("reason").HasMaxLength(100);
            entity.Property(x => x.ResponseJson).HasColumnName("response_json");
            entity.Property(x => x.CreatedAt).HasColumnName("created_at").HasPrecision(3);
            entity.Property(x => x.UpdatedAt).HasColumnName("updated_at").HasPrecision(3);
            entity.HasIndex(x => new { x.AccountId, x.Status, x.CreatedAt });
        });
        modelBuilder.Entity<ChannelBoostCursorEntity>(entity =>
        {
            entity.ToTable("channel_boost_cursor", "dbo");
            entity.HasKey(x => x.Id);
            entity.Property(x => x.Id).HasColumnName("id").ValueGeneratedNever();
            entity.Property(x => x.LastEventCursor).HasColumnName("last_event_cursor");
        });
        modelBuilder.Entity<ChannelBoostEntity>(entity =>
        {
            entity.ToTable("channel_boost", "dbo");
            entity.HasKey(x => x.ChannelId);
            entity.Property(x => x.ChannelId).HasColumnName("channel_id").HasMaxLength(64);
            entity.Property(x => x.ExpMultiplier).HasColumnName("exp_multiplier");
            entity.Property(x => x.ExpExpiresAt).HasColumnName("exp_expires_at").HasPrecision(3);
            entity.Property(x => x.ExpOperationId).HasColumnName("exp_operation_id");
            entity.Property(x => x.ExpActivatorName).HasColumnName("exp_activator_name").HasMaxLength(100);
            entity.Property(x => x.DropMultiplier).HasColumnName("drop_multiplier");
            entity.Property(x => x.DropExpiresAt).HasColumnName("drop_expires_at").HasPrecision(3);
            entity.Property(x => x.DropOperationId).HasColumnName("drop_operation_id");
            entity.Property(x => x.DropActivatorName).HasColumnName("drop_activator_name").HasMaxLength(100);
        });
        modelBuilder.Entity<ChannelBoostOperationEntity>(entity =>
        {
            entity.ToTable("channel_boost_operation", "dbo");
            entity.HasKey(x => x.OperationId);
            entity.Property(x => x.OperationId).HasColumnName("operation_id");
            entity.Property(x => x.AccountId).HasColumnName("account_id");
            entity.Property(x => x.ChannelId).HasColumnName("channel_id").HasMaxLength(64);
            entity.Property(x => x.InventoryEntryId).HasColumnName("inventory_entry_id");
            entity.Property(x => x.RequestHash).HasColumnName("request_hash").HasMaxLength(64);
            entity.Property(x => x.Status).HasColumnName("status").HasMaxLength(16);
            entity.Property(x => x.Reason).HasColumnName("reason").HasMaxLength(100);
            entity.Property(x => x.BoostKind).HasColumnName("boost_kind").HasMaxLength(16);
            entity.Property(x => x.Multiplier).HasColumnName("multiplier");
            entity.Property(x => x.ExpiresAt).HasColumnName("expires_at").HasPrecision(3);
            entity.Property(x => x.EventCursor).HasColumnName("event_cursor");
            entity.Property(x => x.CreatedAt).HasColumnName("created_at").HasPrecision(3);
        });
        modelBuilder.Entity<ChannelBoostEventEntity>(entity =>
        {
            entity.ToTable("channel_boost_event", "dbo");
            entity.HasKey(x => x.EventCursor);
            entity.Property(x => x.EventCursor).HasColumnName("event_cursor").ValueGeneratedNever();
            entity.Property(x => x.OperationId).HasColumnName("operation_id");
            entity.Property(x => x.AccountId).HasColumnName("account_id");
            entity.Property(x => x.ChannelId).HasColumnName("channel_id").HasMaxLength(64);
            entity.Property(x => x.VipTier).HasColumnName("vip_tier").HasMaxLength(16);
            entity.Property(x => x.AccountName).HasColumnName("account_name").HasMaxLength(100);
            entity.Property(x => x.BoostKind).HasColumnName("boost_kind").HasMaxLength(16);
            entity.Property(x => x.Multiplier).HasColumnName("multiplier");
            entity.Property(x => x.ExpiresAt).HasColumnName("expires_at").HasPrecision(3);
            entity.Property(x => x.CreatedAt).HasColumnName("created_at").HasPrecision(3);
            entity.HasIndex(x => x.OperationId).IsUnique();
        });
        modelBuilder.Entity<MarketWebPurchaseEntity>(entity =>
        {
            entity.ToTable("market_web_purchase", "dbo");
            entity.HasKey(x => x.OperationId).HasName("PK_market_web_purchase");
            entity.Property(x => x.OperationId).HasColumnName("operation_id");
            entity.Property(x => x.ActorUserUuid).HasColumnName("actor_user_uuid");
            entity.Property(x => x.BuyerAccountId).HasColumnName("buyer_account_id");
            entity.Property(x => x.ListingId).HasColumnName("listing_id");
            entity.Property(x => x.Quantity).HasColumnName("quantity");
            entity.Property(x => x.Status).HasColumnName("status").HasMaxLength(16);
            entity.Property(x => x.TransactionId).HasColumnName("transaction_id");
            entity.Property(x => x.ErrorCode).HasColumnName("error_code").HasMaxLength(100);
            entity.Property(x => x.CreatedAt).HasColumnName("created_at").HasPrecision(3);
            entity.Property(x => x.UpdatedAt).HasColumnName("updated_at").HasPrecision(3);
            entity.HasIndex(x => new { x.BuyerAccountId, x.Status, x.CreatedAt })
                .HasDatabaseName("IX_market_web_purchase_account_status");
        });
        modelBuilder.Entity<AccountBenefitsEntity>(entity =>
        {
            entity.ToTable("account_benefits", "dbo");
            entity.HasKey(x => x.AccountId);
            entity.Property(x => x.AccountId).HasColumnName("account_id");
            entity.Property(x => x.InstancePriorityUses).HasColumnName("instance_priority_uses");
            entity.Property(x => x.DonerExpiresAt).HasColumnName("doner_expires_at").HasPrecision(3);
            entity.Property(x => x.AstralderExpiresAt).HasColumnName("astralder_expires_at").HasPrecision(3);
            entity.Property(x => x.AstralderDailyCreditsRemaining).HasColumnName("astralder_daily_credits_remaining");
            entity.Property(x => x.LastDailyClaimDate).HasColumnName("last_daily_claim_date");
            entity.HasOne<AccountEntity>().WithMany().HasForeignKey(x => x.AccountId).OnDelete(DeleteBehavior.Restrict);
        });
        modelBuilder.Entity<AccountBenefitOperationEntity>(entity =>
        {
            entity.ToTable("account_benefit_operation", "dbo");
            entity.HasKey(x => x.OperationId);
            entity.Property(x => x.OperationId).HasColumnName("operation_id");
            entity.Property(x => x.AccountId).HasColumnName("account_id");
            entity.Property(x => x.Kind).HasColumnName("kind").HasMaxLength(16);
            entity.Property(x => x.RequestHash).HasColumnName("request_hash").HasMaxLength(64);
            entity.Property(x => x.Status).HasColumnName("status").HasMaxLength(16);
            entity.Property(x => x.Reason).HasColumnName("reason").HasMaxLength(100);
            entity.Property(x => x.InventoryEntryId).HasColumnName("inventory_entry_id");
            entity.Property(x => x.AwardedPriorityUses).HasColumnName("awarded_priority_uses");
            entity.Property(x => x.Refunded).HasColumnName("refunded");
            entity.Property(x => x.CreatedAtUtc).HasColumnName("created_at_utc").HasPrecision(3);
            entity.HasOne<AccountEntity>().WithMany().HasForeignKey(x => x.AccountId).OnDelete(DeleteBehavior.Restrict);
        });
        modelBuilder.Entity<SkillTreeAccountSessionEntity>(entity =>
        {
            entity.ToTable("skilltree_account_session", "dbo");
            entity.HasKey(x => x.AccountSessionId).HasName("PK_skilltree_account_session");
            entity.Property(x => x.AccountSessionId).HasColumnName("account_session_id");
            entity.Property(x => x.AccountId).HasColumnName("account_id");
            entity.Property(x => x.ServerId).HasColumnName("server_id").HasMaxLength(64);
            entity.Property(x => x.ServerSessionId).HasColumnName("server_session_id");
            entity.Property(x => x.LeaseTokenHash).HasColumnName("lease_token_hash").HasMaxLength(64);
            entity.Property(x => x.DefinitionGenerationId).HasColumnName("definition_generation_id").HasMaxLength(64);
            entity.Property(x => x.CreatedAtUtc).HasColumnName("created_at_utc").HasPrecision(3);
            entity.Property(x => x.ExpiresAtUtc).HasColumnName("expires_at_utc").HasPrecision(3);
            entity.Property(x => x.Closed).HasColumnName("closed");
            entity.Property(x => x.ViewSequence).HasColumnName("view_sequence");
            entity.HasIndex(x => x.AccountId).IsUnique().HasFilter("[closed] = 0").HasDatabaseName("UX_skilltree_account_session_active");
            entity.HasOne<AccountEntity>().WithMany().HasForeignKey(x => x.AccountId).OnDelete(DeleteBehavior.Cascade);
        });
        modelBuilder.Entity<SkillTreeDefinitionGenerationEntity>(entity =>
        {
            entity.ToTable("skilltree_definition_generation", "dbo");
            entity.HasKey(x => x.DefinitionGenerationId);
            entity.Property(x => x.DefinitionGenerationId).HasColumnName("definition_generation_id").HasMaxLength(64);
            entity.Property(x => x.CanonicalSnapshotJson).HasColumnName("canonical_snapshot_json");
            entity.Property(x => x.CreatedAtUtc).HasColumnName("created_at_utc");
            entity.Property(x => x.PatchVersion).HasColumnName("patch_version");
            entity.Property(x => x.IntroducedAfterPatchVersion).HasColumnName("introduced_after_patch_version");
            entity.HasIndex(x => x.PatchVersion).IsUnique().HasFilter("[patch_version] > 0")
                .HasDatabaseName("UX_skilltree_definition_generation_patch");
        });
        modelBuilder.Entity<SkillTreeServerRuntimeEntity>(entity =>
        {
            entity.Property(x => x.PublicationRevision).HasColumnName("publication_revision");
            entity.ToTable("skilltree_server_runtime", "dbo");
            entity.HasKey(x => x.ServerId);
            entity.Property(x => x.ServerId).HasColumnName("server_id").HasMaxLength(64);
            entity.Property(x => x.ServerSessionId).HasColumnName("server_session_id");
            entity.Property(x => x.ServerStartedAtUtc).HasColumnName("server_started_at_utc");
            entity.Property(x => x.PluginVersion).HasColumnName("plugin_version").HasMaxLength(100);
            entity.Property(x => x.CompatibilityVersion).HasColumnName("compatibility_version").HasMaxLength(100);
            entity.Property(x => x.DefinitionGenerationId).HasColumnName("definition_generation_id").HasMaxLength(64);
            entity.Property(x => x.Ready).HasColumnName("ready");
            entity.Property(x => x.WebServerBoostReady).HasColumnName("web_server_boost_ready");
            entity.Property(x => x.LastSeenUtc).HasColumnName("last_seen_utc");
            entity.HasOne<SkillTreeDefinitionGenerationEntity>().WithMany().HasForeignKey(x => x.DefinitionGenerationId).OnDelete(DeleteBehavior.Restrict);
        });
        modelBuilder.Entity<SkillTreeOperationEntity>(entity =>
        {
            entity.Property(x => x.ClaimedAccountSessionId).HasColumnName("claimed_account_session_id");
            entity.Property(x => x.ChangesJson).HasColumnName("changes_json");
            entity.ToTable("skilltree_operation", "dbo");
            entity.HasKey(x => x.OperationId);
            entity.Property(x => x.OperationId).HasColumnName("operation_id");
            entity.Property(x => x.AccountId).HasColumnName("account_id");
            entity.Property(x => x.ActorUserId).HasColumnName("actor_user_id");
            entity.Property(x => x.RequestHash).HasColumnName("request_hash").HasMaxLength(64);
            entity.Property(x => x.TargetServerId).HasColumnName("target_server_id").HasMaxLength(64);
            entity.Property(x => x.ExpectedDefinitionGenerationId).HasColumnName("expected_definition_generation_id").HasMaxLength(64);
            entity.Property(x => x.ExpectedPlayerStateVersion).HasColumnName("expected_player_state_version");
            entity.Property(x => x.ExpectedEvaluationFingerprint).HasColumnName("expected_evaluation_fingerprint").HasMaxLength(64);
            entity.Property(x => x.Action).HasColumnName("action").HasMaxLength(16);
            entity.Property(x => x.NodeId).HasColumnName("node_id").HasMaxLength(200);
            entity.Property(x => x.SourceClassId).HasColumnName("source_class_id").HasMaxLength(100);
            entity.Property(x => x.SelectedStatus).HasColumnName("selected_status").HasMaxLength(64);
            entity.Property(x => x.Status).HasColumnName("status").HasMaxLength(32);
            entity.Property(x => x.Reason).HasColumnName("reason").HasMaxLength(500);
            entity.Property(x => x.ClaimedServerSessionId).HasColumnName("claimed_server_session_id");
            entity.Property(x => x.LeaseTokenHash).HasColumnName("lease_token_hash").HasMaxLength(64);
            entity.Property(x => x.LeaseExpiresAtUtc).HasColumnName("lease_expires_at_utc");
            entity.Property(x => x.CreatedAtUtc).HasColumnName("created_at_utc");
            entity.Property(x => x.ExpiresAtUtc).HasColumnName("expires_at_utc");
            entity.Property(x => x.CompletedAtUtc).HasColumnName("completed_at_utc");
            entity.HasIndex(x => new { x.AccountId, x.Status }).HasDatabaseName("IX_skilltree_operation_account_status");
            entity.HasIndex(x => new { x.TargetServerId, x.Status }).HasDatabaseName("IX_skilltree_operation_server_status");
            entity.HasOne<AccountEntity>().WithMany().HasForeignKey(x => x.AccountId).OnDelete(DeleteBehavior.Restrict);
        });
        modelBuilder.Entity<SkillTreeServerPlayerViewEntity>(entity =>
        {
            entity.Property(x => x.AccountSessionId).HasColumnName("account_session_id");
            entity.ToTable("skilltree_server_player_view", "dbo");
            entity.HasKey(x => new { x.ServerId, x.AccountId });
            entity.Property(x => x.ServerId).HasColumnName("server_id").HasMaxLength(64);
            entity.Property(x => x.AccountId).HasColumnName("account_id");
            entity.Property(x => x.ServerSessionId).HasColumnName("server_session_id");
            entity.Property(x => x.DefinitionGenerationId).HasColumnName("definition_generation_id").HasMaxLength(64);
            entity.Property(x => x.PlayerStateVersion).HasColumnName("player_state_version");
            entity.Property(x => x.EvaluationFingerprint).HasColumnName("evaluation_fingerprint").HasMaxLength(64);
            entity.Property(x => x.EditEligible).HasColumnName("edit_eligible");
            entity.Property(x => x.OfflineConfirmed).HasColumnName("offline_confirmed");
            entity.Property(x => x.ViewJson).HasColumnName("view_json");
            entity.Property(x => x.LastSeenUtc).HasColumnName("last_seen_utc");
            entity.HasOne<AccountEntity>().WithMany().HasForeignKey(x => x.AccountId).OnDelete(DeleteBehavior.Cascade);
            entity.HasOne<SkillTreeDefinitionGenerationEntity>().WithMany().HasForeignKey(x => x.DefinitionGenerationId).OnDelete(DeleteBehavior.Restrict);
        });
        modelBuilder.Entity<SkillTreeMigrationOperationEntity>(entity =>
        {
            entity.Property(x => x.ResultJson).HasColumnName("result_json");
            entity.ToTable("skilltree_migration_operation", "dbo"); entity.HasKey(x => x.OperationId);
            entity.Property(x => x.OperationId).HasColumnName("operation_id"); entity.Property(x => x.AccountId).HasColumnName("account_id");
            entity.Property(x => x.RequestHash).HasColumnName("request_hash").HasMaxLength(64); entity.Property(x => x.ExpectedStateVersion).HasColumnName("expected_state_version");
            entity.Property(x => x.FromGenerationId).HasColumnName("from_generation_id").HasMaxLength(64); entity.Property(x => x.ToGenerationId).HasColumnName("to_generation_id").HasMaxLength(64);
            entity.Property(x => x.BaselineNodeIdsJson).HasColumnName("baseline_node_ids_json"); entity.Property(x => x.RemovedNodeIdsJson).HasColumnName("removed_node_ids_json"); entity.Property(x => x.Status).HasColumnName("status").HasMaxLength(32); entity.Property(x => x.CompletedAtUtc).HasColumnName("completed_at_utc");
        });
        modelBuilder.Entity<UserEntity>(entity =>
        {
            entity.ToTable("user", "dbo");
            entity.HasKey(user => user.Uuid);

            entity.Property(user => user.Uuid).HasColumnName("uuid");
            entity.Property(user => user.Mcid).HasColumnName("mcid");
            entity.Property(user => user.JoinDate).HasColumnName("join_date");
            entity.Property(user => user.LastJoinDate).HasColumnName("last_join_date");
            entity.Property(user => user.GlobalIp).HasColumnName("global_ip");
            entity.Property(user => user.AccountId).HasColumnName("account_id");
            entity.Property(user => user.BanIndefinite).HasColumnName("ban_indefinite");
            entity.Property(user => user.BanDate).HasColumnName("ban_date");
            entity.Property(user => user.KickIp).HasColumnName("kick_ip");
            entity.Property(user => user.Permission).HasColumnName("permission");
            entity.Property(user => user.CreatedAt).HasColumnName("created_at");
            entity.Property(user => user.UpdatedAt).HasColumnName("updated_at");
            entity.Property(user => user.CreatedBy).HasColumnName("created_by");
            entity.Property(user => user.UpdatedBy).HasColumnName("updated_by");
            entity.Property(user => user.IsDeleted).HasColumnName("is_deleted");
        });

        modelBuilder.Entity<AccountEntity>(entity =>
        {
            entity.ToTable("account", "dbo");
            entity.HasKey(account => account.Uuid);

            entity.Property(account => account.Uuid).HasColumnName("uuid");
            entity.Property(account => account.UserId).HasColumnName("user_id");
            entity.Property(account => account.AccountName).HasColumnName("account_name");
            entity.Property(account => account.SlotIndex).HasColumnName("slot_index");
            entity.Property(account => account.IsActive).HasColumnName("is_active");
            entity.Property(account => account.Mode).HasColumnName("mode");
            entity.Property(account => account.MenuShortcutsJson).HasColumnName("menu_shortcuts_json");
            entity.Property(account => account.Level).HasColumnName("level");
            entity.Property(account => account.TotalExperience).HasColumnName("total_experience");
            entity.Property(account => account.PlayTimeSeconds).HasColumnName("play_time_seconds").HasDefaultValue(0L);
            entity.Property(account => account.SelectedHotbarSlot).HasColumnName("selected_hotbar_slot").HasDefaultValue(0);
            entity.Property(account => account.ViewYaw).HasColumnName("view_yaw").HasDefaultValue(0f);
            entity.Property(account => account.ViewPitch).HasColumnName("view_pitch").HasDefaultValue(0f);
            entity.Property(account => account.ControlsVersion).HasColumnName("controls_version").HasDefaultValue(0);
            entity.Property(account => account.HighestLevel).HasColumnName("highest_level");
            entity.Property(account => account.RebirthOriginalLevel).HasColumnName("rebirth_original_level");
            entity.Property(account => account.RebirthExperienceRemainder)
                .HasColumnName("rebirth_experience_remainder")
                .HasConversion<short>();
            entity.Property(account => account.ClassId).HasColumnName("class_id").HasMaxLength(100);
            entity.Property(account => account.ClassLevel).HasColumnName("class_level");
            entity.Property(account => account.ClassExperience).HasColumnName("class_experience");
            entity.Property(account => account.ProgressVersion).HasColumnName("progress_version");
            entity.Property(account => account.CreatedAt).HasColumnName("created_at");
            entity.Property(account => account.UpdatedAt).HasColumnName("updated_at");
            entity.Property(account => account.CreatedBy).HasColumnName("created_by");
            entity.Property(account => account.UpdatedBy).HasColumnName("updated_by");
            entity.Property(account => account.IsDeleted).HasColumnName("is_deleted");
        });

        modelBuilder.Entity<AccountDeleteReceiptEntity>(entity =>
        {
            entity.ToTable("account_delete_receipt", "dbo");
            entity.HasKey(receipt => receipt.DeletedAccountId);

            entity.Property(receipt => receipt.DeletedAccountId).HasColumnName("deleted_account_id");
            entity.Property(receipt => receipt.UserId).HasColumnName("user_id");
            entity.Property(receipt => receipt.DeletedSlotIndex).HasColumnName("deleted_slot_index");
            entity.Property(receipt => receipt.SelectedAccountId).HasColumnName("selected_account_id");
            entity.Property(receipt => receipt.CreatedReplacement).HasColumnName("created_replacement");
            entity.Property(receipt => receipt.DeletedBy).HasColumnName("deleted_by");
            entity.Property(receipt => receipt.CompletedAt).HasColumnName("completed_at");
            entity.HasOne<AccountEntity>()
                .WithMany()
                .HasForeignKey(receipt => receipt.DeletedAccountId)
                .OnDelete(DeleteBehavior.NoAction);
            entity.HasOne<UserEntity>()
                .WithMany()
                .HasForeignKey(receipt => receipt.UserId)
                .OnDelete(DeleteBehavior.NoAction);
            entity.HasOne<AccountEntity>()
                .WithMany()
                .HasForeignKey(receipt => receipt.SelectedAccountId)
                .OnDelete(DeleteBehavior.NoAction);
            entity.HasIndex(receipt => new { receipt.UserId, receipt.CompletedAt })
                .HasDatabaseName("IX_account_delete_receipt_user_completed");
        });

        modelBuilder.Entity<AccountClassProgressEntity>(entity =>
        {
            entity.ToTable("account_class_progress", "dbo");
            entity.HasKey(progress => new { progress.AccountId, progress.ClassId });

            entity.Property(progress => progress.AccountId).HasColumnName("account_id");
            entity.Property(progress => progress.ClassId).HasColumnName("class_id").HasMaxLength(100);
            entity.Property(progress => progress.Level).HasColumnName("level");
            entity.Property(progress => progress.Experience).HasColumnName("experience");
            entity.Property(progress => progress.UpdatedAt).HasColumnName("updated_at");
            entity.Property(progress => progress.UpdatedBy).HasColumnName("updated_by");
            entity.HasOne(progress => progress.Account)
                .WithMany(account => account.ClassProgresses)
                .HasForeignKey(progress => progress.AccountId)
                .OnDelete(DeleteBehavior.NoAction);
            entity.HasIndex(progress => progress.ClassId)
                .HasDatabaseName("IX_account_class_progress_class_id");
        });

        modelBuilder.Entity<WebLoginChallengeEntity>(entity =>
        {
            entity.ToTable("web_login_challenge", "dbo");
            entity.HasKey(challenge => challenge.ChallengeId);

            entity.Property(challenge => challenge.ChallengeId).HasColumnName("challenge_id");
            entity.Property(challenge => challenge.UserId).HasColumnName("user_id");
            entity.Property(challenge => challenge.LoginCodeHash).HasColumnName("login_code_hash").HasMaxLength(256);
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

        modelBuilder.Entity<PlayerSettingEntity>(entity =>
        {
            entity.ToTable("user_setting", "dbo");
            entity.HasKey(setting => setting.UserSettingId);

            entity.Property(setting => setting.UserSettingId).HasColumnName("user_setting_id");
            entity.Property(setting => setting.UserId).HasColumnName("user_id");
            entity.Property(setting => setting.SettingKey).HasColumnName("setting_key");
            entity.Property(setting => setting.SettingValueJson).HasColumnName("setting_value_json");
            entity.Property(setting => setting.Version).HasColumnName("version");
            entity.Property(setting => setting.CreatedAt).HasColumnName("created_at");
            entity.Property(setting => setting.UpdatedAt).HasColumnName("updated_at");
            entity.Property(setting => setting.CreatedBy).HasColumnName("created_by");
            entity.Property(setting => setting.UpdatedBy).HasColumnName("updated_by");
            entity.Property(setting => setting.IsDeleted).HasColumnName("is_deleted");
        });

        modelBuilder.Entity<PlayerMailStateEntity>(entity =>
        {
            entity.ToTable("player_mail_state", "dbo");
            entity.HasKey(mail => mail.PlayerMailStateId);

            entity.Property(mail => mail.PlayerMailStateId).HasColumnName("player_mail_state_id");
            entity.Property(mail => mail.AccountId).HasColumnName("account_id");
            entity.Property(mail => mail.MailId).HasColumnName("mail_id");
            entity.Property(mail => mail.IsRead).HasColumnName("is_read");
            entity.Property(mail => mail.ReadAt).HasColumnName("read_at");
            entity.Property(mail => mail.Version).HasColumnName("version");
            entity.Property(mail => mail.CreatedAt).HasColumnName("created_at");
            entity.Property(mail => mail.UpdatedAt).HasColumnName("updated_at");
            entity.Property(mail => mail.CreatedBy).HasColumnName("created_by");
            entity.Property(mail => mail.UpdatedBy).HasColumnName("updated_by");
            entity.Property(mail => mail.IsDeleted).HasColumnName("is_deleted");
            entity.Property(mail => mail.DeletedAt).HasColumnName("deleted_at");
            entity.HasIndex(mail => new { mail.AccountId, mail.MailId })
                .IsUnique()
                .HasDatabaseName("UX_player_mail_state_account_mail");
        });

        modelBuilder.Entity<PlayerMailDeliveryEntity>(entity =>
        {
            entity.ToTable("player_mail_delivery", "dbo");
            entity.HasKey(mail => mail.PlayerMailDeliveryId);
            entity.Property(mail => mail.PlayerMailDeliveryId).HasColumnName("player_mail_delivery_id");
            entity.Property(mail => mail.AccountId).HasColumnName("account_id");
            entity.Property(mail => mail.MailId).HasColumnName("mail_id").HasMaxLength(128);
            entity.Property(mail => mail.PayloadJson).HasColumnName("payload_json");
            entity.Property(mail => mail.Version).HasColumnName("version");
            entity.Property(mail => mail.CreatedAt).HasColumnName("created_at");
            entity.Property(mail => mail.UpdatedAt).HasColumnName("updated_at");
            entity.Property(mail => mail.CreatedBy).HasColumnName("created_by");
            entity.Property(mail => mail.UpdatedBy).HasColumnName("updated_by");
            entity.Property(mail => mail.IsDeleted).HasColumnName("is_deleted");
            entity.HasIndex(mail => new { mail.AccountId, mail.MailId })
                .IsUnique()
                .HasDatabaseName("UX_player_mail_delivery_account_mail");
        });

        modelBuilder.Entity<AccountMobRecordEntity>(entity =>
        {
            entity.ToTable("account_mob_record", "dbo");
            entity.HasKey(record => record.AccountMobRecordId);

            entity.Property(record => record.AccountMobRecordId).HasColumnName("account_mob_record_id");
            entity.Property(record => record.AccountId).HasColumnName("account_id");
            entity.Property(record => record.MobId).HasColumnName("mob_id");
            entity.Property(record => record.MobCategory).HasColumnName("mob_category");
            entity.Property(record => record.DefeatCount).HasColumnName("defeat_count");
            entity.Property(record => record.FirstDefeatedAt).HasColumnName("first_defeated_at");
            entity.Property(record => record.LastDefeatedAt).HasColumnName("last_defeated_at");
            entity.Property(record => record.CreatedAt).HasColumnName("created_at");
            entity.Property(record => record.UpdatedAt).HasColumnName("updated_at");
            entity.Property(record => record.CreatedBy).HasColumnName("created_by");
            entity.Property(record => record.UpdatedBy).HasColumnName("updated_by");
            entity.Property(record => record.IsDeleted).HasColumnName("is_deleted");
            entity.HasIndex(record => new { record.AccountId, record.MobId })
                .IsUnique()
                .HasDatabaseName("UX_account_mob_record_account_mob");
            entity.HasIndex(record => new { record.AccountId, record.MobCategory, record.LastDefeatedAt })
                .HasDatabaseName("IX_account_mob_record_account_category_last_defeated");
        });

        modelBuilder.Entity<AccountDungeonRecordEntity>(entity =>
        {
            entity.ToTable("account_dungeon_record", "dbo");
            entity.HasKey(record => record.AccountDungeonRecordId);

            entity.Property(record => record.AccountDungeonRecordId).HasColumnName("account_dungeon_record_id");
            entity.Property(record => record.AccountId).HasColumnName("account_id");
            entity.Property(record => record.DungeonId).HasColumnName("dungeon_id").HasMaxLength(100);
            entity.Property(record => record.ClearCount).HasColumnName("clear_count");
            entity.Property(record => record.FirstClearedAt).HasColumnName("first_cleared_at");
            entity.Property(record => record.LastClearedAt).HasColumnName("last_cleared_at");
            entity.Property(record => record.CreatedAt).HasColumnName("created_at");
            entity.Property(record => record.UpdatedAt).HasColumnName("updated_at");
            entity.Property(record => record.CreatedBy).HasColumnName("created_by");
            entity.Property(record => record.UpdatedBy).HasColumnName("updated_by");
            entity.Property(record => record.IsDeleted).HasColumnName("is_deleted");
            entity.HasOne<AccountEntity>()
                .WithMany()
                .HasForeignKey(record => record.AccountId)
                .OnDelete(DeleteBehavior.Cascade);
            entity.HasIndex(record => new { record.AccountId, record.DungeonId })
                .IsUnique()
                .HasDatabaseName("UX_account_dungeon_record_account_dungeon");
            entity.HasIndex(record => new { record.AccountId, record.LastClearedAt })
                .HasDatabaseName("IX_account_dungeon_record_account_last_cleared");
            entity.HasIndex(record => record.IsDeleted)
                .HasDatabaseName("IX_account_dungeon_record_is_deleted");
        });

        modelBuilder.Entity<AccountSkillTreeStateEntity>(entity =>
        {
            entity.ToTable("account_skilltree_state", "dbo");
            entity.HasKey(state => state.AccountSkillTreeStateId);

            entity.Property(state => state.AccountSkillTreeStateId).HasColumnName("account_skilltree_state_id");
            entity.Property(state => state.AccountId).HasColumnName("account_id");
            entity.Property(state => state.Version).HasColumnName("version");
            entity.Property(state => state.DefinitionGenerationId).HasColumnName("definition_generation_id").HasMaxLength(64);
            entity.Property(state => state.CreatedAt).HasColumnName("created_at");
            entity.Property(state => state.UpdatedAt).HasColumnName("updated_at");
            entity.Property(state => state.CreatedBy).HasColumnName("created_by");
            entity.Property(state => state.UpdatedBy).HasColumnName("updated_by");
            entity.Property(state => state.IsDeleted).HasColumnName("is_deleted");
            entity.HasIndex(state => state.AccountId)
                .IsUnique()
                .HasDatabaseName("UX_account_skilltree_state_account");
            entity.HasMany(state => state.UnlockedNodes)
                .WithOne(node => node.State)
                .HasForeignKey(node => node.AccountSkillTreeStateId)
                .OnDelete(DeleteBehavior.Cascade);
        });

        modelBuilder.Entity<AccountSkillTreeUnlockedNodeEntity>(entity =>
        {
            entity.ToTable("account_skilltree_unlocked_node", "dbo");
            entity.HasKey(node => node.AccountSkillTreeUnlockedNodeId);

            entity.Property(node => node.AccountSkillTreeUnlockedNodeId).HasColumnName("account_skilltree_unlocked_node_id");
            entity.Property(node => node.AccountSkillTreeStateId).HasColumnName("account_skilltree_state_id");
            entity.Property(node => node.NodeId).HasColumnName("node_id").HasMaxLength(100);
            entity.Property(node => node.ConsumedClassId).HasColumnName("consumed_class_id").HasMaxLength(100);
            entity.Property(node => node.SelectedStatus).HasColumnName("selected_status").HasMaxLength(64);
            entity.Property(node => node.CreatedAt).HasColumnName("created_at");
            entity.Property(node => node.UpdatedAt).HasColumnName("updated_at");
            entity.Property(node => node.CreatedBy).HasColumnName("created_by");
            entity.Property(node => node.UpdatedBy).HasColumnName("updated_by");
            entity.HasIndex(node => new { node.AccountSkillTreeStateId, node.NodeId })
                .IsUnique()
                .HasDatabaseName("UX_account_skilltree_unlocked_node_state_node");
        });

        modelBuilder.Entity<AccountWaystoneUnlockEntity>(entity =>
        {
            entity.ToTable("account_waystone_unlock", "dbo");
            entity.HasKey(unlock => unlock.AccountWaystoneUnlockId);

            entity.Property(unlock => unlock.AccountWaystoneUnlockId).HasColumnName("account_waystone_unlock_id");
            entity.Property(unlock => unlock.AccountId).HasColumnName("account_id");
            entity.Property(unlock => unlock.WaystoneId).HasColumnName("waystone_id").HasMaxLength(100);
            entity.Property(unlock => unlock.UnlockedAt).HasColumnName("unlocked_at");
            entity.Property(unlock => unlock.CreatedAt).HasColumnName("created_at");
            entity.Property(unlock => unlock.UpdatedAt).HasColumnName("updated_at");
            entity.Property(unlock => unlock.CreatedBy).HasColumnName("created_by");
            entity.Property(unlock => unlock.UpdatedBy).HasColumnName("updated_by");
            entity.Property(unlock => unlock.IsDeleted).HasColumnName("is_deleted");
            entity.HasIndex(unlock => new { unlock.AccountId, unlock.WaystoneId })
                .IsUnique()
                .HasDatabaseName("UX_account_waystone_unlock_account_waystone");
            entity.HasIndex(unlock => unlock.WaystoneId)
                .HasDatabaseName("IX_account_waystone_unlock_waystone_id");
        });

        modelBuilder.Entity<AccountGuideStepProgressEntity>(entity =>
        {
            entity.ToTable("account_guide_step_progress", "dbo");
            entity.HasKey(progress => progress.AccountGuideStepProgressId);

            entity.Property(progress => progress.AccountGuideStepProgressId).HasColumnName("account_guide_step_progress_id");
            entity.Property(progress => progress.AccountId).HasColumnName("account_id");
            entity.Property(progress => progress.GuideId).HasColumnName("guide_id").HasMaxLength(100);
            entity.Property(progress => progress.StepId).HasColumnName("step_id").HasMaxLength(100);
            entity.Property(progress => progress.CompletedAt).HasColumnName("completed_at");
            entity.Property(progress => progress.CreatedAt).HasColumnName("created_at");
            entity.Property(progress => progress.CreatedBy).HasColumnName("created_by");
            entity.HasOne<AccountEntity>()
                .WithMany()
                .HasForeignKey(progress => progress.AccountId)
                .OnDelete(DeleteBehavior.NoAction);
            entity.HasIndex(progress => new { progress.AccountId, progress.GuideId, progress.StepId })
                .IsUnique()
                .HasDatabaseName("UX_account_guide_step_progress_account_guide_step");
            entity.HasIndex(progress => new { progress.AccountId, progress.CompletedAt })
                .HasDatabaseName("IX_account_guide_step_progress_account_completed");
        });

        modelBuilder.Entity<AccountGuideCompletionRewardEntity>(entity =>
        {
            entity.ToTable("account_guide_completion_reward", "dbo");
            entity.HasKey(reward => new { reward.AccountId, reward.GuideId });
            entity.Property(reward => reward.AccountId).HasColumnName("account_id");
            entity.Property(reward => reward.GuideId).HasColumnName("guide_id").HasMaxLength(100);
            entity.Property(reward => reward.MailId).HasColumnName("mail_id").HasMaxLength(128);
            entity.Property(reward => reward.ClaimedAt).HasColumnName("claimed_at");
            entity.Property(reward => reward.ClaimedBy).HasColumnName("claimed_by");
            entity.Property(reward => reward.InheritedFromAccountId).HasColumnName("inherited_from_account_id");
            entity.HasOne<AccountEntity>().WithMany().HasForeignKey(reward => reward.AccountId)
                .OnDelete(DeleteBehavior.NoAction);
            entity.HasIndex(reward => reward.MailId).IsUnique()
                .HasFilter("[mail_id] IS NOT NULL")
                .HasDatabaseName("UX_account_guide_completion_reward_mail");
        });

        modelBuilder.Entity<AccountQuestStateEntity>(entity =>
        {
            entity.ToTable("account_quest_state", "dbo");
            entity.HasKey(state => state.AccountQuestStateId);
            entity.Property(state => state.AccountQuestStateId).HasColumnName("account_quest_state_id");
            entity.Property(state => state.AccountId).HasColumnName("account_id");
            entity.Property(state => state.Version).HasColumnName("version");
            entity.Property(state => state.CreatedAt).HasColumnName("created_at");
            entity.Property(state => state.UpdatedAt).HasColumnName("updated_at");
            entity.Property(state => state.CreatedBy).HasColumnName("created_by");
            entity.Property(state => state.UpdatedBy).HasColumnName("updated_by");
            entity.Property(state => state.IsDeleted).HasColumnName("is_deleted");
            entity.HasIndex(state => state.AccountId)
                .IsUnique()
                .HasDatabaseName("UX_account_quest_state_account");
            entity.HasMany(state => state.ActiveQuests)
                .WithOne(active => active.State)
                .HasForeignKey(active => active.AccountQuestStateId)
                .OnDelete(DeleteBehavior.Cascade);
            entity.HasMany(state => state.Completions)
                .WithOne(completion => completion.State)
                .HasForeignKey(completion => completion.AccountQuestStateId)
                .OnDelete(DeleteBehavior.Cascade);
            entity.HasMany(state => state.Cooldowns)
                .WithOne(cooldown => cooldown.State)
                .HasForeignKey(cooldown => cooldown.AccountQuestStateId)
                .OnDelete(DeleteBehavior.Cascade);
        });

        modelBuilder.Entity<AccountQuestActiveEntity>(entity =>
        {
            entity.ToTable("account_quest_active", "dbo");
            entity.HasKey(active => active.AccountQuestActiveId);
            entity.Property(active => active.AccountQuestActiveId).HasColumnName("account_quest_active_id");
            entity.Property(active => active.AccountQuestStateId).HasColumnName("account_quest_state_id");
            entity.Property(active => active.QuestId).HasColumnName("quest_id").HasMaxLength(100);
            entity.Property(active => active.AcceptedAt).HasColumnName("accepted_at");
            entity.Property(active => active.AcceptedNpcId).HasColumnName("accepted_npc_id").HasMaxLength(100);
            entity.Property(active => active.ReadyToTurnIn).HasColumnName("ready_to_turn_in");
            entity.Property(active => active.CreatedAt).HasColumnName("created_at");
            entity.Property(active => active.UpdatedAt).HasColumnName("updated_at");
            entity.Property(active => active.CreatedBy).HasColumnName("created_by");
            entity.Property(active => active.UpdatedBy).HasColumnName("updated_by");
            entity.HasIndex(active => new { active.AccountQuestStateId, active.QuestId })
                .IsUnique()
                .HasDatabaseName("UX_account_quest_active_state_quest");
            entity.HasMany(active => active.ObjectiveProgress)
                .WithOne(progress => progress.ActiveQuest)
                .HasForeignKey(progress => progress.AccountQuestActiveId)
                .OnDelete(DeleteBehavior.Cascade);
        });

        modelBuilder.Entity<AccountQuestObjectiveProgressEntity>(entity =>
        {
            entity.ToTable("account_quest_objective_progress", "dbo");
            entity.HasKey(progress => progress.AccountQuestObjectiveProgressId);
            entity.Property(progress => progress.AccountQuestObjectiveProgressId).HasColumnName("account_quest_objective_progress_id");
            entity.Property(progress => progress.AccountQuestActiveId).HasColumnName("account_quest_active_id");
            entity.Property(progress => progress.ObjectiveId).HasColumnName("objective_id").HasMaxLength(100);
            entity.Property(progress => progress.Progress).HasColumnName("progress");
            entity.Property(progress => progress.CreatedAt).HasColumnName("created_at");
            entity.Property(progress => progress.UpdatedAt).HasColumnName("updated_at");
            entity.Property(progress => progress.CreatedBy).HasColumnName("created_by");
            entity.Property(progress => progress.UpdatedBy).HasColumnName("updated_by");
            entity.HasIndex(progress => new { progress.AccountQuestActiveId, progress.ObjectiveId })
                .IsUnique()
                .HasDatabaseName("UX_account_quest_objective_progress_active_objective");
        });

        modelBuilder.Entity<AccountQuestCompletionEntity>(entity =>
        {
            entity.ToTable("account_quest_completion", "dbo");
            entity.HasKey(completion => completion.AccountQuestCompletionId);
            entity.Property(completion => completion.AccountQuestCompletionId).HasColumnName("account_quest_completion_id");
            entity.Property(completion => completion.AccountQuestStateId).HasColumnName("account_quest_state_id");
            entity.Property(completion => completion.QuestId).HasColumnName("quest_id").HasMaxLength(100);
            entity.Property(completion => completion.CompletedAt).HasColumnName("completed_at");
            entity.Property(completion => completion.CreatedAt).HasColumnName("created_at");
            entity.Property(completion => completion.UpdatedAt).HasColumnName("updated_at");
            entity.Property(completion => completion.CreatedBy).HasColumnName("created_by");
            entity.Property(completion => completion.UpdatedBy).HasColumnName("updated_by");
            entity.HasIndex(completion => new { completion.AccountQuestStateId, completion.QuestId })
                .IsUnique()
                .HasDatabaseName("UX_account_quest_completion_state_quest");
        });

        modelBuilder.Entity<AccountQuestCooldownEntity>(entity =>
        {
            entity.ToTable("account_quest_cooldown", "dbo");
            entity.HasKey(cooldown => cooldown.AccountQuestCooldownId);
            entity.Property(cooldown => cooldown.AccountQuestCooldownId).HasColumnName("account_quest_cooldown_id");
            entity.Property(cooldown => cooldown.AccountQuestStateId).HasColumnName("account_quest_state_id");
            entity.Property(cooldown => cooldown.QuestId).HasColumnName("quest_id").HasMaxLength(100);
            entity.Property(cooldown => cooldown.CooldownUntil).HasColumnName("cooldown_until");
            entity.Property(cooldown => cooldown.CreatedAt).HasColumnName("created_at");
            entity.Property(cooldown => cooldown.UpdatedAt).HasColumnName("updated_at");
            entity.Property(cooldown => cooldown.CreatedBy).HasColumnName("created_by");
            entity.Property(cooldown => cooldown.UpdatedBy).HasColumnName("updated_by");
            entity.HasIndex(cooldown => new { cooldown.AccountQuestStateId, cooldown.QuestId })
                .IsUnique()
                .HasDatabaseName("UX_account_quest_cooldown_state_quest");
        });

        modelBuilder.Entity<LoginBonusClaimEntity>(entity =>
        {
            entity.ToTable("login_bonus_claim", "dbo");
            entity.HasKey(claim => claim.LoginBonusClaimId);

            entity.Property(claim => claim.LoginBonusClaimId).HasColumnName("login_bonus_claim_id");
            entity.Property(claim => claim.AccountId).HasColumnName("account_id");
            entity.Property(claim => claim.ClaimDate).HasColumnName("claim_date").HasColumnType("date");
            entity.Property(claim => claim.ClaimedAt).HasColumnName("claimed_at");
            entity.Property(claim => claim.CreatedAt).HasColumnName("created_at");
            entity.Property(claim => claim.UpdatedAt).HasColumnName("updated_at");
            entity.Property(claim => claim.CreatedBy).HasColumnName("created_by");
            entity.Property(claim => claim.UpdatedBy).HasColumnName("updated_by");
            entity.Property(claim => claim.IsDeleted).HasColumnName("is_deleted");
            entity.HasIndex(claim => new { claim.AccountId, claim.ClaimDate })
                .IsUnique()
                .HasFilter("[is_deleted] = 0")
                .HasDatabaseName("UX_login_bonus_claim_account_date");
            entity.HasIndex(claim => new { claim.AccountId, claim.ClaimedAt })
                .HasDatabaseName("IX_login_bonus_claim_account_claimed_at");
        });

        modelBuilder.Entity<SkillBindPresetEntity>(entity =>
        {
            entity.ToTable("skill_bind_preset", "dbo");
            entity.HasKey(preset => preset.SkillBindPresetId);

            entity.Property(preset => preset.SkillBindPresetId).HasColumnName("skill_bind_preset_id");
            entity.Property(preset => preset.AccountId).HasColumnName("account_id");
            entity.Property(preset => preset.PresetIndex).HasColumnName("preset_index");
            entity.Property(preset => preset.ActiveSkillSlotsJson).HasColumnName("active_skill_slots_json");
            entity.Property(preset => preset.LeftClickSkillId).HasColumnName("left_click_skill_id");
            entity.Property(preset => preset.PassiveSkillSlotsJson).HasColumnName("passive_skill_slots_json");
            entity.Property(preset => preset.IsUnlocked).HasColumnName("is_unlocked");
            entity.Property(preset => preset.IsSelected).HasColumnName("is_selected");
            entity.Property(preset => preset.Version).HasColumnName("version");
            entity.Property(preset => preset.CreatedAt).HasColumnName("created_at");
            entity.Property(preset => preset.UpdatedAt).HasColumnName("updated_at");
            entity.Property(preset => preset.CreatedBy).HasColumnName("created_by");
            entity.Property(preset => preset.UpdatedBy).HasColumnName("updated_by");
            entity.Property(preset => preset.IsDeleted).HasColumnName("is_deleted");
            entity.HasIndex(preset => new { preset.AccountId, preset.PresetIndex })
                .IsUnique()
                .HasDatabaseName("UX_skill_bind_preset_account_preset");
            entity.HasIndex(preset => preset.AccountId)
                .IsUnique()
                .HasFilter("[is_deleted] = 0 AND [is_selected] = 1")
                .HasDatabaseName("UX_skill_bind_preset_account_selected");
        });

        modelBuilder.Entity<AccountLearnedSkillEntity>(entity =>
        {
            entity.ToTable("account_learned_skill", "dbo");
            entity.HasKey(skill => skill.LearnedSkillId);

            entity.Property(skill => skill.LearnedSkillId).HasColumnName("learned_skill_id");
            entity.Property(skill => skill.AccountId).HasColumnName("account_id");
            entity.Property(skill => skill.SkillId).HasColumnName("skill_id").HasMaxLength(128);
            entity.Property(skill => skill.Level).HasColumnName("level");
            entity.Property(skill => skill.Version).HasColumnName("version");
            entity.Property(skill => skill.CreatedAt).HasColumnName("created_at");
            entity.Property(skill => skill.UpdatedAt).HasColumnName("updated_at");
            entity.Property(skill => skill.CreatedBy).HasColumnName("created_by");
            entity.Property(skill => skill.UpdatedBy).HasColumnName("updated_by");
            entity.Property(skill => skill.IsDeleted).HasColumnName("is_deleted");
            entity.HasIndex(skill => new { skill.AccountId, skill.SkillId, skill.IsDeleted })
                .HasDatabaseName("IX_account_learned_skill_account_skill");
        });

        modelBuilder.Entity<AccountLearnedSkillSigilEntity>(entity =>
        {
            entity.ToTable("account_learned_skill_sigil", "dbo");
            entity.HasKey(sigil => sigil.LearnedSkillSigilId);

            entity.Property(sigil => sigil.LearnedSkillSigilId).HasColumnName("learned_skill_sigil_id");
            entity.Property(sigil => sigil.LearnedSkillId).HasColumnName("learned_skill_id");
            entity.Property(sigil => sigil.SigilId).HasColumnName("sigil_id").HasMaxLength(128);
            entity.Property(sigil => sigil.EquipGroupId).HasColumnName("equip_group_id").HasMaxLength(128);
            entity.Property(sigil => sigil.SlotIndex).HasColumnName("slot_index");
            entity.Property(sigil => sigil.CreatedAt).HasColumnName("created_at");
            entity.Property(sigil => sigil.UpdatedAt).HasColumnName("updated_at");
            entity.Property(sigil => sigil.CreatedBy).HasColumnName("created_by");
            entity.Property(sigil => sigil.UpdatedBy).HasColumnName("updated_by");
            entity.Property(sigil => sigil.IsDeleted).HasColumnName("is_deleted");
            entity.HasOne(sigil => sigil.LearnedSkill)
                .WithMany(skill => skill.Sigils)
                .HasForeignKey(sigil => sigil.LearnedSkillId)
                .OnDelete(DeleteBehavior.Cascade);
            entity.HasIndex(sigil => new { sigil.LearnedSkillId, sigil.EquipGroupId })
                .IsUnique()
                .HasFilter("[is_deleted] = 0")
                .HasDatabaseName("UX_account_learned_skill_sigil_group");
            entity.HasIndex(sigil => new { sigil.LearnedSkillId, sigil.SlotIndex })
                .IsUnique()
                .HasFilter("[is_deleted] = 0")
                .HasDatabaseName("UX_account_learned_skill_sigil_slot");
        });

        modelBuilder.Entity<AccountLearnedSkillOperationEntity>(entity =>
        {
            entity.ToTable("account_learned_skill_operation", "dbo");
            entity.HasKey(operation => operation.OperationId);

            entity.Property(operation => operation.OperationId).HasColumnName("operation_id");
            entity.Property(operation => operation.AccountId).HasColumnName("account_id");
            entity.Property(operation => operation.OperationType)
                .HasColumnName("operation_type")
                .HasMaxLength(32);
            entity.Property(operation => operation.RequestHash)
                .HasColumnName("request_hash")
                .HasColumnType("char(64)")
                .IsFixedLength();
            entity.Property(operation => operation.ResultPayloadJson).HasColumnName("result_payload_json");
            entity.Property(operation => operation.CreatedAt)
                .HasColumnName("created_at")
                .HasColumnType("datetime2(3)");
            entity.Property(operation => operation.CompletedAt)
                .HasColumnName("completed_at")
                .HasColumnType("datetime2(3)");
            entity.Property(operation => operation.CreatedBy).HasColumnName("created_by");
            entity.HasIndex(operation => new { operation.AccountId, operation.CreatedAt })
                .HasDatabaseName("IX_account_learned_skill_operation_account_created_at");
        });

        modelBuilder.Entity<InventoryEntity>(entity =>
        {
            entity.ToTable("inventory", "dbo");
            entity.HasKey(inventory => inventory.InventoryId);

            entity.Property(inventory => inventory.InventoryId).HasColumnName("inventory_id");
            entity.Property(inventory => inventory.AccountId).HasColumnName("account_id");
            entity.Property(inventory => inventory.InventoryType).HasColumnName("inventory_type");
            entity.Property(inventory => inventory.InventoryProfile).HasColumnName("inventory_profile");
            entity.Property(inventory => inventory.SlotCapacity).HasColumnName("slot_capacity");
            entity.Property(inventory => inventory.IsEnabled).HasColumnName("is_enabled");
            entity.Property(inventory => inventory.MetadataJson).HasColumnName("metadata_json");
            entity.Property(inventory => inventory.CreatedAt).HasColumnName("created_at");
            entity.Property(inventory => inventory.UpdatedAt).HasColumnName("updated_at");
            entity.Property(inventory => inventory.CreatedBy).HasColumnName("created_by");
            entity.Property(inventory => inventory.UpdatedBy).HasColumnName("updated_by");
            entity.Property(inventory => inventory.IsDeleted).HasColumnName("is_deleted");
        });

        modelBuilder.Entity<InventoryEntryEntity>(entity =>
        {
            entity.ToTable("inventory_entry", "dbo");
            entity.HasKey(entry => entry.InventoryEntryId);

            entity.Property(entry => entry.InventoryEntryId).HasColumnName("inventory_entry_id");
            entity.Property(entry => entry.InventoryId).HasColumnName("inventory_id");
            entity.Property(entry => entry.SlotIndex).HasColumnName("slot_index");
            entity.Property(entry => entry.ItemCategory).HasColumnName("item_category");
            entity.Property(entry => entry.ItemId).HasColumnName("item_id");
            entity.Property(entry => entry.InstanceType).HasColumnName("instance_type");
            entity.Property(entry => entry.InstanceId).HasColumnName("instance_id");
            entity.Property(entry => entry.Quantity).HasColumnName("quantity");
            entity.Property(entry => entry.MetadataJson).HasColumnName("metadata_json");
            entity.Property(entry => entry.CreatedAt).HasColumnName("created_at");
            entity.Property(entry => entry.UpdatedAt).HasColumnName("updated_at");
            entity.Property(entry => entry.CreatedBy).HasColumnName("created_by");
            entity.Property(entry => entry.UpdatedBy).HasColumnName("updated_by");
            entity.Property(entry => entry.IsDeleted).HasColumnName("is_deleted");
            entity.Property(entry => entry.DeletedAt).HasColumnName("deleted_at").HasColumnType("datetime2(3)");
            entity.HasIndex(entry => new { entry.DeletedAt, entry.InventoryEntryId })
                .HasDatabaseName("IX_inventory_entry_deleted_at")
                .HasFilter("[is_deleted] = 1 AND [deleted_at] IS NOT NULL");
            entity.HasIndex(entry => entry.InventoryId)
                .HasDatabaseName("IX_inventory_entry_inventory_id");
            entity.HasIndex(entry => new { entry.InventoryId, entry.InventoryEntryId })
                .HasDatabaseName("IX_inventory_entry_active_inventory")
                .HasFilter("[is_deleted] = 0")
                .IncludeProperties(entry => entry.UpdatedAt);
            entity.HasIndex(entry => new { entry.InventoryId, entry.ItemId })
                .IsUnique()
                .HasDatabaseName("UX_inventory_entry_inventory_item")
                .HasFilter("[slot_index] IS NULL AND [item_id] IS NOT NULL AND [instance_type] IS NULL AND [instance_id] IS NULL AND [is_deleted] = 0");
        });

        modelBuilder.Entity<EquipmentInstanceEntity>(entity =>
        {
            entity.ToTable("equipment_instance", "dbo");
            entity.HasKey(e => e.EquipmentInstanceId);

            entity.Property(e => e.EquipmentInstanceId).HasColumnName("equipment_instance_id");
            entity.Property(e => e.AccountId).HasColumnName("account_id");
            entity.Property(e => e.ItemId).HasColumnName("item_id");
            entity.Property(e => e.EnhanceLevel).HasColumnName("enhance_level");
            entity.Property(e => e.RuneMaxSlots).HasColumnName("rune_max_slots");
            entity.Property(e => e.TranscendenceRank).HasColumnName("transcendence_rank");
            entity.Property(e => e.DurabilityMax).HasColumnName("durability_max");
            entity.Property(e => e.DurabilityValue).HasColumnName("durability_value");
            entity.Property(e => e.IsProtected).HasColumnName("is_protected").HasDefaultValue(false);
            entity.Property(e => e.NexusOriginsJson).HasColumnName("nexus_origins_json").HasMaxLength(100);
            entity.Property(e => e.CreatedAt).HasColumnName("created_at");
            entity.Property(e => e.UpdatedAt).HasColumnName("updated_at");
            entity.Property(e => e.CreatedBy).HasColumnName("created_by");
            entity.Property(e => e.UpdatedBy).HasColumnName("updated_by");
            entity.Property(e => e.IsDeleted).HasColumnName("is_deleted");
            entity.Property(e => e.DeletedAt).HasColumnName("deleted_at").HasColumnType("datetime2(3)");
            entity.HasIndex(e => new { e.DeletedAt, e.EquipmentInstanceId })
                .HasDatabaseName("IX_equipment_instance_deleted_at")
                .HasFilter("[is_deleted] = 1 AND [deleted_at] IS NOT NULL");
        });

        modelBuilder.Entity<EquipmentNexusRegistrationEntity>(entity =>
        {
            entity.ToTable("equipment_nexus_registration", "dbo");
            entity.HasKey(row => row.BookInstanceId);
            entity.Property(row => row.BookInstanceId).HasColumnName("book_instance_id");
            entity.Property(row => row.NexusInstanceId).HasColumnName("nexus_instance_id");
            entity.Property(row => row.Position).HasColumnName("position");
            entity.HasIndex(row => new { row.NexusInstanceId, row.Position }).IsUnique();
            entity.HasOne<EquipmentInstanceEntity>().WithMany().HasForeignKey(row => row.BookInstanceId)
                .OnDelete(DeleteBehavior.NoAction);
            entity.HasOne<EquipmentInstanceEntity>().WithMany().HasForeignKey(row => row.NexusInstanceId)
                .OnDelete(DeleteBehavior.NoAction);
        });

        modelBuilder.Entity<EquipmentNexusOperationEntity>(entity =>
        {
            entity.ToTable("equipment_nexus_operation", "dbo");
            entity.HasKey(operation => operation.OperationId);
            entity.Property(operation => operation.OperationId).HasColumnName("operation_id");
            entity.Property(operation => operation.AccountId).HasColumnName("account_id");
            entity.Property(operation => operation.EquipmentInstanceId).HasColumnName("equipment_instance_id");
            entity.Property(operation => operation.RequestHash).HasColumnName("request_hash").HasMaxLength(64);
            entity.Property(operation => operation.ResultPayloadJson).HasColumnName("result_payload_json");
            entity.Property(operation => operation.CreatedAt).HasColumnName("created_at").HasColumnType("datetime2(3)");
            entity.HasIndex(operation => new { operation.AccountId, operation.CreatedAt });
        });

        modelBuilder.Entity<EquipmentLoadoutEntity>(entity =>
        {
            entity.ToTable("equipment_loadout", "dbo");
            entity.HasKey(e => e.EquipmentLoadoutId);

            entity.Property(e => e.EquipmentLoadoutId).HasColumnName("equipment_loadout_id");
            entity.Property(e => e.AccountId).HasColumnName("account_id");
            entity.Property(e => e.LoadoutProfile).HasColumnName("loadout_profile");
            entity.Property(e => e.LoadoutName).HasColumnName("loadout_name");
            entity.Property(e => e.SortOrder).HasColumnName("sort_order");
            entity.Property(e => e.IsActive).HasColumnName("is_active");
            entity.Property(e => e.MetadataJson).HasColumnName("metadata_json");
            entity.Property(e => e.CreatedAt).HasColumnName("created_at");
            entity.Property(e => e.UpdatedAt).HasColumnName("updated_at");
            entity.Property(e => e.CreatedBy).HasColumnName("created_by");
            entity.Property(e => e.UpdatedBy).HasColumnName("updated_by");
            entity.Property(e => e.IsDeleted).HasColumnName("is_deleted");
        });

        modelBuilder.Entity<EquipmentLoadoutSlotEntity>(entity =>
        {
            entity.ToTable("equipment_loadout_slot", "dbo");
            entity.HasKey(e => e.EquipmentLoadoutSlotId);

            entity.Property(e => e.EquipmentLoadoutSlotId).HasColumnName("equipment_loadout_slot_id");
            entity.Property(e => e.EquipmentLoadoutId).HasColumnName("equipment_loadout_id");
            entity.Property(e => e.SlotType).HasColumnName("slot_type");
            entity.Property(e => e.SlotIndex).HasColumnName("slot_index");
            entity.Property(e => e.EquipmentInstanceId).HasColumnName("equipment_instance_id");
            entity.Property(e => e.CreatedAt).HasColumnName("created_at");
            entity.Property(e => e.UpdatedAt).HasColumnName("updated_at");
            entity.Property(e => e.CreatedBy).HasColumnName("created_by");
            entity.Property(e => e.UpdatedBy).HasColumnName("updated_by");
            entity.Property(e => e.IsDeleted).HasColumnName("is_deleted");
            entity.Property(e => e.DeletedAt).HasColumnName("deleted_at").HasColumnType("datetime2(3)");
            entity.HasIndex(e => new { e.DeletedAt, e.EquipmentLoadoutSlotId })
                .HasDatabaseName("IX_equipment_loadout_slot_deleted_at")
                .HasFilter("[is_deleted] = 1 AND [deleted_at] IS NOT NULL");
        });

        modelBuilder.Entity<EquipmentInstanceStatRollEntity>(entity =>
        {
            entity.ToTable("equipment_instance_stat_roll", "dbo");
            entity.HasKey(e => e.StatRollId);

            entity.Property(e => e.StatRollId).HasColumnName("stat_roll_id");
            entity.Property(e => e.EquipmentInstanceId).HasColumnName("equipment_instance_id");
            entity.Property(e => e.Status).HasColumnName("status");
            entity.Property(e => e.RandomMin).HasColumnName("random_min");
            entity.Property(e => e.RandomMax).HasColumnName("random_max");
            entity.Property(e => e.SortOrder).HasColumnName("sort_order");
            entity.Property(e => e.CreatedAt).HasColumnName("created_at");
            entity.Property(e => e.UpdatedAt).HasColumnName("updated_at");
            entity.Property(e => e.CreatedBy).HasColumnName("created_by");
            entity.Property(e => e.UpdatedBy).HasColumnName("updated_by");
        });

        modelBuilder.Entity<EquipmentInstanceEnchantEntity>(entity =>
        {
            entity.ToTable("equipment_instance_enchant", "dbo");
            entity.HasKey(e => e.EnchantId);

            entity.Property(e => e.EnchantId).HasColumnName("enchant_id");
            entity.Property(e => e.EquipmentInstanceId).HasColumnName("equipment_instance_id");
            entity.Property(e => e.SlotIndex).HasColumnName("slot_index");
            entity.Property(e => e.EnchantMasterId).HasColumnName("enchant_master_id");
            entity.Property(e => e.EffectId).HasColumnName("effect_id");
            entity.Property(e => e.Status).HasColumnName("status");
            entity.Property(e => e.Type).HasColumnName("type");
            entity.Property(e => e.IsLocked).HasColumnName("is_locked").HasDefaultValue(false);
            entity.Property(e => e.Value).HasColumnName("value").HasPrecision(18, 4);
            entity.Property(e => e.CreatedAt).HasColumnName("created_at");
            entity.Property(e => e.UpdatedAt).HasColumnName("updated_at");
            entity.Property(e => e.CreatedBy).HasColumnName("created_by");
            entity.Property(e => e.UpdatedBy).HasColumnName("updated_by");
            entity.HasIndex(e => new { e.EquipmentInstanceId, e.SlotIndex }).IsUnique();
            entity.HasIndex(e => new { e.EquipmentInstanceId, e.EffectId }).IsUnique();
        });

        modelBuilder.Entity<EquipmentOrbOperationEntity>(entity =>
        {
            entity.ToTable("equipment_orb_operation", "dbo");
            entity.HasKey(operation => operation.OperationId);

            entity.Property(operation => operation.OperationId).HasColumnName("operation_id");
            entity.Property(operation => operation.AccountId).HasColumnName("account_id");
            entity.Property(operation => operation.EquipmentInstanceId).HasColumnName("equipment_instance_id");
            entity.Property(operation => operation.OrbInventoryEntryId).HasColumnName("orb_inventory_entry_id");
            entity.Property(operation => operation.OrbItemId).HasColumnName("orb_item_id").HasMaxLength(128);
            entity.Property(operation => operation.OperationType).HasColumnName("operation_type").HasMaxLength(32);
            entity.Property(operation => operation.RequestHash)
                .HasColumnName("request_hash")
                .HasColumnType("char(64)")
                .IsFixedLength();
            entity.Property(operation => operation.ResultCode).HasColumnName("result_code").HasMaxLength(32);
            entity.Property(operation => operation.ResultPayloadJson).HasColumnName("result_payload_json");
            entity.Property(operation => operation.PaymentConsumed).HasColumnName("payment_consumed");
            entity.Property(operation => operation.AffectedInventoryEntryIdsJson)
                .HasColumnName("affected_inventory_entry_ids_json");
            entity.Property(operation => operation.CreatedAt).HasColumnName("created_at");
            entity.Property(operation => operation.CompletedAt).HasColumnName("completed_at");
            entity.Property(operation => operation.CreatedBy).HasColumnName("created_by");
            entity.HasIndex(operation => new { operation.AccountId, operation.CreatedAt });
        });

        modelBuilder.Entity<EquipmentInstanceRuneEntity>(entity =>
        {
            entity.ToTable("equipment_instance_rune", "dbo");
            entity.HasKey(e => e.RuneId);

            entity.Property(e => e.RuneId).HasColumnName("rune_id");
            entity.Property(e => e.EquipmentInstanceId).HasColumnName("equipment_instance_id");
            entity.Property(e => e.SlotIndex).HasColumnName("slot_index");
            entity.Property(e => e.ItemId).HasColumnName("item_id");
            entity.Property(e => e.CreatedAt).HasColumnName("created_at");
            entity.Property(e => e.UpdatedAt).HasColumnName("updated_at");
            entity.Property(e => e.CreatedBy).HasColumnName("created_by");
            entity.Property(e => e.UpdatedBy).HasColumnName("updated_by");
        });

        modelBuilder.Entity<MarketAccountStateEntity>(entity =>
        {
            entity.ToTable("market_account_state", "dbo");
            entity.HasKey(e => e.AccountId);

            entity.Property(e => e.AccountId).HasColumnName("account_id");
            entity.Property(e => e.CompletedTradeCount).HasColumnName("completed_trade_count");
            entity.Property(e => e.Tier).HasColumnName("tier");
            entity.Property(e => e.MaxActiveListingCount).HasColumnName("max_active_listing_count");
            entity.Property(e => e.SuspendedUntil).HasColumnName("suspended_until");
            entity.Property(e => e.CreatedAt).HasColumnName("created_at");
            entity.Property(e => e.UpdatedAt).HasColumnName("updated_at");
            entity.Property(e => e.CreatedBy).HasColumnName("created_by");
            entity.Property(e => e.UpdatedBy).HasColumnName("updated_by");
            entity.Property(e => e.IsDeleted).HasColumnName("is_deleted");
        });

        modelBuilder.Entity<MarketListingEntity>(entity =>
        {
            entity.ToTable("market_listing", "dbo");
            entity.HasKey(e => e.ListingId);

            entity.Property(e => e.ListingId).HasColumnName("listing_id");
            entity.Property(e => e.SellerAccountId).HasColumnName("seller_account_id");
            entity.Property(e => e.BuyerAccountId).HasColumnName("buyer_account_id");
            entity.Property(e => e.SourceInventoryEntryId).HasColumnName("source_inventory_entry_id");
            entity.Property(e => e.ItemCategory).HasColumnName("item_category");
            entity.Property(e => e.ItemId).HasColumnName("item_id");
            entity.Property(e => e.InstanceType).HasColumnName("instance_type");
            entity.Property(e => e.InstanceId).HasColumnName("instance_id");
            entity.Property(e => e.Quantity).HasColumnName("quantity");
            entity.Property(e => e.RemainingQuantity).HasColumnName("remaining_quantity").HasColumnType("int");
            entity.Property(e => e.CurrencyId).HasColumnName("currency_id");
            entity.Property(e => e.UnitPrice).HasColumnName("unit_price");
            entity.Property(e => e.TotalPrice).HasColumnName("total_price");
            entity.Property(e => e.PriceFloor).HasColumnName("price_floor");
            entity.Property(e => e.ReferenceUnitPrice).HasColumnName("reference_unit_price");
            entity.Property(e => e.PriceDeviationRate).HasColumnName("price_deviation_rate").HasPrecision(18, 6);
            entity.Property(e => e.PriceConfidence).HasColumnName("price_confidence");
            entity.Property(e => e.ValuationSignature).HasColumnName("valuation_signature");
            entity.Property(e => e.ValuationSnapshotJson).HasColumnName("valuation_snapshot_json");
            entity.Property(e => e.Status).HasColumnName("status");
            entity.Property(e => e.StatusReason).HasColumnName("status_reason");
            entity.Property(e => e.ListedAt).HasColumnName("listed_at");
            entity.Property(e => e.ExpiresAt).HasColumnName("expires_at");
            entity.Property(e => e.SoldAt).HasColumnName("sold_at");
            entity.Property(e => e.CanceledAt).HasColumnName("canceled_at");
            entity.Property(e => e.CancelIdempotencyKey)
                .HasColumnName("cancel_idempotency_key")
                .HasMaxLength(128);
            entity.Property(e => e.CancelRequestHash)
                .HasColumnName("cancel_request_hash")
                .HasMaxLength(64)
                .IsFixedLength();
            entity.Property(e => e.CancelResponseJson).HasColumnName("cancel_response_json");
            entity.Property(e => e.CancelCompletedAt).HasColumnName("cancel_completed_at");
            entity.Property(e => e.ProceedsClaimIdempotencyKey)
                .HasColumnName("proceeds_claim_idempotency_key")
                .HasMaxLength(128);
            entity.Property(e => e.ProceedsClaimAmount).HasColumnName("proceeds_claim_amount");
            entity.Property(e => e.ProceedsClaimAffectedInventoryEntryIdsJson)
                .HasColumnName("proceeds_claim_affected_entry_ids_json");
            entity.Property(e => e.ProceedsClaimedAt).HasColumnName("proceeds_claimed_at");
            entity.Property(e => e.Version).HasColumnName("version");
            entity.Property(e => e.CreatedAt).HasColumnName("created_at");
            entity.Property(e => e.UpdatedAt).HasColumnName("updated_at");
            entity.Property(e => e.CreatedBy).HasColumnName("created_by");
            entity.Property(e => e.UpdatedBy).HasColumnName("updated_by");
            entity.Property(e => e.IsDeleted).HasColumnName("is_deleted");
            entity.HasIndex(e => new { e.Status, e.ListedAt }).HasDatabaseName("IX_market_listing_status_listed_at");
            entity.HasIndex(e => new { e.SellerAccountId, e.Status }).HasDatabaseName("IX_market_listing_seller_status");
            entity.HasIndex(e => new { e.ItemCategory, e.ItemId, e.Status, e.UnitPrice }).HasDatabaseName("IX_market_listing_item_status_price");
            entity.HasIndex(e => new { e.InstanceType, e.InstanceId, e.IsDeleted, e.Status })
                .HasDatabaseName("IX_market_listing_instance_active_status");
            entity.HasIndex(e => e.SourceInventoryEntryId)
                .HasFilter("[source_inventory_entry_id] IS NOT NULL")
                .HasDatabaseName("IX_market_listing_source_inventory_entry_id");
        });

        modelBuilder.Entity<MarketListingCreateReceiptEntity>(entity =>
        {
            entity.ToTable("market_listing_create_receipt", "dbo");
            entity.HasKey(e => e.OperationId);
            entity.Property(e => e.OperationId).HasColumnName("operation_id");
            entity.Property(e => e.SellerAccountId).HasColumnName("seller_account_id");
            entity.Property(e => e.RequestHash).HasColumnName("request_hash").HasMaxLength(64).IsFixedLength();
            entity.Property(e => e.ListingId).HasColumnName("listing_id");
            entity.Property(e => e.ResponseJson).HasColumnName("response_json");
            entity.Property(e => e.CompletedAt).HasColumnName("completed_at");
            entity.Property(e => e.CreatedAt).HasColumnName("created_at");
            entity.HasIndex(e => new { e.SellerAccountId, e.OperationId })
                .HasDatabaseName("IX_market_listing_create_receipt_seller_operation");
            entity.HasOne<MarketListingEntity>()
                .WithMany()
                .HasForeignKey(e => e.ListingId)
                .OnDelete(DeleteBehavior.NoAction);
        });

        modelBuilder.Entity<MarketListingSourceEntity>(entity =>
        {
            entity.ToTable("market_listing_source", "dbo");
            entity.HasKey(e => new { e.ListingId, e.InventoryEntryId });
            entity.Property(e => e.ListingId).HasColumnName("listing_id");
            entity.Property(e => e.InventoryEntryId).HasColumnName("inventory_entry_id");
            entity.Property(e => e.Quantity).HasColumnName("quantity").HasColumnType("int");
            entity.HasIndex(e => e.InventoryEntryId).HasDatabaseName("IX_market_listing_source_inventory_entry");
            entity.HasOne<MarketListingEntity>()
                .WithMany()
                .HasForeignKey(e => e.ListingId)
                .OnDelete(DeleteBehavior.NoAction);
            entity.HasOne<InventoryEntryEntity>()
                .WithMany()
                .HasForeignKey(e => e.InventoryEntryId)
                .OnDelete(DeleteBehavior.NoAction);
        });

        modelBuilder.Entity<MarketTransactionEntity>(entity =>
        {
            entity.ToTable("market_transaction", "dbo");
            entity.HasKey(e => e.TransactionId);

            entity.Property(e => e.TransactionId).HasColumnName("transaction_id");
            entity.Property(e => e.ListingId).HasColumnName("listing_id");
            entity.Property(e => e.SellerAccountId).HasColumnName("seller_account_id");
            entity.Property(e => e.BuyerAccountId).HasColumnName("buyer_account_id");
            entity.Property(e => e.ItemCategory).HasColumnName("item_category");
            entity.Property(e => e.ItemId).HasColumnName("item_id");
            entity.Property(e => e.InstanceType).HasColumnName("instance_type");
            entity.Property(e => e.InstanceId).HasColumnName("instance_id");
            entity.Property(e => e.Quantity).HasColumnName("quantity");
            entity.Property(e => e.CurrencyId).HasColumnName("currency_id");
            entity.Property(e => e.UnitPrice).HasColumnName("unit_price");
            entity.Property(e => e.TotalPrice).HasColumnName("total_price");
            entity.Property(e => e.FeeAmount).HasColumnName("fee_amount");
            entity.Property(e => e.SellerProceeds).HasColumnName("seller_proceeds");
            entity.Property(e => e.ValuationSignature).HasColumnName("valuation_signature");
            entity.Property(e => e.ValuationSnapshotJson).HasColumnName("valuation_snapshot_json");
            entity.Property(e => e.IdempotencyKey).HasColumnName("idempotency_key");
            entity.Property(e => e.AffectedInventoryEntryIdsJson)
                .HasColumnName("affected_inventory_entry_ids_json");
            entity.Property(e => e.CompletedAt).HasColumnName("completed_at");
            entity.Property(e => e.CreatedAt).HasColumnName("created_at");
            entity.Property(e => e.CreatedBy).HasColumnName("created_by");
            entity.HasIndex(e => e.ListingId).HasDatabaseName("IX_market_transaction_listing");
            entity.HasIndex(e => new { e.BuyerAccountId, e.IdempotencyKey }).IsUnique().HasDatabaseName("UQ_market_transaction_idempotency");
            entity.HasIndex(e => new { e.ItemCategory, e.ItemId, e.CompletedAt, e.TransactionId })
                .IsDescending(false, false, true, true)
                .HasDatabaseName("IX_market_transaction_item_completed");
            entity.HasIndex(e => new { e.CompletedAt, e.TransactionId })
                .IsDescending(true, true)
                .HasDatabaseName("IX_market_transaction_completed");
            entity.HasIndex(e => new { e.ItemCategory, e.CompletedAt, e.TransactionId })
                .IsDescending(false, true, true)
                .HasDatabaseName("IX_market_transaction_category_completed");
            entity.HasIndex(e => new { e.ValuationSignature, e.CompletedAt }).HasDatabaseName("IX_market_transaction_signature_completed");
        });

        modelBuilder.Entity<MarketPriceSnapshotEntity>(entity =>
        {
            entity.ToTable("market_price_snapshot", "dbo");
            entity.HasKey(e => e.SnapshotId);

            entity.Property(e => e.SnapshotId).HasColumnName("snapshot_id");
            entity.Property(e => e.ListingId).HasColumnName("listing_id");
            entity.Property(e => e.TransactionId).HasColumnName("transaction_id");
            entity.Property(e => e.ItemCategory).HasColumnName("item_category");
            entity.Property(e => e.ItemId).HasColumnName("item_id");
            entity.Property(e => e.InstanceType).HasColumnName("instance_type");
            entity.Property(e => e.InstanceId).HasColumnName("instance_id");
            entity.Property(e => e.ValuationSignature).HasColumnName("valuation_signature");
            entity.Property(e => e.ReferenceScope).HasColumnName("reference_scope");
            entity.Property(e => e.SampleCount).HasColumnName("sample_count");
            entity.Property(e => e.Confidence).HasColumnName("confidence");
            entity.Property(e => e.SellPrice).HasColumnName("sell_price");
            entity.Property(e => e.SuggestedUnitPrice).HasColumnName("suggested_unit_price");
            entity.Property(e => e.ReferenceUnitPrice).HasColumnName("reference_unit_price");
            entity.Property(e => e.AllowedMinUnitPrice).HasColumnName("allowed_min_unit_price");
            entity.Property(e => e.AllowedMaxUnitPrice).HasColumnName("allowed_max_unit_price");
            entity.Property(e => e.Judgement).HasColumnName("judgement");
            entity.Property(e => e.RollQualityScore).HasColumnName("roll_quality_score").HasPrecision(8, 4);
            entity.Property(e => e.RollQualityBucket).HasColumnName("roll_quality_bucket");
            entity.Property(e => e.EvaluatedAt).HasColumnName("evaluated_at");
            entity.Property(e => e.CreatedAt).HasColumnName("created_at");
            entity.HasIndex(e => e.ListingId).HasDatabaseName("IX_market_price_snapshot_listing");
            entity.HasIndex(e => new { e.ItemCategory, e.ItemId, e.EvaluatedAt }).HasDatabaseName("IX_market_price_snapshot_item_evaluated");
            entity.HasIndex(e => new { e.ValuationSignature, e.EvaluatedAt }).HasDatabaseName("IX_market_price_snapshot_signature_evaluated");
        });

        modelBuilder.Entity<TradeCommitEntity>(entity =>
        {
            entity.ToTable("trade_commit", "dbo");
            entity.HasKey(e => e.OperationId);
            entity.Property(e => e.OperationId).HasColumnName("operation_id");
            entity.Property(e => e.PlayerAAccountId).HasColumnName("player_a_account_id");
            entity.Property(e => e.PlayerBAccountId).HasColumnName("player_b_account_id");
            entity.Property(e => e.RequestHash)
                .HasColumnName("request_hash")
                .HasColumnType("char(64)")
                .IsFixedLength();
            entity.Property(e => e.ResultPayloadJson).HasColumnName("result_payload_json");
            entity.Property(e => e.CompletedAt).HasColumnName("completed_at");
            entity.Property(e => e.CreatedAt).HasColumnName("created_at");
            entity.Property(e => e.CreatedBy).HasColumnName("created_by");
            entity.HasIndex(e => new { e.PlayerAAccountId, e.PlayerBAccountId, e.CompletedAt })
                .HasDatabaseName("IX_trade_commit_accounts_completed");
        });

        modelBuilder.Entity<PlayerStateSnapshotEntity>(entity =>
        {
            entity.ToTable("player_state_snapshot", "dbo");
            entity.HasKey(snapshot => snapshot.SnapshotId);
            entity.Property(snapshot => snapshot.SnapshotId).HasColumnName("snapshot_id");
            entity.Property(snapshot => snapshot.AccountId).HasColumnName("account_id");
            entity.Property(snapshot => snapshot.RequestHash)
                .HasColumnName("request_hash")
                .HasColumnType("char(64)")
                .IsFixedLength();
            entity.Property(snapshot => snapshot.AckPayloadJson).HasColumnName("ack_payload_json");
            entity.Property(snapshot => snapshot.CreatedAt)
                .HasColumnName("created_at")
                .HasColumnType("datetime2(3)");
            entity.Property(snapshot => snapshot.CompletedAt)
                .HasColumnName("completed_at")
                .HasColumnType("datetime2(3)");
            entity.Property(snapshot => snapshot.CreatedBy).HasColumnName("created_by");
            entity.HasIndex(snapshot => new { snapshot.AccountId, snapshot.CompletedAt })
                .HasDatabaseName("IX_player_state_snapshot_account_completed");
        });
    }
}
