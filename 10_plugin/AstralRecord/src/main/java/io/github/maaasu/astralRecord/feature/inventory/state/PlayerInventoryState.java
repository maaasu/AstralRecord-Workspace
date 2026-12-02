package io.github.maaasu.astralRecord.feature.inventory.state;

import io.github.maaasu.astralRecord.feature.inventory.model.EquipmentLoadoutModel;
import io.github.maaasu.astralRecord.feature.inventory.model.EquipmentLoadoutSlotModel;
import io.github.maaasu.astralRecord.feature.inventory.model.InventoryEntryModel;
import io.github.maaasu.astralRecord.feature.inventory.model.InventoryInstanceType;
import io.github.maaasu.astralRecord.feature.inventory.model.InventoryModel;
import io.github.maaasu.astralRecord.feature.inventory.model.InventoryProfile;
import io.github.maaasu.astralRecord.feature.inventory.model.InventoryType;
import io.github.maaasu.astralRecord.feature.status.model.StatusDefaults;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 1 アカウント分のインベントリ・装備ロードアウト状態を保持する単一の真実源です。
 * <p>
 * 旧実装では {@code inventoryCache} / {@code entryWriteBuffer} / {@code hotbarEntryCache}
 * / {@code equipmentLoadoutCache} に状態を分散していましたが、それらを 1 インスタンスに統合し、
 * 全変更操作を本クラスの同期メソッドで処理することで二重持ちと書き込みレースを構造的に排除します。
 * <p>
 * 永続化は本クラスでは行いません。{@link #markDirty()} で「変更あり」を立て、
 * 60 秒間隔のオートセーブまたはログアウト処理が {@code InventoryPersistence} 経由で API へ反映します。
 */
public final class PlayerInventoryState {

    private final UUID accountId;
    /** インベントリ本体（profile 毎・種別毎に最大1件）。 */
    private final List<InventoryModel> inventories = new ArrayList<>();
    /** インベントリ毎の entry 一覧。 */
    private final Map<UUID, List<InventoryEntryModel>> entriesByInventoryId = new HashMap<>();
    /** 装備ロードアウト一覧（active 1 件 + 非アクティブ）。 */
    private final List<EquipmentLoadoutModel> loadouts = new ArrayList<>();
    /** metadataJson の API 保存が必要な inventoryId。 */
    private final Set<UUID> dirtyMetadataInventoryIds = new HashSet<>();
    /** entry または metadata の差分を持つ inventoryId。 */
    private final Set<UUID> dirtyInventoryIds = new HashSet<>();
    /** inventory ごとの変更・削除候補 entry ID。 */
    private final Map<UUID, Set<UUID>> dirtyEntryIdsByInventoryId = new HashMap<>();
    /** slot 差分を持つ loadoutId。 */
    private final Set<UUID> dirtyLoadoutIds = new HashSet<>();
    /** loadout ごとの変更・削除された slot key（slotType + slotIndex）。 */
    private final Map<UUID, Set<String>> dirtyLoadoutSlotKeys = new HashMap<>();
    private final Set<UUID> pendingEquipmentDeletions = new HashSet<>();
    private final Set<UUID> pendingPetDeletions = new HashSet<>();

    /** GUI 表示中のインベントリ種別。所持品統合後は BAG 固定。非永続。 */
    private @NotNull InventoryType displayedType = InventoryType.BAG;
    /** BAG 表示の先頭行（0 始まり）。非永続。 */
    private int bagScrollRow;
    /** 現在のステータスで利用可能な BAG 論理スロット数。非永続。 */
    private int bagSlotCapacity = (int) StatusDefaults.INVENTORY_SLOTS;
    /** ホットバー選択中スロット（DB slot_index 1〜9 / オフハンド 10）。非永続。 */
    private @Nullable Integer selectedHotbarSlot;
    /** ホットバーショートカット表示モード。非永続。 */
    private boolean hotbarShortcutMode;

    /** 変更ありフラグ。next autosave で永続化を試みる。 */
    private final AtomicBoolean dirty = new AtomicBoolean(false);

    /**
     * アカウント単位の状態を初期化します。
     *
     * @param accountId 対象アカウントID
     */
    public PlayerInventoryState(@NotNull UUID accountId) {
        this.accountId = accountId;
    }

    public @NotNull UUID getAccountId() {
        return accountId;
    }

    // ---------------------------------------------------------------
    // dirty flag
    // ---------------------------------------------------------------

    /**
     * 状態変更があったことを記録します。次回オートセーブで永続化が試行されます。
     */
    public synchronized void markDirty() {
        dirty.set(true);
    }

    /**
     * 現在の dirty 状態を取得しつつクリアします。永続化呼び出し側で利用してください。
     *
     * @return 直前まで dirty だった場合 true
     */
    public synchronized boolean takeAndClearDirty() {
        return dirty.getAndSet(false);
    }

    /**
     * 永続化に失敗した場合、変更を失わないため dirty フラグを戻します。
     */
    public synchronized void restoreDirty() {
        dirty.set(true);
    }

    public synchronized boolean isDirty() {
        return dirty.get();
    }

    /**
     * 確定済みの廃棄を次の保存へ登録します。
     * @param equipmentIds 廃棄した装備個体 ID
     * @param petIds 廃棄したペットと卵の個体 ID
     */
    public synchronized void queueInstanceDeletions(@NotNull Collection<UUID> equipmentIds,
                                                     @NotNull Collection<UUID> petIds) {
        pendingEquipmentDeletions.addAll(equipmentIds);
        pendingPetDeletions.addAll(petIds);
    }

    /** @return 保存応答をまだ確認していない個体廃棄があれば true */
    synchronized boolean hasPendingInstanceDeletions() {
        return !pendingEquipmentDeletions.isEmpty() || !pendingPetDeletions.isEmpty();
    }

    /** @return 保存待ちの装備個体 ID の不変コピー */
    synchronized @NotNull Set<UUID> snapshotPendingEquipmentDeletions() {
        return Set.copyOf(pendingEquipmentDeletions);
    }

    /** @return 保存待ちのペット個体 ID の不変コピー */
    synchronized @NotNull Set<UUID> snapshotPendingPetDeletions() {
        return Set.copyOf(pendingPetDeletions);
    }

    /**
     * 確認した保存要求に含まれる廃棄だけを保存待ちから除きます。
     * @param equipmentIds 送信した装備個体 ID
     * @param petIds 送信したペット個体 ID
     */
    synchronized void acknowledgeInstanceDeletions(@NotNull Set<UUID> equipmentIds, @NotNull Set<UUID> petIds) {
        pendingEquipmentDeletions.removeAll(equipmentIds);
        pendingPetDeletions.removeAll(petIds);
    }

    /**
     * 所持品とロードアウトの差し替えに失敗した場合に、保存差分ごと復元する処理を作ります。
     * 呼出元は取得から復元までこの state のロックを保持してください。
     * @return 差し替え前の状態を復元する処理
     */
    public synchronized @NotNull Runnable captureProgressionPresetRollback() {
        var inventoryBefore = snapshotInventoryMutationState();
        var previousLoadouts = List.copyOf(loadouts);
        var loadoutIds = Set.copyOf(dirtyLoadoutIds);
        var equipmentDeletions = Set.copyOf(pendingEquipmentDeletions);
        Map<UUID, Set<String>> slotKeys = new HashMap<>();
        dirtyLoadoutSlotKeys.forEach((id, values) -> slotKeys.put(id, Set.copyOf(values)));
        Integer selectedSlot = selectedHotbarSlot;
        return () -> {
            restoreInventoryMutationState(inventoryBefore);
            loadouts.clear();
            loadouts.addAll(previousLoadouts);
            dirtyLoadoutIds.clear();
            dirtyLoadoutIds.addAll(loadoutIds);
            dirtyLoadoutSlotKeys.clear();
            slotKeys.forEach((id, values) -> dirtyLoadoutSlotKeys.put(id, new HashSet<>(values)));
            pendingEquipmentDeletions.clear();
            pendingEquipmentDeletions.addAll(equipmentDeletions);
            selectedHotbarSlot = selectedSlot;
        };
    }

    // ---------------------------------------------------------------
    // inventories
    // ---------------------------------------------------------------

    /**
     * 全インベントリの不変スナップショットを返します。
     *
     * @return プロファイル・種別を問わない全インベントリ
     */
    public synchronized @NotNull List<InventoryModel> snapshotInventories() {
        return List.copyOf(inventories);
    }

    /**
     * 指定 inventoryId のインベントリを返します。
     *
     * @param inventoryId 対象UUID
     * @return 該当インベントリ。なければ null
     */
    public synchronized @Nullable InventoryModel findInventoryById(@NotNull UUID inventoryId) {
        for (InventoryModel inventory : inventories) {
            if (inventory.getInventoryId().equals(inventoryId)) {
                return inventory;
            }
        }
        return null;
    }

    /**
     * 指定 profile / 種別のインベントリを返します。
     *
     * @param profile プロファイル
     * @param inventoryType 種別
     * @return 該当インベントリ。なければ null
     */
    public synchronized @Nullable InventoryModel findInventory(
        @NotNull InventoryProfile profile,
        @NotNull InventoryType inventoryType
    ) {
        for (InventoryModel inventory : inventories) {
            if (profile.getCode().equalsIgnoreCase(inventory.getInventoryProfile())
                && inventory.getInventoryType() == inventoryType) {
                return inventory;
            }
        }
        return null;
    }

    /**
     * インベントリを追加または同一 inventoryId のものを置換します。entry リストは初期化されません。
     *
     * @param inventory 追加・置換するインベントリ
     */
    public synchronized void putInventory(@NotNull InventoryModel inventory) {
        inventories.removeIf(cached -> cached.getInventoryId().equals(inventory.getInventoryId()));
        inventories.add(inventory);
    }

    /**
     * 複数inventoryを変更する原子的操作向けに、親行・entry・dirty scope・表示種別を取得します。
     *
     * @return 現在のinventory変更状態を保持する不変スナップショット
     */
    public synchronized @NotNull InventoryMutationSnapshot snapshotInventoryMutationState() {
        return new InventoryMutationSnapshot(
            accountId,
            inventories,
            entriesByInventoryId,
            dirtyMetadataInventoryIds,
            dirtyInventoryIds,
            dirtyEntryIdsByInventoryId,
            displayedType,
            dirty.get()
        );
    }

    /**
     * 原子的inventory操作を、親行とdirty scopeを含む取得時点へ戻します。
     *
     * @param snapshot {@link #snapshotInventoryMutationState()} で取得した同一アカウントの状態
     * @throws IllegalArgumentException 別アカウントのスナップショットを指定した場合
     */
    public synchronized void restoreInventoryMutationState(@NotNull InventoryMutationSnapshot snapshot) {
        if (!accountId.equals(snapshot.accountId())) {
            throw new IllegalArgumentException("Inventory mutation snapshot belongs to another account");
        }
        inventories.clear();
        inventories.addAll(snapshot.inventories());
        entriesByInventoryId.clear();
        snapshot.entriesByInventoryId().forEach((inventoryId, entries) ->
            entriesByInventoryId.put(inventoryId, new ArrayList<>(entries)));
        dirtyMetadataInventoryIds.clear();
        dirtyMetadataInventoryIds.addAll(snapshot.dirtyMetadataInventoryIds());
        dirtyInventoryIds.clear();
        dirtyInventoryIds.addAll(snapshot.dirtyInventoryIds());
        dirtyEntryIdsByInventoryId.clear();
        snapshot.dirtyEntryIdsByInventoryId().forEach((inventoryId, entryIds) ->
            dirtyEntryIdsByInventoryId.put(inventoryId, new HashSet<>(entryIds)));
        displayedType = snapshot.displayedType();
        dirty.set(snapshot.dirty());
    }

    /**
     * 原子的inventory操作の補償点です。
     *
     * @param accountId 所有アカウントID
     * @param inventories 操作前の親inventory一覧
     * @param entriesByInventoryId 操作前のinventory別entry一覧
     * @param dirtyMetadataInventoryIds 操作前のmetadata dirty inventory ID
     * @param dirtyInventoryIds 操作前のdirty inventory ID
     * @param dirtyEntryIdsByInventoryId 操作前のinventory別dirty entry ID
     * @param displayedType 操作前の表示inventory種別
     * @param dirty 操作前の全体dirty状態
     */
    public record InventoryMutationSnapshot(
        @NotNull UUID accountId,
        @NotNull List<InventoryModel> inventories,
        @NotNull Map<UUID, List<InventoryEntryModel>> entriesByInventoryId,
        @NotNull Set<UUID> dirtyMetadataInventoryIds,
        @NotNull Set<UUID> dirtyInventoryIds,
        @NotNull Map<UUID, Set<UUID>> dirtyEntryIdsByInventoryId,
        @NotNull InventoryType displayedType,
        boolean dirty
    ) {
        public InventoryMutationSnapshot {
            inventories = List.copyOf(inventories);
            Map<UUID, List<InventoryEntryModel>> immutableEntries = new HashMap<>();
            entriesByInventoryId.forEach((inventoryId, entries) ->
                immutableEntries.put(inventoryId, List.copyOf(entries)));
            entriesByInventoryId = Map.copyOf(immutableEntries);
            dirtyMetadataInventoryIds = Set.copyOf(dirtyMetadataInventoryIds);
            dirtyInventoryIds = Set.copyOf(dirtyInventoryIds);
            Map<UUID, Set<UUID>> immutableDirtyEntries = new HashMap<>();
            dirtyEntryIdsByInventoryId.forEach((inventoryId, entryIds) ->
                immutableDirtyEntries.put(inventoryId, Set.copyOf(entryIds)));
            dirtyEntryIdsByInventoryId = Map.copyOf(immutableDirtyEntries);
        }
    }

    /**
     * API 側で再作成された inventory へ、キャッシュ済み inventory と entry の参照を移します。
     * <p>
     * 保存中に API の inventory 本体が失われた場合の復旧専用です。ローカル entry の内容は保持し、
     * 新しい inventory ID へ書き換えて次回の一括保存で再登録できる状態にします。
     *
     * @param oldInventoryId 失われた inventory ID
     * @param replacement 再取得または再作成した inventory
     */
    public synchronized void replaceInventoryReference(
        @NotNull UUID oldInventoryId,
        @NotNull InventoryModel replacement
    ) {
        for (int index = 0; index < inventories.size(); index++) {
            if (inventories.get(index).getInventoryId().equals(oldInventoryId)) {
                inventories.set(index, replacement);
                break;
            }
        }
        List<InventoryEntryModel> currentEntries = entriesByInventoryId.remove(oldInventoryId);
        if (currentEntries == null) {
            return;
        }
        List<InventoryEntryModel> reboundEntries = currentEntries.stream()
            .map(entry -> withInventoryId(entry, replacement.getInventoryId()))
            .toList();
        entriesByInventoryId.put(replacement.getInventoryId(), new ArrayList<>(reboundEntries));
    }

    /**
     * 指定インベントリの metadataJson を更新します。
     *
     * @param inventoryId 対象UUID
     * @param metadataJson 新しい metadata（null で消去）
     * @param updatedBy 更新者
     * @return 更新後インベントリ。対象が無ければ null
     */
    public synchronized @Nullable InventoryModel updateInventoryMetadata(
        @NotNull UUID inventoryId,
        @Nullable String metadataJson,
        @NotNull UUID updatedBy
    ) {
        for (int i = 0; i < inventories.size(); i++) {
            InventoryModel cached = inventories.get(i);
            if (!cached.getInventoryId().equals(inventoryId)) {
                continue;
            }
            InventoryModel updated = new InventoryModel(
                cached.getInventoryId(),
                cached.getAccountId(),
                cached.getInventoryType(),
                cached.getInventoryProfile(),
                cached.getSlotCapacity(),
                cached.isEnabled(),
                metadataJson,
                cached.getCreatedAt(),
                cached.getUpdatedAt(),
                cached.getCreatedBy(),
                updatedBy,
                cached.isDeleted()
            );
            inventories.set(i, updated);
            dirtyMetadataInventoryIds.add(inventoryId);
            dirtyInventoryIds.add(inventoryId);
            markDirty();
            return updated;
        }
        return null;
    }

    /**
     * metadataJson の保存が必要な inventory のスナップショットを返します。
     *
     * @return metadataJson が未保存の inventory 一覧
     */
    public synchronized @NotNull List<InventoryModel> snapshotDirtyMetadataInventories() {
        if (dirtyMetadataInventoryIds.isEmpty()) {
            return List.of();
        }
        List<InventoryModel> result = new ArrayList<>();
        for (InventoryModel inventory : inventories) {
            if (dirtyMetadataInventoryIds.contains(inventory.getInventoryId())) {
                result.add(inventory);
            }
        }
        return List.copyOf(result);
    }

    /** 差分保存が必要な inventory ID を返します。 */
    synchronized @NotNull Set<UUID> snapshotDirtyInventoryIds() {
        return Set.copyOf(dirtyInventoryIds);
    }

    /** 差分保存が必要な loadout ID を返します。 */
    synchronized @NotNull Set<UUID> snapshotDirtyLoadoutIds() {
        return Set.copyOf(dirtyLoadoutIds);
    }

    /** 指定 inventory で変更または削除された entry ID を返します。 */
    synchronized @NotNull Set<UUID> snapshotDirtyEntryIds(@NotNull UUID inventoryId) {
        return Set.copyOf(dirtyEntryIdsByInventoryId.getOrDefault(inventoryId, Set.of()));
    }

    synchronized @NotNull Set<String> snapshotDirtyLoadoutSlotKeys(@NotNull UUID loadoutId) {
        return Set.copyOf(dirtyLoadoutSlotKeys.getOrDefault(loadoutId, Set.of()));
    }

    /** ACK 済み snapshot の領域だけを dirty 集合から除去します。 */
    synchronized void acknowledgeDirtyScopes(@NotNull Collection<UUID> inventoryIds,
                                             @NotNull Collection<UUID> loadoutIds) {
        dirtyInventoryIds.removeAll(inventoryIds);
        inventoryIds.forEach(dirtyEntryIdsByInventoryId::remove);
        dirtyLoadoutIds.removeAll(loadoutIds);
        loadoutIds.forEach(dirtyLoadoutSlotKeys::remove);
    }

    /**
     * 指定 inventory の metadataJson dirty 状態を解除します。
     *
     * @param inventoryId 保存済みとして扱う inventoryId
     */
    public synchronized void clearMetadataDirty(@NotNull UUID inventoryId) {
        dirtyMetadataInventoryIds.remove(inventoryId);
    }

    // ---------------------------------------------------------------
    // entries
    // ---------------------------------------------------------------

    /**
     * 指定インベントリの有効 entry 一覧（コピー）を返します。
     *
     * @param inventoryId 対象UUID
     * @return entry 一覧。未登録の場合は空
     */
    public synchronized @NotNull List<InventoryEntryModel> snapshotEntries(@NotNull UUID inventoryId) {
        List<InventoryEntryModel> entries = entriesByInventoryId.get(inventoryId);
        return entries == null ? List.of() : List.copyOf(entries);
    }

    /**
     * 指定インベントリの entry 一覧を一括差し替えます。永続化対象とするため dirty フラグを立てます。
     *
     * @param inventoryId 対象UUID
     * @param entries 新しい entry 一覧
     */
    public synchronized void replaceEntries(
        @NotNull UUID inventoryId,
        @NotNull List<InventoryEntryModel> entries
    ) {
        List<InventoryEntryModel> previous = entriesByInventoryId.getOrDefault(inventoryId, List.of());
        Map<UUID, InventoryEntryModel> previousById = new HashMap<>();
        previous.forEach(entry -> previousById.put(entry.getInventoryEntryId(), entry));
        Map<UUID, InventoryEntryModel> nextById = new HashMap<>();
        entries.forEach(entry -> nextById.put(entry.getInventoryEntryId(), entry));
        Set<UUID> changed = new HashSet<>(previousById.keySet());
        changed.addAll(nextById.keySet());
        changed.removeIf(entryId -> Objects.equals(previousById.get(entryId), nextById.get(entryId)));
        dirtyEntryIdsByInventoryId.computeIfAbsent(inventoryId, ignored -> new HashSet<>()).addAll(changed);
        entriesByInventoryId.put(inventoryId, new ArrayList<>(entries));
        dirtyInventoryIds.add(inventoryId);
        markDirty();
    }

    /**
     * ロードによる初期反映用。dirty フラグを立てずに entry をそのまま保持します。
     *
     * @param inventoryId 対象UUID
     * @param entries 取得済み entry 一覧
     */
    public synchronized void replaceEntriesFromLoad(
        @NotNull UUID inventoryId,
        @NotNull List<InventoryEntryModel> entries
    ) {
        replaceEntriesFromAuthoritativeSnapshot(inventoryId, entries);
    }

    /**
     * API 正本から取得した entry 一覧でローカル snapshot を差し替えます。
     * <p>
     * 外部原子操作後の再同期にも使用します。プレイヤー操作としては扱わないため、
     * このメソッド単体では dirty フラグを変更しません。
     *
     * @param inventoryId 対象UUID
     * @param entries API 正本の entry 一覧
     */
    public synchronized void replaceEntriesFromAuthoritativeSnapshot(
        @NotNull UUID inventoryId,
        @NotNull List<InventoryEntryModel> entries
    ) {
        entriesByInventoryId.put(inventoryId, new ArrayList<>(entries));
    }

    /**
     * 保存送信後に同じ inventory のローカル変更が無い場合だけ、API 正本へ差し替えます。
     * <p>
     * 楽観ロック競合の復旧で使います。送信後にプレイヤー操作が入っていた場合は
     * ローカル変更を失わないよう何も変更せず {@code false} を返します。
     *
     * @param inventoryId 対象UUID
     * @param submitted 保存時に送信した entry 一覧
     * @param authoritative API から再取得した entry 一覧
     * @return 正本で差し替えた場合は {@code true}
     */
    synchronized boolean replaceEntriesFromAuthoritativeSnapshotIfUnchanged(
        @NotNull UUID inventoryId,
        @NotNull List<InventoryEntryModel> submitted,
        @NotNull List<InventoryEntryModel> authoritative
    ) {
        List<InventoryEntryModel> current = entriesByInventoryId.get(inventoryId);
        List<InventoryEntryModel> currentSnapshot = current == null ? List.of() : List.copyOf(current);
        if (!currentSnapshot.equals(submitted)) {
            return false;
        }
        replaceEntriesFromAuthoritativeSnapshot(inventoryId, authoritative);
        return true;
    }

    /**
     * 一括保存の応答を現在の entry 状態へ反映します。
     * 保存待ち中に変更されていない entry は API 応答全体で置換し、再変更された entry は
     * 数量・スロット・メタデータなどを保持したまま API が採番した {@code updatedAt} だけを反映します。
     * ただし、保存待ち中に削除または別 inventory へ移動した entry には反映しません。
     *
     * @param inventoryId 保存した inventory ID
     * @param submitted API へ送信した entry 一覧
     * @param persisted API が保存後に返した entry 一覧
     */
    public synchronized void acknowledgePersistedEntries(
        @NotNull UUID inventoryId,
        @NotNull List<InventoryEntryModel> submitted,
        @NotNull List<InventoryEntryModel> persisted
    ) {
        Map<UUID, InventoryEntryModel> submittedById = new HashMap<>();
        for (InventoryEntryModel entry : submitted) {
            submittedById.put(entry.getInventoryEntryId(), entry);
        }
        Map<UUID, InventoryEntryModel> persistedById = new HashMap<>();
        for (InventoryEntryModel entry : persisted) {
            persistedById.put(entry.getInventoryEntryId(), entry);
        }
        List<InventoryEntryModel> current = entriesByInventoryId.get(inventoryId);
        if (current == null) return;
        for (int index = 0; index < current.size(); index++) {
            InventoryEntryModel currentEntry = current.get(index);
            InventoryEntryModel submittedEntry = submittedById.get(currentEntry.getInventoryEntryId());
            InventoryEntryModel persistedEntry = persistedById.get(currentEntry.getInventoryEntryId());
            if (submittedEntry == null
                || persistedEntry == null
                || currentEntry.isDeleted()
                || !currentEntry.getInventoryId().equals(inventoryId)
                || !submittedEntry.getInventoryId().equals(inventoryId)
                || !persistedEntry.getInventoryId().equals(inventoryId)) {
                continue;
            }
            if (currentEntry.equals(submittedEntry)) {
                current.set(index, persistedEntry);
            } else {
                current.set(index, withUpdatedAt(currentEntry, persistedEntry.getUpdatedAt()));
            }
        }
    }

    /**
     * 完成状態保存の受領確認を反映します。送信後の値・スロット変更を維持します。
     * @param submittedInventories 送信時点の親インベントリ
     * @param inventoryVersions 保存済み親更新時刻
     * @param loadoutVersions 保存済みロードアウト更新時刻
     * @param entryVersions 保存済みentry更新時刻
     */
    public synchronized void acknowledgeSnapshotVersions(
        @NotNull List<InventoryModel> submittedInventories,
        @NotNull Map<UUID, java.time.LocalDateTime> inventoryVersions,
        @NotNull Map<UUID, java.time.LocalDateTime> loadoutVersions,
        @NotNull Map<UUID, java.time.LocalDateTime> entryVersions
    ) {
        for (List<InventoryEntryModel> entries : entriesByInventoryId.values()) {
            for (int index = 0; index < entries.size(); index++) {
                InventoryEntryModel current = entries.get(index);
                var version = entryVersions.get(current.getInventoryEntryId());
                if (version != null) entries.set(index, withUpdatedAt(current, version));
            }
        }
        for (int index = 0; index < inventories.size(); index++) {
            InventoryModel current = inventories.get(index);
            var version = inventoryVersions.get(current.getInventoryId());
            if (version == null) continue;
            InventoryModel submitted = submittedInventories.stream()
                .filter(value -> value.getInventoryId().equals(current.getInventoryId())).findFirst().orElse(null);
            if (submitted != null && java.util.Objects.equals(submitted.getMetadataJson(), current.getMetadataJson())) {
                dirtyMetadataInventoryIds.remove(current.getInventoryId());
            }
            inventories.set(index, new InventoryModel(current.getInventoryId(), current.getAccountId(),
                current.getInventoryType(), current.getInventoryProfile(), current.getSlotCapacity(),
                current.isEnabled(), current.getMetadataJson(), current.getCreatedAt(), version,
                current.getCreatedBy(), current.getUpdatedBy(), current.isDeleted()));
        }
        for (int index = 0; index < loadouts.size(); index++) {
            EquipmentLoadoutModel current = loadouts.get(index);
            var version = loadoutVersions.get(current.getEquipmentLoadoutId());
            if (version == null) continue;
            loadouts.set(index, new EquipmentLoadoutModel(current.getEquipmentLoadoutId(), current.getAccountId(),
                current.getLoadoutProfile(), current.getLoadoutName(), current.getSortOrder(), current.isActive(),
                current.getMetadataJson(), current.getSlots(), current.getCreatedAt(), version,
                current.getCreatedBy(), current.getUpdatedBy(), current.isDeleted()));
        }
    }

    /**
     * ローカル変更内容を維持したまま、API が採番した楽観ロック版だけを反映します。
     *
     * @param entry 現在のローカル entry
     * @param updatedAt API が返した更新時刻
     * @return 更新時刻だけを置き換えた entry
     */
    private static @NotNull InventoryEntryModel withUpdatedAt(
        @NotNull InventoryEntryModel entry,
        @NotNull java.time.LocalDateTime updatedAt
    ) {
        return new InventoryEntryModel(
            entry.getInventoryEntryId(),
            entry.getInventoryId(),
            entry.getSlotIndex(),
            entry.getItemCategory(),
            entry.getItemId(),
            entry.getInstanceType(),
            entry.getInstanceId(),
            entry.getQuantity(),
            entry.getMetadataJson(),
            entry.getCreatedAt(),
            updatedAt,
            entry.getCreatedBy(),
            entry.getUpdatedBy(),
            entry.isDeleted()
        );
    }

    private static @NotNull InventoryEntryModel withInventoryId(
        @NotNull InventoryEntryModel entry,
        @NotNull UUID inventoryId
    ) {
        return new InventoryEntryModel(
            entry.getInventoryEntryId(),
            inventoryId,
            entry.getSlotIndex(),
            entry.getItemCategory(),
            entry.getItemId(),
            entry.getInstanceType(),
            entry.getInstanceId(),
            entry.getQuantity(),
            entry.getMetadataJson(),
            entry.getCreatedAt(),
            entry.getUpdatedAt(),
            entry.getCreatedBy(),
            entry.getUpdatedBy(),
            entry.isDeleted()
        );
    }

    /**
     * APIから再取得した単一entryだけを反映し、無関係な並行変更は保持します。
     *
     * @return entry が消費または移動したため前の並びを前詰めする必要がある inventory ID。不要なら {@code null}
     */
    public synchronized @Nullable UUID reconcileAuthoritativeEntry(
        @NotNull UUID inventoryEntryId,
        @Nullable InventoryEntryModel authoritative
    ) {
        UUID previousInventoryId = null;
        for (Map.Entry<UUID, List<InventoryEntryModel>> inventoryEntries : entriesByInventoryId.entrySet()) {
            boolean removed = inventoryEntries.getValue().removeIf(
                entry -> entry.getInventoryEntryId().equals(inventoryEntryId)
            );
            if (removed && previousInventoryId == null) {
                previousInventoryId = inventoryEntries.getKey();
            }
        }
        if (authoritative != null && !authoritative.isDeleted()) {
            entriesByInventoryId
                .computeIfAbsent(authoritative.getInventoryId(), ignored -> new ArrayList<>())
                .add(authoritative);
        }
        if (previousInventoryId == null
            || (authoritative != null && !authoritative.isDeleted()
                && previousInventoryId.equals(authoritative.getInventoryId()))) {
            return null;
        }
        return previousInventoryId;
    }

    /**
     * API 正本で削除・譲渡済みと確定した装備個体へのローカル参照を破棄します。
     * <p>
     * これはプレイヤー操作による削除ではなく外部正本との照合だが、失効したDB membershipも
     * cleanupする必要があるため dirty を立てます。呼び出し側は外部操作laneを解放する前に保存します。
     *
     * @param equipmentInstanceId 利用不能になった装備個体 ID
     */
    public synchronized void discardUnavailableEquipmentInstance(@NotNull UUID equipmentInstanceId) {
        discardUnavailableEquipmentInstances(Set.of(equipmentInstanceId));
    }

    /**
     * 所持品として利用できなくなった装備個体の参照を削除し、対応する保存差分を記録します。
     * @param equipmentInstanceIds 参照を削除する装備個体 ID
     */
    public synchronized void discardUnavailableEquipmentInstances(@NotNull Set<UUID> equipmentInstanceIds) {
        if (equipmentInstanceIds.isEmpty()) return;
        for (var inventoryEntries : entriesByInventoryId.entrySet()) {
            List<InventoryEntryModel> entries = inventoryEntries.getValue();
            List<InventoryEntryModel> retained = entries.stream()
                .filter(entry -> entry.getInstanceId() == null || !equipmentInstanceIds.contains(entry.getInstanceId())
                    || !InventoryInstanceType.EQUIPMENT.getCode().equalsIgnoreCase(entry.getInstanceType()))
                .toList();
            if (retained.size() != entries.size()) replaceEntries(inventoryEntries.getKey(), retained);
        }
        for (int index = 0; index < loadouts.size(); index++) {
            EquipmentLoadoutModel loadout = loadouts.get(index);
            Set<String> removedKeys = new HashSet<>();
            List<EquipmentLoadoutSlotModel> retainedSlots = loadout.getSlots().stream()
                .filter(slot -> {
                    UUID instanceId = slot.getEquipmentInstanceId();
                    if (instanceId == null || !equipmentInstanceIds.contains(instanceId)) return true;
                    removedKeys.add(loadoutSlotKey(slot));
                    return false;
                })
                .toList();
            if (removedKeys.isEmpty()) continue;
            loadouts.set(index, new EquipmentLoadoutModel(
                loadout.getEquipmentLoadoutId(),
                loadout.getAccountId(),
                loadout.getLoadoutProfile(),
                loadout.getLoadoutName(),
                loadout.getSortOrder(),
                loadout.isActive(),
                loadout.getMetadataJson(),
                retainedSlots,
                loadout.getCreatedAt(),
                loadout.getUpdatedAt(),
                loadout.getCreatedBy(),
                loadout.getUpdatedBy(),
                loadout.isDeleted()
            ));
            UUID loadoutId = loadout.getEquipmentLoadoutId();
            dirtyLoadoutIds.add(loadoutId);
            dirtyLoadoutSlotKeys.computeIfAbsent(loadoutId, ignored -> new HashSet<>()).addAll(removedKeys);
            markDirty();
        }
    }

    /**
     * 削除済みアイテムマスタを参照する通常 entry を state から破棄します。
     * <p>
     * 装備個体 entry は {@link #discardUnavailableEquipmentInstance(UUID)} で処理します。
     * このメソッドはロード時のマスタ整合処理専用であり、削除した entry は次回保存で API 正本からも除去されます。
     *
     * @param unavailableItemIds 現在のアイテムマスタに存在しない item ID
     * @return entry を破棄した場合は {@code true}
     */
    public synchronized boolean discardUnavailableItemMasterEntries(
        @NotNull Set<String> unavailableItemIds
    ) {
        if (unavailableItemIds.isEmpty()) {
            return false;
        }
        boolean changed = false;
        for (List<InventoryEntryModel> entries : entriesByInventoryId.values()) {
            changed |= entries.removeIf(entry -> entry.getInstanceId() == null
                && entry.getItemId() != null
                && unavailableItemIds.contains(entry.getItemId().trim().toLowerCase(java.util.Locale.ROOT)));
        }
        if (changed) {
            markDirty();
        }
        return changed;
    }

    /**
     * inventoryId の entry リストエントリを削除します。
     *
     * @param inventoryId 対象UUID
     * @return 削除前の entry 一覧（無ければ空）
     */
    public synchronized @NotNull List<InventoryEntryModel> removeEntries(@NotNull UUID inventoryId) {
        List<InventoryEntryModel> removed = entriesByInventoryId.remove(inventoryId);
        return removed == null ? List.of() : List.copyOf(removed);
    }

    // ---------------------------------------------------------------
    // loadouts
    // ---------------------------------------------------------------

    /**
     * 指定プロファイルのロードアウト一覧スナップショットを返します。
     *
     * @param profile プロファイル
     * @return ロードアウト一覧
     */
    public synchronized @NotNull List<EquipmentLoadoutModel> snapshotLoadouts(@NotNull InventoryProfile profile) {
        List<EquipmentLoadoutModel> result = new ArrayList<>();
        for (EquipmentLoadoutModel loadout : loadouts) {
            if (profile.getCode().equalsIgnoreCase(loadout.getLoadoutProfile())) {
                result.add(loadout);
            }
        }
        return Collections.unmodifiableList(result);
    }

    /**
     * 指定プロファイルのアクティブロードアウトを返します。
     *
     * @param profile プロファイル
     * @return アクティブなロードアウト。なければ null
     */
    public synchronized @Nullable EquipmentLoadoutModel findActiveLoadout(@NotNull InventoryProfile profile) {
        for (EquipmentLoadoutModel loadout : loadouts) {
            if (loadout.isActive()
                && !loadout.isDeleted()
                && profile.getCode().equalsIgnoreCase(loadout.getLoadoutProfile())) {
                return loadout;
            }
        }
        return null;
    }

    /**
     * ロードアウトを追加または同一IDのものを置換します。
     *
     * @param loadout 追加・置換するロードアウト
     */
    public synchronized void putLoadout(@NotNull EquipmentLoadoutModel loadout) {
        loadouts.removeIf(cached -> cached.getEquipmentLoadoutId().equals(loadout.getEquipmentLoadoutId()));
        loadouts.add(loadout);
    }

    /**
     * アクティブロードアウトのスロット (slotType + slotIndex) を upsert します。
     * <p>
     * equipmentInstanceId が null の場合はスロットを削除（解除）します。
     *
     * @param profile プロファイル
     * @param slotType スロット種別 (HEAD/CHEST/LEGS/FEET/ACCESSORY)
     * @param slotIndex slot_index
     * @param equipmentInstanceId 装備インスタンスID。null で解除
     * @param updatedBy 更新者
     */
    public synchronized void upsertActiveLoadoutSlot(
        @NotNull InventoryProfile profile,
        @NotNull String slotType,
        int slotIndex,
        @Nullable UUID equipmentInstanceId,
        @NotNull UUID updatedBy
    ) {
        EquipmentLoadoutModel active = findActiveLoadout(profile);
        if (active == null) {
            return;
        }
        List<EquipmentLoadoutSlotModel> currentSlots = active.getSlots();
        List<EquipmentLoadoutSlotModel> nextSlots = new ArrayList<>(currentSlots.size() + 1);
        boolean replaced = false;
        java.time.LocalDateTime now = java.time.LocalDateTime.now();
        for (EquipmentLoadoutSlotModel slot : currentSlots) {
            if (slot.getSlotType().equalsIgnoreCase(slotType) && slot.getSlotIndex() == slotIndex) {
                replaced = true;
                if (equipmentInstanceId == null) {
                    continue; // 削除
                }
                nextSlots.add(new EquipmentLoadoutSlotModel(
                    slot.getEquipmentLoadoutSlotId(),
                    slot.getEquipmentLoadoutId(),
                    slot.getSlotType(),
                    slot.getSlotIndex(),
                    equipmentInstanceId,
                    slot.getCreatedAt(),
                    now,
                    slot.getCreatedBy(),
                    updatedBy,
                    false
                ));
                continue;
            }
            nextSlots.add(slot);
        }
        if (!replaced && equipmentInstanceId != null) {
            nextSlots.add(new EquipmentLoadoutSlotModel(
                UUID.randomUUID(),
                active.getEquipmentLoadoutId(),
                slotType,
                slotIndex,
                equipmentInstanceId,
                now,
                now,
                updatedBy,
                updatedBy,
                false
            ));
        }
        EquipmentLoadoutModel updated = new EquipmentLoadoutModel(
            active.getEquipmentLoadoutId(),
            active.getAccountId(),
            active.getLoadoutProfile(),
            active.getLoadoutName(),
            active.getSortOrder(),
            active.isActive(),
            active.getMetadataJson(),
            nextSlots,
            active.getCreatedAt(),
            active.getUpdatedAt(),
            active.getCreatedBy(),
            updatedBy,
            active.isDeleted()
        );
        Map<String, EquipmentLoadoutSlotModel> previousByKey = new HashMap<>();
        currentSlots.forEach(slot -> previousByKey.put(loadoutSlotKey(slot), slot));
        Map<String, EquipmentLoadoutSlotModel> nextByKey = new HashMap<>();
        nextSlots.forEach(slot -> nextByKey.put(loadoutSlotKey(slot), slot));
        Set<String> changedSlotKeys = new HashSet<>(previousByKey.keySet());
        changedSlotKeys.addAll(nextByKey.keySet());
        changedSlotKeys.removeIf(key -> Objects.equals(previousByKey.get(key), nextByKey.get(key)));
        dirtyLoadoutSlotKeys.computeIfAbsent(active.getEquipmentLoadoutId(), ignored -> new HashSet<>())
            .addAll(changedSlotKeys);
        putLoadout(updated);
        dirtyLoadoutIds.add(active.getEquipmentLoadoutId());
        markDirty();
    }

    private static @NotNull String loadoutSlotKey(@NotNull EquipmentLoadoutSlotModel slot) {
        return slot.getSlotType().trim().toUpperCase(java.util.Locale.ROOT) + '\u001f' + slot.getSlotIndex();
    }

    // ---------------------------------------------------------------
    // GUI 状態（非永続）
    // ---------------------------------------------------------------

    public synchronized @NotNull InventoryType getDisplayedType() {
        return displayedType;
    }

    public synchronized void setDisplayedType(@NotNull InventoryType displayedType) {
        this.displayedType = displayedType;
    }

    public synchronized int getBagScrollRow() {
        return bagScrollRow;
    }

    public synchronized boolean setBagScrollRow(int bagScrollRow) {
        int normalized = Math.max(0, bagScrollRow);
        if (this.bagScrollRow == normalized) {
            return false;
        }
        this.bagScrollRow = normalized;
        return true;
    }

    /**
     * 現在のステータスに基づく BAG の利用可能スロット数を更新します。
     * 容量外の entry は保持され、空いた後の新規追加先には選ばれません。
     *
     * @param bagSlotCapacity 0 以上の利用可能スロット数
     * @return 値が変化した場合 true
     */
    public synchronized boolean setBagSlotCapacity(int bagSlotCapacity) {
        int normalized = Math.max(0, bagSlotCapacity);
        if (this.bagSlotCapacity == normalized) return false;
        this.bagSlotCapacity = normalized;
        return true;
    }

    /** 現在のステータスで利用可能な BAG 論理スロット数を返します。 */
    public synchronized int getBagSlotCapacity() { return bagSlotCapacity; }

    public synchronized @Nullable Integer getSelectedHotbarSlot() {
        return selectedHotbarSlot;
    }

    public synchronized void setSelectedHotbarSlot(@Nullable Integer selectedHotbarSlot) {
        this.selectedHotbarSlot = selectedHotbarSlot;
    }

    public synchronized boolean isHotbarShortcutMode() {
        return hotbarShortcutMode;
    }

    public synchronized boolean setHotbarShortcutMode(boolean on) {
        if (this.hotbarShortcutMode == on) {
            return false;
        }
        this.hotbarShortcutMode = on;
        return true;
    }
}
