using AstralRecordApi.Data.Entities;
using Microsoft.EntityFrameworkCore;

namespace AstralRecordApi.Data;

internal static class StellaItemMapping
{
    internal static void Configure(ModelBuilder model)
    {
        model.Entity<InventoryEntryEntity>().HasIndex(e => e.InstanceId).IsUnique()
            .HasFilter("[is_deleted] = 0 AND [instance_type] = 'STELLA_ITEM'")
            .HasDatabaseName("UX_inventory_entry_stella_item_instance");

        model.Entity<StellaItemInstanceEntity>(e =>
        {
            e.ToTable("stella_item_instance", "dbo");
            e.HasKey(p => p.InstanceId);
            e.Property(p => p.InstanceId).HasColumnName("instance_id");
            e.Property(p => p.AccountId).HasColumnName("account_id");
            e.Property(p => p.ItemId).HasColumnName("item_id").HasMaxLength(100);
            e.Property(p => p.ItemKind).HasColumnName("item_kind").HasMaxLength(32);
            e.Property(p => p.GrowthLevel).HasColumnName("growth_level");
            e.Property(p => p.SourceType).HasColumnName("source_type").HasMaxLength(32);
            e.Property(p => p.DetailsJson).HasColumnName("details_json");
            e.Property(p => p.Version).HasColumnName("version").IsConcurrencyToken();
            e.Property(p => p.CreatedAt).HasColumnName("created_at").HasColumnType("datetime2(3)");
            e.Property(p => p.UpdatedAt).HasColumnName("updated_at").HasColumnType("datetime2(3)");
            e.Property(p => p.CreatedBy).HasColumnName("created_by");
            e.Property(p => p.UpdatedBy).HasColumnName("updated_by");
            e.Property(p => p.IsDeleted).HasColumnName("is_deleted");
            e.Property(p => p.DeletedAt).HasColumnName("deleted_at").HasColumnType("datetime2(3)");
            e.HasIndex(p => new { p.DeletedAt, p.InstanceId })
                .HasDatabaseName("IX_stella_item_instance_deleted_at")
                .HasFilter("[is_deleted] = 1 AND [deleted_at] IS NOT NULL");
            e.HasOne<AccountEntity>().WithMany().HasForeignKey(p => p.AccountId).OnDelete(DeleteBehavior.NoAction);
            e.HasIndex(p => new { p.AccountId, p.IsDeleted }).HasDatabaseName("IX_stella_item_instance_owner");
        });
    }
}
