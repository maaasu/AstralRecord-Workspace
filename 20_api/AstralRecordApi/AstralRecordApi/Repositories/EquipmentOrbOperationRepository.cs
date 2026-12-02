using System.Data;
using System.Globalization;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using AstralRecordApi.Data;
using AstralRecordApi.Data.Entities;
using AstralRecordApi.Models;
using AstralRecordApi.Utilities;
using Microsoft.EntityFrameworkCore;

namespace AstralRecordApi.Repositories;

/// <summary>
/// オーブ支払い、抽選、装備更新、結果台帳を AstralRecord DB の同一 transaction で確定する。
/// </summary>
public class EquipmentOrbOperationRepository(
    AstralRecordDbContext dbContext,
    IItemRepository itemRepository,
    IEnchantRepository enchantRepository) : IEquipmentOrbOperationRepository
{
    private const string GameProfile = "GAME";
    private static readonly JsonSerializerOptions JsonOptions = new(JsonSerializerDefaults.Web);

    /// <inheritdoc />
    public async Task<EquipmentOrbOperationResponse> ExecuteAsync(EquipmentOrbOperationRequest request)
    {
        var normalizedOrbItemId = NormalizeId(request.OrbItemId);
        var normalizedRuneItemId = string.IsNullOrWhiteSpace(request.RuneItemId)
            ? null : NormalizeId(request.RuneItemId);
        var requestHash = ComputeRequestHash(request, normalizedOrbItemId);
        var strategy = dbContext.Database.CreateExecutionStrategy();
        return await strategy.ExecuteAsync(async () =>
        {
            // ExecutionStrategy は同じ scoped DbContext で callback を再実行する。
            // 前回 attempt の Added ledger / Modified payment / equipment を再利用しない。
            dbContext.ChangeTracker.Clear();
            await using var transaction = await dbContext.Database.BeginTransactionAsync(IsolationLevel.Serializable);

            if (await PlayerAdminEditWriteGuard.IsBlockedAsync(dbContext, [request.AccountId]))
            {
                // A pre-lock committed operation may be retried after its HTTP reply
                // was lost. The immutable receipt is safe to replay without mutation.
                var prior = await FindLedgerForUpdateAsync(request.OperationId);
                if (prior is null || prior.AccountId != request.AccountId
                    || !string.Equals(prior.RequestHash, requestHash, StringComparison.Ordinal))
                    return Conflict(request.OperationId);
                return await WithCurrentEquipmentAsync(Deserialize(prior.ResultPayloadJson),
                    prior.AccountId, prior.EquipmentInstanceId);
            }

            // account を全プレイヤー状態更新の先頭ロックにして、snapshot 保存との逆順待機を防ぐ。
            await LockAccountAsync(request.AccountId);
            var existing = await FindLedgerForUpdateAsync(request.OperationId);
            if (existing is not null)
            {
                var replay = existing.AccountId == request.AccountId
                    && string.Equals(existing.RequestHash, requestHash, StringComparison.Ordinal)
                    ? await WithCurrentEquipmentAsync(
                        Deserialize(existing.ResultPayloadJson),
                        existing.AccountId,
                        existing.EquipmentInstanceId)
                    : Conflict(request.OperationId);
                await transaction.CommitAsync();
                return replay;
            }

            var now = DateTime.UtcNow;
            var orbItem = itemRepository.GetById(normalizedOrbItemId);
            var effect = orbItem?.Orb?.Effect;
            var operationType = effect?.Type?.Trim().ToUpperInvariant() ?? string.Empty;
            var resolvedOrbEntryId = request.OrbInventoryEntryId;

            async Task<EquipmentOrbOperationResponse> CompleteAsync(
                string result,
                EquipmentInstanceResponse? equipment = null,
                IReadOnlyCollection<Guid>? affected = null,
                bool paymentConsumed = false,
                bool enhancementSucceeded = false,
                string? failAction = null,
                double? successRate = null,
                int? repairedAmount = null,
                string? transitionName = null)
            {
                var response = new EquipmentOrbOperationResponse
                {
                    OperationId = request.OperationId,
                    Result = result,
                    OperationType = operationType,
                    Equipment = equipment,
                    // 解決済みの通常消費順オーブentry、または解決前はPluginの直近候補を返す。
                    AffectedInventoryEntryIds = (affected ?? [resolvedOrbEntryId])
                        .Append(request.OrbInventoryEntryId)
                        .Distinct()
                        .Order()
                        .ToArray(),
                    PaymentConsumed = paymentConsumed,
                    EnhancementSucceeded = enhancementSucceeded,
                    FailAction = failAction,
                    SuccessRate = successRate,
                    RepairedAmount = repairedAmount,
                    TransitionName = transitionName,
                };
                var payload = JsonSerializer.Serialize(response, JsonOptions);
                dbContext.EquipmentOrbOperations.Add(new EquipmentOrbOperationEntity
                {
                    OperationId = request.OperationId,
                    AccountId = request.AccountId,
                    EquipmentInstanceId = request.EquipmentInstanceId,
                    OrbInventoryEntryId = resolvedOrbEntryId,
                    OrbItemId = normalizedOrbItemId,
                    OperationType = operationType,
                    RequestHash = requestHash,
                    ResultCode = result,
                    ResultPayloadJson = payload,
                    PaymentConsumed = paymentConsumed,
                    AffectedInventoryEntryIdsJson = JsonSerializer.Serialize(response.AffectedInventoryEntryIds),
                    CreatedAt = now,
                    CompletedAt = now,
                    CreatedBy = request.AccountId,
                });
                await dbContext.SaveChangesAsync();
                var current = await WithCurrentEquipmentAsync(
                    response,
                    request.AccountId,
                    request.EquipmentInstanceId);
                await transaction.CommitAsync();
                return current;
            }

            var hasActiveListing = await MarketListingRangeLock.HasActiveOrSuspendedAsync(
                dbContext,
                "EQUIPMENT",
                request.EquipmentInstanceId);
            var instance = await FindEquipmentForUpdateAsync(request.EquipmentInstanceId);
            if (hasActiveListing)
                return await CompleteAsync("NOT_ELIGIBLE");

            if (instance is null
                || instance.AccountId != request.AccountId
                || instance.IsDeleted
                || effect is null
                || string.IsNullOrWhiteSpace(operationType))
            {
                return await CompleteAsync("NOT_ELIGIBLE");
            }

            var equipmentItem = itemRepository.GetById(instance.ItemId);
            if (equipmentItem?.Equipment is null)
                return await CompleteAsync("NOT_ELIGIBLE");

            var normalEntries = await FindOwnedNormalEntriesAsync(request.AccountId);
            if (!await IsTargetPresentForUpdateAsync(
                    request.AccountId,
                    request.EquipmentInstanceId,
                    normalEntries))
                return await CompleteAsync("NOT_ELIGIBLE");

            var orbEntry = normalEntries.FirstOrDefault(entry =>
                !entry.IsDeleted
                && entry.Quantity > 0
                && IsNormalStackEntry(entry)
                && IdEquals(entry.ItemCategory, "ORB")
                && IdEquals(entry.ItemId, normalizedOrbItemId));
            if (orbEntry is null)
                return await CompleteAsync("PAYMENT_UNAVAILABLE");
            resolvedOrbEntryId = orbEntry.InventoryEntryId;

            var affectedEntryIds = new HashSet<Guid>();
            var requiredMaterials = new Dictionary<string, long>(StringComparer.OrdinalIgnoreCase);
            string? returnedRuneItemId = null;
            long requiredGold = effect.ChargeSaleValue
                && (IdEquals(operationType, "ENHANCE")
                    || IdEquals(operationType, "REPAIR")
                    || IdEquals(operationType, "TRANSCENDENCE"))
                ? Math.Max(0, orbItem!.SaleValue)
                : 0L;
            var currentEnchants = await dbContext.EquipmentInstanceEnchants
                .Where(enchant => enchant.EquipmentInstanceId == instance.EquipmentInstanceId)
                .OrderBy(enchant => enchant.SlotIndex)
                .ToListAsync();
            var initialEnhanceLevel = instance.EnhanceLevel;
            var initialTranscendenceRank = instance.TranscendenceRank;
            if (request.ClientState is not null
                && !MatchesClientBaseState(
                    request.ClientState,
                    initialEnhanceLevel,
                    initialTranscendenceRank))
                return await CompleteAsync("INVALID");

            bool enhancementSucceeded = false;
            string? failAction = null;
            double? successRate = null;
            int? repairedAmount = null;
            string? transitionName = null;

            switch (operationType)
            {
                case "ENHANCE":
                {
                    if (!MatchesTargetSlot(effect, equipmentItem.Equipment.Slot)
                        || !MatchesRank(effect, instance.TranscendenceRank))
                        return await CompleteAsync("NOT_ELIGIBLE");

                    var maxLevel = GetEffectiveEnhanceMaxLevel(equipmentItem.Equipment, instance.TranscendenceRank);
                    var targetLevel = instance.EnhanceLevel + 1;
                    var level = equipmentItem.Equipment.Enhance?.Levels
                        .FirstOrDefault(candidate => candidate.Level == targetLevel);
                    if (level is null || targetLevel > maxLevel)
                        return await CompleteAsync("NOT_ELIGIBLE");

                    successRate = Math.Clamp(level.SuccessRate, 0.0F, 1.0F);
                    failAction = NormalizeFailAction(level.FailAction);
                    var clientState = request.ClientState;
                    if (clientState is null)
                    {
                        enhancementSucceeded = Random.Shared.NextDouble() < successRate.Value;
                    }
                    else
                    {
                        if (!clientState.EnhancementSucceeded.HasValue
                            || !clientState.EnhanceLevel.HasValue)
                            return await CompleteAsync("INVALID");
                        enhancementSucceeded = clientState.EnhancementSucceeded.Value;
                        if ((successRate.Value <= 0.0D && enhancementSucceeded)
                            || (successRate.Value >= 1.0D && !enhancementSucceeded))
                            return await CompleteAsync("INVALID");
                    }
                    var appliedLevel = clientState?.EnhanceLevel
                        ?? (enhancementSucceeded
                            ? targetLevel
                            : failAction switch
                            {
                                "SET_LEVEL" => Math.Clamp(level.FailTargetLevel ?? instance.EnhanceLevel, 0, maxLevel),
                                "DECREASE_ONE" => Math.Max(0, instance.EnhanceLevel - 1),
                                _ => instance.EnhanceLevel,
                            });
                    var expectedAppliedLevel = enhancementSucceeded
                        ? targetLevel
                        : failAction switch
                        {
                            "SET_LEVEL" => Math.Clamp(level.FailTargetLevel ?? instance.EnhanceLevel, 0, maxLevel),
                            "DECREASE_ONE" => Math.Max(0, instance.EnhanceLevel - 1),
                            _ => instance.EnhanceLevel,
                        };
                    if (appliedLevel != expectedAppliedLevel)
                        return await CompleteAsync("INVALID");
                    ApplyEnhanceLevel(instance, equipmentItem.Equipment, appliedLevel);
                    break;
                }
                case "REPAIR":
                {
                    if (!MatchesOptionalTargetSlot(effect, equipmentItem.Equipment.Slot)
                        || !MatchesRank(effect, instance.TranscendenceRank)
                        || !instance.DurabilityMax.HasValue
                        || !instance.DurabilityValue.HasValue
                        || instance.DurabilityValue.Value >= instance.DurabilityMax.Value)
                        return await CompleteAsync("NOT_ELIGIBLE");

                    var before = instance.DurabilityValue.Value;
                    var after = effect.RepairFull
                        ? instance.DurabilityMax.Value
                        : Math.Min(instance.DurabilityMax.Value, before + Math.Max(0, effect.RepairAmount ?? 0));
                    if (after <= before)
                        return await CompleteAsync("NOT_ELIGIBLE");
                    instance.DurabilityValue = after;
                    repairedAmount = after - before;
                    break;
                }
                case "TRANSCENDENCE":
                {
                    var target = equipmentItem.Equipment.Transcendence
                        .Where(candidate => candidate.Rank > instance.TranscendenceRank)
                        .OrderBy(candidate => candidate.Rank)
                        .FirstOrDefault();
                    if (target is null
                        || !MatchesTranscendenceRank(effect, instance.TranscendenceRank, target.Rank)
                        || instance.EnhanceLevel < GetEffectiveEnhanceMaxLevel(
                            equipmentItem.Equipment, instance.TranscendenceRank)
                        || instance.EnhanceLevel < target.RequiredEnhanceLevel)
                        return await CompleteAsync("NOT_ELIGIBLE");

                    foreach (var material in target.RequiredMaterials)
                    {
                        if (string.IsNullOrWhiteSpace(material.ItemId) || material.Amount <= 0)
                            return await CompleteAsync("NOT_ELIGIBLE");
                        requiredMaterials[NormalizeId(material.ItemId)] = checked(
                            requiredMaterials.GetValueOrDefault(NormalizeId(material.ItemId)) + material.Amount);
                    }
                    requiredGold = checked(requiredGold + Math.Max(0, target.RequiredCurrency));
                    instance.TranscendenceRank = target.Rank;
                    if (target.Overrides?.Rune is not null
                        && !string.IsNullOrWhiteSpace(target.Overrides.Rune.MaxSlots))
                        instance.RuneMaxSlots = RangeValueResolver.ResolveInt(target.Overrides.Rune.MaxSlots);
                    transitionName = string.IsNullOrWhiteSpace(target.Name)
                        ? target.Overrides?.Name ?? "次の状態"
                        : target.Name;
                    break;
                }
                case "ENCHANT":
                {
                    var enchantResult = ApplyEnchant(
                        request.AccountId,
                        instance,
                        equipmentItem.Equipment,
                        effect,
                        currentEnchants,
                        now);
                    if (enchantResult != "APPLIED")
                        return await CompleteAsync(enchantResult);
                    break;
                }
                case "RUNE_ATTACH":
                {
                    var runeItem = normalizedRuneItemId is null ? null : itemRepository.GetById(normalizedRuneItemId);
                    var currentRunes = await dbContext.EquipmentInstanceRunes
                        .Where(rune => rune.EquipmentInstanceId == instance.EquipmentInstanceId).ToListAsync();
                    var runeSlot = NextRuneSlot(currentRunes, instance.RuneMaxSlots);
                    if (runeItem?.Rune is null || !CanAttachRune(equipmentItem.Equipment, runeItem, instance)
                        || runeSlot < 0)
                        return await CompleteAsync("NOT_ELIGIBLE");
                    if (!normalEntries.Any(entry => IsNormalStackEntry(entry) && entry.Quantity > 0
                            && IdEquals(entry.ItemCategory, "RUNE") && IdEquals(entry.ItemId, normalizedRuneItemId)))
                        return await CompleteAsync("PAYMENT_UNAVAILABLE");
                    await dbContext.EquipmentInstanceRunes.AddAsync(new EquipmentInstanceRuneEntity
                    {
                        RuneId = Guid.NewGuid(), EquipmentInstanceId = instance.EquipmentInstanceId,
                        SlotIndex = runeSlot, ItemId = normalizedRuneItemId!, CreatedAt = now, UpdatedAt = now,
                        CreatedBy = request.AccountId, UpdatedBy = request.AccountId,
                    });
                    requiredMaterials[normalizedRuneItemId!] = 1L;
                    break;
                }
                case "RUNE_DETACH":
                {
                    if (!request.RuneSlotIndex.HasValue)
                        return await CompleteAsync("NOT_ELIGIBLE");
                    var equippedRune = await dbContext.EquipmentInstanceRunes.FirstOrDefaultAsync(rune =>
                        rune.EquipmentInstanceId == instance.EquipmentInstanceId && rune.SlotIndex == request.RuneSlotIndex.Value);
                    if (equippedRune is null || string.IsNullOrWhiteSpace(equippedRune.ItemId))
                        return await CompleteAsync("NO_CANDIDATE");
                    returnedRuneItemId = NormalizeId(equippedRune.ItemId);
                    if (!await CanReturnRuneAsync(request.AccountId))
                        return await CompleteAsync("PAYMENT_UNAVAILABLE");
                    dbContext.EquipmentInstanceRunes.Remove(equippedRune);
                    break;
                }
                default:
                    return await CompleteAsync("NOT_ELIGIBLE");
            }

            if (request.ClientState is not null
                && !MatchesClientEquipmentState(request.ClientState, instance))
            {
                // Discard provisional equipment/child mutations before saving
                // the rejection ledger, just as for an unavailable payment.
                dbContext.ChangeTracker.Clear();
                return await CompleteAsync("INVALID");
            }

            var paymentAvailable = HasMaterials(normalEntries, requiredMaterials, normalizedOrbItemId)
                && await HasGoldAsync(request.AccountId, requiredGold);
            if (!paymentAvailable)
            {
                dbContext.ChangeTracker.Clear();
                return await CompleteAsync("PAYMENT_UNAVAILABLE");
            }

            ConsumeEntry(orbEntry, 1L, request.AccountId, now, affectedEntryIds);
            foreach (var requirement in requiredMaterials.OrderBy(pair => pair.Key, StringComparer.OrdinalIgnoreCase))
            {
                var remaining = requirement.Value;
                foreach (var entry in normalEntries.Where(entry =>
                             IsNormalStackEntry(entry)
                             && entry.Quantity > 0
                             && IdEquals(entry.ItemId, requirement.Key)))
                {
                    if (remaining <= 0)
                        break;
                    var consumed = Math.Min(entry.Quantity, remaining);
                    ConsumeEntry(entry, consumed, request.AccountId, now, affectedEntryIds);
                    remaining -= consumed;
                }
            }
            if (requiredGold > 0)
                await RewriteGoldBalanceAsync(request.AccountId, requiredGold, request.AccountId, now, affectedEntryIds);
            if (returnedRuneItemId is not null)
            {
                if (!await ReturnRuneAsync(request.AccountId, normalEntries, returnedRuneItemId, now, affectedEntryIds))
                {
                    // 支払い後に返却先のlong上限へ到達していた場合も、追跡状態を破棄して
                    // 支払い・装備変更を確定せず失敗台帳だけを残す。
                    dbContext.ChangeTracker.Clear();
                    return await CompleteAsync("PAYMENT_UNAVAILABLE");
                }
            }

            instance.UpdatedAt = AdvanceParentUpdatedAt(instance.UpdatedAt, now);
            instance.UpdatedBy = request.AccountId;
            var responseEquipment = await BuildResponseAsync(instance, currentEnchants);
            return await CompleteAsync(
                "APPLIED",
                responseEquipment,
                affectedEntryIds,
                paymentConsumed: true,
                enhancementSucceeded,
                failAction,
                successRate,
                repairedAmount,
                transitionName);
        });
    }

    /// <inheritdoc />
    public async Task<EquipmentOrbOperationResponse?> FindAsync(Guid operationId, Guid accountId)
    {
        var strategy = dbContext.Database.CreateExecutionStrategy();
        return await strategy.ExecuteAsync(async () =>
        {
            dbContext.ChangeTracker.Clear();
            await using var transaction = await dbContext.Database.BeginTransactionAsync(
                IsolationLevel.Serializable);
            var entity = await dbContext.EquipmentOrbOperations.AsNoTracking()
                .FirstOrDefaultAsync(operation => operation.OperationId == operationId
                    && operation.AccountId == accountId);
            var response = entity is null
                ? null
                : await WithCurrentEquipmentAsync(
                    Deserialize(entity.ResultPayloadJson),
                    entity.AccountId,
                    entity.EquipmentInstanceId);
            await transaction.CommitAsync();
            return response;
        });
    }

    private async Task<EquipmentOrbOperationResponse> WithCurrentEquipmentAsync(
        EquipmentOrbOperationResponse stored,
        Guid ledgerAccountId,
        Guid equipmentInstanceId)
    {
        var inventorySnapshot = await InventoryOperationSnapshotReader.ReadAsync(
            dbContext, ledgerAccountId, stored.AffectedInventoryEntryIds, includeCurrency: true);
        var instance = await dbContext.EquipmentInstances.AsNoTracking()
            .FirstOrDefaultAsync(candidate =>
                candidate.EquipmentInstanceId == equipmentInstanceId
                && candidate.AccountId == ledgerAccountId
                && !candidate.IsDeleted);
        if (instance is null
            || !await IsTargetPresentAsync(ledgerAccountId, equipmentInstanceId))
            return CopyWithEquipment(stored, null, false, inventorySnapshot);
        var enchants = await dbContext.EquipmentInstanceEnchants.AsNoTracking()
            .Where(enchant => enchant.EquipmentInstanceId == instance.EquipmentInstanceId)
            .OrderBy(enchant => enchant.SlotIndex)
            .ToListAsync();
        var current = await BuildResponseAsync(instance, enchants);
        return CopyWithEquipment(stored, current, true, inventorySnapshot);
    }

    private static EquipmentOrbOperationResponse CopyWithEquipment(
        EquipmentOrbOperationResponse stored,
        EquipmentInstanceResponse? equipment,
        bool targetAvailable,
        InventoryOperationSnapshotResponse inventorySnapshot)
        => new()
        {
            OperationId = stored.OperationId,
            Result = stored.Result,
            OperationType = stored.OperationType,
            Equipment = equipment,
            TargetAvailable = targetAvailable,
            AffectedInventoryEntryIds = stored.AffectedInventoryEntryIds,
            InventorySnapshot = inventorySnapshot,
            PaymentConsumed = stored.PaymentConsumed,
            EnhancementSucceeded = stored.EnhancementSucceeded,
            FailAction = stored.FailAction,
            SuccessRate = stored.SuccessRate,
            RepairedAmount = stored.RepairedAmount,
            TransitionName = stored.TransitionName,
        };

    /** replay応答でも対象の現在membershipを検証し、旧ownerへ装備を返さない。 */
    private async Task<bool> IsTargetPresentAsync(Guid accountId, Guid equipmentInstanceId)
    {
        var presentInInventory = await (from entry in dbContext.InventoryEntries.AsNoTracking()
                join inventory in dbContext.Inventories.AsNoTracking()
                    on entry.InventoryId equals inventory.InventoryId
                where inventory.AccountId == accountId
                      && !inventory.IsDeleted
                      && inventory.IsEnabled
                      && inventory.InventoryProfile == GameProfile
                      && (inventory.InventoryType == "BAG" || inventory.InventoryType == "HOTBAR")
                      && !entry.IsDeleted
                      && (entry.InstanceType == "EQUIPMENT" || entry.InstanceType == "equipment")
                      && (entry.ItemCategory == "EQUIPMENT" || entry.ItemCategory == "equipment")
                      && entry.InstanceId == equipmentInstanceId
                select entry).AnyAsync();
        if (presentInInventory)
            return true;

        return await (from slot in dbContext.EquipmentLoadoutSlots.AsNoTracking()
                      join loadout in dbContext.EquipmentLoadouts.AsNoTracking()
                          on slot.EquipmentLoadoutId equals loadout.EquipmentLoadoutId
                      where loadout.AccountId == accountId
                            && loadout.LoadoutProfile == GameProfile
                            && loadout.IsActive
                            && !loadout.IsDeleted
                            && !slot.IsDeleted
                            && slot.EquipmentInstanceId == equipmentInstanceId
                      select slot).AnyAsync();
    }

    private static bool MatchesClientBaseState(
        EquipmentOrbClientState client,
        int currentEnhanceLevel,
        int currentTranscendenceRank)
        => (!client.BaseEnhanceLevel.HasValue || client.BaseEnhanceLevel.Value == currentEnhanceLevel)
            && (!client.BaseTranscendenceRank.HasValue
                || client.BaseTranscendenceRank.Value == currentTranscendenceRank);

    private static bool MatchesClientEquipmentState(
        EquipmentOrbClientState client,
        EquipmentInstanceEntity instance)
        => !client.EnhanceLevel.HasValue || client.EnhanceLevel.Value == instance.EnhanceLevel;

    private string ApplyEnchant(
        Guid accountId,
        EquipmentInstanceEntity instance,
        ItemEquipmentResponse equipment,
        ItemOrbEffectResponse effect,
        List<EquipmentInstanceEnchantEntity> currentEnchants,
        DateTime now)
    {
        var operation = effect.EnchantOperation?.Trim().ToUpperInvariant() ?? string.Empty;
        var unlocked = currentEnchants.Where(enchant => !enchant.IsLocked).ToList();
        if (operation is "REMOVE_RANDOM" or "LOCK_FIRST")
        {
            if (unlocked.Count == 0)
                return "NO_SLOT";
            var selected = operation == "LOCK_FIRST"
                ? unlocked.MinBy(enchant => enchant.SlotIndex)!
                : unlocked[Random.Shared.Next(unlocked.Count)];
            if (operation == "REMOVE_RANDOM")
            {
                dbContext.EquipmentInstanceEnchants.Remove(selected);
                currentEnchants.Remove(selected);
            }
            else
            {
                selected.IsLocked = true;
                selected.UpdatedAt = now;
                selected.UpdatedBy = accountId;
            }
            return "APPLIED";
        }
        var maxSlots = GetEffectiveEnchantMaxSlots(equipment, instance.TranscendenceRank);
        var enchantMaster = string.IsNullOrWhiteSpace(effect.EnchantMasterId)
            ? null
            : enchantRepository.GetById(effect.EnchantMasterId);
        var equipmentType = ResolveEnchantEquipmentType(equipment.Slot);
        var target = enchantMaster?.Targets.FirstOrDefault(candidate =>
            IdEquals(candidate.EquipmentType, equipmentType));
        if (maxSlots <= 0 || target is null)
            return "NOT_ELIGIBLE";

        var uniqueCandidates = target.Entries
            .Where(IsValidEnchantEntry)
            .GroupBy(entry => entry.EffectId, StringComparer.OrdinalIgnoreCase)
            .Select(group => group.First())
            .ToList();
        if (operation == "REROLL_VALUE_RANDOM")
        {
            if (unlocked.Count == 0)
                return "NO_SLOT";
            // Every unlocked row must resolve before sampling to avoid biasing
            // random selection by filtering out legacy or custom effects.
            var resolved = unlocked.Select(current => new
            {
                Current = current,
                Entry = target.Entries.FirstOrDefault(candidate => IsValidEnchantEntry(candidate)
                    && IdEquals(candidate.EffectId, current.EffectId)
                    && IdEquals(candidate.Status, current.Status)
                    && IdEquals(candidate.Type, current.Type)),
            }).ToList();
            if (resolved.Any(candidate => candidate.Entry is null))
                return "NO_CANDIDATE";
            var chosen = resolved[Random.Shared.Next(resolved.Count)];
            var selected = chosen.Current;
            selected.Value = RangeValueResolver.ResolveDecimal(chosen.Entry!.Value);
            selected.EnchantMasterId = enchantMaster!.Id;
            selected.UpdatedAt = now;
            selected.UpdatedBy = accountId;
            return "APPLIED";
        }
        EquipmentInstanceEnchantEntity? overwriteTarget = null;
        IReadOnlyList<int> targetSlots;
        IReadOnlyList<EnchantEntryResponse> candidates;
        if (operation == "OVERWRITE_RANDOM")
        {
            if (unlocked.Count == 0)
                return "NO_SLOT";
            var viable = unlocked
                .Select(current => new
                {
                    Current = current,
                    Candidates = uniqueCandidates.Where(candidate =>
                        !currentEnchants.Any(other => other.EnchantId != current.EnchantId
                            && IsSameEnchantEffect(candidate, other))).ToList(),
                })
                .Where(candidate => candidate.Candidates.Count > 0)
                .ToList();
            if (viable.Count == 0)
                return "NO_CANDIDATE";
            var selected = viable[Random.Shared.Next(viable.Count)];
            overwriteTarget = selected.Current;
            targetSlots = [selected.Current.SlotIndex];
            candidates = selected.Candidates;
        }
        else
        {
            var emptySlots = GetAvailableSlotIndexes(currentEnchants, maxSlots);
            if (emptySlots.Count == 0)
                return "NO_SLOT";
            targetSlots = operation switch
            {
                "FILL_ONE_EMPTY" => [emptySlots[0]],
                "FILL_ALL_EMPTY" => emptySlots,
                _ => [],
            };
            if (targetSlots.Count == 0)
                return "NOT_ELIGIBLE";
            candidates = uniqueCandidates.Where(candidate =>
                !currentEnchants.Any(current => IsSameEnchantEffect(candidate, current))).ToList();
        }

        if (candidates.Count < targetSlots.Count)
            return "NO_CANDIDATE";
        var selectedEntries = SelectWeightedWithoutReplacement(candidates, targetSlots.Count);
        if (selectedEntries.Count != targetSlots.Count)
            return "NO_CANDIDATE";

        if (overwriteTarget is not null)
        {
            dbContext.EquipmentInstanceEnchants.Remove(overwriteTarget);
            currentEnchants.Remove(overwriteTarget);
        }
        var added = selectedEntries.Select((entry, index) => new EquipmentInstanceEnchantEntity
        {
            EnchantId = Guid.NewGuid(),
            EquipmentInstanceId = instance.EquipmentInstanceId,
            SlotIndex = targetSlots[index],
            EnchantMasterId = enchantMaster!.Id,
            EffectId = entry.EffectId,
            Status = entry.Status,
            Type = entry.Type,
            Value = RangeValueResolver.ResolveDecimal(entry.Value),
            CreatedAt = now,
            UpdatedAt = now,
            CreatedBy = accountId,
            UpdatedBy = accountId,
        }).ToList();
        dbContext.EquipmentInstanceEnchants.AddRange(added);
        currentEnchants.AddRange(added);
        return "APPLIED";
    }

    private async Task<EquipmentInstanceResponse> BuildResponseAsync(
        EquipmentInstanceEntity instance,
        IReadOnlyCollection<EquipmentInstanceEnchantEntity> currentEnchants)
    {
        var statRolls = await dbContext.EquipmentInstanceStatRolls.AsNoTracking()
            .Where(roll => roll.EquipmentInstanceId == instance.EquipmentInstanceId)
            .OrderBy(roll => roll.SortOrder)
            .ToListAsync();
        var runes = await dbContext.EquipmentInstanceRunes.AsNoTracking()
            .Where(rune => rune.EquipmentInstanceId == instance.EquipmentInstanceId)
            .OrderBy(rune => rune.SlotIndex)
            .ToListAsync();
        return new EquipmentInstanceResponse
        {
            EquipmentInstanceId = instance.EquipmentInstanceId,
            AccountId = instance.AccountId,
            ItemId = instance.ItemId,
            EnhanceLevel = instance.EnhanceLevel,
            RuneMaxSlots = instance.RuneMaxSlots,
            TranscendenceRank = instance.TranscendenceRank,
            DurabilityMax = instance.DurabilityMax,
            DurabilityValue = instance.DurabilityValue,
            IsProtected = instance.IsProtected,
            NexusOrigins = NexusScripture.ReadOrigins(instance.NexusOriginsJson),
            NexusRegisteredBooks = NexusScripture.IsScripture(instance.ItemId)
                ? await EquipmentRepository.ReadNexusRegisteredBooksAsync(dbContext, instance)
                : [],
            CreatedAt = instance.CreatedAt,
            UpdatedAt = instance.UpdatedAt,
            StatRolls = statRolls.Select(roll => new EquipmentInstanceStatRollResponse
            {
                StatRollId = roll.StatRollId,
                Status = roll.Status,
                Min = roll.RandomMin,
                Max = roll.RandomMax,
                SortOrder = roll.SortOrder,
            }).ToList(),
            Enchants = currentEnchants.OrderBy(enchant => enchant.SlotIndex).Select(enchant =>
                new EquipmentInstanceEnchantResponse
                {
                    EnchantId = enchant.EnchantId,
                    EquipmentInstanceId = enchant.EquipmentInstanceId,
                    SlotIndex = enchant.SlotIndex,
                    EnchantMasterId = enchant.EnchantMasterId,
                    EffectId = enchant.EffectId,
                    Status = enchant.Status,
                    Type = enchant.Type,
                    Value = enchant.Value,
                    IsLocked = enchant.IsLocked,
                    CreatedAt = enchant.CreatedAt,
                    UpdatedAt = enchant.UpdatedAt,
                    CreatedBy = enchant.CreatedBy,
                    UpdatedBy = enchant.UpdatedBy,
                }).ToList(),
            Runes = runes.Select(rune => new EquipmentInstanceRuneResponse
            {
                RuneId = rune.RuneId,
                EquipmentInstanceId = rune.EquipmentInstanceId,
                SlotIndex = rune.SlotIndex,
                ItemId = rune.ItemId,
                CreatedAt = rune.CreatedAt,
                UpdatedAt = rune.UpdatedAt,
                CreatedBy = rune.CreatedBy,
                UpdatedBy = rune.UpdatedBy,
            }).ToList(),
        };
    }

    private async Task<EquipmentOrbOperationEntity?> FindLedgerForUpdateAsync(Guid operationId)
    {
        if (dbContext.Database.IsSqlServer())
        {
            return await dbContext.EquipmentOrbOperations
                .FromSqlInterpolated($"""
                    SELECT * FROM [dbo].[equipment_orb_operation] WITH (UPDLOCK, HOLDLOCK)
                    WHERE [operation_id] = {operationId}
                    """)
                .SingleOrDefaultAsync();
        }
        return await dbContext.EquipmentOrbOperations
            .SingleOrDefaultAsync(operation => operation.OperationId == operationId);
    }

    private async Task LockAccountAsync(Guid accountId)
    {
        if (dbContext.Database.IsSqlServer())
        {
            await dbContext.Accounts.FromSqlInterpolated($"""
                SELECT * FROM [dbo].[account] WITH (UPDLOCK, HOLDLOCK)
                WHERE [uuid] = {accountId}
                """).SingleOrDefaultAsync();
            return;
        }
        await dbContext.Accounts.SingleOrDefaultAsync(account => account.Uuid == accountId);
    }

    private async Task<EquipmentInstanceEntity?> FindEquipmentForUpdateAsync(Guid equipmentInstanceId)
    {
        if (dbContext.Database.IsSqlServer())
        {
            return await dbContext.EquipmentInstances
                .FromSqlInterpolated($"""
                    SELECT * FROM [dbo].[equipment_instance] WITH (UPDLOCK, HOLDLOCK)
                    WHERE [equipment_instance_id] = {equipmentInstanceId}
                    """)
                .SingleOrDefaultAsync();
        }
        return await dbContext.EquipmentInstances
            .SingleOrDefaultAsync(instance => instance.EquipmentInstanceId == equipmentInstanceId);
    }

    private async Task<List<InventoryEntryEntity>> FindOwnedNormalEntriesAsync(Guid accountId)
    {
        List<InventoryEntryEntity> entries;
        if (dbContext.Database.IsSqlServer())
        {
            entries = await dbContext.InventoryEntries.FromSqlInterpolated($"""
                    SELECT entry.*
                    FROM [dbo].[inventory_entry] AS entry WITH (UPDLOCK, HOLDLOCK)
                    INNER JOIN [dbo].[inventory] AS inventory WITH (HOLDLOCK)
                        ON inventory.[inventory_id] = entry.[inventory_id]
                    WHERE inventory.[account_id] = {accountId}
                      AND inventory.[is_deleted] = 0
                      AND inventory.[is_enabled] = 1
                      AND inventory.[inventory_profile] = 'GAME'
                      AND inventory.[inventory_type] IN ('BAG', 'HOTBAR')
                      AND entry.[is_deleted] = 0
                    """).ToListAsync();
        }
        else
        {
            entries = await (from entry in dbContext.InventoryEntries
                             join inventory in dbContext.Inventories on entry.InventoryId equals inventory.InventoryId
                             where inventory.AccountId == accountId
                                   && !inventory.IsDeleted
                                   && inventory.IsEnabled
                                   && inventory.InventoryProfile == GameProfile
                                   && (inventory.InventoryType == "BAG" || inventory.InventoryType == "HOTBAR")
                                   && !entry.IsDeleted
                             select entry).ToListAsync();
        }

        var inventoryTypeById = await dbContext.Inventories
            .Where(inventory => inventory.AccountId == accountId
                                && !inventory.IsDeleted
                                && inventory.IsEnabled
                                && inventory.InventoryProfile == GameProfile
                                && (inventory.InventoryType == "BAG" || inventory.InventoryType == "HOTBAR"))
            .Select(inventory => new { inventory.InventoryId, inventory.InventoryType })
            .ToDictionaryAsync(inventory => inventory.InventoryId, inventory => inventory.InventoryType);
        return InventoryEntryConsumptionOrder.OrderNormalEntries(entries, inventoryTypeById).ToList();
    }

    private async Task<bool> IsTargetPresentForUpdateAsync(
        Guid accountId,
        Guid equipmentInstanceId,
        IReadOnlyCollection<InventoryEntryEntity> normalEntries)
    {
        if (normalEntries.Any(entry =>
                entry.InstanceId == equipmentInstanceId
                && IdEquals(entry.InstanceType, "EQUIPMENT")
                && IdEquals(entry.ItemCategory, "EQUIPMENT")))
            return true;

        if (dbContext.Database.IsSqlServer())
        {
            return await dbContext.EquipmentLoadoutSlots
                .FromSqlInterpolated($"""
                    SELECT slot.*
                    FROM [dbo].[equipment_loadout_slot] AS slot WITH (UPDLOCK, HOLDLOCK)
                    INNER JOIN [dbo].[equipment_loadout] AS loadout WITH (HOLDLOCK)
                        ON loadout.[equipment_loadout_id] = slot.[equipment_loadout_id]
                    WHERE loadout.[account_id] = {accountId}
                      AND loadout.[loadout_profile] = 'GAME'
                      AND loadout.[is_active] = 1
                      AND loadout.[is_deleted] = 0
                      AND slot.[is_deleted] = 0
                      AND slot.[equipment_instance_id] = {equipmentInstanceId}
                    """)
                .AnyAsync();
        }
        return await (from slot in dbContext.EquipmentLoadoutSlots
                      join loadout in dbContext.EquipmentLoadouts
                          on slot.EquipmentLoadoutId equals loadout.EquipmentLoadoutId
                      where loadout.AccountId == accountId
                            && loadout.LoadoutProfile == GameProfile
                            && loadout.IsActive
                            && !loadout.IsDeleted
                            && !slot.IsDeleted
                            && slot.EquipmentInstanceId == equipmentInstanceId
                      select slot).AnyAsync();
    }

    private async Task<bool> HasGoldAsync(Guid accountId, long requiredGold)
    {
        if (requiredGold <= 0)
            return true;
        var balance = await GoldCurrencyBalanceSupport.LoadForUpdateAsync(dbContext, accountId);
        return balance is not null && GoldCurrencyBalanceSupport.TotalGold(balance.Entries) >= requiredGold;
    }

    private async Task RewriteGoldBalanceAsync(
        Guid accountId,
        long requiredGold,
        Guid updatedBy,
        DateTime now,
        ISet<Guid> affectedEntryIds)
    {
        var balance = await GoldCurrencyBalanceSupport.LoadForUpdateAsync(dbContext, accountId)
            ?? throw new InvalidOperationException("Gold currency inventory was not found.");
        var total = GoldCurrencyBalanceSupport.TotalGold(balance.Entries);
        if (total < requiredGold)
            throw new InvalidOperationException("Gold balance changed during orb operation.");

        foreach (var entryId in await GoldCurrencyBalanceSupport.RewriteBalanceAsync(
                     dbContext,
                     balance,
                     total - requiredGold,
                     updatedBy,
                     now))
        {
            affectedEntryIds.Add(entryId);
        }
    }

    private static bool HasMaterials(
        IReadOnlyCollection<InventoryEntryEntity> entries,
        IReadOnlyDictionary<string, long> requirements,
        string orbItemId)
    {
        return requirements.All(requirement =>
        {
            var required = requirement.Value + (IdEquals(requirement.Key, orbItemId) ? 1L : 0L);
            return entries
                .Where(entry => IsNormalStackEntry(entry)
                                && entry.Quantity > 0
                                && IdEquals(entry.ItemId, requirement.Key))
                .Sum(entry => entry.Quantity) >= required;
        });
    }

    private static bool IsNormalStackEntry(InventoryEntryEntity entry) =>
        !entry.IsDeleted
        && entry.InstanceId is null
        && string.IsNullOrWhiteSpace(entry.InstanceType);

    private Task<bool> CanReturnRuneAsync(Guid accountId) =>
        dbContext.Inventories.AsNoTracking().AnyAsync(inventory =>
            inventory.AccountId == accountId
            && !inventory.IsDeleted
            && inventory.IsEnabled
            && inventory.InventoryProfile == GameProfile
            && inventory.InventoryType == "BAG");

    private async Task<bool> ReturnRuneAsync(Guid accountId, ICollection<InventoryEntryEntity> entries, string itemId,
        DateTime now, ISet<Guid> affectedEntryIds)
    {
        var maxStack = Math.Max(1, itemRepository.GetById(itemId)?.MaxStack ?? 64);
        var inventory = await dbContext.Inventories.FirstAsync(candidate => candidate.AccountId == accountId
            && !candidate.IsDeleted && candidate.IsEnabled && candidate.InventoryProfile == GameProfile
            && candidate.InventoryType == "BAG");
        // slot 未指定の通常 entry は DB の (inventory_id, item_id) 一意キーで集約する。
        // item_category は同キーに含まれないため、既存行の選択条件に使用しない。
        var existing = entries.FirstOrDefault(entry => entry.InventoryId == inventory.InventoryId
            && IsNormalStackEntry(entry)
            && entry.SlotIndex is null
            && IdEquals(entry.ItemId, itemId))
            ?? entries.FirstOrDefault(entry => entry.InventoryId == inventory.InventoryId
                && IsNormalStackEntry(entry)
                && entry.SlotIndex.HasValue
                && entry.Quantity < maxStack
                && IdEquals(entry.ItemId, itemId));
        if (existing is not null)
        {
            if (existing.Quantity == long.MaxValue)
                return false;
            existing.Quantity = checked(existing.Quantity + 1);
            existing.UpdatedAt = now;
            existing.UpdatedBy = accountId;
            affectedEntryIds.Add(existing.InventoryEntryId);
            return true;
        }
        var created = new InventoryEntryEntity
        {
            InventoryEntryId = Guid.NewGuid(), InventoryId = inventory.InventoryId, SlotIndex = null,
            ItemCategory = "rune", ItemId = itemId, Quantity = 1, CreatedAt = now, UpdatedAt = now,
            CreatedBy = accountId, UpdatedBy = accountId,
        };
        await dbContext.InventoryEntries.AddAsync(created);
        entries.Add(created);
        affectedEntryIds.Add(created.InventoryEntryId);
        return true;
    }

    private static int NextRuneSlot(IReadOnlyCollection<EquipmentInstanceRuneEntity> runes, int maxSlots)
    {
        var used = runes.Select(rune => rune.SlotIndex).ToHashSet();
        for (var index = 0; index < Math.Max(0, maxSlots); index++)
        {
            if (!used.Contains(index))
                return index;
        }
        return -1;
    }

    private static bool CanAttachRune(ItemEquipmentResponse equipment, ItemResponse runeItem, EquipmentInstanceEntity instance)
    {
        if (equipment.Rune is null || runeItem.Rune is null || instance.RuneMaxSlots <= 0
            || instance.EnhanceLevel < runeItem.Rune.RequiredEnhanceLevel)
            return false;
        return RuneTargetMatcher.Matches(equipment, runeItem.Rune);
    }

    private static void ConsumeEntry(
        InventoryEntryEntity entry,
        long amount,
        Guid updatedBy,
        DateTime now,
        ISet<Guid> affectedEntryIds)
    {
        if (amount <= 0 || entry.Quantity < amount)
            throw new InvalidOperationException("Inventory payment changed during orb operation.");
        if (entry.Quantity == amount)
        {
            entry.IsDeleted = true;
            entry.DeletedAt = now;
        }
        else
            entry.Quantity -= amount;
        entry.UpdatedAt = now;
        entry.UpdatedBy = updatedBy;
        affectedEntryIds.Add(entry.InventoryEntryId);
    }

    private static void ApplyEnhanceLevel(
        EquipmentInstanceEntity instance,
        ItemEquipmentResponse equipment,
        int targetLevel)
    {
        var currentBonus = equipment.Enhance?.Levels
            .Where(level => level.Level <= instance.EnhanceLevel)
            .Sum(level => level.DurabilityBonus ?? 0) ?? 0;
        var targetBonus = equipment.Enhance?.Levels
            .Where(level => level.Level <= targetLevel)
            .Sum(level => level.DurabilityBonus ?? 0) ?? 0;
        var delta = targetBonus - currentBonus;
        instance.EnhanceLevel = targetLevel;
        if (delta != 0 && instance.DurabilityMax.HasValue && instance.DurabilityValue.HasValue)
        {
            instance.DurabilityMax += delta;
            instance.DurabilityValue = Math.Clamp(instance.DurabilityValue.Value + delta, 0,
                instance.DurabilityMax.Value);
        }
    }

    private static bool MatchesOptionalTargetSlot(ItemOrbEffectResponse effect, string slot)
        => effect.TargetSlots.Count == 0 || MatchesTargetSlot(effect, slot);

    private static bool MatchesTargetSlot(ItemOrbEffectResponse effect, string slot)
        => effect.TargetSlots.Any(target => IdEquals(target, slot));

    private static bool MatchesRank(ItemOrbEffectResponse effect, int currentRank)
    {
        if (!effect.Rank.HasValue)
            return true;
        return IdEquals(effect.RankMode, "AT_MOST")
            ? currentRank <= effect.Rank.Value
            : currentRank == effect.Rank.Value;
    }

    private static bool MatchesTargetRank(ItemOrbEffectResponse effect, int targetRank)
    {
        if (!effect.Rank.HasValue)
            return false;
        return IdEquals(effect.RankMode, "AT_MOST")
            ? targetRank <= effect.Rank.Value
            : targetRank == effect.Rank.Value;
    }

    private static bool MatchesTranscendenceRank(
        ItemOrbEffectResponse effect,
        int currentRank,
        int targetRank)
        => IdEquals(effect.RankBasis, "CURRENT")
            ? MatchesRank(effect, currentRank)
            : IdEquals(effect.RankBasis, "TARGET") && MatchesTargetRank(effect, targetRank);

    private static string NormalizeFailAction(string? value)
        => value?.Trim().ToUpperInvariant() switch
        {
            "SET_LEVEL" => "SET_LEVEL",
            "DECREASE_ONE" => "DECREASE_ONE",
            _ => "NONE",
        };

    private static bool IsSameEnchantEffect(
        EnchantEntryResponse candidate,
        EquipmentInstanceEnchantEntity current)
    {
        if (IdEquals(candidate.EffectId, current.EffectId))
            return true;
        if (!current.EffectId.StartsWith("legacy_", StringComparison.OrdinalIgnoreCase)
            || !IdEquals(candidate.Status, current.Status)
            || !IdEquals(candidate.Type, current.Type))
            return false;
        var (minText, maxText) = RangeValueResolver.SplitRange(candidate.Value);
        return decimal.TryParse(minText, NumberStyles.Number, CultureInfo.InvariantCulture, out var min)
            && decimal.TryParse(maxText, NumberStyles.Number, CultureInfo.InvariantCulture, out var max)
            && current.Value >= Math.Min(min, max)
            && current.Value <= Math.Max(min, max);
    }

    private static bool IsValidEnchantEntry(EnchantEntryResponse entry)
        => !string.IsNullOrWhiteSpace(entry.EffectId)
            && !string.IsNullOrWhiteSpace(entry.Status)
            && !string.IsNullOrWhiteSpace(entry.Type)
            && !string.IsNullOrWhiteSpace(entry.Value)
            && entry.Weight > 0;

    private static IReadOnlyList<EnchantEntryResponse> SelectWeightedWithoutReplacement(
        IReadOnlyList<EnchantEntryResponse> entries,
        int count)
    {
        var remaining = entries.ToList();
        var selected = new List<EnchantEntryResponse>(count);
        while (selected.Count < count && remaining.Count > 0)
        {
            long totalWeight = 0L;
            foreach (var entry in remaining)
                totalWeight = checked(totalWeight + Math.Max((long)entry.Weight, 1L));
            var roll = Random.Shared.NextInt64(totalWeight);
            var selectedIndex = remaining.Count - 1;
            for (var index = 0; index < remaining.Count; index++)
            {
                var weight = Math.Max((long)remaining[index].Weight, 1L);
                if (roll >= weight)
                {
                    roll -= weight;
                    continue;
                }
                selectedIndex = index;
                break;
            }
            selected.Add(remaining[selectedIndex]);
            remaining.RemoveAt(selectedIndex);
        }
        return selected;
    }

    private static IReadOnlyList<int> GetAvailableSlotIndexes(
        IReadOnlyCollection<EquipmentInstanceEnchantEntity> enchants,
        int maxSlots)
    {
        var used = enchants.Select(enchant => enchant.SlotIndex).ToHashSet();
        return Enumerable.Range(0, maxSlots).Where(index => !used.Contains(index)).ToList();
    }

    private static int GetEffectiveEnchantMaxSlots(ItemEquipmentResponse equipment, int rank)
    {
        var max = equipment.Enchant?.MaxSlots ?? 0;
        foreach (var transition in equipment.Transcendence.OrderBy(candidate => candidate.Rank))
        {
            if (transition.Rank > rank)
                break;
            if (transition.Overrides?.Enchant is not null)
                max = transition.Overrides.Enchant.MaxSlots;
        }
        return max;
    }

    private static int GetEffectiveEnhanceMaxLevel(ItemEquipmentResponse equipment, int rank)
    {
        var max = equipment.Enhance?.MaxLevel ?? 0;
        foreach (var transition in equipment.Transcendence.OrderBy(candidate => candidate.Rank))
        {
            if (transition.Rank > rank)
                break;
            if (transition.Overrides?.Enhance is not null)
                max = transition.Overrides.Enhance.MaxLevel;
        }
        return max;
    }

    private static string ResolveEnchantEquipmentType(string slot) => slot.Trim().ToUpperInvariant() switch
    {
        "WEAPON" or "SUBWEAPON" => "WEAPON",
        "HEAD" or "CHEST" or "LEGS" or "FEET" => "ARMOR",
        "ACCESSORY" => "ACCESSORY",
        _ => string.Empty,
    };

    private static string ComputeRequestHash(EquipmentOrbOperationRequest request, string orbItemId)
    {
        var canonical = string.Join('|',
            request.OperationId.ToString("D"),
            request.AccountId.ToString("D"),
            request.EquipmentInstanceId.ToString("D"),
            request.OrbInventoryEntryId.ToString("D"),
            orbItemId,
            NormalizeId(request.RuneItemId),
            request.RuneSlotIndex?.ToString(CultureInfo.InvariantCulture) ?? string.Empty,
            JsonSerializer.Serialize(request.ClientState, JsonOptions));
        return Convert.ToHexString(SHA256.HashData(Encoding.UTF8.GetBytes(canonical)));
    }

    private static EquipmentOrbOperationResponse Deserialize(string payload)
        => JsonSerializer.Deserialize<EquipmentOrbOperationResponse>(payload, JsonOptions)
            ?? throw new InvalidOperationException("Stored orb operation payload is invalid.");

    private static EquipmentOrbOperationResponse Conflict(Guid operationId) => new()
    {
        OperationId = operationId,
        Result = "OPERATION_CONFLICT",
        OperationType = string.Empty,
    };

    private static bool IdEquals(string? left, string? right)
        => string.Equals(left?.Trim(), right?.Trim(), StringComparison.OrdinalIgnoreCase);

    private static DateTime AdvanceParentUpdatedAt(DateTime current, DateTime candidate)
        => candidate > current.AddMilliseconds(1) ? candidate : current.AddMilliseconds(1);

    private static string NormalizeId(string? value) => value?.Trim().ToLowerInvariant() ?? string.Empty;
}
