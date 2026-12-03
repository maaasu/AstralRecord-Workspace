package io.github.maaasu.astralRecord.feature.inventory.service;

import io.github.maaasu.astralRecord.AstralRecord;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgId;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgResource;
import io.github.maaasu.astralRecord.feature.player.service.PlayerMessageService;
import io.github.maaasu.astralRecord.feature.status.model.StatusType;
import io.github.maaasu.astralRecord.shared.gui.EquipmentRequirementDisplay;
import io.github.maaasu.astralRecord.shared.gui.GuiItemState;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;
import io.github.maaasu.astralRecord.feature.account.model.AccountMode;
import io.github.maaasu.astralRecord.feature.account.model.ProgressionPreset.Holding;
import io.github.maaasu.astralRecord.feature.currency.model.GoldCurrencyCalculator;
import io.github.maaasu.astralRecord.feature.currency.model.GoldDenomination;
import io.github.maaasu.astralRecord.feature.inventory.model.AccessorySlotType;
import io.github.maaasu.astralRecord.feature.inventory.model.EquipmentLoadoutModel;
import io.github.maaasu.astralRecord.feature.inventory.model.EquipmentLoadoutSlotModel;
import io.github.maaasu.astralRecord.feature.inventory.model.EquipmentType;
import io.github.maaasu.astralRecord.feature.inventory.model.InventoryEntryModel;
import io.github.maaasu.astralRecord.feature.inventory.model.InventoryInstanceType;
import io.github.maaasu.astralRecord.feature.inventory.model.InventoryModel;
import io.github.maaasu.astralRecord.feature.inventory.model.InventoryOperationSnapshot;
import io.github.maaasu.astralRecord.feature.inventory.model.InventoryProfile;
import io.github.maaasu.astralRecord.feature.inventory.model.InventoryType;
import io.github.maaasu.astralRecord.feature.inventory.repository.EquipmentLoadoutRepository;
import io.github.maaasu.astralRecord.feature.inventory.repository.InventoryRepository;
import io.github.maaasu.astralRecord.feature.inventory.state.InventoryPersistence;
import io.github.maaasu.astralRecord.feature.inventory.state.PlayerInventoryState;
import io.github.maaasu.astralRecord.feature.inventory.state.PlayerInventoryStateRegistry;
import io.github.maaasu.astralRecord.feature.item.model.EquipmentInstance;
import io.github.maaasu.astralRecord.feature.item.model.ItemCategory;
import io.github.maaasu.astralRecord.feature.item.model.ItemEquipment;
import io.github.maaasu.astralRecord.feature.item.model.ItemEquipmentSlot;
import io.github.maaasu.astralRecord.feature.item.model.ItemModel;
import io.github.maaasu.astralRecord.feature.item.castdisk.CastDiskHotbarIconService;
import io.github.maaasu.astralRecord.feature.item.model.ItemReference;
import io.github.maaasu.astralRecord.feature.item.model.ItemRarity;
import io.github.maaasu.astralRecord.feature.item.service.ItemReferenceResolver;
import io.github.maaasu.astralRecord.feature.item.service.EquipmentRequirementService;
import io.github.maaasu.astralRecord.feature.item.service.ItemService;
import io.github.maaasu.astralRecord.feature.item.service.PresetEquipmentEnchant;
import io.github.maaasu.astralRecord.feature.item.service.ItemStackFactory;
import io.github.maaasu.astralRecord.feature.pet.view.PetItemView;
import io.github.maaasu.astralRecord.feature.player.GameModeChangeGuard;
import io.github.maaasu.astralRecord.feature.player.AccountModeGuard;
import io.github.maaasu.astralRecord.feature.player.AstPlayerCache;
import io.github.maaasu.astralRecord.feature.item.model.NexusScripture;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import io.github.maaasu.astralRecord.shared.gui.playerinventory.PlayerInventoryOverlaySupport;
import io.github.maaasu.astralRecord.shared.gui.sound.GuiSound;
import io.github.maaasu.astralRecord.feature.storage.model.StorageSortDirection;
import io.github.maaasu.astralRecord.feature.storage.model.StorageSortKey;
import io.github.maaasu.astralRecord.feature.storage.model.StorageCapacity;
import io.github.maaasu.astralRecord.feature.storage.model.StorageViewEntry;
import io.github.maaasu.astralRecord.feature.storage.model.StorageViewOptions;
import io.github.maaasu.astralRecord.infrastructure.logging.LogId;
import io.github.maaasu.astralRecord.infrastructure.logging.Logger;
import io.github.maaasu.astralRecord.shared.gui.GuiItems;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.LocalDateTime;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * インベントリ機能のビジネスロジックを担うサービス。
 * <p>
 * すべてのインベントリ・装備ロードアウト状態は {@link PlayerInventoryState} に集約され、
 * 本サービスはその state を読み書きするだけで API 通信は行いません。
 * API への反映は {@link InventorySaveCoordinator} のアカウント別保存キューを経由し、
 * 60 秒間隔のオートセーブ、即時保存、ログアウト保存を直列に実行します。
 */
public class InventoryService {
    private static final InventoryProfile DEFAULT_PROFILE = InventoryProfile.GAME;
    /**
     * 通常アイテムを itemId で支払うときの inventory 内順序です。
     * slotIndex の後方から消費し、同一 slot の不正な重複だけは entry ID で決定的にします。
     */
    private static final Comparator<InventoryEntryModel> NORMAL_ITEM_CONSUMPTION_ENTRY_ORDER =
        Comparator.<InventoryEntryModel, Integer>comparing(
            entry -> entry.getSlotIndex() == null ? 1 : 0
        ).thenComparing(
            entry -> entry.getSlotIndex() == null ? Integer.MIN_VALUE : entry.getSlotIndex(),
            Comparator.reverseOrder()
        )
        .thenComparing(InventoryEntryModel::getInventoryEntryId);
    private static final Comparator<InventoryEntryModel> DISPLAYED_ENTRY_SLOT_ORDER =
        Comparator.<InventoryEntryModel, Integer>comparing(
            entry -> entry.getSlotIndex() == null ? Integer.MAX_VALUE : entry.getSlotIndex()
        ).thenComparing(InventoryEntryModel::getCreatedAt);
    private static final String DEFAULT_LOADOUT_NAME = "Default";
    private static final String SLOT_TYPE_HEAD = "HEAD";
    private static final String SLOT_TYPE_CHEST = "CHEST";
    private static final String SLOT_TYPE_LEGS = "LEGS";
    private static final String SLOT_TYPE_FEET = "FEET";
    private static final String SLOT_TYPE_SKILLBOOK = "SKILLBOOK";
    private static final String SLOT_TYPE_ACCESSORY = "ACCESSORY";
    private static final String STORAGE_ACQUIRED_AT_KEY = "acquiredAt";
    private static final String TOOL_SNAPSHOT_ADMIN_KEY = "admin";

    private final InventoryRepository inventoryRepository;
    private final EquipmentLoadoutRepository equipmentLoadoutRepository;
    private final ItemService itemService;
    private final ItemStackFactory itemStackFactory;
    private final ItemReferenceResolver itemReferenceResolver;
    private final InventoryItemStackResolver itemStackResolver;
    private final Map<UUID, EquipmentRequirementDisplayState> equipmentRequirementDisplayStates =
        new ConcurrentHashMap<>();
    private io.github.maaasu.astralRecord.feature.pet.service.PetService petService;
    private final InventorySnapshotCodec snapshotCodec;
    private final HotbarRenderer hotbarRenderer;
    private final PlayerInventoryStateRegistry stateRegistry;
    private final InventoryPersistence persistence;
    private final InventorySaveCoordinator saveCoordinator;
    private final Map<UUID, Map<String, Integer>> equippedSetCountsByAccount = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> equippedMainHandSlotByAccount = new ConcurrentHashMap<>();
    private final InventoryClickGuard clickGuard = new InventoryClickGuard();
    private Predicate<Player> hotbarSlotLock = player -> false;
    /**
     * 合成などで消費確定までプレイヤー GUI だけから予約する inventory entry 数です。
     *
     * <p>永続 state を先に減らすと、素材 entry を検証して消費する API mutation が失敗するため、
     * 表示専用の予約として保持します。stack の全量ではなく、実際に消費予定の一個だけを除外します。</p>
     */
    private final Map<UUID, Map<UUID, Integer>> temporarilyHiddenEntryQuantitiesByAccount = new ConcurrentHashMap<>();
    /** API原子操作が支払うまで、同じ資産をローカル消費へ二重使用させないaccount単位予約。 */
    private final Map<UUID, Map<UUID, OrbPaymentReservation>> orbPaymentReservationsByAccount =
        new ConcurrentHashMap<>();
    /**
     * 非同期の装備個体生成が完了するまで、他の付与処理へ使用させない BAG slot 予約です。
     *
     * <p>予約は {@link PlayerInventoryState} の entry へ仮データを書き込まないため、保存対象になりません。
     * すべての通常 slot 解決へ合成し、個体生成成功時だけ予約 slot を実 entry へ置き換えます。</p>
     */
    private final Map<UUID, Map<UUID, PendingBagSlotReservation>> pendingBagSlotReservationsByAccount =
        new ConcurrentHashMap<>();

    /**
     * インベントリサービスを構築します。
     *
     * @param inventoryRepository 外部取引後の正本照合に使うインベントリ API リポジトリ
     * @param equipmentLoadoutRepository ロード時リポジトリ依存を構築元で共有するための引数
     * @param itemService アイテム定義サービス
     * @param itemStackFactory ItemStack 生成ヘルパ
     * @param stateRegistry プレイヤー state レジストリ
     * @param persistence 永続化サービス
     * @param saveCoordinator アカウント別保存コーディネーター
     */
    public InventoryService(
        InventoryRepository inventoryRepository,
        EquipmentLoadoutRepository equipmentLoadoutRepository,
        ItemService itemService,
        ItemStackFactory itemStackFactory,
        PlayerInventoryStateRegistry stateRegistry,
        InventoryPersistence persistence,
        InventorySaveCoordinator saveCoordinator
    ) {
        this.inventoryRepository = inventoryRepository;
        this.equipmentLoadoutRepository = equipmentLoadoutRepository;
        this.itemService = itemService;
        this.itemStackFactory = itemStackFactory;
        this.itemReferenceResolver = new ItemReferenceResolver(itemService);
        this.itemStackResolver = new InventoryItemStackResolver(itemService, itemStackFactory);
        this.snapshotCodec = new InventorySnapshotCodec();
        this.hotbarRenderer = new HotbarRenderer(itemStackResolver);
        this.stateRegistry = stateRegistry;
        this.persistence = persistence;
        this.saveCoordinator = saveCoordinator;
        AstralRecord plugin = AstralRecord.getInstance();
        if (plugin != null) {
            EquipmentRequirementDisplay.register(
                plugin, itemService, itemStackFactory, NormalInventoryLayout::isManagedGuiSlot);
        }
    }

    /**
     * クリック連打抑止用のクールタイム管理を返します。
     *
     * @return InventoryClickGuard インスタンス
     */
    /** ペットの個体表示を接続します。構築時に一度呼び、通信は行いません。 */
    public void setPetService(io.github.maaasu.astralRecord.feature.pet.service.PetService service){petService=service;itemStackResolver.setPetService(service);}

    /**
     * GAME装備枠7に指定個体のPET entryが存在するかを、読み込み済みstateだけで確認します。
     * @param accountId 所有アカウント
     * @param petId 確認するPET個体ID
     * @return 装備枠7の正本entryと一致する場合true
     */
    public boolean isPetInEquipmentSlot(@NotNull UUID accountId,@NotNull UUID petId){
        PlayerInventoryState state=getState(accountId);if(state==null)return false;
        synchronized(state){
            InventoryModel equip=state.findInventory(DEFAULT_PROFILE,InventoryType.EQUIP_SLOT);
            if(equip!=null&&(equip.isDeleted()||!equip.isEnabled()))return false;
            return equip!=null&&equip.isEnabled()&&!equip.isDeleted()&&state.snapshotEntries(equip.getInventoryId()).stream()
                .anyMatch(entry->isPetEntry(entry,petId)&&Objects.equals(entry.getSlotIndex(),EquipSlotLayout.SLOT_PET));
        }
    }

    /**
     * 指定PETが有効なGAME BAGに存在するかを、API通信なしで確認します。
     * @param accountId 所有アカウント
     * @param petId 確認するPET個体ID
     * @return BAG内の正本entryと一致する場合true
     */
    public boolean isPetInGameBag(@NotNull UUID accountId,@NotNull UUID petId){
        return io.github.maaasu.astralRecord.feature.pet.service.PetBagAccess.entries(getState(accountId)).stream()
            .anyMatch(entry->isPetEntry(entry,petId));
    }

    /**
     * BAGと装備枠を照合し、旧装備の返却先を予約してAPI操作前の配置計画を作ります。
     * 予約は未確定操作の復旧が完了するまで保持します。メインスレッド専用です。
     * @param owner 操作する読み込み済みプレイヤー
     * @param selectedId APIが選択中の旧PET ID。未装備ならnull
     * @param requestedId 新たに装備するPET ID。解除ならnull
     * @return 成功時の計画、または満杯か不整合かを示す失敗結果
     */
    public @NotNull PetEquipmentPreparation preparePetEquipmentChange(@NotNull AstPlayer owner,
        @Nullable UUID selectedId,@Nullable UUID requestedId){
        UUID accountId=owner.getAccount().getUuid();PlayerInventoryState state=getState(accountId);
        if(state==null)return new PetEquipmentPreparation(null,false);
        synchronized(state){
            if(getState(accountId)!=state)return new PetEquipmentPreparation(null,false);
            InventoryModel bag=state.findInventory(DEFAULT_PROFILE,InventoryType.BAG);
            if(bag==null||bag.isDeleted()||!bag.isEnabled())return new PetEquipmentPreparation(null,false);
            InventoryModel equip=state.findInventory(DEFAULT_PROFILE,InventoryType.EQUIP_SLOT);
            if(equip!=null&&(equip.isDeleted()||!equip.isEnabled()))return new PetEquipmentPreparation(null,false);
            InventoryEntryModel equipped=equip==null?null:state.snapshotEntries(equip.getInventoryId()).stream()
                .filter(entry->!entry.isDeleted()&&Objects.equals(entry.getSlotIndex(),EquipSlotLayout.SLOT_PET))
                .findFirst().orElse(null);
            InventoryEntryModel oldBag=selectedId==null?null:findBagPet(state,bag,selectedId);
            if(equipped!=null&&(selectedId==null||!isPetEntry(equipped,selectedId)))
                return new PetEquipmentPreparation(null,false);
            if(selectedId!=null&&equipped==null&&oldBag==null)
                return new PetEquipmentPreparation(null,false);
            InventoryEntryModel incoming=requestedId==null||equipped!=null&&requestedId.equals(selectedId)
                ?null:findBagPet(state,bag,requestedId);
            if(requestedId!=null&&incoming==null&&!(equipped!=null&&requestedId.equals(selectedId)))
                return new PetEquipmentPreparation(null,false);
            UUID returningId=equipped!=null&&!Objects.equals(selectedId,requestedId)?selectedId:null;
            Integer returnSlot=null;PreparedInstanceSlotReservation reservation=null;
            if(returningId!=null){
                int capacity=inventoryCapacity(bag);
                Integer sourceSlot=incoming==null?null:incoming.getSlotIndex();
                Set<Integer> used=collectUsedSlots(state,bag);
                if(sourceSlot!=null&&NormalInventoryLayout.isManagedSlot(sourceSlot,capacity))returnSlot=sourceSlot;
                else returnSlot=findNextFreeSlot(bag,used);
                if(returnSlot==null)return new PetEquipmentPreparation(null,true);
                UUID reservationId=UUID.randomUUID();
                pendingBagSlotReservationsByAccount.computeIfAbsent(accountId,ignored->new ConcurrentHashMap<>())
                    .put(reservationId,new PendingBagSlotReservation(reservationId,state,bag.getInventoryId(),returnSlot));
                reservation=new PreparedInstanceSlotReservation(reservationId,accountId);
            }
            if(equip==null)equip=ensureInventory(state,InventoryType.EQUIP_SLOT,EquipSlotLayout.SLOT_PET,accountId,DEFAULT_PROFILE);
            else if(equip.getSlotCapacity()==null||equip.getSlotCapacity()<EquipSlotLayout.SLOT_PET){
                state.putInventory(new InventoryModel(equip.getInventoryId(),accountId,InventoryType.EQUIP_SLOT,DEFAULT_PROFILE.getCode(),
                    EquipSlotLayout.SLOT_PET,equip.isEnabled(),equip.getMetadataJson(),equip.getCreatedAt(),equip.getUpdatedAt(),
                    equip.getCreatedBy(),accountId,equip.isDeleted()));
                state.markDirty();
            }
            return new PetEquipmentPreparation(new PetEquipmentPlan(accountId,state,bag.getInventoryId(),equip.getInventoryId(),
                requestedId,incoming==null?null:incoming.getInventoryEntryId(),returningId,
                returningId==null?null:equipped.getInventoryEntryId(),returnSlot,reservation),false);
        }
    }

    private static boolean isPetEntry(InventoryEntryModel entry,UUID petId){
        return !entry.isDeleted()&&petId.equals(entry.getInstanceId())&&entry.getQuantity()==1
            &&InventoryInstanceType.PET.getCode().equalsIgnoreCase(entry.getInstanceType());
    }
    private static InventoryEntryModel findBagPet(PlayerInventoryState state,InventoryModel bag,UUID petId){
        return state.snapshotEntries(bag.getInventoryId()).stream().filter(entry->isPetEntry(entry,petId)).findFirst().orElse(null);
    }

    /**
     * 装備変更のBAG返却予約を解除します。確定または操作前失敗の境界だけで呼びます。
     * @param plan 解除する計画。nullなら何もしません
     */
    public void releasePetEquipmentPlan(@Nullable PetEquipmentPlan plan){
        if(plan!=null&&plan.reservation()!=null)releasePreparedInstanceReservation(plan.reservation());
    }

    /**
     * BAGでクリックしたPETの装備変更を開始し、確定後だけ通知と効果音を主スレッドで反映します。
     * @param owner 操作する読み込み済みプレイヤー
     * @param petId 装備するPET ID。解除ならnull
     * @return 非同期操作を受理した場合true。事前拒否ではfalse
     */
    public boolean requestPetEquipmentChange(@NotNull AstPlayer owner,@Nullable UUID petId){
        Player player=owner.getBukkit();
        if(petService==null||!AccountModeGuard.isGameplayPlayer(owner)||AstPlayerCache.get(player)!=owner){
            GuiSound.DENY.play(player);return false;
        }
        CompletableFuture<JsonObject> operation;
        try{operation=petService.equip(owner,petId);}
        catch(RuntimeException failure){
            PlayerMessageService.getInstance().send(player,PlayerMsgId.P_9624);
            GuiSound.DENY.play(player);return false;
        }
        boolean accepted=true;
        if(operation.isDone()){
            if(operation.isCompletedExceptionally())accepted=false;
            else accepted=!petService.rejected(operation.getNow(null));
        }
        io.github.maaasu.astralRecord.AstralRecord plugin=io.github.maaasu.astralRecord.AstralRecord.getInstance();
        operation.whenComplete((result,failure)->{
            if(!plugin.isEnabled())return;
            plugin.getServer().getScheduler().runTask(plugin,()->{
                if(!player.isOnline()||AstPlayerCache.get(player)!=owner)return;
                if(failure==null&&!petService.rejected(result)){
                    PlayerMessageService.getInstance().send(player,PlayerMsgId.P_9601);
                    (petId==null?GuiSound.UNEQUIP:GuiSound.EQUIP).play(player);
                }else{
                    boolean full=result!=null&&"bag_full".equals(io.github.maaasu.astralRecord.feature.pet.model.PetJson.text(result,"failure",""));
                    PlayerMessageService.getInstance().send(player,petService.hasUnresolved(owner.getAccount().getUuid())
                        ?PlayerMsgId.P_9603:full?PlayerMsgId.P_9623:PlayerMsgId.P_9624);
                    GuiSound.DENY.play(player);
                }
            });
        });
        return accepted;
    }

    /** 装備開始前の配置と返却先予約を保持する結果です。 */
    public record PetEquipmentPreparation(@Nullable PetEquipmentPlan plan,boolean bagFull) { }
    /** 同じentry IDのBAG/装備枠移動をAPI正本へ反映する計画です。 */
    public record PetEquipmentPlan(UUID accountId,PlayerInventoryState stateGeneration,UUID bagInventoryId,
        UUID equipmentInventoryId,@Nullable UUID incomingPetId,@Nullable UUID incomingEntryId,
        @Nullable UUID returningPetId,@Nullable UUID returningEntryId,@Nullable Integer returnBagSlotIndex,
        @Nullable PreparedInstanceSlotReservation reservation) { }

    public @NotNull InventoryClickGuard getClickGuard() {
        return clickGuard;
    }

    /**
     * スキルキャストディスクのホットバー表示アイコン解決を接続します。
     *
     * @param castDiskHotbarIconService 表示アイコン解決サービス
     */
    public void setCastDiskHotbarIconService(
        @NotNull CastDiskHotbarIconService castDiskHotbarIconService
    ) {
        itemStackResolver.setCastDiskHotbarIconService(castDiskHotbarIconService);
    }

    /**
     * プレイヤー退出時などにクリッククールタイム情報を破棄します。
     *
     * @param accountId 対象アカウントID
     */
    public void clearClickGuard(@NotNull UUID accountId) {
        clickGuard.clear(accountId);
    }

    /**
     * ロード処理などの構成に使用する永続化サービスを返します。
     * 即時保存は永続化サービスを直接呼ばず {@link #saveNow(UUID)} を使用してください。
     *
     * @return InventoryPersistence
     */
    public @NotNull InventoryPersistence getPersistence() {
        return persistence;
    }

    /**
     * プレイヤー state レジストリを返します。
     *
     * @return PlayerInventoryStateRegistry
     */
    public @NotNull PlayerInventoryStateRegistry getStateRegistry() {
        return stateRegistry;
    }

    /**
     * 公開済みのアイテムマスタに存在しない通常 entry を、オンライン state から破棄して保存します。
     *
     * @return cleanup 対象になった account 数
     */
    public int reconcileUnavailableItemMasterEntries() {
        if (!itemService.isMasterDataLoaded()) {
            return 0;
        }
        int affected = 0;
        for (PlayerInventoryState state : stateRegistry.all()) {
            Set<String> unavailableItemIds = new HashSet<>();
            for (InventoryModel inventory : state.snapshotInventories()) {
                for (InventoryEntryModel entry : state.snapshotEntries(inventory.getInventoryId())) {
                    if (entry.isDeleted() || entry.getInstanceId() != null
                        || entry.getItemId() == null || entry.getItemId().isBlank()) {
                        continue;
                    }
                    if (itemService.findLoadedById(entry.getItemId()) == null) {
                        unavailableItemIds.add(entry.getItemId().trim().toLowerCase(Locale.ROOT));
                    }
                }
            }
            boolean discardedNormalItems = state.discardUnavailableItemMasterEntries(unavailableItemIds);
            Set<UUID> unavailableEquipmentInstances = new HashSet<>();
            for (InventoryModel inventory : state.snapshotInventories()) {
                for (InventoryEntryModel entry : state.snapshotEntries(inventory.getInventoryId())) {
                    if (entry.getInstanceId() == null) {
                        continue;
                    }
                    var instance = itemService.findLoadedEquipmentInstanceById(entry.getInstanceId().toString());
                    if (instance != null && itemService.findLoadedById(instance.getItemId()) == null) {
                        unavailableEquipmentInstances.add(entry.getInstanceId());
                    }
                }
            }
            unavailableEquipmentInstances.forEach(state::discardUnavailableEquipmentInstance);
            if (!discardedNormalItems && unavailableEquipmentInstances.isEmpty()) {
                continue;
            }
            affected++;
            saveCoordinator.saveNow(state.getAccountId());
        }
        return affected;
    }

    /**
     * ステータス再計算後の BAG 利用可能スロット数を反映します。
     * 容量外 entry は削除せずに表示し続けますが、新規追加先にはしません。
     *
     * @param astPlayer 対象プレイヤー
     * @param slotCount ステータスで確定した所持可能スロット数
     */
    public void applyBagSlotCapacity(@NotNull AstPlayer astPlayer, double slotCount) {
        PlayerInventoryState state = getState(astPlayer.getAccount().getUuid());
        if (state == null) return;
        int capacity = Math.max(0, (int) Math.floor(slotCount));
        boolean changed;
        synchronized (state) {
            changed = state.setBagSlotCapacity(capacity);
        }
        if (changed) {
            applyInventoryToGuiInternal(astPlayer, InventoryType.BAG, false);
        }
    }

    /**
     * 現在のステータスに基づくバッグの利用可能スロット数を返します。
     * @param accountId 対象アカウント
     * @return バッグの容量。state 未ロードの場合は 0
     */
    public int getBagSlotCapacity(@NotNull UUID accountId) {
        PlayerInventoryState state = getState(accountId);
        return state == null ? 0 : state.getBagSlotCapacity();
    }

    // ---------------------------------------------------------------
    // state helpers
    // ---------------------------------------------------------------

    private @Nullable PlayerInventoryState getState(@NotNull UUID accountId) {
        return stateRegistry.get(accountId);
    }

    /**
     * 読み込み済みインベントリのロックを、保存参加機能のロックより先に取得します。
     * <p>action 内で別 account の状態や通信を待機してはいけません。
     * 未ロード時はロックを取得せず実行するため、action 側で未ロードを扱ってください。</p>
     * @param accountId 対象アカウント
     * @param action インベントリと保存参加機能の状態を同期して扱う処理
     * @param <T> 結果型
     * @return action の結果
     */
    public <T> T withPlayerStateLock(@NotNull UUID accountId, @NotNull java.util.function.Supplier<T> action) {
        PlayerInventoryState state = getState(accountId);
        if (state == null) return action.get();
        synchronized (state) {
            return action.get();
        }
    }

    private @NotNull PlayerInventoryState requireState(@NotNull UUID accountId) {
        PlayerInventoryState state = getState(accountId);
        if (state == null) {
            throw new IllegalStateException("Inventory state not loaded for account " + accountId);
        }
        return state;
    }

    /**
     * オーブAPI操作が消費予定の通常アイテムとgoldを予約します。
     * <p>
     * 予約はstateを減算しないため、報酬加算・移動・三者マージを妨げません。ローカル消費APIだけが
     * 予約量を利用可能残高から除外し、APIと同じ1個を二重支出することを防ぎます。
     * 通常itemはオーブ自身を含め、共通の通常アイテム消費順で予約対象を決定します。
     *
     * @param accountId 所有アカウントID
     * @param operationId オーブ操作の冪等ID
     * @param normalItemAmounts オーブ自身を含む通常アイテムごとの予約数量
     * @param goldAmount 予約するgold価値
     * @return 必要な通常アイテムとgoldを予約できた場合 {@code true}
     */
    public boolean reserveOrbOperationPayment(
        @NotNull UUID accountId,
        @NotNull UUID operationId,
        @NotNull Map<String, Long> normalItemAmounts,
        long goldAmount
    ) {
        PlayerInventoryState state = getState(accountId);
        if (state == null || goldAmount < 0L) {
            return false;
        }
        Map<String, Long> normalized = new LinkedHashMap<>();
        try {
            normalItemAmounts.forEach((itemId, amount) -> {
                if (itemId == null || itemId.isBlank() || amount == null || amount <= 0L) {
                    return;
                }
                String key = itemId.trim().toLowerCase(Locale.ROOT);
                normalized.merge(key, amount, Math::addExact);
            });
        } catch (ArithmeticException overflow) {
            return false;
        }
        synchronized (state) {
            Map<UUID, OrbPaymentReservation> currentReservations = currentOrbPaymentReservations(accountId, state);
            OrbPaymentReservation existing = currentReservations.get(operationId);
            if (existing != null) {
                return true;
            }
            if (!hasAvailablePayment(currentReservations.values(), normalized, goldAmount, accountId)) {
                return false;
            }
            currentReservations.put(
                operationId,
                new OrbPaymentReservation(
                    operationId, state, Map.copyOf(normalized), Map.of(), false, goldAmount)
            );
            return true;
        }
    }

    /**
     * スキルなど、Plugin側で消費entryまで確定したmutationの支払いを予約します。
     * stateは減算せず、対象entryだけをローカル消費・表示から除外します。
     */
    public boolean reserveLocalMutationPayment(
        @NotNull UUID accountId,
        @NotNull UUID operationId,
        @NotNull Map<UUID, Long> entryAmounts
    ) {
        PlayerInventoryState state = getState(accountId);
        if (state == null || entryAmounts.isEmpty()) {
            return entryAmounts.isEmpty() && state != null;
        }
        Map<UUID, Long> normalizedEntries = new LinkedHashMap<>();
        try {
            entryAmounts.forEach((entryId, amount) -> {
                if (entryId != null && amount != null && amount > 0L) {
                    normalizedEntries.merge(entryId, amount, Math::addExact);
                }
            });
        } catch (ArithmeticException overflow) {
            return false;
        }
        if (normalizedEntries.isEmpty()) {
            return false;
        }
        synchronized (state) {
            Map<UUID, OrbPaymentReservation> currentReservations = currentOrbPaymentReservations(accountId, state);
            if (currentReservations.containsKey(operationId)) {
                return true;
            }
            if (!hasAvailableEntryPayment(accountId, normalizedEntries, currentReservations.values())) {
                return false;
            }
            Map<String, Long> normalItemAmounts = new LinkedHashMap<>();
            for (Map.Entry<UUID, Long> required : normalizedEntries.entrySet()) {
                InventoryEntryModel owned = findOwnedGameEntryForSkillPayment(accountId, required.getKey());
                if (owned != null && !isStorageEntry(accountId, owned)) {
                    normalItemAmounts.merge(owned.getItemId().trim().toLowerCase(Locale.ROOT),
                        required.getValue(), this::addAmountsSaturated);
                }
            }
            currentReservations.put(
                operationId,
                new OrbPaymentReservation(operationId, state, Map.copyOf(normalItemAmounts), Map.copyOf(normalizedEntries), true, 0L)
            );
            return true;
        }
    }

    /**
     * stable pre-save が返した正確な persisted rows へ通常アイテム予約を割り当て直します。
     * この確定前は対象 item のローカル消費を全停止し、pre-save 中に追加された stack と
     * API の共通消費順がずれても二重支出が起きないようにします。
     */
    public boolean finalizeOrbOperationPaymentReservation(
        @NotNull UUID accountId,
        @NotNull UUID operationId,
        @NotNull InventoryPersistence.PersistedInventoryBaseline baseline
    ) {
        if (!baseline.accountId().equals(accountId)) {
            return false;
        }
        PlayerInventoryState state = getState(accountId);
        if (state == null) {
            return false;
        }
        synchronized (state) {
            if (getState(accountId) != state) {
                return false;
            }
            Map<UUID, OrbPaymentReservation> currentReservations =
                currentOrbPaymentReservations(accountId, state);
            OrbPaymentReservation reservation = currentReservations.get(operationId);
            if (reservation == null
                || reservation.stateGeneration() != state
                || reservation.baselineAllocated()) {
                return false;
            }
            Set<UUID> normalInventoryIds = new LinkedHashSet<>();
            for (InventoryType type : List.of(InventoryType.BAG, InventoryType.HOTBAR)) {
                InventoryModel inventory = state.findInventory(DEFAULT_PROFILE, type);
                if (inventory != null && inventory.isEnabled() && !inventory.isDeleted()) {
                    normalInventoryIds.add(inventory.getInventoryId());
                }
            }
            List<InventoryEntryModel> persistedNormalEntries = new ArrayList<>();
            for (UUID inventoryId : normalInventoryIds) {
                baseline.entriesByInventoryId().getOrDefault(inventoryId, List.of()).stream()
                    .filter(entry -> !entry.isDeleted() && entry.getQuantity() > 0L)
                    .forEach(persistedNormalEntries::add);
            }
            Map<UUID, Long> allocation = allocateNormalPaymentEntries(
                reservation,
                persistedNormalEntries,
                normalInventoryIds,
                currentReservations.values()
            );
            if (allocation == null) {
                return false;
            }
            currentReservations.put(
                operationId,
                new OrbPaymentReservation(
                    operationId, state, reservation.normalItemAmounts(), Map.copyOf(allocation), true,
                    reservation.goldAmount())
            );
            return true;
        }
    }

    private @Nullable Map<UUID, Long> allocateNormalPaymentEntries(
        @NotNull OrbPaymentReservation reservation,
        @NotNull List<InventoryEntryModel> persistedNormalEntries,
        @NotNull Collection<UUID> inventoryOrder,
        @NotNull Collection<OrbPaymentReservation> allReservations
    ) {
        List<InventoryEntryModel> ordered = orderNormalItemConsumptionEntries(
            persistedNormalEntries,
            inventoryOrder
        );
        Map<UUID, Long> reservedByEntryId = new LinkedHashMap<>();
        for (OrbPaymentReservation other : allReservations) {
            if (other.operationId().equals(reservation.operationId())) {
                continue;
            }
            for (Map.Entry<UUID, Long> entry : other.normalEntryAmounts().entrySet()) {
                try {
                    reservedByEntryId.merge(entry.getKey(), entry.getValue(), Math::addExact);
                } catch (ArithmeticException overflow) {
                    return null;
                }
            }
        }
        for (Map.Entry<String, Long> requirement : reservation.normalItemAmounts().entrySet().stream()
            .sorted(Map.Entry.comparingByKey())
            .toList()) {
            long remaining = requirement.getValue();
            for (InventoryEntryModel entry : ordered) {
                if (remaining <= 0L) {
                    break;
                }
                if (!isNormalItemEntry(entry)
                    || !entry.getItemId().equalsIgnoreCase(requirement.getKey())) {
                    continue;
                }
                long reserved = reservedByEntryId.getOrDefault(entry.getInventoryEntryId(), 0L);
                long available = entry.getQuantity() - reserved;
                if (available <= 0L) {
                    continue;
                }
                long allocated = Math.min(available, remaining);
                try {
                    reservedByEntryId.merge(
                        entry.getInventoryEntryId(),
                        allocated,
                        Math::addExact
                    );
                } catch (ArithmeticException overflow) {
                    return null;
                }
                remaining -= allocated;
            }
            if (remaining > 0L) {
                return null;
            }
        }
        return reservedByEntryId;
    }

    /**
     * 装備・スキルと支払いを同じスナップショットへ含めるため、stateロック内で変更します。
     * @param accountId 更新対象アカウント
     * @param mutation 通信や画面更新を含まないローカル変更
     * @return 変更の戻り値
     * @throws IllegalStateException state未ロード、外部操作の確定待ちの場合
     */
    public <T> T executeLocalPlayerMutation(
        @NotNull UUID accountId, @NotNull java.util.function.Supplier<T> mutation
    ) {
        PlayerInventoryState state = getState(accountId);
        if (state == null) throw new IllegalStateException("Player state is not loaded: " + accountId);
        synchronized (state) {
            return saveCoordinator.executeLocalMutation(accountId, mutation);
        }
    }

    /**
     * 重要操作を同一 account の保存 lane へ登録し、SQL ACK 後に成功結果を返します。
     * mutation は通信や Bukkit API を呼ばず、失敗時の補償処理を併せて返してください。
     */
    public <T> @NotNull CompletableFuture<T> executeCriticalPlayerMutation(
        @NotNull UUID accountId,
        @NotNull java.util.function.Supplier<InventorySaveCoordinator.CriticalMutation<T>> mutation
    ) {
        return saveCoordinator.executeCriticalMutation(accountId, mutation);
    }

    /** モンスター討伐またはテスト用の起源付き個体を、所持品と同じ保存処理で確定します。 */
    public @NotNull CompletableFuture<Boolean> grantNexusScripture(
        @NotNull AstPlayer player, @NotNull String origin
    ) {
        UUID accountId = player.getAccount().getUuid();
        return grantNexusScripture(accountId, origin, 5).thenApply(granted -> {
            AstralRecord plugin = AstralRecord.getInstance();
            if (granted && plugin != null && plugin.isEnabled()) {
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    if (AstPlayerCache.get(player.getBukkit()) == player && accountId.equals(player.getAccount().getUuid())) {
                        requestManagedInventoryUiRefresh(player, true);
                    }
                });
            }
            return granted;
        });
    }

    private @NotNull CompletableFuture<Boolean> grantNexusScripture(
        UUID accountId, String origin, int retries
    ) {
        ItemModel model = itemService.findLoadedById(NexusScripture.ITEM_ID);
        if (model == null) return CompletableFuture.completedFuture(false);
        CompletableFuture<Boolean> save = executeCriticalPlayerMutation(accountId, () -> {
            PlayerInventoryState state = getState(accountId);
            if (state == null) {
                return new InventorySaveCoordinator.CriticalMutation<>(false, () -> {});
            }
            synchronized (state) {
                InventoryModel bag = ensureInventory(state, InventoryType.BAG);
                EquipmentInstance scripture = itemService.createLocalEquipmentInstance(model, accountId, 0, List.of(), origin);
                if (scripture == null) return new InventorySaveCoordinator.CriticalMutation<>(false, () -> {});
                UUID instanceId = UUID.fromString(scripture.getEquipmentInstanceId());
                Runnable rollback = () -> {
                    state.discardUnavailableEquipmentInstances(Set.of(instanceId));
                    itemService.evictEquipmentInstanceFromCache(instanceId.toString());
                };
                try {
                    appendEquipmentToBagWithOverflow(state, bag, instanceId, model.getId());
                } catch (RuntimeException | Error failure) {
                    rollback.run();
                    throw failure;
                }
                return new InventorySaveCoordinator.CriticalMutation<>(true, rollback);
            }
        });
        return save.exceptionallyCompose(error -> {
            Throwable cause = error instanceof java.util.concurrent.CompletionException ? error.getCause() : error;
            AstralRecord plugin = AstralRecord.getInstance();
            if (!(cause instanceof InventorySaveCoordinator.ExternalOperationPendingException)
                || retries == 0 || plugin == null || !plugin.isEnabled()) {
                return CompletableFuture.failedFuture(error);
            }
            CompletableFuture<Boolean> retry = new CompletableFuture<>();
            plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
                grantNexusScripture(accountId, origin, retries - 1).whenComplete((granted, failure) -> {
                    if (failure == null) retry.complete(granted);
                    else retry.completeExceptionally(failure);
                });
            }, 20L);
            return retry;
        });
    }

    /**
     * 強化・回復の消費と結果をローカルで一体確定し、通信完了を待たずに返します。
     * @param accountId 対象アカウント
     * @param mutation 通信やBukkit APIを含まず、部分失敗を自身で復元するローカル変更
     * @param <T> 結果型
     * @return ローカル確定結果。後続の保存失敗では完成状態を補償しません
     */
    public <T> @NotNull CompletableFuture<T> executeResponsivePlayerMutation(
        @NotNull UUID accountId,
        @NotNull java.util.function.Supplier<InventorySaveCoordinator.CriticalMutation<T>> mutation
    ) {
        return saveCoordinator.executeResponsiveMutation(accountId, () ->
            java.util.Objects.requireNonNull(mutation.get(), "Local mutation result").result());
    }

    /** チャンネル移動などの境界で、登録済み全 section を含む完成状態を確定します。 */
    public @NotNull CompletableFuture<Boolean> saveForBoundary(@NotNull UUID accountId) {
        return saveCoordinator.saveForBoundary(accountId);
    }

    /**
     * 予約した素材・通貨を実消費し、装備またはスキルの完成状態を同時に反映します。
     * @param accountId 所有アカウント
     * @param operationId 呼出元が予約した操作ID
     * @param mutation 事前検証済みのローカル状態反映。通信・GUI操作を含めない
     * @return 消費と状態反映が完了した場合true。外部操作中や不足時はfalse
     * @throws RuntimeException 状態反映が例外終了した場合。所持品は反映前へ復元する
     */
    public boolean commitLocalOrbOperationPayment(
        @NotNull UUID accountId, @NotNull UUID operationId, @NotNull Runnable mutation
    ) {
        try {
            return executeLocalPlayerMutation(accountId, () -> {
                PlayerInventoryState state = getState(accountId);
                Map<UUID, OrbPaymentReservation> reservations = currentOrbPaymentReservations(accountId, state);
                OrbPaymentReservation payment = reservations.remove(operationId);
                if (payment == null) return false;
                InventoryStateSnapshot before = snapshotState(accountId);
                boolean committed = false;
                try {
                    if (payment.baselineAllocated()) {
                        if (!hasAvailableEntryPayment(accountId, payment.normalEntryAmounts(), reservations.values())) {
                            return false;
                        }
                    } else if (!hasAvailablePayment(reservations.values(), payment.normalItemAmounts(),
                        payment.goldAmount(), accountId)) return false;
                    if (payment.baselineAllocated()) {
                        for (Map.Entry<UUID, Long> required : payment.normalEntryAmounts().entrySet()) {
                            InventoryEntryModel entry = findOwnedGameEntryForSkillPayment(accountId, required.getKey());
                            if (entry == null || entry.getQuantity() - reservedEntryAmount(accountId,
                                required.getKey()) < required.getValue()) return false;
                            if (entry.getQuantity() <= required.getValue()) {
                                InventoryModel inventory = state.findInventoryById(entry.getInventoryId());
                                if (inventory != null && inventory.getInventoryType() == InventoryType.HOTBAR) {
                                    removeHotbarEntryAfterMove(state, entry);
                                } else {
                                    removeDisplayedEntryAfterMove(state, entry);
                                }
                            } else {
                                reduceDisplayedEntryQuantity(state, entry, entry.getQuantity() - required.getValue());
                            }
                        }
                    } else {
                        for (Map.Entry<String, Long> required : payment.normalItemAmounts().entrySet()) {
                            if (!consumeNormalItem(accountId, required.getKey(), required.getValue())) return false;
                        }
                    }
                    if (!consumeGold(accountId, payment.goldAmount())) return false;
                    mutation.run();
                    state.markDirty();
                    committed = true;
                    return true;
                } finally {
                    if (!committed) {
                        restoreState(before);
                        reservations.put(operationId, payment);
                    }
                }
            });
        } catch (InventorySaveCoordinator.ExternalOperationPendingException pending) {
            return false;
        }
    }

    /**
     * ローカル確定後の完成状態を、応答を待たずアカウント別保存キューへ登録します。
     * @param accountId 保存対象アカウント
     */
    public void queueLocalPlayerSave(@NotNull UUID accountId) {
        PlayerInventoryState state = getState(accountId);
        if (state != null) saveCoordinator.saveAuto(state);
    }

    /** terminal結果の三者マージ完了後に、同じoperationの支払い予約を解除します。 */
    public void releaseOrbOperationPayment(@NotNull UUID accountId, @NotNull UUID operationId) {
        PlayerInventoryState state = getState(accountId);
        if (state == null) {
            orbPaymentReservationsByAccount.computeIfPresent(accountId, (ignored, reservations) -> {
                reservations.remove(operationId);
                return reservations.isEmpty() ? null : reservations;
            });
            return;
        }
        synchronized (state) {
            orbPaymentReservationsByAccount.computeIfPresent(accountId, (ignored, reservations) -> {
                reservations.remove(operationId);
                return reservations.isEmpty() ? null : reservations;
            });
        }
    }

    private long reservedNormalItemAmount(@NotNull UUID accountId, @NotNull String itemId) {
        String normalizedItemId = itemId.trim().toLowerCase(Locale.ROOT);
        long reserved = 0L;
        for (OrbPaymentReservation reservation : currentOrbPaymentReservations(accountId).values()) {
            try {
                reserved = Math.addExact(
                    reserved,
                    reservation.normalItemAmounts().getOrDefault(normalizedItemId, 0L)
                );
            } catch (ArithmeticException overflow) {
                return Long.MAX_VALUE;
            }
        }
        return reserved;
    }

    private long reservedGoldAmount(@NotNull UUID accountId) {
        long reserved = 0L;
        for (OrbPaymentReservation reservation : currentOrbPaymentReservations(accountId).values()) {
            try {
                reserved = Math.addExact(reserved, reservation.goldAmount());
            } catch (ArithmeticException overflow) {
                return Long.MAX_VALUE;
            }
        }
        return reserved;
    }

    private long reservedEntryAmount(@NotNull UUID accountId, @NotNull UUID inventoryEntryId) {
        long reserved = 0L;
        for (OrbPaymentReservation reservation : currentOrbPaymentReservations(accountId).values()) {
            try {
                reserved = Math.addExact(
                    reserved,
                    reservation.normalEntryAmounts().getOrDefault(inventoryEntryId, 0L)
                );
            } catch (ArithmeticException overflow) {
                return Long.MAX_VALUE;
            }
        }
        return reserved;
    }

    private boolean hasUnreservedNormalItem(
        @NotNull UUID accountId,
        @Nullable String itemId,
        long amount
    ) {
        if (amount <= 0L) {
            return true;
        }
        if (itemId == null || itemId.isBlank()) {
            return false;
        }
        return getSpendableNormalItemAmount(accountId, itemId) >= amount;
    }

    /**
     * ショップ決済に使用できる通常アイテムを、BAG・HOTBARから合算します。
     * オーブ操作で予約済みの数量は除外します。
     *
     * @param accountId 対象アカウントID
     * @param itemId 対象アイテムID
     * @return 決済に使用できる数量。未ロードまたは未所持の場合は0
     */
    public long getSpendableNormalItemAmount(
        @NotNull UUID accountId,
        @NotNull String itemId
    ) {
        String normalizedItemId = itemId.trim().toLowerCase(Locale.ROOT);
        for (OrbPaymentReservation reservation : currentOrbPaymentReservations(accountId).values()) {
            if (!reservation.baselineAllocated()
                && reservation.normalItemAmounts().containsKey(normalizedItemId)) {
                return 0L;
            }
        }
        long owned = getNormalItemAmount(accountId, itemId);
        long reserved = reservedNormalItemAmount(accountId, normalizedItemId);
        return owned >= reserved ? owned - reserved : 0L;
    }

    private @NotNull Map<UUID, OrbPaymentReservation> currentOrbPaymentReservations(
        @NotNull UUID accountId
    ) {
        PlayerInventoryState state = getState(accountId);
        if (state == null) {
            return Map.of();
        }
        return currentOrbPaymentReservations(accountId, state);
    }

    private @NotNull Map<UUID, OrbPaymentReservation> currentOrbPaymentReservations(
        @NotNull UUID accountId,
        @NotNull PlayerInventoryState state
    ) {
        Map<UUID, OrbPaymentReservation> reservations = orbPaymentReservationsByAccount
            .computeIfAbsent(accountId, ignored -> new ConcurrentHashMap<>());
        reservations.entrySet().removeIf(entry -> entry.getValue().stateGeneration() != state);
        return reservations;
    }

    private boolean hasAvailablePayment(
        @NotNull Collection<OrbPaymentReservation> existing,
        @NotNull Map<String, Long> requestedItems,
        long requestedGold,
        @NotNull UUID accountId
    ) {
        Map<String, Long> alreadyReservedItems = new LinkedHashMap<>();
        long alreadyReservedGold = 0L;
        try {
            for (OrbPaymentReservation reservation : existing) {
                reservation.normalItemAmounts().forEach((itemId, amount) ->
                    alreadyReservedItems.merge(itemId, amount, Math::addExact));
                alreadyReservedGold = Math.addExact(alreadyReservedGold, reservation.goldAmount());
            }
            for (Map.Entry<String, Long> requested : requestedItems.entrySet()) {
                long total = Math.addExact(
                    alreadyReservedItems.getOrDefault(requested.getKey(), 0L), requested.getValue());
                if (getNormalItemAmount(accountId, requested.getKey()) < total) {
                    return false;
                }
            }
            return getGoldAmount(accountId) >= Math.addExact(alreadyReservedGold, requestedGold);
        } catch (ArithmeticException overflow) {
            return false;
        }
    }

    /**
     * entry を確定済みのローカル mutation 用に、予約済み数量を除いた個別数量を検証します。
     * 通常のorb支払いには使わず、STORAGEを含むスキル素材の確定entryだけを許可します。
     */
    private boolean hasAvailableEntryPayment(
        @NotNull UUID accountId,
        @NotNull Map<UUID, Long> requestedEntries,
        @NotNull Collection<OrbPaymentReservation> existingReservations
    ) {
        try {
            Map<UUID, Long> alreadyReserved = new LinkedHashMap<>();
            for (OrbPaymentReservation reservation : existingReservations) {
                reservation.normalEntryAmounts().forEach((entryId, amount) ->
                    alreadyReserved.merge(entryId, amount, Math::addExact));
            }
            for (Map.Entry<UUID, Long> requested : requestedEntries.entrySet()) {
                InventoryEntryModel owned = findOwnedGameEntryForSkillPayment(accountId, requested.getKey());
                if (owned != null && !isStorageEntry(accountId, owned)
                    && existingReservations.stream().anyMatch(reservation -> !reservation.baselineAllocated()
                        && reservation.normalItemAmounts().containsKey(owned.getItemId().trim().toLowerCase(Locale.ROOT)))) {
                    return false;
                }
                if (owned == null || !isNormalItemEntry(owned)
                    || isStorageEntry(accountId, owned) && !hasStorageRemoteAccessToken(accountId)
                    || owned.getQuantity() < Math.addExact(
                        alreadyReserved.getOrDefault(requested.getKey(), 0L), requested.getValue())) {
                    return false;
                }
            }
            return true;
        } catch (ArithmeticException overflow) {
            return false;
        }
    }

    public List<InventoryModel> getInventories(@NotNull UUID accountId) {
        PlayerInventoryState state = getState(accountId);
        return state == null ? List.of() : state.snapshotInventories();
    }

    public @Nullable InventoryModel getInventory(@NotNull UUID inventoryId) {
        for (PlayerInventoryState state : stateRegistry.all()) {
            InventoryModel inventory = state.findInventoryById(inventoryId);
            if (inventory != null) {
                return inventory;
            }
        }
        return null;
    }

    public @NotNull List<InventoryEntryModel> getEntries(@NotNull UUID inventoryId) {
        for (PlayerInventoryState state : stateRegistry.all()) {
            if (state.findInventoryById(inventoryId) != null) {
                return state.snapshotEntries(inventoryId);
            }
        }
        return List.of();
    }

    /** スキルmutation後または通信結果が不明な場合に、対象entryだけをAPI正本へ合わせます。 */
    public boolean reconcileAuthoritativeEntry(
        @NotNull UUID accountId,
        @NotNull UUID inventoryEntryId
    ) {
        return reconcileAuthoritativeEntry(accountId, inventoryEntryId, null);
    }

    /**
     * 操作応答の正本で対象entryを照合する。accountまたは対象IDが未収録なら従来のGETを使用する。
     * @param accountId 対象account
     * @param inventoryEntryId 照合するentry
     * @param snapshot APIの現在正本。旧APIの場合null
     * @return 所有するentryが正本に存在する場合true
     * @throws IllegalStateException stateが未ロードの場合
     */
    public boolean reconcileAuthoritativeEntry(
        @NotNull UUID accountId,
        @NotNull UUID inventoryEntryId,
        @Nullable io.github.maaasu.astralRecord.feature.inventory.model.InventoryOperationSnapshot snapshot
    ) {
        PlayerInventoryState state = getState(accountId);
        if (state == null) {
            throw new IllegalStateException(
                "Inventory state is not loaded during authoritative reconciliation: " + accountId
            );
        }
        InventoryEntryModel authoritative = snapshot != null && snapshot.covers(accountId, List.of(inventoryEntryId))
            ? snapshot.getEntries().stream().filter(entry -> entry.getInventoryEntryId().equals(inventoryEntryId))
                .findFirst().orElse(null)
            : inventoryRepository.findEntryById(inventoryEntryId);
        // API mutation の非同期 thread とメイン thread の収納操作を同じ state monitor で直列化する。
        // owner検証・reconcile・前詰めの間に古いsnapshotで無関係entryを置換しない。
        synchronized (state) {
            if (authoritative != null) {
                InventoryModel authoritativeInventory = state.findInventoryById(authoritative.getInventoryId());
                if (authoritativeInventory == null
                    || authoritativeInventory.isDeleted()
                    || !authoritativeInventory.getAccountId().equals(accountId)) {
                    // Entry ID survives a market transfer/move, but a different account's
                    // inventory must never be imported into this player's state.
                    authoritative = null;
                }
            }
            UUID compactInventoryId = state.reconcileAuthoritativeEntry(inventoryEntryId, authoritative);
            persistence.acknowledgeExternalEntry(state, inventoryEntryId, authoritative);
            if (compactInventoryId != null) {
                compactInventoryEntriesAfterRemoval(state, compactInventoryId);
            }
            return authoritative != null;
        }
    }

    /**
     * 外部 API 操作を、購入内容の事前保存と操作後 state の再保存を含む account 専用 lane で実行します。
     * 操作受付直後から完了まで logout / auto-save を先行させません。
     *
     * @param accountId 対象アカウント ID
     * @param operation API 操作、正本照合、または失敗補償を一続きで行う処理
     * @param <T> 操作結果型
     * @return 操作と操作後保存の完了 future
     */
    public <T> @NotNull CompletableFuture<T> executeExternalMutationAfterSave(
        @NotNull UUID accountId,
        @NotNull Supplier<T> operation
    ) {
        CompletableFuture<T> result = new CompletableFuture<>();
        saveCoordinator.prepareExternalOperationAfterSave(accountId).whenComplete((prepared, prepareError) -> {
            if (prepareError != null || prepared == null) {
                result.completeExceptionally(prepareError == null
                    ? new IllegalStateException("External operation preparation returned no handle")
                    : prepareError);
                return;
            }
            saveCoordinator.completePreparedExternalOperation(prepared, ignored -> operation.get())
                .whenComplete((value, operationError) -> {
                    if (operationError != null) {
                        // 呼び出し側へ失敗を返す前に未解決境界を明示的に破棄し、
                        // logout / auto-save と次回の再試行を恒久的に塞がない。
                        saveCoordinator.abandonPreparedExternalOperation(prepared);
                        result.completeExceptionally(operationError);
                        return;
                    }
                    result.complete(value);
                });
        });
        return result;
    }

    /**
     * 外部 API で確実に不成立となったショップ購入を、現在 state の無関係な差分を維持したまま補償します。
     * 購入時に新規採番された entry だけを除去し、支払った gold・通貨・通常素材を同じ state lock 内で返却します。
     *
     * @param accountId 購入者アカウント ID
     * @param purchasedEntryId 除去する購入品 entry ID
     * @param purchasedItemId 購入品 item ID
     * @param goldAmount 返却する gold 価値
     * @param refundItems 返却する通貨・通常素材
     * @return 全補償を適用できた場合は {@code true}
     */
    public boolean compensateFailedShopPurchase(
        @NotNull UUID accountId,
        @NotNull UUID purchasedEntryId,
        @NotNull String purchasedItemId,
        long goldAmount,
        @NotNull List<InventoryRefundItem> refundItems
    ) {
        if (goldAmount < 0L) {
            return false;
        }
        Map<InventoryRefundItem, ItemModel> refundModels = new LinkedHashMap<>();
        for (InventoryRefundItem refund : refundItems) {
            if (refund.amount() <= 0) {
                return false;
            }
            if (refund.currency()
                && ItemService.DEFAULT_CURRENCY_ITEM_ID.equalsIgnoreCase(refund.itemId())) {
                continue;
            }
            ItemModel model = itemService.findLoadedById(refund.itemId());
            if (model == null) {
                model = itemService.loadItem(refund.itemId(), refund.category());
            }
            if (model == null) {
                return false;
            }
            refundModels.put(refund, model);
        }

        PlayerInventoryState state = getState(accountId);
        if (state == null) {
            return false;
        }
        synchronized (state) {
            InventoryStateSnapshot compensationStart = snapshotState(accountId);
            if (compensationStart == null
                || !removeExactPurchasedEntry(state, purchasedEntryId, purchasedItemId)) {
                return false;
            }
            InventoryModel currencyInventory = state.findInventory(DEFAULT_PROFILE, InventoryType.CURRENCY);
            if (goldAmount > 0L && (currencyInventory == null
                || !currencyInventory.isEnabled()
                || !addGoldValue(state, currencyInventory, goldAmount))) {
                restoreState(compensationStart);
                return false;
            }
            for (InventoryRefundItem refund : refundItems) {
                ItemModel model = refundModels.get(refund);
                if (refund.currency()) {
                    if (currencyInventory == null || !currencyInventory.isEnabled()) {
                        restoreState(compensationStart);
                        return false;
                    }
                    boolean refunded = ItemService.DEFAULT_CURRENCY_ITEM_ID.equalsIgnoreCase(refund.itemId())
                        ? addGoldValue(state, currencyInventory, refund.amount())
                        : addCurrencyAmountToInventory(state, currencyInventory, refund.itemId(), refund.amount());
                    if (!refunded) {
                        restoreState(compensationStart);
                        return false;
                    }
                    continue;
                }
                InventoryModel targetInventory = ensureInventory(state, resolveTargetInventoryType(model));
                if (addStackedItems(state, targetInventory, model, refund.amount()) != refund.amount()) {
                    restoreState(compensationStart);
                    return false;
                }
            }
            if (currencyInventory != null) {
                compactInventoryEntries(state, currencyInventory.getInventoryId());
            }
            return true;
        }
    }

    private boolean removeExactPurchasedEntry(
        @NotNull PlayerInventoryState state,
        @NotNull UUID purchasedEntryId,
        @NotNull String purchasedItemId
    ) {
        for (InventoryType type : List.of(InventoryType.BAG, InventoryType.HOTBAR)) {
            InventoryModel inventory = state.findInventory(DEFAULT_PROFILE, type);
            if (inventory == null || !inventory.isEnabled() || inventory.isDeleted()) {
                continue;
            }
            List<InventoryEntryModel> entries = new ArrayList<>(state.snapshotEntries(inventory.getInventoryId()));
            for (int index = 0; index < entries.size(); index++) {
                InventoryEntryModel entry = entries.get(index);
                if (entry.isDeleted()
                    || !entry.getInventoryEntryId().equals(purchasedEntryId)
                    || entry.getItemId() == null
                    || !entry.getItemId().equalsIgnoreCase(purchasedItemId)
                    || entry.getQuantity() != 1L) {
                    continue;
                }
                entries.remove(index);
                state.replaceEntries(inventory.getInventoryId(), entries);
                compactInventoryEntriesAfterRemoval(state, inventory.getInventoryId());
                return true;
            }
        }
        return false;
    }

    /**
     * API が素材を消費した後に再同期だけ失敗した場合のローカル回復です。
     * API mutation の成功結果を優先し、対象 entry を一個だけ減らして通常の前詰め規則を適用します。
     */
    public void consumeOwnedEntryAfterAuthoritativeMutation(
        @NotNull UUID accountId,
        @NotNull UUID inventoryEntryId
    ) {
        consumeOwnedEntryAfterAuthoritativeMutation(accountId, inventoryEntryId, 1L);
    }

    /**
     * APIが確定した消費数量を、正本再同期失敗時のローカルentryへ反映します。
     *
     * <p>対象entryの数量が消費数以下ならentryを削除し、後続slotを通常規則で前詰めします。
     * 対象accountのインベントリstateが未ロード、対象entryが不在、または消費数が0以下なら変更しません。</p>
     *
     * @param accountId 対象アカウントID
     * @param inventoryEntryId APIが消費を確定したinventory entry ID
     * @param consumedAmount API応答の消費数量
     */
    public void consumeOwnedEntryAfterAuthoritativeMutation(
        @NotNull UUID accountId,
        @NotNull UUID inventoryEntryId,
        long consumedAmount
    ) {
        if (consumedAmount <= 0L) return;
        PlayerInventoryState state = getState(accountId);
        if (state == null) return;
        synchronized (state) {
            for (InventoryModel inventory : state.snapshotInventories()) {
                List<InventoryEntryModel> entries = new ArrayList<>(state.snapshotEntries(inventory.getInventoryId()));
                for (int index = 0; index < entries.size(); index++) {
                    InventoryEntryModel entry = entries.get(index);
                    if (entry.isDeleted() || !entry.getInventoryEntryId().equals(inventoryEntryId)) {
                        continue;
                    }
                    if (entry.getQuantity() <= consumedAmount) {
                        entries.remove(index);
                        state.replaceEntries(inventory.getInventoryId(), entries);
                        compactInventoryEntriesAfterRemoval(state, inventory.getInventoryId());
                    } else {
                        entries.set(index, withQuantity(entry, entry.getQuantity() - consumedAmount, accountId));
                        state.replaceEntries(inventory.getInventoryId(), entries);
                    }
                    return;
                }
            }
        }
    }

    /**
     * 指定した所持アイテムを一個だけ、消費を確定するまでプレイヤーインベントリ表示から予約します。
     *
     * <p>API が素材 entry を検証して消費する処理の前に正本を削除しないため、同期保存との競合を起こしません。</p>
     *
     * @param astPlayer 対象プレイヤー
     * @param inventoryEntryId 一時的に隠す entry ID
     */
    public void hideOwnedEntryFromGui(@NotNull AstPlayer astPlayer, @NotNull UUID inventoryEntryId) {
        hideOwnedEntryQuantityFromGui(astPlayer, inventoryEntryId, 1);
    }

    /**
     * 指定数量だけ所持 entry を表示から予約します。正本 state を減算しないため、外部原子操作まで
     * autosave が提示品を消失させません。
     *
     * @param astPlayer 対象プレイヤー
     * @param inventoryEntryId 一時的に隠す entry ID
     * @param quantity 一時的に隠す数量
     * @throws RuntimeException 表示更新に失敗した場合。追加した表示予約は元に戻します。
     */
    public void hideOwnedEntryQuantityFromGui(
        @NotNull AstPlayer astPlayer,
        @NotNull UUID inventoryEntryId,
        int quantity
    ) {
        if (quantity <= 0) {
            return;
        }
        UUID accountId = astPlayer.getAccount().getUuid();
        temporarilyHiddenEntryQuantitiesByAccount
            .computeIfAbsent(accountId, ignored -> new ConcurrentHashMap<>())
            .merge(inventoryEntryId, quantity, Integer::sum);
        try {
            requestManagedInventoryUiRefresh(astPlayer, true);
        } catch (RuntimeException failure) {
            temporarilyHiddenEntryQuantitiesByAccount.computeIfPresent(accountId, (ignored, reserved) -> {
                reserved.computeIfPresent(inventoryEntryId, (entryId, amount) ->
                    amount <= quantity ? null : amount - quantity);
                return reserved.isEmpty() ? null : reserved;
            });
            throw failure;
        }
    }

    /**
     * 一時的に隠していた所持アイテムをプレイヤーインベントリ表示へ戻します。
     *
     * @param astPlayer 対象プレイヤー
     * @param inventoryEntryId 復元する entry ID
     */
    public void restoreHiddenEntryToGui(@NotNull AstPlayer astPlayer, @NotNull UUID inventoryEntryId) {
        restoreHiddenEntryQuantityToGui(astPlayer, inventoryEntryId, 1);
    }

    /**
     * 一時表示予約を指定数量だけ解除します。
     *
     * @param astPlayer 対象プレイヤー
     * @param inventoryEntryId 復元する entry ID
     * @param quantity 復元する数量
     * @throws RuntimeException 表示更新に失敗した場合。解除した表示予約は元に戻します。
     */
    public void restoreHiddenEntryQuantityToGui(
        @NotNull AstPlayer astPlayer,
        @NotNull UUID inventoryEntryId,
        int quantity
    ) {
        if (quantity <= 0) {
            return;
        }
        UUID accountId = astPlayer.getAccount().getUuid();
        Map<UUID, Integer> reserved = temporarilyHiddenEntryQuantitiesByAccount.get(accountId);
        if (reserved == null || !reserved.containsKey(inventoryEntryId)) {
            return;
        }
        int originalQuantity = reserved.get(inventoryEntryId);
        reserved.computeIfPresent(inventoryEntryId, (ignored, reservedQuantity) ->
            reservedQuantity <= quantity ? null : reservedQuantity - quantity);
        if (reserved.isEmpty()) {
            temporarilyHiddenEntryQuantitiesByAccount.remove(accountId, reserved);
        }
        try {
            requestManagedInventoryUiRefresh(astPlayer, true);
        } catch (RuntimeException failure) {
            temporarilyHiddenEntryQuantitiesByAccount
                .computeIfAbsent(accountId, ignored -> new ConcurrentHashMap<>())
                .put(inventoryEntryId, originalQuantity);
            throw failure;
        }
    }

    /** ログアウト時などに対象アカウントの一時表示予約を破棄します。 */
    public void clearHiddenEntriesFromGui(@NotNull UUID accountId) {
        temporarilyHiddenEntryQuantitiesByAccount.remove(accountId);
    }

    /**
     * 終了済み操作の表示予約を解除します。GUIを操作せず、他entryや他操作の予約残量は維持します。
     * @param accountId 予約を保持するaccount ID
     * @param inventoryEntryId 解除対象entry ID
     * @param quantity 解除数量。0以下は変更しません
     */
    public void releaseHiddenEntryQuantity(@NotNull UUID accountId, @NotNull UUID inventoryEntryId, int quantity) {
        if (quantity <= 0) {
            return;
        }
        temporarilyHiddenEntryQuantitiesByAccount.computeIfPresent(accountId, (ignored, reserved) -> {
            reserved.computeIfPresent(inventoryEntryId, (entryId, amount) ->
                amount <= quantity ? null : amount - quantity);
            return reserved.isEmpty() ? null : reserved;
        });
    }

    /**
     * 指定 profile / 種別のインベントリを取得し、未存在の場合はローカル stateへ即時作成します。
     * 親行とentryは次のplayer-state snapshotで同じSQL transactionへ保存します。
     *
     * @param state 対象 state
     * @param inventoryType 種別
     * @param slotCapacity スロット数（nullable）
     * @param createdBy 作成者
     * @param profile プロファイル
     * @return 既存または新規作成したインベントリ
     */
    private @NotNull InventoryModel ensureInventory(
        @NotNull PlayerInventoryState state,
        @NotNull InventoryType inventoryType,
        @Nullable Integer slotCapacity,
        @NotNull UUID createdBy,
        @NotNull InventoryProfile profile
    ) {
        synchronized (state) {
            InventoryModel cached = state.findInventory(profile, inventoryType);
            if (cached != null) {
                return cached;
            }
            LocalDateTime now = LocalDateTime.now();
            InventoryModel created = new InventoryModel(
                stableStateId("inventory", state.getAccountId(), profile.getCode(), inventoryType.getCode()),
                state.getAccountId(),
                inventoryType,
                profile.getCode(),
                slotCapacity,
                true,
                null,
                now,
                now,
                createdBy,
                createdBy,
                false
            );
            state.putInventory(created);
            state.replaceEntriesFromLoad(created.getInventoryId(), List.of());
            state.markDirty();
            return created;
        }
    }

    private @NotNull InventoryModel ensureInventory(
        @NotNull PlayerInventoryState state,
        @NotNull InventoryType inventoryType
    ) {
        return ensureInventory(
            state,
            inventoryType,
            resolveSlotCapacity(inventoryType),
            state.getAccountId(),
            DEFAULT_PROFILE
        );
    }

    // ---------------------------------------------------------------
    // add items
    // ---------------------------------------------------------------

    /**
     * 通常インベントリへアイテムを追加します。
     * <p>
     * 追加先は model のカテゴリに応じて自動判定し、対応するインベントリ種別へ entry を追加します。
     * オーブ遠隔アクセストークン所持時の新規オーブは収納余地があれば STORAGE へ追加し、満杯時は BAG へ戻します。
     * EQUIPMENT は個体をローカル生成し、次回の player-state snapshot で entry と同時保存します。
     * RUNE は通常itemと同じく itemId / quantity でstackへ追加します。
     * 永続化は次回オートセーブで行われます。
     *
     * @param astPlayer 追加対象プレイヤー
     * @param model 追加アイテム定義
     * @param amount 追加希望個数（1未満は1として扱う）
     * @return 実際に追加できた個数
     */
    public int addItemToNormalInventory(
        @NotNull AstPlayer astPlayer,
        @NotNull ItemModel model,
        int amount
    ) {
        return addItemToNormalInventory(astPlayer, model, amount, "command");
    }

    /**
     * 通常インベントリへアイテムを追加します。
     *
     * @param astPlayer 追加先プレイヤー
     * @param model     追加するアイテム
     * @param amount    追加数
     * @param source    インスタンス生成元
     * @return 実際に追加できた数
     */
    public int addItemToNormalInventory(
        @NotNull AstPlayer astPlayer,
        @NotNull ItemModel model,
        int amount,
        @NotNull String source
    ) {
        return addItemToNormalInventoryWithCapacityResult(astPlayer, model, amount, source).grantedAmount();
    }

    /**
     * 通常インベントリへアイテムを追加し、BAG slot の占有結果を同じ state lock 内で返します。
     * <p>
     * 通貨および自動収納したオーブは BAG slot を消費しないため、{@link NormalInventoryGrantResult#remainingBagSlots()} は
     * {@code -1} になります。state 未登録時も同じく {@code -1} を返します。
     * 装備の API 個体生成はこのメソッド内で実行するため、
     * 非同期ドロップ演出で個体を先に生成する場合は
     * {@link #reserveBagSlotForPreparedInstance(AstPlayer, ItemModel)} を使用してください。
     *
     * @param astPlayer 追加先プレイヤー
     * @param model     追加するアイテム
     * @param amount    追加数。1 未満は 1 として扱う
     * @param source    インスタンス生成元
     * @return 実際の付与数、BAG 新規占有枠数、付与後空き枠数を含む結果
     */
    public @NotNull NormalInventoryGrantResult addItemToNormalInventoryWithCapacityResult(
        @NotNull AstPlayer astPlayer,
        @NotNull ItemModel model,
        int amount,
        @NotNull String source
    ) {
        return addItemToNormalInventoryInternal(astPlayer, model, amount, source, true);
    }

    /**
     * 重要操作の保存 lane から、Bukkit GUI を触らずに通常インベントリへ付与します。
     * 呼出側は SQL ACK 後に main thread で表示を更新してください。
     */
    public int addItemToNormalInventoryStateOnly(
        @NotNull AstPlayer astPlayer,
        @NotNull ItemModel model,
        int amount,
        @NotNull String source
    ) {
        return addItemToNormalInventoryInternal(astPlayer, model, amount, source, false).grantedAmount();
    }

    private @NotNull NormalInventoryGrantResult addItemToNormalInventoryInternal(
        @NotNull AstPlayer astPlayer,
        @NotNull ItemModel model,
        int amount,
        @NotNull String source,
        boolean reflectToGui
    ) {
        PlayerInventoryState state = getState(astPlayer.getAccount().getUuid());
        int safeAmount = Math.max(1, amount);
        if (state == null) {
            return new NormalInventoryGrantResult(safeAmount, 0, 0, -1);
        }
        InventoryType inventoryType;
        int granted;
        int remainingBagSlotsBefore = -1;
        int remainingBagSlotsAfter = -1;
        synchronized (state) {
            inventoryType = resolveAcquisitionInventoryType(state, model, safeAmount);
            InventoryModel targetInventory = ensureInventory(state, inventoryType);
            if (inventoryType == InventoryType.BAG) {
                remainingBagSlotsBefore = remainingBagSlotCount(state, targetInventory);
            }
            granted = switch (ItemCategory.fromApiValue(model.getCategory())) {
                case EQUIPMENT -> addInstanceItems(
                    state, targetInventory, model, safeAmount, source);
                // ペットはAPIの卵・孵化操作だけで生成する。通常stackとしての生成を禁止する。
                case PET, PET_EGG -> 0;
                // ルーンはマスタ定義だけで効果が確定するスタックアイテムです。
                case RUNE -> addStackedItems(state, targetInventory, model, safeAmount);
                default -> addAcquiredStackedItems(state, targetInventory, model, safeAmount);
            };
            if (inventoryType == InventoryType.BAG) {
                remainingBagSlotsAfter = remainingBagSlotCount(state, targetInventory);
            }
        }
        if (granted > 0 && reflectToGui) {
            autoSwitchDisplayedInventory(astPlayer, inventoryType);
        }
        int newlyOccupiedBagSlots = remainingBagSlotsBefore < 0 || remainingBagSlotsAfter < 0
            ? 0
            : Math.max(0, remainingBagSlotsBefore - remainingBagSlotsAfter);
        return new NormalInventoryGrantResult(
            safeAmount,
            granted,
            newlyOccupiedBagSlots,
            remainingBagSlotsAfter
        );
    }

    /**
     * 同一通常アイテムの STORAGE entry が存在する場合はそこへ、存在しない場合は通常インベントリへ
     * 追加できるかを確認します。既存の STORAGE inventory がない場合は新規作成しません。
     *
     * @param astPlayer 追加対象プレイヤー
     * @param model 追加するアイテム
     * @param amount 追加数。1 未満は 1 として扱う
     * @return いずれかの格納先へ全量追加できる場合は true
     */
    public boolean canAddItemToStorageIfPresentOtherwiseNormalInventory(
        @NotNull AstPlayer astPlayer,
        @NotNull ItemModel model,
        int amount
    ) {
        PlayerInventoryState state = getState(astPlayer.getAccount().getUuid());
        if (state == null) {
            return false;
        }
        int safeAmount = Math.max(1, amount);
        synchronized (state) {
            if (canAutoStoreAcquiredOrb(state, model, safeAmount)) {
                return true;
            }
            InventoryModel storageInventory = findExistingStorageInventory(state);
            if (storageInventory != null) {
                List<InventoryEntryModel> storageEntries = state.snapshotEntries(storageInventory.getInventoryId()).stream()
                    .filter(entry -> !entry.isDeleted())
                    .toList();
                int storageIndex = findStackableStorageEntryIndex(storageEntries, model);
                if (storageIndex >= 0) {
                    InventoryEntryModel entry = storageEntries.get(storageIndex);
                    return entry.getQuantity() <= Long.MAX_VALUE - safeAmount;
                }
            }
            return canAddItemToNormalInventory(state, model, safeAmount, false);
        }
    }

    /**
     * 同一通常アイテムの STORAGE entry が存在する場合はその数量へ加算し、存在しない場合は通常インベントリへ
     * 追加します。STORAGE entry へ加算した場合は STORAGE inventory を新規作成せず、結果で判別できます。
     * オーブ遠隔アクセストークン所持時は、同種entry未存在でも空き枠へ新規収納できます。
     *
     * @param astPlayer 追加対象プレイヤー
     * @param model 追加するアイテム
     * @param amount 追加数。1 未満は 1 として扱う
     * @param source インスタンス生成元
     * @return 実際の付与数と STORAGE へ格納したかを含む結果
     */
    public @NotNull StorageFallbackGrantResult addItemToStorageIfPresentOtherwiseNormalInventory(
        @NotNull AstPlayer astPlayer,
        @NotNull ItemModel model,
        int amount,
        @NotNull String source
    ) {
        return addItemToStorageIfPresentOtherwiseNormalInventoryInternal(astPlayer, model, amount, source, true);
    }

    /** GUI を更新せず、STORAGE 優先の報酬を重要操作の完成状態へ追加します。 */
    public @NotNull StorageFallbackGrantResult addItemToStorageIfPresentOtherwiseNormalInventoryStateOnly(
        @NotNull AstPlayer astPlayer,
        @NotNull ItemModel model,
        int amount,
        @NotNull String source
    ) {
        return addItemToStorageIfPresentOtherwiseNormalInventoryInternal(astPlayer, model, amount, source, false);
    }

    private @NotNull StorageFallbackGrantResult addItemToStorageIfPresentOtherwiseNormalInventoryInternal(
        @NotNull AstPlayer astPlayer,
        @NotNull ItemModel model,
        int amount,
        @NotNull String source,
        boolean reflectToGui
    ) {
        PlayerInventoryState state = getState(astPlayer.getAccount().getUuid());
        int safeAmount = Math.max(1, amount);
        if (state == null) {
            return new StorageFallbackGrantResult(safeAmount, 0, false);
        }

        InventoryType targetType = resolveTargetInventoryType(model);
        int granted;
        synchronized (state) {
            if (canAutoStoreAcquiredOrb(state, model, safeAmount)) {
                InventoryModel storage = ensureInventory(state, InventoryType.STORAGE);
                int stored = addAcquiredStackedItems(state, storage, model, safeAmount);
                return new StorageFallbackGrantResult(safeAmount, stored, true);
            }
            InventoryModel storageInventory = findExistingStorageInventory(state);
            if (storageInventory != null) {
                List<InventoryEntryModel> storageEntries = new ArrayList<>(
                    state.snapshotEntries(storageInventory.getInventoryId()).stream()
                        .filter(entry -> !entry.isDeleted())
                        .toList()
                );
                int storageIndex = findStackableStorageEntryIndex(storageEntries, model);
                if (storageIndex >= 0) {
                    InventoryEntryModel existing = storageEntries.get(storageIndex);
                    long nextQuantity;
                    try {
                        nextQuantity = Math.addExact(existing.getQuantity(), (long) safeAmount);
                    } catch (ArithmeticException ignored) {
                        return new StorageFallbackGrantResult(safeAmount, 0, true);
                    }
                    storageEntries.set(
                        storageIndex,
                        withQuantity(existing, nextQuantity, state.getAccountId())
                    );
                    state.replaceEntries(storageInventory.getInventoryId(), storageEntries);
                    return new StorageFallbackGrantResult(safeAmount, safeAmount, true);
                }
            }

            InventoryModel targetInventory = ensureInventory(state, targetType);
            granted = switch (ItemCategory.fromApiValue(model.getCategory())) {
                case EQUIPMENT -> addInstanceItems(state, targetInventory, model, safeAmount, source);
                case PET, PET_EGG -> 0;
                default -> addStackedItems(state, targetInventory, model, safeAmount);
            };
        }
        if (granted > 0 && reflectToGui) {
            autoSwitchDisplayedInventory(astPlayer, targetType);
        }
        return new StorageFallbackGrantResult(safeAmount, granted, false);
    }

    public int addPreparedInstanceToNormalInventory(
        @NotNull AstPlayer astPlayer,
        @NotNull ItemModel model,
        @NotNull InventoryInstanceType instanceType,
        @NotNull UUID instanceId
    ) {
        int added = addPreparedInstanceToNormalInventoryStateOnly(astPlayer, model, instanceType, instanceId);
        if (added > 0) {
            autoSwitchDisplayedInventory(astPlayer, resolveTargetInventoryType(model));
        }
        return added;
    }

    /** GUI を更新せず、準備済み個体を重要操作の完成状態へ追加します。 */
    public int addPreparedInstanceToNormalInventoryStateOnly(
        @NotNull AstPlayer astPlayer,
        @NotNull ItemModel model,
        @NotNull InventoryInstanceType instanceType,
        @NotNull UUID instanceId
    ) {
        PlayerInventoryState state = getState(astPlayer.getAccount().getUuid());
        if (state == null) {
            return 0;
        }

        InventoryType inventoryType = resolveTargetInventoryType(model);
        synchronized (state) {
            InventoryModel targetInventory = ensureInventory(state, inventoryType);
            Set<Integer> usedSlots = collectUsedSlots(state, targetInventory);
            Integer slot = findNextFreeSlot(targetInventory, usedSlots);
            if (slot == null) {
                return 0;
            }

            List<InventoryEntryModel> entries = new ArrayList<>(
                state.snapshotEntries(targetInventory.getInventoryId()).stream()
                    .filter(entry -> !entry.isDeleted())
                    .toList()
            );
            entries.add(newEntry(
                targetInventory.getInventoryId(),
                slot,
                model.getCategory(),
                model.getId(),
                instanceType.getCode(),
                instanceId,
                1L,
                null,
                state.getAccountId()
            ));
            state.replaceEntries(targetInventory.getInventoryId(), entries);
        }
        return 1;
    }

    /**
     * 遅延確定する装備・卵・孵化済みペット個体のために、BAG の空き slot を予約します。
     * <p>
     * 予約済み slot は通常のアイテム付与・移動処理からも使用済みとして扱われます。
     * 呼び出し元はローカル個体生成と player-state snapshot の準備に成功した場合
     * {@link #completePreparedInstanceReservation(AstPlayer, ItemModel, InventoryInstanceType, UUID, PreparedInstanceSlotReservation)}、
     * 失敗または取消時は {@link #releasePreparedInstanceReservation(PreparedInstanceSlotReservation)} を必ず呼び出してください。
     * 卵・孵化済みペットのAPI生成では {@link #reconcileReservedPetGrant(UUID, InventoryPersistence.PersistedInventoryBaseline,
     * InventoryOperationSnapshot, PreparedInstanceSlotReservation)} が取り込みと予約解除を同じstate lock内で確定します。
     *
     * @param astPlayer 予約対象プレイヤー
     * @param model     装備・卵・孵化済みペットのアイテム定義
     * @return 予約結果。空きがない場合は reservation が {@code null}、state 未登録または対象外カテゴリでは空き枠数が {@code -1}
     */
    public @NotNull PreparedInstanceSlotReservationResult reserveBagSlotForPreparedInstance(
        @NotNull AstPlayer astPlayer,
        @NotNull ItemModel model
    ) {
        ItemCategory category = ItemCategory.fromApiValue(model.getCategory());
        if (category != ItemCategory.EQUIPMENT && category != ItemCategory.PET_EGG && category != ItemCategory.PET) {
            return new PreparedInstanceSlotReservationResult(null, -1);
        }

        UUID accountId = astPlayer.getAccount().getUuid();
        PlayerInventoryState state = getState(accountId);
        if (state == null) {
            return new PreparedInstanceSlotReservationResult(null, -1);
        }

        synchronized (state) {
            if (getState(accountId) != state) {
                return new PreparedInstanceSlotReservationResult(null, -1);
            }
            InventoryModel bag = ensureInventory(state, InventoryType.BAG);
            Set<Integer> usedSlots = collectUsedSlots(state, bag);
            int remainingBagSlots = Math.max(0, inventoryCapacity(bag) - usedSlots.size());
            Integer slot = findNextFreeSlot(bag, usedSlots);
            if (slot == null) {
                return new PreparedInstanceSlotReservationResult(null, remainingBagSlots);
            }

            UUID reservationId = UUID.randomUUID();
            PendingBagSlotReservation pending = new PendingBagSlotReservation(
                reservationId,
                state,
                bag.getInventoryId(),
                slot
            );
            pendingBagSlotReservationsByAccount.compute(accountId, (ignored, reservations) -> {
                Map<UUID, PendingBagSlotReservation> next = reservations == null
                    ? new ConcurrentHashMap<>()
                    : reservations;
                next.put(reservationId, pending);
                return next;
            });
            return new PreparedInstanceSlotReservationResult(
                new PreparedInstanceSlotReservation(reservationId, accountId),
                remainingBagSlots - 1
            );
        }
    }

    /** 容量内で予約したスキルブック返却枠をAPIへ渡します。 */
    public @Nullable NexusReturnSlot reserveNexusReturnSlot(@NotNull AstPlayer owner, @NotNull ItemModel model) {
        PreparedInstanceSlotReservation reservation = reserveBagSlotForPreparedInstance(owner, model).reservation();
        if (reservation == null) return null;
        PendingBagSlotReservation slot = findPendingBagSlotReservation(reservation);
        if (slot == null) {
            releasePreparedInstanceReservation(reservation);
            return null;
        }
        return new NexusReturnSlot(reservation, slot.inventoryId(), slot.slotIndex());
    }

    public record NexusReturnSlot(PreparedInstanceSlotReservation reservation, UUID inventoryId, int slotIndex) {}

    /**
     * 予約済み BAG slot へ生成済みの装備個体を確定追加し、表示を更新します。
     * <p>
     * 予約時と同じ player state が有効である場合だけ、予約 slot を instance entry へ原子的に置き換えます。
     * state が入れ替わった場合は entry を追加せず成功フラグ {@code false} を返すため、呼び出し元は既存の取消・退場時処理へ委譲します。
     *
     * @param astPlayer    追加先プレイヤー
     * @param model        追加するアイテム定義
     * @param instanceType 生成済み個体の種別
     * @param instanceId   生成済み個体 ID
     * @param reservation 事前取得した BAG slot 予約
     * @return 予約 slot への追加結果。成功時は state lock 内で確定した付与後の BAG 空き slot 数を含む
     */
    public @NotNull PreparedInstanceReservationCompletion completePreparedInstanceReservation(
        @NotNull AstPlayer astPlayer,
        @NotNull ItemModel model,
        @NotNull InventoryInstanceType instanceType,
        @NotNull UUID instanceId,
        @NotNull PreparedInstanceSlotReservation reservation
    ) {
        UUID accountId = astPlayer.getAccount().getUuid();
        PreparedInstanceReservationCompletion completion = completePreparedInstanceReservationStateOnly(
            accountId,
            model,
            instanceType,
            instanceId,
            reservation
        );
        if (completion.completed()) {
            autoSwitchDisplayedInventory(astPlayer, InventoryType.BAG);
        }
        return completion;
    }

    /**
     * 予約済み BAG slot を装備 entry へ置き換えます。
     * Bukkit API と保存 I/O は呼ばないため、重要操作の account lane 内で使用できます。
     * 呼び出し元は SQL ACK 後に {@link #refreshNormalInventoryGrantUi(AstPlayer)} を呼び出してください。
     *
     * @param accountId    追加先アカウント
     * @param model        追加するアイテム定義
     * @param instanceType 生成済み個体の種別
     * @param instanceId   生成済み個体 ID
     * @param reservation 事前取得した BAG slot 予約
     * @return 予約 slot への追加結果
     */
    public @NotNull PreparedInstanceReservationCompletion completePreparedInstanceReservationStateOnly(
        @NotNull UUID accountId,
        @NotNull ItemModel model,
        @NotNull InventoryInstanceType instanceType,
        @NotNull UUID instanceId,
        @NotNull PreparedInstanceSlotReservation reservation
    ) {
        if (!accountId.equals(reservation.accountId())) {
            return new PreparedInstanceReservationCompletion(false, -1);
        }
        if (ItemCategory.fromApiValue(model.getCategory()) != ItemCategory.EQUIPMENT
            || instanceType != InventoryInstanceType.EQUIPMENT) {
            removePendingBagSlotReservation(reservation);
            return new PreparedInstanceReservationCompletion(false, -1);
        }
        PlayerInventoryState state = getState(accountId);
        if (state == null) {
            removePendingBagSlotReservation(reservation);
            return new PreparedInstanceReservationCompletion(false, -1);
        }

        boolean completed = false;
        int remainingBagSlots = -1;
        synchronized (state) {
            PendingBagSlotReservation pending = findPendingBagSlotReservation(reservation);
            if (pending == null || pending.stateGeneration() != state || getState(accountId) != state) {
                removePendingBagSlotReservation(reservation);
            } else {
                InventoryModel bag = state.findInventoryById(pending.inventoryId());
                if (bag == null || bag.getInventoryType() != InventoryType.BAG) {
                    removePendingBagSlotReservation(reservation);
                } else {
                    List<InventoryEntryModel> entries = new ArrayList<>(state.snapshotEntries(bag.getInventoryId()).stream()
                        .filter(entry -> !entry.isDeleted())
                        .toList());
                    boolean alreadyOccupied = entries.stream()
                        .map(InventoryEntryModel::getSlotIndex)
                        .anyMatch(slot -> slot != null && slot == pending.slotIndex());
                    if (alreadyOccupied) {
                        removePendingBagSlotReservation(reservation);
                    } else {
                        entries.add(newEntry(
                            bag.getInventoryId(),
                            pending.slotIndex(),
                            model.getCategory(),
                            model.getId(),
                            instanceType.getCode(),
                            instanceId,
                            1L,
                            null,
                            state.getAccountId()
                        ));
                        state.replaceEntries(bag.getInventoryId(), entries);
                        removePendingBagSlotReservation(reservation);
                        completed = true;
                        remainingBagSlots = remainingBagSlotCount(state, bag);
                    }
                }
            }
        }
        return new PreparedInstanceReservationCompletion(completed, remainingBagSlots);
    }

    /** SQL ACK 済みの通常インベントリ付与を Bukkit inventory へ反映します。 */
    public void refreshNormalInventoryGrantUi(@NotNull AstPlayer astPlayer) {
        autoSwitchDisplayedInventory(astPlayer, InventoryType.BAG);
    }

    /**
     * 未使用の装備用 BAG slot 予約を解除します。
     * <p>
     * ローカル個体生成失敗、回収演出の取消、プレイヤー退出時に呼び出します。
     * 既に確定または解除済みの予約を指定しても何もしません。
     *
     * @param reservation 解除する BAG slot 予約
     */
    public void releasePreparedInstanceReservation(@NotNull PreparedInstanceSlotReservation reservation) {
        PlayerInventoryState state = getState(reservation.accountId());
        if (state == null) {
            removePendingBagSlotReservation(reservation);
            return;
        }
        synchronized (state) {
            removePendingBagSlotReservation(reservation);
        }
    }

    /**
     * 未生成の装備個体を含む複数報酬を、同じ player state lock 内で全量追加します。
     * <p>
     * 装備cacheの補償点取得、ローカル個体生成、全inventory entryの追加まで保存処理と共通の
     * state lockを保持します。容量不足時は{@code null}を返し、inventoryと装備cacheの双方を
     * 操作前へ戻します。
     *
     * @param astPlayer 追加対象プレイヤー
     * @param rewards アイテム定義と数量を解決済みの報酬
     * @param source 装備個体の生成元
     * @return 追加したentryの差分。全量を追加できない場合は{@code null}
     * @throws IllegalArgumentException 報酬数量が1未満の場合
     * @throws IllegalStateException 装備個体を生成できない場合
     */
    public @Nullable InventoryGrantReceipt addRewardsToNormalInventoryAtomically(
        @NotNull AstPlayer astPlayer,
        @NotNull List<NormalInventoryReward> rewards,
        @NotNull String source
    ) {
        UUID accountId = astPlayer.getAccount().getUuid();
        if (rewards.isEmpty()) {
            return new InventoryGrantReceipt(accountId, List.of());
        }
        PlayerInventoryState state = getState(accountId);
        if (state == null) {
            return null;
        }
        synchronized (state) {
            Runnable equipmentRollback = itemService.captureEquipmentStateRollback(accountId);
            try {
                List<PreparedInventoryReward> prepared = new ArrayList<>(rewards.size());
                for (NormalInventoryReward reward : rewards) {
                    if (reward.amount() <= 0) {
                        throw new IllegalArgumentException("Reward amount must be positive");
                    }
                    List<PreparedInventoryInstance> instances = new ArrayList<>();
                    if (ItemCategory.fromApiValue(reward.model().getCategory()) == ItemCategory.EQUIPMENT) {
                        for (int index = 0; index < reward.amount(); index++) {
                            UUID instanceId = createEquipmentInstanceId(
                                reward.model(), accountId, source);
                            if (instanceId == null) {
                                throw new IllegalStateException(
                                    "Failed to create reward equipment instance");
                            }
                            instances.add(new PreparedInventoryInstance(
                                InventoryInstanceType.EQUIPMENT, instanceId));
                        }
                    }
                    prepared.add(new PreparedInventoryReward(
                        reward.model(), reward.amount(), instances));
                }
                InventoryGrantReceipt receipt = addPreparedRewardsToNormalInventory(
                    astPlayer, prepared, true);
                if (receipt == null) {
                    equipmentRollback.run();
                }
                return receipt;
            } catch (RuntimeException | Error failure) {
                equipmentRollback.run();
                throw failure;
            }
        }
    }

    /**
     * API I/O 済みのインスタンスを含む報酬を、1 回のローカル変更として通常インベントリへ追加します。
     * 装備品について、このメソッド内ではインスタンス生成 API を呼び出しません。
     * ルーンは通常itemと同じ itemId / quantity のstackとして追加します。
     *
     * @param astPlayer 追加対象プレイヤー
     * @param rewards 事前解決済みの報酬
     * @return 追加した entry の差分。全量を追加できない場合は {@code null}
     */
    public @Nullable InventoryGrantReceipt addPreparedRewardsToNormalInventory(
        @NotNull AstPlayer astPlayer,
        @NotNull List<PreparedInventoryReward> rewards
    ) {
        return addPreparedRewardsToNormalInventory(astPlayer, rewards, true);
    }

    /**
     * Bukkit GUIを更新せず、準備済み報酬を同一の重要操作snapshotへ追加します。
     *
     * <p>呼出元は {@link #executeCriticalPlayerMutation(UUID, java.util.function.Supplier)} の
     * mutation内で使用し、SQL ACK後にメインスレッドでGUIを更新してください。</p>
     *
     * @param astPlayer 追加対象プレイヤー。Bukkit APIへはアクセスしない
     * @param rewards 事前解決済みの報酬
     * @return 追加したentryの差分。全量を追加できない場合は {@code null}
     */
    public @Nullable InventoryGrantReceipt addPreparedRewardsToNormalInventoryStateOnly(
        @NotNull AstPlayer astPlayer,
        @NotNull List<PreparedInventoryReward> rewards
    ) {
        return addPreparedRewardsToNormalInventory(astPlayer, rewards, false);
    }

    private @Nullable InventoryGrantReceipt addPreparedRewardsToNormalInventory(
        @NotNull AstPlayer astPlayer,
        @NotNull List<PreparedInventoryReward> rewards,
        boolean reflectToGui
    ) {
        if (rewards.isEmpty()) {
            return new InventoryGrantReceipt(astPlayer.getAccount().getUuid(), List.of());
        }
        PlayerInventoryState state = getState(astPlayer.getAccount().getUuid());
        if (state == null) {
            return null;
        }

        Set<InventoryType> changedTypes = new HashSet<>();
        synchronized (state) {
            PlayerInventoryState.InventoryMutationSnapshot beforeState =
                state.snapshotInventoryMutationState();
            for (PreparedInventoryReward reward : rewards) {
                if (reward.amount() <= 0) {
                    continue;
                }
                InventoryType inventoryType = resolveTargetInventoryType(reward.model());
                InventoryModel targetInventory = ensureInventory(state, inventoryType);
                if (inventoryType == InventoryType.CURRENCY) {
                    normalizeCurrencyEntries(state, targetInventory);
                }
            }

            try {
                boolean succeeded = true;
                Set<UUID> preparedInstanceIds = new HashSet<>();
                for (PreparedInventoryReward reward : rewards) {
                    if (reward.amount() <= 0) {
                        continue;
                    }
                    ItemCategory category = ItemCategory.fromApiValue(reward.model().getCategory());
                    InventoryType inventoryType = resolveAcquisitionInventoryType(
                        state, reward.model(), reward.amount());
                    InventoryModel targetInventory = ensureInventory(state, inventoryType);
                    changedTypes.add(inventoryType);

                    if (category == ItemCategory.EQUIPMENT || category == ItemCategory.PET || category == ItemCategory.PET_EGG) {
                        InventoryInstanceType expectedType = switch (category) {
                            case PET -> InventoryInstanceType.PET;
                            case PET_EGG -> InventoryInstanceType.PET_EGG;
                            default -> InventoryInstanceType.EQUIPMENT;
                        };
                        if (reward.instances().size() != reward.amount()
                            || reward.instances().stream().anyMatch(instance -> instance.instanceType() != expectedType)) {
                            succeeded = false;
                            break;
                        }
                        for (PreparedInventoryInstance instance : reward.instances()) {
                            if (!preparedInstanceIds.add(instance.instanceId())
                                || !addPreparedInstanceEntry(
                                state,
                                targetInventory,
                                reward.model(),
                                instance.instanceType(),
                                instance.instanceId()
                            )) {
                                succeeded = false;
                                break;
                            }
                        }
                    } else {
                        if (!reward.instances().isEmpty()) {
                            succeeded = false;
                            break;
                        }
                        succeeded = addAcquiredStackedItems(
                            state,
                            targetInventory,
                            reward.model(),
                            reward.amount()
                        ) == reward.amount();
                    }
                    if (!succeeded) {
                        break;
                    }
                }

                if (!succeeded) {
                    state.restoreInventoryMutationState(beforeState);
                    return null;
                }

                List<InventoryGrantMutation> mutations = collectGrantMutations(
                    state, beforeState.entriesByInventoryId());
                if (reflectToGui) {
                    for (InventoryType changedType : changedTypes) {
                        autoSwitchDisplayedInventory(astPlayer, changedType);
                    }
                }
                return new InventoryGrantReceipt(state.getAccountId(), mutations);
            } catch (RuntimeException | Error failure) {
                state.restoreInventoryMutationState(beforeState);
                throw failure;
            }
        }
    }

    /**
     * 指定した受取票に含まれる増加分だけを現在の state から取り除きます。
     * 同じ entry に後から追加された数量や、無関係な entry は保持します。
     *
     * @param receipt 補償対象の受取票
     * @return 全差分を補償できた場合は {@code true}
     */
    public boolean rollbackPreparedRewards(@NotNull InventoryGrantReceipt receipt) {
        if (receipt.mutations().isEmpty()) {
            return true;
        }
        PlayerInventoryState state = getState(receipt.accountId());
        if (state == null) {
            return false;
        }
        synchronized (state) {
            Map<UUID, List<InventoryEntryModel>> currentByInventory = new LinkedHashMap<>();
            for (InventoryModel inventory : state.snapshotInventories()) {
                currentByInventory.put(inventory.getInventoryId(), state.snapshotEntries(inventory.getInventoryId()));
            }

            List<LocatedGrantMutation> located = new ArrayList<>();
            Set<UUID> locatedEntryIds = new HashSet<>();
            for (InventoryGrantMutation mutation : receipt.mutations()) {
                LocatedGrantMutation match = locateGrantMutation(currentByInventory, mutation);
                if (mutation.quantity() <= 0L || match == null
                    || !locatedEntryIds.add(match.entry().getInventoryEntryId())
                    || match.entry().getQuantity() < mutation.quantity()) {
                    return false;
                }
                located.add(match);
            }

            Map<UUID, List<LocatedGrantMutation>> byInventory = new LinkedHashMap<>();
            for (LocatedGrantMutation mutation : located) {
                byInventory.computeIfAbsent(mutation.inventoryId(), ignored -> new ArrayList<>()).add(mutation);
            }
            for (Map.Entry<UUID, List<LocatedGrantMutation>> inventoryMutations : byInventory.entrySet()) {
                List<InventoryEntryModel> entries = new ArrayList<>(
                    currentByInventory.getOrDefault(inventoryMutations.getKey(), List.of())
                );
                for (LocatedGrantMutation locatedMutation : inventoryMutations.getValue()) {
                    InventoryGrantMutation mutation = locatedMutation.mutation();
                    for (int index = 0; index < entries.size(); index++) {
                        InventoryEntryModel entry = entries.get(index);
                        if (!entry.getInventoryEntryId().equals(locatedMutation.entry().getInventoryEntryId())) {
                            continue;
                        }
                        long remaining = entry.getQuantity() - mutation.quantity();
                        if (remaining == 0L) {
                            entries.remove(index);
                        } else {
                            entries.set(index, withQuantity(entry, remaining, state.getAccountId()));
                        }
                        break;
                    }
                }
                state.replaceEntries(inventoryMutations.getKey(), entries);
            }
            return true;
        }
    }

    /**
     * メールなどの所有済みペット個体をAPIで照合し、表示用cacheへ準備します。非同期専用です。
     * @param accountId 受取アカウント
     * @param instanceId 受取済み所有個体ID
     * @param model 受取アイテム定義
     * @return 所有者・アイテム・卵種別が一致する場合だけtrue
     */
    public boolean preloadOwnedPetReward(UUID accountId, UUID instanceId, ItemModel model) {
        return petService != null && petService.preloadOwnedItem(accountId, instanceId, model);
    }

    private boolean addPreparedInstanceEntry(
        @NotNull PlayerInventoryState state,
        @NotNull InventoryModel inventory,
        @NotNull ItemModel model,
        @NotNull InventoryInstanceType instanceType,
        @NotNull UUID instanceId
    ) {
        Set<Integer> usedSlots = collectUsedSlots(state, inventory);
        Integer slot = findNextFreeSlot(inventory, usedSlots);
        if (slot == null) {
            return false;
        }
        List<InventoryEntryModel> entries = new ArrayList<>(state.snapshotEntries(inventory.getInventoryId()).stream()
            .filter(entry -> !entry.isDeleted())
            .toList());
        entries.add(newEntry(
            inventory.getInventoryId(),
            slot,
            model.getCategory(),
            model.getId(),
            instanceType.getCode(),
            instanceId,
            1L,
            null,
            state.getAccountId()
        ));
        state.replaceEntries(inventory.getInventoryId(), entries);
        return true;
    }

    private @NotNull List<InventoryGrantMutation> collectGrantMutations(
        @NotNull PlayerInventoryState state,
        @NotNull Map<UUID, List<InventoryEntryModel>> beforeEntries
    ) {
        List<InventoryGrantMutation> mutations = new ArrayList<>();
        for (InventoryModel inventory : state.snapshotInventories()) {
            Map<UUID, InventoryEntryModel> beforeById = new HashMap<>();
            for (InventoryEntryModel entry : beforeEntries.getOrDefault(inventory.getInventoryId(), List.of())) {
                beforeById.put(entry.getInventoryEntryId(), entry);
            }
            for (InventoryEntryModel entry : state.snapshotEntries(inventory.getInventoryId())) {
                InventoryEntryModel before = beforeById.get(entry.getInventoryEntryId());
                long beforeQuantity = before == null ? 0L : before.getQuantity();
                long added = entry.getQuantity() - beforeQuantity;
                if (added > 0L) {
                    mutations.add(new InventoryGrantMutation(
                        entry.getInventoryEntryId(),
                        entry.getInstanceId(),
                        added
                    ));
                }
            }
        }
        return List.copyOf(mutations);
    }

    private @Nullable LocatedGrantMutation locateGrantMutation(
        @NotNull Map<UUID, List<InventoryEntryModel>> currentByInventory,
        @NotNull InventoryGrantMutation mutation
    ) {
        for (Map.Entry<UUID, List<InventoryEntryModel>> inventory : currentByInventory.entrySet()) {
            for (InventoryEntryModel entry : inventory.getValue()) {
                boolean matches = mutation.instanceId() == null
                    ? entry.getInventoryEntryId().equals(mutation.entryId())
                    : mutation.instanceId().equals(entry.getInstanceId());
                if (matches) {
                    return new LocatedGrantMutation(inventory.getKey(), entry, mutation);
                }
            }
        }
        return null;
    }

    private int addInstanceItems(
        @NotNull PlayerInventoryState state,
        @NotNull InventoryModel inventory,
        @NotNull ItemModel model,
        int amount,
        @NotNull String source
    ) {
        synchronized (state) {
            Set<Integer> currentUsedSlots = collectUsedSlots(state, inventory);
            UUID accountId = state.getAccountId();
            List<InventoryEntryModel> entries = new ArrayList<>(
                state.snapshotEntries(inventory.getInventoryId()).stream()
                    .filter(e -> !e.isDeleted())
                    .toList()
            );
            int granted = 0;
            for (int i = 0; i < amount; i++) {
                Integer slot = findNextFreeSlot(inventory, currentUsedSlots);
                if (slot == null) {
                    break;
                }
                UUID instanceId = createEquipmentInstanceId(model, accountId, source);
                if (instanceId == null) {
                    break;
                }
                entries.add(newEntry(inventory.getInventoryId(), slot, model.getCategory(), model.getId(),
                    InventoryInstanceType.EQUIPMENT.getCode(), instanceId, 1L, null, accountId));
                currentUsedSlots.add(slot);
                granted++;
            }
            if (granted > 0) {
                state.replaceEntries(inventory.getInventoryId(), entries);
            }
            return granted;
        }
    }

    private int addStackedItems(
        @NotNull PlayerInventoryState state,
        @NotNull InventoryModel inventory,
        @NotNull ItemModel model,
        int amount
    ) {
        synchronized (state) {
            Set<Integer> currentUsedSlots = collectUsedSlots(state, inventory);
            UUID accountId = state.getAccountId();
            int maxStack = Math.max(1, model.getMaxStack());
            boolean unlimitedStack = inventory.getInventoryType() == InventoryType.CURRENCY;
            int capacity = inventoryCapacity(inventory);
            List<InventoryEntryModel> entries = new ArrayList<>(
                state.snapshotEntries(inventory.getInventoryId()).stream()
                    .filter(e -> !e.isDeleted())
                    .toList()
            );
            if (unlimitedStack) {
                entries = new ArrayList<>(normalizeCurrencyEntries(state, inventory));
                currentUsedSlots = collectUsedSlots(state, inventory);
            }
            int remaining = amount;
            int granted = 0;
            for (int index = 0; index < entries.size(); index++) {
                if (remaining <= 0) {
                    break;
                }
                InventoryEntryModel entry = entries.get(index);
                if (!unlimitedStack && !isManagedNormalInventoryEntry(entry, capacity)) {
                    continue;
                }
                if (!isStackableEntry(entry, model, maxStack)) {
                    continue;
                }
                int addAmount = unlimitedStack
                    ? remaining
                    : (int) Math.min(maxStack - entry.getQuantity(), remaining);
                if (addAmount <= 0) {
                    continue;
                }
                entries.set(index, withQuantity(entry, entry.getQuantity() + addAmount, accountId));
                granted += addAmount;
                remaining -= addAmount;
            }
            while (remaining > 0) {
                Integer slot = findNextFreeSlot(inventory, currentUsedSlots);
                if (slot == null) {
                    break;
                }
                int stackAmount = unlimitedStack ? remaining : Math.min(maxStack, remaining);
                entries.add(newEntry(inventory.getInventoryId(), slot, model.getCategory(), model.getId(),
                    null, null, stackAmount, null, accountId));
                currentUsedSlots.add(slot);
                granted += stackAmount;
                remaining -= stackAmount;
            }
            if (granted > 0) {
                state.replaceEntries(inventory.getInventoryId(), entries);
            }
            return granted;
        }
    }

    // ---------------------------------------------------------------
    // Tool snapshot
    // ---------------------------------------------------------------

    public void saveToolInventorySnapshot(@NotNull AstPlayer astPlayer) {
        PlayerInventoryState state = getState(astPlayer.getAccount().getUuid());
        if (state == null) {
            return;
        }
        String snapshotKey = resolveToolSnapshotKey(astPlayer.getAccount().getMode());
        if (snapshotKey == null) {
            return;
        }
        InventoryModel inventory = ensureInventory(
            state,
            InventoryType.BAG,
            null,
            state.getAccountId(),
            InventoryProfile.ADMIN
        );
        ItemStack[] contents = astPlayer.getBukkit().getInventory().getContents();
        JsonObject snapshots = parseToolSnapshots(inventory.getMetadataJson());
        JsonObject snapshot = JsonParser.parseString(
            snapshotCodec.encodeAdmin(contents, astPlayer.getBukkit().getGameMode())
        ).getAsJsonObject();
        snapshots.add(snapshotKey, snapshot);
        state.updateInventoryMetadata(inventory.getInventoryId(), snapshots.toString(), state.getAccountId());
    }

    /**
     * 管理者用の所持品とゲームモードを DB 保存済みスナップショットから復元します。
     * スナップショットがない、または不正な場合は空の所持品と SURVIVAL を使用します。
     * Bukkit の初期ゲームモードは引き継ぎません。メインスレッドから呼び出してください。
     *
     * @param astPlayer 管理者モードの対象セッション
     */
    public void applyToolInventoryToGui(@NotNull AstPlayer astPlayer) {
        PlayerInventoryState state = getState(astPlayer.getAccount().getUuid());
        if (state == null) {
            return;
        }
        resetGuiInteractionState(state);
        clearClickGuard(state.getAccountId());
        clearGuiInventory(astPlayer.getBukkit());
        GameModeChangeGuard.setGameMode(astPlayer.getBukkit(), org.bukkit.GameMode.SURVIVAL);
        InventoryModel inventory = state.findInventory(InventoryProfile.ADMIN, InventoryType.BAG);
        if (inventory != null) {
            applyToolSnapshot(astPlayer, inventory.getMetadataJson(), astPlayer.getAccount().getMode());
        }
    }

    private void applyToolSnapshot(
        @NotNull AstPlayer astPlayer,
        @Nullable String metadataJson,
        @NotNull AccountMode mode
    ) {
        String snapshotJson = resolveToolSnapshotJson(metadataJson, mode);
        if (snapshotJson == null || snapshotJson.isBlank()) {
            return;
        }
        InventorySnapshotCodec.AdminSnapshot snapshot = snapshotCodec.decodeAdmin(snapshotJson);
        if (snapshot == null) {
            return;
        }
        astPlayer.getBukkit().getInventory().setContents(snapshot.contents());
        if (snapshot.gameMode() != null) {
            GameModeChangeGuard.setGameMode(astPlayer.getBukkit(), snapshot.gameMode());
        }
        astPlayer.getBukkit().updateInventory();
    }

    private @Nullable String resolveToolSnapshotKey(@NotNull AccountMode mode) {
        return mode == AccountMode.ADMIN ? TOOL_SNAPSHOT_ADMIN_KEY : null;
    }

    private @NotNull JsonObject parseToolSnapshots(@Nullable String metadataJson) {
        if (metadataJson == null || metadataJson.isBlank()) {
            return new JsonObject();
        }
        try {
            JsonObject parsed = JsonParser.parseString(metadataJson).getAsJsonObject();
            return parsed.deepCopy();
        } catch (JsonSyntaxException | IllegalStateException ignored) {
            return new JsonObject();
        }
    }

    private @Nullable String resolveToolSnapshotJson(
        @Nullable String metadataJson,
        @NotNull AccountMode mode
    ) {
        if (metadataJson == null || metadataJson.isBlank()) {
            return null;
        }
        try {
            JsonObject parsed = JsonParser.parseString(metadataJson).getAsJsonObject();
            String snapshotKey = resolveToolSnapshotKey(mode);
            if (snapshotKey != null
                && parsed.has(snapshotKey)
                && parsed.get(snapshotKey).isJsonObject()) {
                return parsed.getAsJsonObject(snapshotKey).toString();
            }
        } catch (JsonSyntaxException | IllegalStateException ignored) {
            return null;
        }
        return null;
    }

    // ---------------------------------------------------------------
    // GUI rendering
    // ---------------------------------------------------------------

    public void applyInventoriesToGui(@NotNull AstPlayer astPlayer) {
        applyInventoryToGuiInternal(astPlayer, InventoryType.BAG, true);
        if (!applyActiveEquipmentLoadoutToGui(astPlayer)) {
            applyEquipSlotInventoryToGui(astPlayer);
            applyAccessorySlotInventoryToGui(astPlayer);
        }
        applyHotbarInventoryToGui(astPlayer);
    }

    /**
     * 現在のセット数と装備条件をアイテム表示へ反映します。
     * レベル・職業・基本能力値の変化だけの場合は、表示用パケットを再送します。
     *
     * @param astPlayer 対象プレイヤー
     * @param equippedSetCounts セット ID ごとの有効装備数
     * @param requirementValues 装備を除いた基本能力値
     */
    public void updateEquippedSetEffectDisplayCounts(
        @NotNull AstPlayer astPlayer,
        @NotNull Map<String, Integer> equippedSetCounts,
        @NotNull Map<StatusType, Double> requirementValues
    ) {
        var account = astPlayer.getAccount();
        UUID accountId = account.getUuid();
        Map<String, Integer> normalized = Map.copyOf(equippedSetCounts);
        Map<String, Integer> previousCounts = equippedSetCountsByAccount.put(accountId, normalized);
        int heldDbSlot = HotbarLayout.toDbSlot(astPlayer.getBukkit().getInventory().getHeldItemSlot());
        Integer previousHeldDbSlot = equippedMainHandSlotByAccount.put(accountId, heldDbSlot);
        boolean countsChanged = !normalized.equals(previousCounts);
        boolean heldSlotChanged = !Objects.equals(heldDbSlot, previousHeldDbSlot);
        var requirements = new EquipmentRequirementDisplayState(
            account.getLevel(), astPlayer.getClassId(), astPlayer.getClassLevel(), Map.copyOf(requirementValues));
        boolean requirementsChanged = !requirements.equals(equipmentRequirementDisplayStates.put(accountId, requirements));
        if (!countsChanged && !heldSlotChanged && !requirementsChanged) {
            return;
        }
        if (!account.getMode().shouldReflectInventoryToGui()) {
            return;
        }
        if (countsChanged) {
            if (!applyActiveEquipmentLoadoutToGui(astPlayer)) {
                applyEquipSlotInventoryToGui(astPlayer);
                applyAccessorySlotInventoryToGui(astPlayer);
            }
        }
        if (countsChanged || heldSlotChanged) renderHotbarInventory(astPlayer);
        astPlayer.getBukkit().updateInventory();
    }

    private @NotNull Map<String, Integer> equippedSetCounts(@NotNull UUID accountId) {
        return equippedSetCountsByAccount.getOrDefault(accountId, Map.of());
    }

    /**
     * プレイヤー退出時に装備表示用の一時状態を破棄します。
     *
     * @param accountId 対象アカウント ID
     */
    public void clearEquippedSetEffectDisplayCounts(@NotNull UUID accountId) {
        equippedSetCountsByAccount.remove(accountId);
        equippedMainHandSlotByAccount.remove(accountId);
        equipmentRequirementDisplayStates.remove(accountId);
    }

    /** 装備条件が変化したときの再送判定に必要な値を保持します。 */
    private record EquipmentRequirementDisplayState(
        int playerLevel, String classId, int classLevel, Map<StatusType, Double> values
    ) {}

    /**
     * ツールモードから通常プレイヤーモードへ戻る際に GUI インベントリを再反映します。
     *
     * @param astPlayer 対象プレイヤー
     */
    public void applyInventoriesToGuiForModeSwitch(@NotNull AstPlayer astPlayer) {
        if (!astPlayer.getAccount().getMode().shouldReflectInventoryToGui()) {
            return;
        }
        PlayerInventoryState state = getState(astPlayer.getAccount().getUuid());
        if (state == null) {
            return;
        }
        resetGuiInteractionState(state);
        clearClickGuard(state.getAccountId());
        applyInventoryToGuiInternal(astPlayer, state.getDisplayedType(), false);
    }

    /**
     * ログイン直後の初期描画専用の適用処理です。
     * <p>
     * 退出直前の Bukkit 側スナップショットを取り込む前にロード済み state を描画し、
     * ロード完了前の空スナップショットで state を上書きしないようにします。
     * GUI 反映対象でない管理者モードでは、所持品の消去を含めて何も変更しません。
     *
     * @param astPlayer 対象プレイヤー
     */
    public void applyInventoriesToGuiOnJoin(@NotNull AstPlayer astPlayer) {
        if (!astPlayer.getAccount().getMode().shouldReflectInventoryToGui()) {
            return;
        }
        // Join 直後は以前のセッションで残った見た目 ItemStack を全消去してから正本を反映する。
        clearGuiInventory(astPlayer.getBukkit());
        applyInventoryToGuiInternal(astPlayer, InventoryType.BAG, false);
        if (!applyActiveEquipmentLoadoutToGui(astPlayer)) {
            applyEquipSlotInventoryToGui(astPlayer);
            applyAccessorySlotInventoryToGui(astPlayer);
        }
        applyHotbarInventoryToGui(astPlayer);
        purgeUnknownAstralItemsFromReflectedSlots(astPlayer);
    }

    /** 決済済みの装備交換を、交換前の Bukkit 装備を読み戻さずに描画します。 */
    public void applyCommittedEquipmentExchangeToGui(@NotNull AstPlayer astPlayer) {
        applyInventoryToGuiInternal(astPlayer, InventoryType.BAG, false);
    }

    public void applyInventoryToGui(@NotNull AstPlayer astPlayer, @NotNull InventoryType inventoryType) {
        applyInventoryToGuiInternal(astPlayer, inventoryType, true);
    }

    private void applyInventoryToGuiInternal(
        @NotNull AstPlayer astPlayer,
        @NotNull InventoryType inventoryType,
        boolean captureCurrentSnapshots
    ) {
        if (io.github.maaasu.astralRecord.shared.gui.playerinventory.PlayerInventoryOverlaySupport.renderIfActive(astPlayer.getBukkit())) {
            return;
        }
        if (!astPlayer.getAccount().getMode().shouldReflectInventoryToGui()) {
            return;
        }
        PlayerInventoryState state = getState(astPlayer.getAccount().getUuid());
        if (state == null) {
            return;
        }
        if (inventoryType == InventoryType.CURRENCY) {
            clearManagedStorageSlots(astPlayer.getBukkit());
            astPlayer.getBukkit().updateInventory();
            return;
        }
        if (captureCurrentSnapshots) {
            saveEquipSlotSnapshot(astPlayer);
            saveAccessorySlotSnapshot(astPlayer);
            syncCurrentEquipmentState(astPlayer);
        }
        state.setDisplayedType(InventoryType.BAG);

        InventoryModel selectedInventory = state.findInventory(DEFAULT_PROFILE, InventoryType.BAG);
        applyInventoryToBukkit(astPlayer, state, selectedInventory);

        if (!applyActiveEquipmentLoadoutToGui(astPlayer)) {
            applyEquipSlotInventoryToGui(astPlayer);
            applyAccessorySlotInventoryToGui(astPlayer);
        }
        applyHotbarInventoryToGui(astPlayer);
    }

    private void applyInventoryToBukkit(
        @NotNull AstPlayer astPlayer,
        @NotNull PlayerInventoryState state,
        @Nullable InventoryModel inventory
    ) {
        Player bukkitPlayer = astPlayer.getBukkit();
        if (inventory == null || !inventory.isEnabled()) {
            clearManagedStorageSlots(bukkitPlayer);
            return;
        }
        if (inventory.getInventoryType() == InventoryType.CURRENCY) {
            clearManagedStorageSlots(bukkitPlayer);
            return;
        }
        if (inventory.getInventoryType().isSlotted()) {
            applySlottedInventory(astPlayer, state, inventory);
        }
    }

    private void applySlottedInventory(
        @NotNull AstPlayer astPlayer,
        @NotNull PlayerInventoryState state,
        @NotNull InventoryModel inventory
    ) {
        if (io.github.maaasu.astralRecord.shared.gui.playerinventory.PlayerInventoryOverlaySupport.renderIfActive(astPlayer.getBukkit())) {
            return;
        }
        List<InventoryEntryModel> entries = displayEntriesForGui(
            state,
            inventory,
            state.snapshotEntries(inventory.getInventoryId())
        );
        PlayerInventory playerInventory = astPlayer.getBukkit().getInventory();
        Map<Integer, ItemStack> itemByGuiSlot = new HashMap<>();
        ItemStack filler = createManagedSlotFiller(astPlayer.isBedrock());
        int capacity = inventoryCapacity(inventory);
        int displayCapacity = NormalInventoryLayout.displayCapacity(entries, capacity);
        int scrollRow = Math.min(state.getBagScrollRow(), NormalInventoryLayout.maxScrollRow(displayCapacity));
        state.setBagScrollRow(scrollRow);

        for (InventoryEntryModel entry : entries) {
            Integer slotIndex = entry.getSlotIndex();
            if (slotIndex == null || !NormalInventoryLayout.isManagedSlot(slotIndex, displayCapacity)
                || entry.isDeleted()) {
                continue;
            }
            int guiSlotIndex = NormalInventoryLayout.toGuiSlotIndex(slotIndex, scrollRow);
            if (guiSlotIndex < 0 || guiSlotIndex >= playerInventory.getStorageContents().length) {
                continue;
            }
            ItemStack itemStack = itemStackResolver.resolveForBag(entry, state.getAccountId());
            if (itemStack == null) {
                continue;
            }
            if (slotIndex > capacity) {
                itemStack = createOverflowItem(itemStack);
            }
            itemByGuiSlot.put(guiSlotIndex, itemStack);
        }
        for (int guiSlot = NormalInventoryLayout.GUI_SLOT_START;
             guiSlot <= NormalInventoryLayout.GUI_SLOT_END;
             guiSlot++) {
            if (!NormalInventoryLayout.isManagedGuiSlot(guiSlot)) {
                continue;
            }
            int dbSlot = NormalInventoryLayout.toDbSlotIndex(guiSlot, scrollRow);
            ItemStack emptySlot = dbSlot > capacity ? createOverflowSlotFiller() : filler;
            setStorageItemIfChanged(playerInventory, guiSlot, itemByGuiSlot.getOrDefault(guiSlot, emptySlot));
        }
        setStorageItemIfChanged(playerInventory, NormalInventoryLayout.SCROLL_UP_GUI_SLOT,
            createScrollIcon(astPlayer, true, scrollRow > 0));
        setStorageItemIfChanged(playerInventory, NormalInventoryLayout.INFO_GUI_SLOT,
            createInventoryInfoIcon(state.getAccountId(), entries, capacity, displayCapacity, scrollRow));
        setStorageItemIfChanged(playerInventory, NormalInventoryLayout.SCROLL_DOWN_GUI_SLOT,
            createScrollIcon(astPlayer, false, scrollRow < NormalInventoryLayout.maxScrollRow(displayCapacity)));
    }

    public @NotNull InventoryType getDisplayedInventoryType(@NotNull UUID accountId) {
        return InventoryType.BAG;
    }

    /**
     * 通常プレイヤーインベントリのインベントリ情報アイコン用スロットか判定します。
     *
     * @param bukkitSlot 判定する Bukkit スロット番号
     * @return インベントリ情報アイコンのスロットなら {@code true}
     */
    public boolean isInventoryInfoSlot(int bukkitSlot) {
        return bukkitSlot == NormalInventoryLayout.INFO_GUI_SLOT;
    }

    /**
     * BAG 右端列のスクロール・情報操作を処理します。
     *
     * @param astPlayer 操作したプレイヤー
     * @param bukkitSlot Bukkit PlayerInventory のスロット番号
     * @return 制御スロットとして処理した場合 true
     */
    public boolean handleInventoryControlClick(@NotNull AstPlayer astPlayer, int bukkitSlot) {
        if (bukkitSlot != NormalInventoryLayout.SCROLL_UP_GUI_SLOT
            && bukkitSlot != NormalInventoryLayout.INFO_GUI_SLOT
            && bukkitSlot != NormalInventoryLayout.SCROLL_DOWN_GUI_SLOT) {
            return false;
        }
        PlayerInventoryState state = getState(astPlayer.getAccount().getUuid());
        if (state == null) {
            return true;
        }
        if (bukkitSlot == NormalInventoryLayout.INFO_GUI_SLOT) {
            return true;
        }
        InventoryModel bag = state.findInventory(DEFAULT_PROFILE, InventoryType.BAG);
        int capacity = state.getBagSlotCapacity();
        List<InventoryEntryModel> entries = bag == null
            ? List.of()
            : state.snapshotEntries(bag.getInventoryId());
        int displayCapacity = NormalInventoryLayout.displayCapacity(entries, capacity);
        int current = Math.min(state.getBagScrollRow(), NormalInventoryLayout.maxScrollRow(displayCapacity));
        int next = bukkitSlot == NormalInventoryLayout.SCROLL_UP_GUI_SLOT
            ? Math.max(0, current - 1)
            : Math.min(NormalInventoryLayout.maxScrollRow(displayCapacity), current + 1);
        if (next != current
            && clickGuard.tryAcquire(state.getAccountId(), InventoryClickGuard.ClickAction.INVENTORY_SWITCH)) {
            state.setBagScrollRow(next);
            applyDisplayedInventoryToGui(astPlayer);
            astPlayer.getBukkit().updateInventory();
        }
        return true;
    }

    public void clearGuiInventory(@NotNull AstPlayer astPlayer) {
        clearGuiInventory(astPlayer.getBukkit());
        astPlayer.getBukkit().updateInventory();
    }

    /**
     * 指定種別のデフォルトインベントリ内アイテムを GUI 表示用 ItemStack に変換します。
     *
     * @param accountId 対象アカウントID
     * @param inventoryType 取得するインベントリ種別
     * @return 表示可能な ItemStack 一覧
     */
    public @NotNull List<ItemStack> getInventoryItemStacks(
        @NotNull UUID accountId,
        @NotNull InventoryType inventoryType
    ) {
        PlayerInventoryState state = getState(accountId);
        if (state == null) {
            return List.of();
        }
        InventoryModel inventory = state.findInventory(DEFAULT_PROFILE, inventoryType);
        if (inventory == null || !inventory.isEnabled()) {
            if (inventoryType == InventoryType.CURRENCY) {
                return goldCurrencyDisplay(0L);
            }
            return List.of();
        }
        List<InventoryEntryModel> entries = inventoryType == InventoryType.CURRENCY
            ? normalizeCurrencyEntries(state, inventory)
            : state.snapshotEntries(inventory.getInventoryId()).stream()
                .filter(entry -> !entry.isDeleted())
                .toList();
        List<ItemStack> itemStacks = entries.stream()
            .filter(entry -> !entry.isDeleted())
            .sorted(Comparator.<InventoryEntryModel, Integer>comparing(
                entry -> entry.getSlotIndex() == null ? Integer.MAX_VALUE : entry.getSlotIndex()
            ).thenComparing(InventoryEntryModel::getCreatedAt))
            .map(entry -> inventoryType == InventoryType.CURRENCY
                ? itemStackResolver.resolveCurrencyDisplay(entry, accountId)
                : inventoryType == InventoryType.BAG
                    ? itemStackResolver.resolveForBag(entry, accountId)
                    : itemStackResolver.resolve(entry, accountId))
            .filter(itemStack -> itemStack != null && itemStack.getType() != Material.AIR)
            .toList();
        if (inventoryType != InventoryType.CURRENCY
            || hasCurrencyEntry(entries, ItemService.DEFAULT_CURRENCY_ITEM_ID)
            || hasCurrencyEntry(entries, ItemService.LEGACY_DEFAULT_CURRENCY_ITEM_ID)
            || hasCurrencyEntry(entries, ItemService.LEGACY_PREVIOUS_DEFAULT_CURRENCY_ITEM_ID)) {
            return itemStacks;
        }

        List<ItemStack> withGold = new ArrayList<>(itemStacks.size() + 1);
        withGold.addAll(goldCurrencyDisplay(0L));
        withGold.addAll(itemStacks);
        return withGold;
    }

    /**
     * ストレージ GUI の表示候補を取得します。
     *
     * @param accountId 対象アカウントID
     * @param options フィルタと並び順
     * @return 表示条件に一致したストレージ entry 一覧
     */
    public @NotNull List<StorageViewEntry> getStorageViewEntries(
        @NotNull UUID accountId,
        @NotNull StorageViewOptions options
    ) {
        PlayerInventoryState state = getState(accountId);
        if (state == null) {
            return List.of();
        }
        InventoryModel storageInventory = state.findInventory(DEFAULT_PROFILE, InventoryType.STORAGE);
        if (storageInventory == null || !storageInventory.isEnabled()) {
            return List.of();
        }

        return state.snapshotEntries(storageInventory.getInventoryId()).stream()
            .filter(entry -> !entry.isDeleted())
            .map(entry -> toStorageViewEntry(entry, accountId))
            .filter(entry -> entry != null)
            .filter(entry -> matchesStorageFilters(entry, options))
            .sorted(storageComparator(options))
            .toList();
    }

    /**
     * 指定アカウントのストレージ最大ページ数を返します。
     *
     * @param accountId 対象アカウントID
     * @return 基礎5ページに、所持する拡張トークン1個ごとの1ページを加えた最大ページ数
     */
    public int getStorageMaxPageCount(@NotNull UUID accountId) {
        PlayerInventoryState state = getState(accountId);
        if (state == null) {
            return StorageCapacity.BASE_PAGE_COUNT;
        }
        synchronized (state) {
            long expansionTokenCount = getItemAmount(
                state,
                InventoryType.CURRENCY,
                ItemService.STORAGE_EXPANSION_TOKEN_ITEM_ID
            );
            return StorageCapacity.maxPageCount(expansionTokenCount);
        }
    }

    /**
     * BAG またはホットバーのアイテムをストレージへ収納します。装備中・操作未確定のペットは収納しません。
     *
     * @param astPlayer 対象プレイヤー
     * @param sourceBukkitSlot Bukkit PlayerInventory のスロット番号
     * @param amount 収納数。0 以下は全数扱い
     * @return 実際に収納した個数
     */
    public int moveOwnedItemToStorage(
        @NotNull AstPlayer astPlayer,
        int sourceBukkitSlot,
        int amount
    ) {
        PlayerInventoryState state = getState(astPlayer.getAccount().getUuid());
        if (state == null) {
            return 0;
        }
        synchronized (state) {
            boolean hotbarSlot = sourceBukkitSlot >= 0 && sourceBukkitSlot <= 8;
            InventoryEntryModel sourceEntry = hotbarSlot
                ? findHotbarEntryBySlot(state, sourceBukkitSlot + 1)
                : findDisplayedEntryAtBukkitSlot(state, sourceBukkitSlot);
            if (sourceEntry == null) {
                return 0;
            }
            if (petService != null && sourceEntry.getInstanceId() != null
                && (InventoryInstanceType.PET.getCode().equalsIgnoreCase(sourceEntry.getInstanceType())
                    || InventoryInstanceType.PET_EGG.getCode().equalsIgnoreCase(sourceEntry.getInstanceType()))) {
                if (petService.hasUnresolved(state.getAccountId())) {
                    PlayerMessageService.getInstance().send(astPlayer.getBukkit(), PlayerMsgId.P_9603);
                    return 0;
                }
                if (sourceEntry.getInstanceId().equals(petService.equippedId(state.getAccountId()))) {
                    PlayerMessageService.getInstance().send(astPlayer.getBukkit(), PlayerMsgId.P_9622);
                    return 0;
                }
            }
            ItemStack sourceItem = itemStackResolver.resolve(sourceEntry, state.getAccountId());
            if (sourceItem == null || sourceItem.getType() == Material.AIR) {
                return 0;
            }

            boolean stackableByItemId = isStackableByItemId(sourceEntry);
            OwnedItemBatch batch = stackableByItemId
                ? collectOwnedItemBatch(state, sourceBukkitSlot)
                : null;
            if (stackableByItemId && batch == null) {
                return 0;
            }
            boolean takeAll = !stackableByItemId && (
                amount <= 0
                    || amount >= sourceItem.getAmount()
                    || sourceEntry.getInstanceType() != null
            );
            int movedAmount = stackableByItemId
                ? Math.min(
                    batch.amount(),
                    amount <= 0 ? sourceItem.getAmount() : Math.max(1, amount)
                )
                : takeAll ? sourceItem.getAmount() : Math.max(1, amount);
            InventoryModel storageInventory = ensureInventory(
                state,
                InventoryType.STORAGE,
                null,
                state.getAccountId(),
                DEFAULT_PROFILE
            );
            List<InventoryEntryModel> storageEntries = new ArrayList<>(state.snapshotEntries(storageInventory.getInventoryId()).stream()
                .filter(entry -> !entry.isDeleted())
                .toList());
            int stackableIndex = findStackableStorageEntryIndex(storageEntries, sourceEntry);
            if (stackableIndex >= 0) {
                InventoryEntryModel existing = storageEntries.get(stackableIndex);
                storageEntries.set(
                    stackableIndex,
                    withQuantity(existing, existing.getQuantity() + movedAmount, state.getAccountId())
                );
            } else {
                if (storageEntries.size() >= storageMaxEntryCount(state)) {
                    return 0;
                }
                storageEntries.add(copyEntryToStorage(sourceEntry, storageInventory.getInventoryId(), movedAmount, state.getAccountId()));
            }
            state.replaceEntries(storageInventory.getInventoryId(), storageEntries);

            if (batch != null) {
                consumeOwnedItemBatch(state, batch, movedAmount);
            } else if (takeAll) {
                if (hotbarSlot) {
                    removeHotbarEntryAfterMove(state, sourceEntry);
                } else {
                    removeDisplayedEntryAfterMove(state, sourceEntry);
                }
            } else {
                reduceDisplayedEntryQuantity(state, sourceEntry, sourceEntry.getQuantity() - movedAmount);
            }
            requestManagedInventoryUiRefresh(astPlayer, hotbarSlot || (batch != null && batch.includesHotbar()));
            return movedAmount;
        }
    }

    /**
     * 指定スロットと同一の通常アイテムを BAG・ホットバー全体からストレージへ収納します。
     * 装備など個体 ID を持つアイテムは、指定スロットの1個だけを移動します。
     *
     * @param astPlayer 対象プレイヤー
     * @param sourceBukkitSlot 基準にする Bukkit PlayerInventory のスロット番号
     * @return 実際に収納した個数
     */
    public int moveAllOwnedMatchingItemsToStorage(
        @NotNull AstPlayer astPlayer,
        int sourceBukkitSlot
    ) {
        PlayerInventoryState state = getState(astPlayer.getAccount().getUuid());
        if (state == null) {
            return 0;
        }
        synchronized (state) {
            OwnedItemBatch batch = collectOwnedItemBatch(state, sourceBukkitSlot);
            if (batch == null) {
                return 0;
            }
            if (!isStackableByItemId(batch.sourceEntry())) {
                return moveOwnedItemToStorage(astPlayer, sourceBukkitSlot, 0);
            }

            InventoryModel storageInventory = ensureInventory(
                state,
                InventoryType.STORAGE,
                null,
                state.getAccountId(),
                DEFAULT_PROFILE
            );
            List<InventoryEntryModel> storageEntries = new ArrayList<>(state.snapshotEntries(storageInventory.getInventoryId()).stream()
                .filter(entry -> !entry.isDeleted())
                .toList());
            int stackableIndex = findStackableStorageEntryIndex(storageEntries, batch.sourceEntry());
            if (stackableIndex >= 0) {
                InventoryEntryModel existing = storageEntries.get(stackableIndex);
                storageEntries.set(
                    stackableIndex,
                    withQuantity(existing, existing.getQuantity() + batch.amount(), state.getAccountId())
                );
            } else {
                if (storageEntries.size() >= storageMaxEntryCount(state)) {
                    return 0;
                }
                storageEntries.add(copyEntryToStorage(
                    batch.sourceEntry(),
                    storageInventory.getInventoryId(),
                    batch.amount(),
                    state.getAccountId()
                ));
            }
            state.replaceEntries(storageInventory.getInventoryId(), storageEntries);
            consumeOwnedItemBatch(state, batch, batch.amount());
            requestManagedInventoryUiRefresh(astPlayer, batch.includesHotbar());
            return batch.amount();
        }
    }

    /**
     * ストレージ entry を通常の所持インベントリへ取り出します。
     *
     * @param astPlayer 対象プレイヤー
     * @param storageEntryId 取り出すストレージ entry ID
     * @param amount 取り出し数。0 以下は全数扱い
     * @return 実際に取り出した個数
     */
    public int withdrawStorageEntry(
        @NotNull AstPlayer astPlayer,
        @NotNull UUID storageEntryId,
        int amount
    ) {
        PlayerInventoryState state = getState(astPlayer.getAccount().getUuid());
        if (state == null) {
            return 0;
        }
        synchronized (state) {
            InventoryModel storageInventory = state.findInventory(DEFAULT_PROFILE, InventoryType.STORAGE);
            if (storageInventory == null || !storageInventory.isEnabled()) {
                return 0;
            }
            List<InventoryEntryModel> entries = new ArrayList<>(state.snapshotEntries(storageInventory.getInventoryId()).stream()
                .filter(entry -> !entry.isDeleted())
                .toList());
            for (int index = 0; index < entries.size(); index++) {
                InventoryEntryModel entry = entries.get(index);
                if (!entry.getInventoryEntryId().equals(storageEntryId)) {
                    continue;
                }
                ItemStack itemStack = itemStackResolver.resolve(entry, state.getAccountId());
                if (itemStack == null || itemStack.getType() == Material.AIR) {
                    return 0;
                }
                if (entry.getInstanceType() != null) {
                    if (returnItemToOwnedInventory(astPlayer, entry) == null) {
                        return 0;
                    }
                    entries.remove(index);
                    state.replaceEntries(storageInventory.getInventoryId(), entries);
                    return itemStack.getAmount();
                }
                int availableQuantity = (int) Math.clamp(entry.getQuantity(), 1L, Integer.MAX_VALUE);
                int requestedAmount = amount <= 0 ? availableQuantity : Math.max(1, amount);
                int desiredAmount = Math.min(availableQuantity, requestedAmount);
                ItemModel model = resolveItemModel(entry);
                if (model == null) {
                    return 0;
                }
                InventoryType targetType = resolveTargetInventoryType(model);
                InventoryModel targetInventory = ensureInventory(state, targetType);
                int movedAmount = addStackedItems(
                    state,
                    targetInventory,
                    model,
                    desiredAmount
                );
                if (movedAmount <= 0) {
                    return 0;
                }
                if (movedAmount >= entry.getQuantity()) {
                    entries.remove(index);
                } else {
                    entries.set(index, withQuantity(entry, entry.getQuantity() - movedAmount, state.getAccountId()));
                }
                state.replaceEntries(storageInventory.getInventoryId(), entries);
                compactInventoryEntries(state, targetInventory.getInventoryId());
                autoSwitchDisplayedInventory(astPlayer, targetType);
                return movedAmount;
            }
            return 0;
        }
    }

    /**
     * 指定アカウントの通貨インベントリから対象 itemId の数量合計を返します。
     *
     * @param accountId 対象アカウントID
     * @param itemId 通貨アイテムID
     * @return 所持数量。未ロードまたは未所持の場合は 0
     */
    public long getCurrencyAmount(@NotNull UUID accountId, @NotNull String itemId) {
        PlayerInventoryState state = getState(accountId);
        if (state == null) {
            return 0L;
        }
        InventoryModel inventory = state.findInventory(DEFAULT_PROFILE, InventoryType.CURRENCY);
        if (inventory == null || !inventory.isEnabled()) {
            return 0L;
        }
        String normalizedItemId = itemId.trim();
        if (normalizedItemId.isBlank()) {
            return 0L;
        }
        long totalAmount = 0L;
        for (InventoryEntryModel entry : normalizeCurrencyEntries(state, inventory)) {
            if (entry.isDeleted()
                || !isNormalItemEntry(entry)
                || !entry.getItemId().equalsIgnoreCase(normalizedItemId)) {
                continue;
            }
            totalAmount = addAmountsSaturated(totalAmount, entry.getQuantity());
        }
        return totalAmount;
    }

    /**
     * ショップの必要素材をSTORAGEから直接使用できる遠隔アクセス権の所持を返します。
     * トークンは CURRENCY inventory に所持している場合だけ有効です。
     *
     * @param accountId 対象アカウントID
     * @return 遠隔アクセストークンを1個以上所持している場合はtrue
     */
    public boolean hasStorageRemoteAccessToken(@NotNull UUID accountId) {
        return getCurrencyAmount(accountId, ItemService.STORAGE_REMOTE_ACCESS_TOKEN_ITEM_ID) > 0L;
    }

    /**
     * オーブ自動収納と遠隔取り出しを許可するトークンの所持を返します。消費はしません。
     *
     * @param accountId 対象アカウントID
     * @return 有効な通貨インベントリにトークンを1個以上所持している場合は true
     */
    public boolean hasOrbRemoteAccessToken(@NotNull UUID accountId) {
        PlayerInventoryState state = getState(accountId);
        if (state == null) {
            return false;
        }
        synchronized (state) {
            InventoryModel currency = state.findInventory(DEFAULT_PROFILE, InventoryType.CURRENCY);
            return currency != null && currency.isEnabled() && !currency.isDeleted()
                && getItemAmount(state, InventoryType.CURRENCY, ItemService.ORB_REMOTE_ACCESS_TOKEN_ITEM_ID) > 0L;
        }
    }

    /**
     * 全ゴールド額面と互換IDを基本ゴールドへ換算した合計値を返します。
     *
     * @param accountId 対象アカウントID
     * @return 合計ゴールド値
     */
    public long getGoldAmount(@NotNull UUID accountId) {
        return GoldCurrencyCalculator.totalValue(
            denomination -> getGoldDenominationAmount(accountId, denomination)
        );
    }

    /**
     * 通常 BAG またはホットバーの通貨アイテムを通貨インベントリへ戻します。
     *
     * @param astPlayer 対象プレイヤー
     * @param sourceBukkitSlot 移動元の Bukkit プレイヤーインベントリスロット
     * @param amount 移動数量。0 以下は全量
     * @return 実際に戻せた数量
     */
    public int moveOwnedCurrencyToCurrency(
        @NotNull AstPlayer astPlayer,
        int sourceBukkitSlot,
        int amount
    ) {
        PlayerInventoryState state = getState(astPlayer.getAccount().getUuid());
        if (state == null) {
            return 0;
        }
        synchronized (state) {
            InventoryEntryModel sourceEntry = getOwnedEntryAtBukkitSlot(astPlayer, sourceBukkitSlot);
            if (sourceEntry == null
                || ItemCategory.fromApiValue(sourceEntry.getItemCategory()) != ItemCategory.CURRENCY) {
                return 0;
            }
            ItemStack sourceItem = itemStackResolver.resolve(sourceEntry, astPlayer.getAccount().getUuid());
            if (sourceItem == null || sourceItem.getType() == Material.AIR) {
                return 0;
            }
            int requested = amount <= 0 ? sourceItem.getAmount() : Math.min(amount, sourceItem.getAmount());
            if (requested <= 0) {
                return 0;
            }

            InventoryStateSnapshot snapshot = snapshotState(astPlayer.getAccount().getUuid());
            ItemStack moved = takeOwnedItemAmount(astPlayer, sourceBukkitSlot, requested);
            if (moved == null) {
                return 0;
            }
            InventoryType targetType = returnItemToOwnedInventory(astPlayer, moved);
            if (targetType != InventoryType.CURRENCY) {
                restoreState(snapshot);
                requestManagedInventoryUiRefresh(astPlayer, sourceBukkitSlot <= 8);
                return 0;
            }
            return moved.getAmount();
        }
    }

    /**
     * 指定スロットと同じ通貨アイテムを BAG・ホットバー全体から CURRENCY へ戻します。
     *
     * @param astPlayer 対象プレイヤー
     * @param sourceBukkitSlot 基準にする Bukkit PlayerInventory のスロット番号
     * @return 実際に戻した数量
     */
    public int moveAllOwnedMatchingCurrencyToCurrency(
        @NotNull AstPlayer astPlayer,
        int sourceBukkitSlot
    ) {
        PlayerInventoryState state = getState(astPlayer.getAccount().getUuid());
        if (state == null) {
            return 0;
        }
        synchronized (state) {
            OwnedItemBatch batch = collectOwnedItemBatch(state, sourceBukkitSlot);
            if (batch == null
                || !isStackableByItemId(batch.sourceEntry())
                || ItemCategory.fromApiValue(batch.sourceEntry().getItemCategory()) != ItemCategory.CURRENCY) {
                return 0;
            }
            ItemModel model = resolveItemModel(batch.sourceEntry());
            InventoryStateSnapshot snapshot = snapshotState(astPlayer.getAccount().getUuid());
            if (model == null || snapshot == null) {
                return 0;
            }

            consumeOwnedItemBatch(state, batch, batch.amount());
            InventoryModel currencyInventory = ensureInventory(state, InventoryType.CURRENCY);
            int added = addStackedItems(
                state,
                currencyInventory,
                model,
                batch.amount()
            );
            if (added != batch.amount()) {
                restoreState(snapshot);
                requestManagedInventoryUiRefresh(astPlayer, batch.includesHotbar());
                return 0;
            }
            compactInventoryEntries(state, currencyInventory.getInventoryId());
            requestManagedInventoryUiRefresh(astPlayer, batch.includesHotbar());
            return added;
        }
    }

    public long getNormalItemAmount(@NotNull UUID accountId, @NotNull String itemId) {
        PlayerInventoryState state = getState(accountId);
        if (state == null) {
            return 0L;
        }
        String normalizedItemId = itemId.trim();
        if (normalizedItemId.isBlank()) {
            return 0L;
        }
        return addAmountsSaturated(
            getItemAmount(state, InventoryType.BAG, normalizedItemId),
            getItemAmount(state, InventoryType.HOTBAR, normalizedItemId)
        );
    }

    /**
     * 倉庫にある通常アイテムの現物数を返します。
     * 所持確認では支払い予約中のアイテムも現物として扱うため、予約数量を差し引きません。
     *
     * @param accountId 対象アカウントID
     * @param itemId 対象アイテムID
     * @return 倉庫にある数量。未ロードまたは未所持の場合は0
     */
    public long getStoredNormalItemAmount(@NotNull UUID accountId, @NotNull String itemId) {
        PlayerInventoryState state = getState(accountId);
        if (state == null) {
            return 0L;
        }
        String normalizedItemId = itemId.trim();
        if (normalizedItemId.isBlank()) {
            return 0L;
        }
        synchronized (state) {
            return getItemAmount(state, InventoryType.STORAGE, normalizedItemId);
        }
    }

    /**
     * ショップ決済に使用できる通常アイテムを、BAG・HOTBAR・STORAGEから合算します。
     * BAG・HOTBARの予約済み数量と、STORAGEの素材支払い予約済み数量は合算しません。
     *
     * @param accountId 対象アカウントID
     * @param itemId 対象アイテムID
     * @return 決済に使用できる数量。未ロードまたは未所持の場合は0
     */
    public long getSpendableNormalItemAmountIncludingStorage(
        @NotNull UUID accountId,
        @NotNull String itemId
    ) {
        PlayerInventoryState state = getState(accountId);
        if (state == null) {
            return 0L;
        }
        String normalizedItemId = itemId.trim();
        if (normalizedItemId.isBlank()) {
            return 0L;
        }
        synchronized (state) {
            long ownedAmount = getSpendableNormalItemAmount(accountId, normalizedItemId);
            InventoryModel storage = state.findInventory(DEFAULT_PROFILE, InventoryType.STORAGE);
            long storageAmount = 0L;
            if (storage != null && storage.isEnabled() && !storage.isDeleted()) {
                for (InventoryEntryModel entry : state.snapshotEntries(storage.getInventoryId())) {
                    if (!entry.isDeleted() && normalizedItemId.equalsIgnoreCase(entry.getItemId())) {
                        storageAmount = addAmountsSaturated(storageAmount, Math.max(0L,
                            entry.getQuantity() - reservedEntryAmount(accountId, entry.getInventoryEntryId())));
                    }
                }
            }
            return addAmountsSaturated(ownedAmount, storageAmount);
        }
    }

    /**
     * ショップ決済に使用できる指定通貨を、CURRENCY・STORAGEから合算します。
     * goldの額面換算は行わず、指定されたitemIdと一致する数量だけを対象にします。
     *
     * @param accountId 対象アカウントID
     * @param itemId 対象通貨アイテムID
     * @return 決済に使用できる数量。未ロードまたは未所持の場合は0
     */
    public long getSpendableCurrencyAmountIncludingStorage(
        @NotNull UUID accountId,
        @NotNull String itemId
    ) {
        PlayerInventoryState state = getState(accountId);
        if (state == null) {
            return 0L;
        }
        String normalizedItemId = itemId.trim();
        if (normalizedItemId.isBlank()) {
            return 0L;
        }
        synchronized (state) {
            long currencyAmount = getCurrencyAmount(accountId, normalizedItemId);
            long storageAmount = getItemAmount(state, InventoryType.STORAGE, normalizedItemId);
            return addAmountsSaturated(currencyAmount, storageAmount);
        }
    }

    /**
     * 通常アイテム消費時と同じ順序で、所持中の対象 itemId の entry を1件返します。
     * BAG を HOTBAR より優先し、各 inventory 内では slotIndex の大きい entry を優先します。
     * slotIndex が同じ場合は inventoryEntryId 昇順で決定します。
     * 明示された inventoryEntryId を直接操作する処理では、この解決を行いません。
     *
     * @param accountId 対象アカウントID
     * @param itemId 対象 item ID
     * @return 通常アイテム消費順の先頭 entry。未所持または state 未ロード時は {@code null}
     */
    public @Nullable InventoryEntryModel findOwnedNormalItemEntryForConsumption(
        @NotNull UUID accountId,
        @NotNull String itemId
    ) {
        PlayerInventoryState state = getState(accountId);
        if (state == null) {
            return null;
        }
        String normalizedItemId = itemId.trim();
        if (normalizedItemId.isBlank()) {
            return null;
        }
        synchronized (state) {
            List<InventoryEntryModel> entries = new ArrayList<>();
            List<UUID> inventoryOrder = new ArrayList<>();
            for (InventoryType inventoryType : List.of(InventoryType.BAG, InventoryType.HOTBAR)) {
                InventoryModel inventory = state.findInventory(DEFAULT_PROFILE, inventoryType);
                if (inventory == null || !inventory.isEnabled() || inventory.isDeleted()) {
                    continue;
                }
                inventoryOrder.add(inventory.getInventoryId());
                entries.addAll(state.snapshotEntries(inventory.getInventoryId()).stream()
                    .filter(entry -> !entry.isDeleted()
                        && entry.getQuantity() > 0L
                        && isNormalItemEntry(entry)
                        && entry.getItemId().equalsIgnoreCase(normalizedItemId))
                    .toList());
            }
            return orderNormalItemConsumptionEntries(entries, inventoryOrder).stream()
                .findFirst()
                .orElse(null);
        }
    }

    /**
     * BAG と HOTBAR にある同一スタック品の正本 entry を返します。
     * マーケットの複数スタック出品では、クリックした stack を消費元として固定せず、
     * 通常アイテムの共通消費順でこの一覧全体を escrow 候補として扱います。
     * 個体品・削除済み entry は含めません。
     *
     * @param astPlayer 対象プレイヤー
     * @param itemCategory アイテムカテゴリ
     * @param itemId アイテムID
     * @return 出品候補となる通常 stack entry。state 未ロード時は空
     */
    public @NotNull List<InventoryEntryModel> getOwnedStackEntries(
        @NotNull AstPlayer astPlayer,
        @NotNull String itemCategory,
        @NotNull String itemId
    ) {
        return findOwnedStackEntries(
            astPlayer,
            itemCategory,
            itemId,
            List.of(InventoryType.BAG, InventoryType.HOTBAR),
            true
        );
    }

    /**
     * 有効な GAME プロファイルの通常スタック品を返します。
     * スキル習得・レベルアップの必要素材候補と、API 原子操作後の正本再同期に使用します。
     *
     * @param astPlayer 対象プレイヤー
     * @param itemCategory アイテムカテゴリ
     * @param itemId アイテムID
     * @return BAG・HOTBAR・STORAGE に存在する通常 stack entry。state 未ロード時は空
     */
    public @NotNull List<InventoryEntryModel> getOwnedGameStackEntries(
        @NotNull AstPlayer astPlayer,
        @NotNull String itemCategory,
        @NotNull String itemId
    ) {
        return findOwnedStackEntries(
            astPlayer,
            itemCategory,
            itemId,
            List.of(InventoryType.BAG, InventoryType.HOTBAR, InventoryType.STORAGE),
            false
        );
    }

    private @NotNull List<InventoryEntryModel> findOwnedStackEntries(
        @NotNull AstPlayer astPlayer,
        @NotNull String itemCategory,
        @NotNull String itemId,
        @NotNull List<InventoryType> inventoryTypes,
        boolean commonConsumptionOrder
    ) {
        String normalizedCategory = itemCategory.trim();
        String normalizedItemId = itemId.trim();
        if (normalizedCategory.isBlank() || normalizedItemId.isBlank()) {
            return List.of();
        }
        PlayerInventoryState state = getState(astPlayer.getAccount().getUuid());
        if (state == null) {
            return List.of();
        }
        synchronized (state) {
            List<InventoryEntryModel> result = new ArrayList<>();
            List<UUID> inventoryOrder = new ArrayList<>();
            for (InventoryType type : inventoryTypes) {
                InventoryModel inventory = state.findInventory(DEFAULT_PROFILE, type);
                if (inventory == null || !inventory.isEnabled() || inventory.isDeleted()) {
                    continue;
                }
                inventoryOrder.add(inventory.getInventoryId());
                state.snapshotEntries(inventory.getInventoryId()).stream()
                    .filter(entry -> !entry.isDeleted())
                    .filter(entry -> entry.getQuantity() > 0L)
                    .filter(entry -> entry.getInstanceId() == null
                        && (entry.getInstanceType() == null || entry.getInstanceType().isBlank()))
                    .filter(entry -> normalizedCategory.equalsIgnoreCase(entry.getItemCategory()))
                    .filter(entry -> normalizedItemId.equalsIgnoreCase(entry.getItemId()))
                    .sorted(Comparator
                        .comparing((InventoryEntryModel entry) ->
                            entry.getSlotIndex() == null ? Integer.MAX_VALUE : entry.getSlotIndex())
                        .thenComparing(InventoryEntryModel::getInventoryEntryId))
                    .forEach(result::add);
            }
            return commonConsumptionOrder
                ? List.copyOf(orderNormalItemConsumptionEntries(result, inventoryOrder))
                : List.copyOf(result);
        }
    }

    /**
     * BAG または HOTBAR にある、指定アカウント所有の entry を ID で取得します。
     * GUI 表示 ItemStack ではなく state 正本を再検証するための読み取り API です。
     *
     * @param accountId 所有アカウント ID
     * @param inventoryEntryId entry ID
     * @return 現在も通常インベントリに存在する entry。存在しない場合は {@code null}
     */
    public @Nullable InventoryEntryModel findOwnedEntry(
        @NotNull UUID accountId,
        @NotNull UUID inventoryEntryId
    ) {
        PlayerInventoryState state = getState(accountId);
        if (state == null) {
            return null;
        }
        synchronized (state) {
            for (InventoryType type : List.of(InventoryType.BAG, InventoryType.HOTBAR)) {
                InventoryModel inventory = state.findInventory(DEFAULT_PROFILE, type);
                if (inventory == null || !inventory.isEnabled()) {
                    continue;
                }
                for (InventoryEntryModel entry : state.snapshotEntries(inventory.getInventoryId())) {
                    if (!entry.isDeleted() && entry.getInventoryEntryId().equals(inventoryEntryId)) {
                        return entry;
                    }
                }
            }
            return null;
        }
    }

    /**
     * BAG/HOTBAR に加えて、リモートアクセス権があるスキル素材支払いで使う STORAGE も検索します。
     * 一般のGUI操作の所有entry探索を広げないため、明示的なlocal mutationだけがこのAPIを使用します。
     */
    public @Nullable InventoryEntryModel findOwnedGameEntryForSkillPayment(
        @NotNull UUID accountId,
        @NotNull UUID inventoryEntryId
    ) {
        PlayerInventoryState state = getState(accountId);
        if (state == null) {
            return null;
        }
        synchronized (state) {
            for (InventoryType type : List.of(InventoryType.BAG, InventoryType.HOTBAR, InventoryType.STORAGE)) {
                InventoryModel inventory = state.findInventory(DEFAULT_PROFILE, type);
                if (inventory == null || !inventory.isEnabled() || inventory.isDeleted()) {
                    continue;
                }
                for (InventoryEntryModel entry : state.snapshotEntries(inventory.getInventoryId())) {
                    if (!entry.isDeleted() && entry.getInventoryEntryId().equals(inventoryEntryId)) {
                        return entry;
                    }
                }
            }
            return null;
        }
    }

    /**
     * 習得・強化の支払い候補と同じ対象の、予約を除く素材所持数を返します。
     * @param accountId 対象アカウント
     * @param itemId 素材ID
     * @return トークン所持時だけSTORAGEを含めた数量
     */
    public long getOwnedSkillMaterialAmount(@NotNull UUID accountId, @NotNull String itemId) {
        PlayerInventoryState state = getState(accountId);
        if (state == null) return 0L;
        synchronized (state) {
            long amount = 0L;
            for (InventoryType type : List.of(InventoryType.BAG, InventoryType.HOTBAR, InventoryType.STORAGE)) {
                if (type == InventoryType.STORAGE && !hasStorageRemoteAccessToken(accountId)) continue;
                InventoryModel inventory = state.findInventory(DEFAULT_PROFILE, type);
                if (inventory == null || !inventory.isEnabled() || inventory.isDeleted()) continue;
                for (InventoryEntryModel entry : state.snapshotEntries(inventory.getInventoryId())) {
                    if (!entry.isDeleted() && isNormalItemEntry(entry) && itemId.equalsIgnoreCase(entry.getItemId())) {
                        amount = addAmountsSaturated(amount, Math.max(0L,
                            entry.getQuantity() - reservedEntryAmount(accountId, entry.getInventoryEntryId())));
                    }
                }
            }
            return amount;
        }
    }

    private boolean isStorageEntry(@NotNull UUID accountId, @NotNull InventoryEntryModel entry) {
        PlayerInventoryState state = getState(accountId);
        InventoryModel inventory = state == null ? null : state.findInventoryById(entry.getInventoryId());
        return inventory != null && inventory.getInventoryType() == InventoryType.STORAGE;
    }

    /**
     * 外部原子操作の affected entry を、操作直前の保存済み baseline・現在のローカル state・API 正本で
     * 三者マージします。API I/O は state monitor の外で完了させ、全正本取得に成功した後だけ一括反映します。
     * <p>
     * 通常 stack は {@code authoritative + (current - baseline)}、ゴールドは全額面と互換 ID を価値へ
     * 換算して同じ式を適用します。API が削除した stack へ正のローカル差分がある場合は新しい entry ID を
     * 採番し、削除済み ID を復活させません。
     *
     * @param accountId 対象 account
     * @param affectedEntryIds API 操作が返した affected IDs と request origin ID
     * @param baseline 操作直前に API が保存済みと返した entry
     */
    public void reconcileExternalInventoryEntries(
        @NotNull UUID accountId,
        @NotNull Collection<UUID> affectedEntryIds,
        @NotNull InventoryPersistence.PersistedInventoryBaseline baseline
    ) {
        reconcileExternalInventoryEntries(accountId, affectedEntryIds, baseline, null, null);
    }

    private @NotNull Set<UUID> reconcileExternalInventoryEntries(
        @NotNull UUID accountId,
        @NotNull Collection<UUID> affectedEntryIds,
        @NotNull InventoryPersistence.PersistedInventoryBaseline baseline,
        @Nullable Consumer<Map<UUID, Optional<InventoryEntryModel>>> beforePublish,
        @Nullable ExternalReturnNormalization returnNormalization
    ) {
        return reconcileExternalInventoryEntries(accountId, affectedEntryIds, baseline, beforePublish,
            returnNormalization, null);
    }

    /**
     * 特典券などの外部原子操作を、保存済みbaselineと応答snapshotで三者マージします。
     * @param accountId 対象アカウント
     * @param affectedEntryIds 操作対象entry
     * @param baseline 保存済みの操作前状態
     * @param snapshot 応答正本。未収録ならAPIから取得します
     */
    public void reconcileExternalInventoryEntries(
        @NotNull UUID accountId,
        @NotNull Collection<UUID> affectedEntryIds,
        @NotNull InventoryPersistence.PersistedInventoryBaseline baseline,
        @Nullable io.github.maaasu.astralRecord.feature.inventory.model.InventoryOperationSnapshot snapshot
    ) {
        reconcileExternalInventoryEntries(accountId, affectedEntryIds, baseline, null, null, snapshot);
    }

    /** 応答内正本が対象account・entry・通貨inventoryを完全に収録する場合に追加GETを省略する。 */
    private @NotNull Set<UUID> reconcileExternalInventoryEntries(
        @NotNull UUID accountId,
        @NotNull Collection<UUID> affectedEntryIds,
        @NotNull InventoryPersistence.PersistedInventoryBaseline baseline,
        @Nullable Consumer<Map<UUID, Optional<InventoryEntryModel>>> beforePublish,
        @Nullable ExternalReturnNormalization returnNormalization,
        @Nullable io.github.maaasu.astralRecord.feature.inventory.model.InventoryOperationSnapshot snapshot
    ) {
        return reconcileExternalInventoryEntries(accountId, affectedEntryIds, baseline, beforePublish,
            returnNormalization, snapshot, null);
    }

    /**
     * API生成済み卵・孵化済みペットを三者マージし、予約枠の利用と解除をstate lock内で確定します。
     * 通信結果不明または取り込み失敗では予約を保持し、同じ操作IDの復旧に使います。
     * @param accountId 追加先アカウント
     * @param baseline 操作前の保存済み状態
     * @param snapshot APIの所有者限定entry応答
     * @param reservation 個体生成前に確保したBAG枠
     */
    public void reconcileReservedPetGrant(UUID accountId, InventoryPersistence.PersistedInventoryBaseline baseline,
        InventoryOperationSnapshot snapshot, PreparedInstanceSlotReservation reservation) {
        if (!accountId.equals(reservation.accountId())) throw new IllegalArgumentException("Reservation owner mismatch");
        reconcileExternalInventoryEntries(accountId, snapshot.getCoveredEntryIds(), baseline, null, null,
            snapshot, reservation);
    }

    /**
     * 既存PET entryのBAG/装備枠移動を三者マージし、返却予約を同じstate lockで解除します。
     * @param accountId 操作アカウント
     * @param baseline API直前に保存したインベントリ正本
     * @param snapshot APIの操作後entry正本
     * @param plan 事前に検証・予約した移動計画
     */
    public void reconcileReservedPetEquipment(UUID accountId,InventoryPersistence.PersistedInventoryBaseline baseline,
        InventoryOperationSnapshot snapshot,PetEquipmentPlan plan){
        if(!accountId.equals(plan.accountId()))throw new IllegalArgumentException("Pet equipment plan owner mismatch");
        Set<UUID> expected=new HashSet<>();
        if(plan.incomingEntryId()!=null)expected.add(plan.incomingEntryId());
        if(plan.returningEntryId()!=null)expected.add(plan.returningEntryId());
        if(!snapshot.covers(accountId,expected))throw new IllegalStateException("Pet equipment snapshot incomplete");
        reconcileExternalInventoryEntries(accountId,snapshot.getCoveredEntryIds(),baseline,null,null,snapshot,null,plan);
    }

    private @NotNull Set<UUID> reconcileExternalInventoryEntries(
        @NotNull UUID accountId,
        @NotNull Collection<UUID> affectedEntryIds,
        @NotNull InventoryPersistence.PersistedInventoryBaseline baseline,
        @Nullable Consumer<Map<UUID, Optional<InventoryEntryModel>>> beforePublish,
        @Nullable ExternalReturnNormalization returnNormalization,
        @Nullable io.github.maaasu.astralRecord.feature.inventory.model.InventoryOperationSnapshot snapshot,
        @Nullable PreparedInstanceSlotReservation consumedReservation
    ) {
        return reconcileExternalInventoryEntries(accountId,affectedEntryIds,baseline,beforePublish,
            returnNormalization,snapshot,consumedReservation,null);
    }

    private @NotNull Set<UUID> reconcileExternalInventoryEntries(
        @NotNull UUID accountId,
        @NotNull Collection<UUID> affectedEntryIds,
        @NotNull InventoryPersistence.PersistedInventoryBaseline baseline,
        @Nullable Consumer<Map<UUID, Optional<InventoryEntryModel>>> beforePublish,
        @Nullable ExternalReturnNormalization returnNormalization,
        @Nullable io.github.maaasu.astralRecord.feature.inventory.model.InventoryOperationSnapshot snapshot,
        @Nullable PreparedInstanceSlotReservation consumedReservation,
        @Nullable PetEquipmentPlan petEquipmentPlan
    ) {
        if (!baseline.accountId().equals(accountId)) {
            throw new IllegalArgumentException("Inventory baseline account mismatch: " + accountId);
        }
        PlayerInventoryState state = requireState(accountId);
        UUID currencyInventoryId;
        Set<UUID> bagInventoryIds;
        synchronized (state) {
            if (getState(accountId) != state) {
                throw new IllegalStateException("Inventory state generation changed for account " + accountId);
            }
            InventoryModel currency = state.findInventory(DEFAULT_PROFILE, InventoryType.CURRENCY);
            currencyInventoryId = currency == null || !currency.isEnabled() || currency.isDeleted()
                ? null
                : currency.getInventoryId();
            bagInventoryIds = state.snapshotInventories().stream()
                .filter(inventory -> inventory.isEnabled() && !inventory.isDeleted())
                .filter(inventory -> inventory.getInventoryType() == InventoryType.BAG)
                .map(InventoryModel::getInventoryId)
                .collect(Collectors.toUnmodifiableSet());
        }

        boolean useSnapshot = snapshot != null && snapshot.covers(accountId, affectedEntryIds)
            && Objects.equals(currencyInventoryId, snapshot.getCurrencyInventoryId());
        List<InventoryEntryModel> authoritativeCurrency = useSnapshot ? snapshot.getCurrencyEntries() : currencyInventoryId == null
            ? List.of()
            : inventoryRepository.findEntries(currencyInventoryId);
        Map<UUID, InventoryEntryModel> currencyById = new HashMap<>();
        authoritativeCurrency.stream()
            .filter(entry -> !entry.isDeleted())
            .forEach(entry -> currencyById.put(entry.getInventoryEntryId(), entry));
        Map<UUID, Optional<InventoryEntryModel>> authoritativeAffected = new LinkedHashMap<>();
        for (UUID entryId : new LinkedHashSet<>(affectedEntryIds)) {
            InventoryEntryModel authoritative = currencyById.get(entryId);
            if (authoritative == null) {
                authoritative = useSnapshot
                    ? snapshot.getEntries().stream().filter(entry -> entry.getInventoryEntryId().equals(entryId))
                        .findFirst().orElse(null)
                    : inventoryRepository.findEntryById(entryId);
            }
            authoritativeAffected.put(entryId, Optional.ofNullable(authoritative));
        }

        if (beforePublish != null) {
            beforePublish.accept(authoritativeAffected);
        }
        // 外部取引の初回収納で作成した STORAGE も、所有者と GAME profile を照合して取り込みます。
        Map<UUID, InventoryModel> externalStorageInventories = new LinkedHashMap<>();
        if (returnNormalization != null) {
            for (Optional<InventoryEntryModel> optional : authoritativeAffected.values()) {
                InventoryEntryModel entry = optional.orElse(null);
                if (entry == null || ItemCategory.fromApiValue(entry.getItemCategory()) != ItemCategory.ORB) {
                    continue;
                }
                boolean known;
                synchronized (state) {
                    known = state.findInventoryById(entry.getInventoryId()) != null;
                }
                if (!known && !externalStorageInventories.containsKey(entry.getInventoryId())) {
                    InventoryModel inventory = inventoryRepository.findById(entry.getInventoryId());
                    if (inventory != null && inventory.getAccountId().equals(accountId)
                        && DEFAULT_PROFILE.getCode().equalsIgnoreCase(inventory.getInventoryProfile())
                        && inventory.getInventoryType() == InventoryType.STORAGE
                        && inventory.isEnabled() && !inventory.isDeleted()) {
                        externalStorageInventories.put(inventory.getInventoryId(), inventory);
                    }
                }
            }
        }
        PreparedExternalReturns preparedReturns = returnNormalization == null
            ? PreparedExternalReturns.empty()
            : prepareExternalReturns(
                authoritativeAffected,
                baseline,
                bagInventoryIds,
                returnNormalization.runeOnly()
            );

        synchronized (state) {
            if (getState(accountId) != state) {
                throw new IllegalStateException("Inventory state generation changed for account " + accountId);
            }
            for (InventoryModel inventory : externalStorageInventories.values()) {
                if (state.findInventoryById(inventory.getInventoryId()) == null) {
                    InventoryModel existing = state.findInventory(DEFAULT_PROFILE, InventoryType.STORAGE);
                    if (existing != null) {
                        throw new IllegalStateException("External storage inventory conflicts with local storage");
                    }
                    state.putInventory(inventory);
                    state.replaceEntriesFromLoad(inventory.getInventoryId(), List.of());
                }
            }
            List<InventoryModel> inventories = state.snapshotInventories();
            Map<UUID, List<InventoryEntryModel>> currentEntries = new LinkedHashMap<>();
            for (InventoryModel inventory : inventories) {
                currentEntries.put(
                    inventory.getInventoryId(),
                    state.snapshotEntries(inventory.getInventoryId())
                );
            }
            OrbInventoryThreeWayMerger.MergeResult result = OrbInventoryThreeWayMerger.merge(
                accountId,
                inventories,
                baseline.entriesByInventoryId(),
                currentEntries,
                authoritativeAffected,
                currencyInventoryId,
                authoritativeCurrency
            );
            Map<UUID, List<InventoryEntryModel>> finalizedEntries = new LinkedHashMap<>();
            for (UUID inventoryId : result.changedInventoryIds()) {
                List<InventoryEntryModel> entries = result.entriesByInventoryId()
                    .getOrDefault(inventoryId, List.of());
                InventoryModel inventory = state.findInventoryById(inventoryId);
                boolean compactBag = inventory != null
                    && inventory.getInventoryType() == InventoryType.BAG
                    && (result.inventoryIdsNeedingCompaction().contains(inventoryId)
                        || entries.stream().anyMatch(entry ->
                            !entry.isDeleted() && entry.getSlotIndex() == null));
                PendingBagSlotReservation pending = consumedReservation == null ? null
                    : findPendingBagSlotReservation(consumedReservation);
                if (pending != null && pending.stateGeneration() == state && pending.inventoryId().equals(inventoryId)) {
                    // API生成の卵だけを予約slotへ固定し、既存の容量外entryを詰め直さない。
                    finalizedEntries.put(inventoryId, placeReservedApiEntry(entries, result.apiAddedEntryIds(), pending, state));
                } else {
                    finalizedEntries.put(inventoryId, compactBag
                        ? compactMergedEntriesAfterRemoval(state, inventoryId, entries)
                        : List.copyOf(entries));
                }
            }
            if(petEquipmentPlan!=null)
                placePetEquipmentEntries(state,petEquipmentPlan,snapshot,finalizedEntries,result.entriesByInventoryId());
            InventoryStateSnapshot prePublish = new InventoryStateSnapshot(
                accountId,
                currentEntries,
                state.getDisplayedType(),
                state.isDirty()
            );
            try {
                // Publish and returned-item normalization form one in-memory transaction. If common
                // addition fails, restore the exact state observed after API I/O and before merge so
                // retrying the same baseline cannot apply the authoritative delta twice.
                for (Map.Entry<UUID, List<InventoryEntryModel>> finalized : finalizedEntries.entrySet()) {
                    state.replaceEntries(finalized.getKey(), finalized.getValue());
                }
                if (returnNormalization != null) {
                    normalizeExternallyReturnedOwnedEntries(
                        accountId,
                        result.apiAddedEntryIds(),
                        returnNormalization.runeOnly(),
                        returnNormalization.allowBagOverflow(),
                        preparedReturns
                    );
                }
                authoritativeAffected.forEach((entryId, authoritative) ->
                    persistence.acknowledgeExternalEntry(state, entryId, authoritative.orElse(null)));
                if (currencyInventoryId != null) {
                    persistence.acknowledgeExternalInventory(state, currencyInventoryId, authoritativeCurrency);
                }
                if (consumedReservation != null) removePendingBagSlotReservation(consumedReservation);
                if (petEquipmentPlan!=null&&petEquipmentPlan.reservation()!=null)
                    removePendingBagSlotReservation(petEquipmentPlan.reservation());
                return result.apiAddedEntryIds();
            } catch (RuntimeException exception) {
                restoreState(prePublish);
                throw exception;
            }
        }
    }

    /**
     * トレード API 確定後の affected entry を再同期し、通常 item の最大スタック超過分を分割します。
     * オーブ遠隔アクセストークンによる STORAGE 受取は格納先を保持し、同時獲得の容量競合も補正します。
     * <p>
     * 通常の取得経路は容量外 entry を新規追加先にしないため、この処理はトレード受取にだけ使用します。
     * 実効容量内に空きがなければ、超過分は既存 entry の末尾に続く容量外 slot へ保持します。
     *
     * @param accountId 対象 account
     * @param affectedEntryIds Trade API が返した affected entry ID
     * @param baseline 操作直前に API が保存済みと返した entry
     */
    public void reconcileTradeInventoryEntries(
        @NotNull UUID accountId,
        @NotNull Collection<UUID> affectedEntryIds,
        @NotNull InventoryPersistence.PersistedInventoryBaseline baseline
    ) {
        reconcileExternalInventoryEntries(
            accountId,
            affectedEntryIds,
            baseline,
            authoritativeAffected -> reloadAffectedEquipmentInstances(
                accountId,
                affectedEntryIds,
                baseline,
                authoritativeAffected
            ),
            new ExternalReturnNormalization(false, true)
        );
    }

    /**
     * 外部 API 操作で所有権または配置が変わった装備個体を API から再取得し、state を変更する前に
     * cache を正本へ置換します。baseline は操作前から存在した個体を特定し、affected entry の再取得結果は
     * 操作後の現在の所有者を特定するために使用します。再取得に失敗した場合は state を変更せず recovery へ返します。
     */
    private void reloadAffectedEquipmentInstances(
        @NotNull UUID accountId,
        @NotNull Collection<UUID> affectedEntryIds,
        @NotNull InventoryPersistence.PersistedInventoryBaseline baseline,
        @NotNull Map<UUID, Optional<InventoryEntryModel>> authoritativeAffected
    ) {
        Set<String> equipmentInstanceIds = new LinkedHashSet<>();
        for (UUID entryId : new LinkedHashSet<>(affectedEntryIds)) {
            addEquipmentInstanceId(equipmentInstanceIds, baseline.findEntry(entryId));
            addEquipmentInstanceId(
                equipmentInstanceIds,
                authoritativeAffected.getOrDefault(entryId, Optional.empty()).orElse(null)
            );
        }
        if (!equipmentInstanceIds.isEmpty()) {
            ItemService.EquipmentPreloadResult result = itemService.reloadEquipmentInstances(equipmentInstanceIds);
            requireEquipmentInstanceReload(result, accountId);
        }
    }

    /** 外部 API 操作の affected entry から装備個体 ID を抽出します。 */
    private void addEquipmentInstanceId(
        @NotNull Set<String> equipmentInstanceIds,
        @Nullable InventoryEntryModel entry
    ) {
        if (entry == null || entry.getInstanceId() == null) {
            return;
        }
        InventoryInstanceType instanceType = InventoryInstanceType.fromCode(entry.getInstanceType());
        if (instanceType == null) {
            ItemCategory category = ItemCategory.fromApiValue(entry.getItemCategory());
            instanceType = category == ItemCategory.EQUIPMENT ? InventoryInstanceType.EQUIPMENT : null;
        }
        if (instanceType == InventoryInstanceType.EQUIPMENT) {
            equipmentInstanceIds.add(entry.getInstanceId().toString());
        }
    }

    private void requireEquipmentInstanceReload(
        @Nullable ItemService.EquipmentPreloadResult result,
        @NotNull UUID accountId
    ) {
        if (result == ItemService.EquipmentPreloadResult.UNAVAILABLE) {
            throw new IllegalStateException(
                "Equipment cache reload is unavailable for account " + accountId);
        }
        if (result == ItemService.EquipmentPreloadResult.MISSING) {
            throw new IllegalStateException(
                "Equipment cache reload found a missing instance for account " + accountId);
        }
        if (result != ItemService.EquipmentPreloadResult.COMPLETE) {
            throw new IllegalStateException(
                "Equipment cache reload returned no result for account " + accountId);
        }
    }

    /** 既存 slot の重複を避けて、通常容量内または Trade 専用の容量外 slot を解決します。 */
    private int resolveOverflowCapableBagSlot(
        @Nullable Integer preferredSlot,
        @NotNull Set<Integer> seenSlots,
        @NotNull Set<Integer> occupiedSlots,
        @NotNull Set<Integer> usedManagedSlots,
        @NotNull InventoryModel bag
    ) {
        if (preferredSlot != null && preferredSlot > 0 && !seenSlots.contains(preferredSlot)) {
            return preferredSlot;
        }
        Integer managedSlot = findNextFreeSlot(bag, usedManagedSlots);
        if (managedSlot != null) {
            usedManagedSlots.add(managedSlot);
            return managedSlot;
        }
        return findNextBagOverflowSlot(occupiedSlots, inventoryCapacity(bag));
    }

    /** 既存の容量外 entry を上書きしない、次の容量外 slot を返します。 */
    private int findNextBagOverflowSlot(@NotNull Set<Integer> occupiedSlots, int capacity) {
        int candidate = Math.max(0, capacity);
        for (int slot : occupiedSlots) {
            candidate = Math.max(candidate, slot);
        }
        while (candidate < Integer.MAX_VALUE) {
            candidate++;
            if (!occupiedSlots.contains(candidate)) {
                return candidate;
            }
        }
        throw new IllegalStateException("BAG overflow slot limit reached");
    }

    /**
     * 外部原子操作の正本を三者マージした後、受け取った通常アイテムを共通の所有インベントリ返却処理へ
     * 正規化します。
     * <p>
     * BAG に未配置または最大 stack 超過で返された stack entry は、その返却分だけを一度取り除き、
     * 既存 stack を保持したまま共通追加処理へ通します。HOTBAR に復元された entry と BAG 以外へ返された個体品は、一度取り除いて
     * {@link #returnItemToOwnedInventory(AstPlayer, InventoryEntryModel)} と同じ state 更新処理で BAG へ戻します。
     * 装備個体を含む場合は、state へ反映する前に API 正本から装備個体 cache を強制再取得します。
     * 通貨 entry は額面正規化を含む三者マージ結果をそのまま維持します。
     *
     * @param astPlayer 対象プレイヤー
     * @param affectedEntryIds API 操作が返した affected IDs と request origin ID
     * @param baseline 操作直前に API が保存済みと返した entry
     * @throws IllegalArgumentException baseline またはプレイヤーの account が一致しない場合
     * @throws IllegalStateException 正本反映後の返却アイテムを全量収容できない場合、または装備個体 cache の再取得に失敗した場合
     */
    public void reconcileExternalInventoryEntriesToOwnedInventory(
        @NotNull AstPlayer astPlayer,
        @NotNull Collection<UUID> affectedEntryIds,
        @NotNull InventoryPersistence.PersistedInventoryBaseline baseline
    ) {
        UUID accountId = astPlayer.getAccount().getUuid();
        reconcileExternalInventoryEntries(
            accountId,
            affectedEntryIds,
            baseline,
            authoritativeAffected -> reloadAffectedEquipmentInstances(
                accountId,
                affectedEntryIds,
                baseline,
                authoritativeAffected
            ),
            new ExternalReturnNormalization(false, false)
        );
    }

    /** API I/Oをstate lock外で完了し、返却正規化が参照するitem情報を固定します。 */
    private @NotNull PreparedExternalReturns prepareExternalReturns(
        @NotNull Map<UUID, Optional<InventoryEntryModel>> authoritativeAffected,
        @NotNull InventoryPersistence.PersistedInventoryBaseline baseline,
        @NotNull Set<UUID> bagInventoryIds,
        boolean runeOnly
    ) {
        Map<String, ItemModel> modelsByItemId = new LinkedHashMap<>();
        Map<UUID, ItemReference> referencesByInstanceId = new LinkedHashMap<>();
        for (Map.Entry<UUID, Optional<InventoryEntryModel>> affected : authoritativeAffected.entrySet()) {
            InventoryEntryModel entry = affected.getValue().orElse(null);
            if (entry == null
                || ItemCategory.fromApiValue(entry.getItemCategory()) == ItemCategory.CURRENCY) {
                continue;
            }
            InventoryEntryModel baselineEntry = baseline.findEntry(affected.getKey());
            if (baselineEntry != null && entry.getQuantity() <= baselineEntry.getQuantity()) {
                continue;
            }
            if (runeOnly && ItemCategory.fromApiValue(entry.getItemCategory()) != ItemCategory.RUNE) {
                continue;
            }
            if (!isNormalItemEntry(entry) && bagInventoryIds.contains(entry.getInventoryId())) {
                continue;
            }
            ItemReference reference = resolveReturnItemReference(entry);
            ItemModel model = reference == null ? null : itemReferenceResolver.resolveItemModel(reference);
            if (reference == null || model == null) {
                throw new IllegalStateException(
                    "Externally returned inventory item could not be resolved: "
                        + entry.getInventoryEntryId());
            }
            modelsByItemId.put(reference.itemId(), model);
            if (entry.getInstanceId() != null) {
                referencesByInstanceId.put(entry.getInstanceId(), reference);
            }
        }
        return new PreparedExternalReturns(
            Map.copyOf(modelsByItemId), Map.copyOf(referencesByInstanceId),
            baseline.entriesByInventoryId().values().stream().flatMap(Collection::stream)
                .map(InventoryEntryModel::getInventoryEntryId).collect(Collectors.toUnmodifiableSet()));
    }

    /** APIが今回追加したentryの通常品を、account ID を正本として共通返却規則へ通します。 */
    private void normalizeExternallyReturnedOwnedEntries(
        @NotNull UUID accountId,
        @NotNull Collection<UUID> apiAddedEntryIds,
        boolean runeOnly,
        boolean allowBagOverflow,
        @NotNull PreparedExternalReturns preparedReturns
    ) {
        PlayerInventoryState state = requireState(accountId);
        synchronized (state) {
            if (getState(accountId) != state) {
                throw new IllegalStateException("Inventory state generation changed for account " + accountId);
            }
            for (UUID entryId : new LinkedHashSet<>(apiAddedEntryIds)) {
                InventoryEntryModel affected = findOwnedEntry(accountId, entryId);
                if (affected == null && !runeOnly) {
                    // 一般GUI用のfindOwnedEntryはBAG/HOTBAR限定です。確定済み受取の通常オーブだけを拡張します。
                    InventoryModel storage = state.findInventory(DEFAULT_PROFILE, InventoryType.STORAGE);
                    if (storage != null && storage.isEnabled() && !storage.isDeleted()) {
                        affected = state.snapshotEntries(storage.getInventoryId()).stream()
                            .filter(entry -> !entry.isDeleted() && entry.getInventoryEntryId().equals(entryId)
                                && ItemCategory.fromApiValue(entry.getItemCategory()) == ItemCategory.ORB
                                && isNormalItemEntry(entry))
                            .findFirst().orElse(null);
                    }
                }
                if (affected == null
                    || ItemCategory.fromApiValue(affected.getItemCategory()) == ItemCategory.CURRENCY) {
                    continue;
                }
                if (runeOnly
                    && ItemCategory.fromApiValue(affected.getItemCategory()) != ItemCategory.RUNE) {
                    continue;
                }
                InventoryModel currentInventory = state.findInventoryById(affected.getInventoryId());
                if (currentInventory == null || !currentInventory.isEnabled() || currentInventory.isDeleted()) {
                    continue;
                }
                // API で確定したオーブ収納を保持します。トークンの現在所持とは独立した所有済み品です。
                if (currentInventory.getInventoryType() == InventoryType.STORAGE
                    && DEFAULT_PROFILE.getCode().equalsIgnoreCase(currentInventory.getInventoryProfile())
                    && ItemCategory.fromApiValue(affected.getItemCategory()) == ItemCategory.ORB
                    && isNormalItemEntry(affected)) {
                    normalizeAcquiredStorageOrb(state, currentInventory, affected, preparedReturns);
                    continue;
                }
                if (currentInventory.getInventoryType() != InventoryType.BAG) {
                    relocateReturnedEntryThroughOwnedInventory(state, affected, preparedReturns);
                    continue;
                }
                if (isStackableByItemId(affected)) {
                    mergeReturnedBagStack(
                        state, currentInventory, affected, allowBagOverflow, preparedReturns);
                }
            }
        }
    }

    private record ExternalReturnNormalization(boolean runeOnly, boolean allowBagOverflow) {
    }

    /**
     * API取引とローカル獲得が同じストレージの最終枠を使った場合に、確定済み受取の数量を保全します。
     * 同種の重複entryは保存済みIDを優先して統合し、容量内でも受取slotの一意性を維持します。
     * それでも容量超過なら新規種類の受取をBAGへ戻し、
     * BAGも競合で埋まった場合は既存の容量外slotへ退避します。API確定後の数量を破棄しません。
     *
     * @param state state lock を保持中の所持状態
     * @param storage API受取先ストレージ
     * @param affected 今回APIが増加させた通常オーブ
     * @param preparedReturns API I/O前後に準備したアイテム解決情報
     */
    private void normalizeAcquiredStorageOrb(
        @NotNull PlayerInventoryState state, @NotNull InventoryModel storage,
        @NotNull InventoryEntryModel affected, @NotNull PreparedExternalReturns preparedReturns
    ) {
        List<InventoryEntryModel> entries = new ArrayList<>(state.snapshotEntries(storage.getInventoryId()).stream()
            .filter(entry -> !entry.isDeleted()).toList());
        // API増加分の三者マージは別entryを作るため、容量内でも同種を統合してslotの一意性を保ちます。
        List<InventoryEntryModel> matching = entries.stream()
            .filter(entry -> isSameStackableItem(entry, affected)).toList();
        long total = 0L;
        boolean mergeable = true;
        for (InventoryEntryModel entry : matching) {
            if (entry.getQuantity() > Long.MAX_VALUE - total) {
                mergeable = false;
                break;
            }
            total += entry.getQuantity();
        }
        InventoryEntryModel receipt = matching.stream()
            .filter(entry -> preparedReturns.baselineEntryIds().contains(entry.getInventoryEntryId()))
            .findFirst().orElse(affected);
        if (mergeable && matching.size() > 1) {
            entries.removeIf(entry -> isSameStackableItem(entry, affected));
            receipt = withQuantity(receipt, total, state.getAccountId());
            entries.add(receipt);
        } else {
            receipt = affected;
        }
        // 既存種類の増加は空き枠を消費しません。超過の原因となった新規種類の受取だけをBAGへ戻します。
        if (entries.size() <= storageMaxEntryCount(state)
            || preparedReturns.baselineEntryIds().contains(receipt.getInventoryEntryId())) {
            UUID receiptId = receipt.getInventoryEntryId();
            Set<Integer> otherSlots = entries.stream()
                .filter(entry -> !entry.getInventoryEntryId().equals(receiptId))
                .map(InventoryEntryModel::getSlotIndex).filter(slot -> slot != null && slot > 0)
                .collect(Collectors.toSet());
            if (receipt.getSlotIndex() == null || receipt.getSlotIndex() < 1
                || otherSlots.contains(receipt.getSlotIndex())) {
                int maxSlot = otherSlots.stream().mapToInt(Integer::intValue).max().orElse(0);
                int nextSlot = maxSlot < Integer.MAX_VALUE ? maxSlot + 1 : 1;
                while (otherSlots.contains(nextSlot)) {
                    if (nextSlot == Integer.MAX_VALUE) {
                        throw new IllegalStateException("Storage slot limit reached");
                    }
                    nextSlot++;
                }
                entries.removeIf(entry -> entry.getInventoryEntryId().equals(receiptId));
                entries.add(withSlot(receipt, nextSlot, state.getAccountId()));
            }
            if (!entries.equals(state.snapshotEntries(storage.getInventoryId()))) {
                state.replaceEntries(storage.getInventoryId(), entries);
            }
            return;
        }
        ItemModel model = preparedReturns.resolveModel(receipt);
        if (model == null || receipt.getQuantity() < 1L || receipt.getQuantity() > Integer.MAX_VALUE) {
            throw new IllegalStateException("Concurrent storage receipt cannot be placed in BAG");
        }
        InventoryEntryModel fallback = receipt;
        entries.removeIf(entry -> entry.getInventoryEntryId().equals(fallback.getInventoryEntryId()));
        state.replaceEntries(storage.getInventoryId(), entries);
        InventoryModel bag = ensureInventory(state, InventoryType.BAG);
        int quantity = Math.toIntExact(receipt.getQuantity());
        int added = addStackedItems(state, bag, model, quantity);
        appendBagOverflowStack(state, bag, receipt, quantity - added, Math.max(1, model.getMaxStack()));
    }

    /** state lock内でAPIやmaster cacheへ問い合わせず返却itemを解決するための固定値です。 */
    private record PreparedExternalReturns(
        @NotNull Map<String, ItemModel> modelsByItemId,
        @NotNull Map<UUID, ItemReference> referencesByInstanceId,
        @NotNull Set<UUID> baselineEntryIds
    ) {
        private static @NotNull PreparedExternalReturns empty() {
            return new PreparedExternalReturns(Map.of(), Map.of(), Set.of());
        }

        private @Nullable ItemModel resolveModel(@NotNull InventoryEntryModel entry) {
            if (entry.getItemId() != null && !entry.getItemId().isBlank()) {
                ItemModel direct = modelsByItemId.get(entry.getItemId());
                if (direct != null) {
                    return direct;
                }
            }
            ItemReference reference = entry.getInstanceId() == null
                ? null
                : referencesByInstanceId.get(entry.getInstanceId());
            return reference == null ? null : modelsByItemId.get(reference.itemId());
        }

        private @Nullable ItemReference resolveReference(@NotNull InventoryEntryModel entry) {
            if (entry.getInstanceId() != null) {
                return referencesByInstanceId.get(entry.getInstanceId());
            }
            ItemModel model = resolveModel(entry);
            return model == null ? null : new ItemReference(model.getId(), model.getCategory(), null);
        }
    }

    /** BAG 以外へ返された entry を元 inventory から除去し、共通返却処理で BAG へ移します。 */
    private void relocateReturnedEntryThroughOwnedInventory(
        @NotNull PlayerInventoryState state,
        @NotNull InventoryEntryModel affected,
        @NotNull PreparedExternalReturns preparedReturns
    ) {
        if (affected.getQuantity() < 1L || affected.getQuantity() > Integer.MAX_VALUE) {
            throw new IllegalStateException(
                "Externally returned inventory entry has invalid quantity: " + affected.getInventoryEntryId());
        }
        removeEntryFromInventory(state, affected);
        if (returnResolvedItemToOwnedInventoryState(
            state,
            preparedReturns.resolveReference(affected),
            preparedReturns.resolveModel(affected),
            Math.toIntExact(affected.getQuantity()),
            affected.getMetadataJson(),
            false
        ) == null) {
            throw new IllegalStateException(
                "Externally returned inventory entry could not be placed: " + affected.getInventoryEntryId());
        }
    }

    /** 未配置または最大数超過の API 返却 stack だけを、既存 stack を壊さず共通追加処理へ通します。 */
    private void mergeReturnedBagStack(
        @NotNull PlayerInventoryState state,
        @NotNull InventoryModel bagInventory,
        @NotNull InventoryEntryModel affected,
        boolean allowBagOverflow,
        @NotNull PreparedExternalReturns preparedReturns
    ) {
        ItemModel model = preparedReturns.resolveModel(affected);
        if (model == null) {
            throw new IllegalStateException(
                "Externally returned inventory item could not be resolved: " + affected.getInventoryEntryId());
        }
        int maxStack = Math.max(1, model.getMaxStack());
        if (maxStack <= 1) {
            return;
        }
        if (affected.getQuantity() < 1L || affected.getQuantity() > Integer.MAX_VALUE) {
            throw new IllegalStateException(
                "Externally returned inventory entry has invalid quantity: " + affected.getInventoryEntryId());
        }
        removeEntryFromInventory(state, affected);
        int returnedAmount = Math.toIntExact(affected.getQuantity());
        int addedAmount = addStackedItems(state, bagInventory, model, returnedAmount);
        int overflowAmount = returnedAmount - addedAmount;
        if (overflowAmount <= 0) {
            return;
        }
        if (!allowBagOverflow) {
            throw new IllegalStateException(
                "Externally returned inventory stack could not be merged: " + affected.getInventoryEntryId());
        }
        appendBagOverflowStack(state, bagInventory, affected, overflowAmount, maxStack);
    }

    /** API確定後にBAG容量を超えた通常stackを、保存可能な容量外slotへ退避します。 */
    private void appendBagOverflowStack(
        @NotNull PlayerInventoryState state,
        @NotNull InventoryModel bagInventory,
        @NotNull InventoryEntryModel source,
        int amount,
        int maxStack
    ) {
        if (amount <= 0) {
            return;
        }
        List<InventoryEntryModel> entries = new ArrayList<>(state.snapshotEntries(bagInventory.getInventoryId()));
        Set<Integer> occupiedSlots = entries.stream()
            .map(InventoryEntryModel::getSlotIndex)
            .filter(Objects::nonNull)
            .filter(slot -> slot > 0)
            .collect(java.util.stream.Collectors.toCollection(HashSet::new));
        Set<Integer> usedManagedSlots = collectUsedSlots(state, bagInventory);
        int remaining = amount;
        while (remaining > 0) {
            int slot = resolveOverflowCapableBagSlot(
                null, occupiedSlots, occupiedSlots, usedManagedSlots, bagInventory);
            int quantity = Math.min(remaining, maxStack);
            entries.add(newEntry(
                bagInventory.getInventoryId(),
                slot,
                source.getItemCategory(),
                source.getItemId(),
                null,
                null,
                quantity,
                source.getMetadataJson(),
                state.getAccountId()
            ));
            occupiedSlots.add(slot);
            remaining -= quantity;
        }
        state.replaceEntries(bagInventory.getInventoryId(), entries);
    }

    /** 指定 entry を所有 inventory state から除去します。 */
    private void removeEntryFromInventory(
        @NotNull PlayerInventoryState state,
        @NotNull InventoryEntryModel target
    ) {
        List<InventoryEntryModel> remaining = state.snapshotEntries(target.getInventoryId()).stream()
            .filter(entry -> !entry.isDeleted())
            .filter(entry -> !entry.getInventoryEntryId().equals(target.getInventoryEntryId()))
            .toList();
        state.replaceEntries(target.getInventoryId(), remaining);
    }

    /**
     * 別アカウントの外部取引で更新された通貨 inventory を API 正本で再同期します。
     * <p>
     * API 通信を行うため Bukkit メインスレッド外で呼び出してください。取得済みの正本は
     * 通貨 inventory にだけ反映し、プレイヤー操作としては扱わないため dirty は新たに立てません。
     *
     * @param accountId 対象 account
     * @return state が有効で正本を反映できた場合は {@code true}
     */
    public boolean refreshAuthoritativeCurrencyEntries(@NotNull UUID accountId) {
        PlayerInventoryState state = getState(accountId);
        if (state == null) {
            return false;
        }

        UUID currencyInventoryId;
        List<InventoryEntryModel> expectedEntries;
        synchronized (state) {
            InventoryModel currency = state.findInventory(DEFAULT_PROFILE, InventoryType.CURRENCY);
            if (currency == null
                || !currency.isEnabled()
                || currency.isDeleted()
                || !currency.getAccountId().equals(accountId)) {
                return false;
            }
            currencyInventoryId = currency.getInventoryId();
            expectedEntries = state.snapshotEntries(currencyInventoryId);
        }

        List<InventoryEntryModel> authoritative = inventoryRepository.findEntries(currencyInventoryId);
        synchronized (state) {
            if (getState(accountId) != state) {
                return false;
            }
            InventoryModel currency = state.findInventoryById(currencyInventoryId);
            if (currency == null
                || !currency.isEnabled()
                || currency.isDeleted()
                || !currency.getAccountId().equals(accountId)) {
                return false;
            }
            if (!state.snapshotEntries(currencyInventoryId).equals(expectedEntries)) {
                return false;
            }
            state.replaceEntriesFromAuthoritativeSnapshot(currencyInventoryId, authoritative);
            persistence.acknowledgeExternalInventory(state, currencyInventoryId, authoritative);
            return true;
        }
    }

    /**
     * オーブ操作向けの互換入口です。
     *
     * @param accountId 対象 account
     * @param affectedEntryIds API 操作が返した affected IDs と request origin ID
     * @param baseline 操作直前に API が保存済みと返した entry
     */
    public void reconcileOrbOperationEntries(
        @NotNull UUID accountId,
        @NotNull Collection<UUID> affectedEntryIds,
        @NotNull InventoryPersistence.PersistedInventoryBaseline baseline
    ) {
        reconcileExternalInventoryEntries(
            accountId,
            affectedEntryIds,
            baseline,
            null,
            new ExternalReturnNormalization(true, true)
        );
    }

    /**
     * オーブ結果に同梱された正本を既存の三者マージへ渡す。未収録の場合はGETへ戻す。
     * @param accountId 対象account
     * @param affectedEntryIds 操作の全対象entry
     * @param baseline 操作直前の保存済み状態
     * @param snapshot API応答時の正本。旧APIはnull
     * @throws IllegalStateException stateが失われた場合
     */
    public void reconcileOrbOperationEntries(
        @NotNull UUID accountId,
        @NotNull Collection<UUID> affectedEntryIds,
        @NotNull InventoryPersistence.PersistedInventoryBaseline baseline,
        @Nullable io.github.maaasu.astralRecord.feature.inventory.model.InventoryOperationSnapshot snapshot
    ) {
        if (snapshot == null) {
            reconcileOrbOperationEntries(accountId, affectedEntryIds, baseline);
            return;
        }
        reconcileExternalInventoryEntries(accountId, affectedEntryIds, baseline, null,
            new ExternalReturnNormalization(true, true), snapshot);
    }

    /** API生成で今回追加した卵または孵化済みペットだけを予約slotへ配置します。既存entryと他予約のslotを変えません。 */
    private @NotNull List<InventoryEntryModel> placeReservedApiEntry(
        List<InventoryEntryModel> entries, Set<UUID> addedEntryIds,
        PendingBagSlotReservation pending, PlayerInventoryState state
    ) {
        List<InventoryEntryModel> added = entries.stream()
            .filter(entry -> addedEntryIds.contains(entry.getInventoryEntryId())).toList();
        if (added.size() != 1 || added.getFirst().getInstanceId() == null
            || !(InventoryInstanceType.PET_EGG.getCode().equalsIgnoreCase(added.getFirst().getInstanceType())
                && ItemCategory.PET_EGG.getApiValue().equalsIgnoreCase(added.getFirst().getItemCategory())
                || InventoryInstanceType.PET.getCode().equalsIgnoreCase(added.getFirst().getInstanceType())
                && ItemCategory.PET.getApiValue().equalsIgnoreCase(added.getFirst().getItemCategory()))
            || added.getFirst().getQuantity() != 1)
            throw new IllegalStateException("Reserved pet response must contain one instance entry");
        UUID addedId = added.getFirst().getInventoryEntryId();
        if (entries.stream().anyMatch(entry -> !entry.getInventoryEntryId().equals(addedId)
            && Objects.equals(entry.getSlotIndex(), pending.slotIndex())))
            throw new IllegalStateException("Reserved pet slot is occupied");
        return entries.stream().map(entry -> entry.getInventoryEntryId().equals(addedId)
            ? withSlot(entry, pending.slotIndex(), state.getAccountId()) : entry).toList();
    }

    /** 三者マージ済みの個体entryだけをAPI確定配置へ移し、他entryのローカル増減を保持します。 */
    private void placePetEquipmentEntries(PlayerInventoryState state,PetEquipmentPlan plan,
        InventoryOperationSnapshot snapshot,Map<UUID,List<InventoryEntryModel>> finalized,
        Map<UUID,List<InventoryEntryModel>> merged){
        if(plan.stateGeneration()!=state||getState(plan.accountId())!=state)
            throw new IllegalStateException("Pet equipment inventory generation changed");
        InventoryModel bag=state.findInventoryById(plan.bagInventoryId());
        InventoryModel equip=state.findInventoryById(plan.equipmentInventoryId());
        if(bag==null||equip==null||bag.isDeleted()||equip.isDeleted()||!bag.isEnabled()||!equip.isEnabled()
            ||bag.getInventoryType()!=InventoryType.BAG||equip.getInventoryType()!=InventoryType.EQUIP_SLOT)
            throw new IllegalStateException("Pet equipment target inventory unavailable");
        if(plan.reservation()!=null){
            PendingBagSlotReservation pending=findPendingBagSlotReservation(plan.reservation());
            if(pending==null||pending.stateGeneration()!=state||!pending.inventoryId().equals(bag.getInventoryId())
                ||!Objects.equals(pending.slotIndex(),plan.returnBagSlotIndex()))
                throw new IllegalStateException("Pet equipment return slot reservation changed");
        }
        Map<UUID,InventoryEntryModel> authoritative=new HashMap<>();
        for(InventoryEntryModel entry:snapshot.getEntries())authoritative.put(entry.getInventoryEntryId(),entry);
        List<InventoryEntryModel> moves=new ArrayList<>();
        if(plan.incomingEntryId()!=null){
            InventoryEntryModel row=authoritative.get(plan.incomingEntryId());
            if(row==null||!isPetEntry(row,plan.incomingPetId())
                ||!row.getInventoryId().equals(equip.getInventoryId())
                ||!Objects.equals(row.getSlotIndex(),EquipSlotLayout.SLOT_PET))
                throw new IllegalStateException("Equipped PET entry does not match API snapshot");
            moves.add(row);
        }
        if(plan.returningEntryId()!=null){
            InventoryEntryModel row=authoritative.get(plan.returningEntryId());
            if(row==null||!isPetEntry(row,plan.returningPetId())
                ||!row.getInventoryId().equals(bag.getInventoryId())
                ||!Objects.equals(row.getSlotIndex(),plan.returnBagSlotIndex()))
                throw new IllegalStateException("Returned PET entry does not match API snapshot");
            moves.add(row);
        }
        if(moves.isEmpty())return;
        Set<UUID> movedIds=moves.stream().map(InventoryEntryModel::getInventoryEntryId).collect(Collectors.toSet());
        for(InventoryModel inventory:state.snapshotInventories()){
            UUID inventoryId=inventory.getInventoryId();
            List<InventoryEntryModel> rows=new ArrayList<>(finalized.getOrDefault(inventoryId,
                merged.getOrDefault(inventoryId,state.snapshotEntries(inventoryId))));
            if(rows.removeIf(entry->movedIds.contains(entry.getInventoryEntryId())))finalized.put(inventoryId,rows);
        }
        for(InventoryEntryModel row:moves){
            UUID inventoryId=row.getInventoryId();
            List<InventoryEntryModel> rows=new ArrayList<>(finalized.getOrDefault(inventoryId,
                merged.getOrDefault(inventoryId,state.snapshotEntries(inventoryId))));
            if(rows.stream().anyMatch(entry->Objects.equals(entry.getSlotIndex(),row.getSlotIndex())))
                throw new IllegalStateException("Pet equipment target slot occupied locally");
            rows.add(row);finalized.put(inventoryId,List.copyOf(rows));
        }
    }

    private @NotNull List<InventoryEntryModel> compactMergedEntriesAfterRemoval(
        @NotNull PlayerInventoryState state,
        @NotNull UUID inventoryId,
        @NotNull List<InventoryEntryModel> entries
    ) {
        InventoryModel inventory = state.findInventoryById(inventoryId);
        if (inventory == null || inventory.isDeleted() || !inventory.isEnabled()) {
            throw new IllegalStateException("Merged inventory is unavailable: " + inventoryId);
        }
        List<InventoryEntryModel> ordered = entries.stream()
            .filter(entry -> !entry.isDeleted())
            .sorted(Comparator.<InventoryEntryModel, Integer>comparing(
                entry -> entry.getSlotIndex() == null ? Integer.MAX_VALUE : entry.getSlotIndex()
            ).thenComparing(InventoryEntryModel::getCreatedAt)
                .thenComparing(InventoryEntryModel::getInventoryEntryId))
            .toList();
        boolean preserveBeyondCapacity = inventory.getInventoryType() == InventoryType.BAG;
        Set<Integer> reservedBagSlots = inventory.getInventoryType() == InventoryType.BAG
            ? reservedBagSlotIndexes(state, inventory)
            : Set.of();
        int nextSlot = NormalInventoryLayout.DB_SLOT_START;
        List<InventoryEntryModel> compacted = new ArrayList<>();
        for (InventoryEntryModel entry : ordered) {
            nextSlot = nextUnreservedBagSlot(nextSlot, reservedBagSlots);
            if (!preserveBeyondCapacity && nextSlot > inventoryCapacity(inventory)) {
                break;
            }
            compacted.add(withSlot(entry, nextSlot++, state.getAccountId()));
        }
        return List.copyOf(compacted);
    }

    /**
     * 補償可能な複合操作の開始時点として、アカウント配下の全 inventory entry を取得します。
     * スナップショット自体は state を変更せず、同一アカウントへだけ復元できます。
     *
     * @param accountId 対象アカウントID
     * @return 現在のスナップショット。state 未ロードの場合は {@code null}
     */
    public @Nullable InventoryStateSnapshot snapshotState(@NotNull UUID accountId) {
        PlayerInventoryState state = getState(accountId);
        if (state == null) {
            return null;
        }
        synchronized (state) {
            Map<UUID, List<InventoryEntryModel>> entries = new LinkedHashMap<>();
            for (InventoryModel inventory : state.snapshotInventories()) {
                entries.put(inventory.getInventoryId(), state.snapshotEntries(inventory.getInventoryId()));
            }
            return new InventoryStateSnapshot(accountId, entries, state.getDisplayedType(), state.isDirty());
        }
    }

    /**
     * 複合操作に失敗した state を取得時点へ戻します。
     * 復元後の内容を後続 autosave の対象にするため dirty 状態は維持します。
     *
     * @param snapshot {@link #snapshotState(UUID)} で取得したスナップショット
     * @return 同一アカウントのロード済み state へ復元できた場合は {@code true}
     */
    public boolean restoreState(@Nullable InventoryStateSnapshot snapshot) {
        if (snapshot == null) {
            return false;
        }
        PlayerInventoryState state = getState(snapshot.accountId());
        if (state == null) {
            return false;
        }
        synchronized (state) {
            for (InventoryModel inventory : state.snapshotInventories()) {
                state.replaceEntries(
                    inventory.getInventoryId(),
                    snapshot.entriesByInventoryId().getOrDefault(inventory.getInventoryId(), List.of())
                );
            }
            state.setDisplayedType(snapshot.displayedType());
            if (snapshot.dirty()) {
                state.restoreDirty();
            } else {
                state.takeAndClearDirty();
            }
        }
        return true;
    }

    /**
     * ショップ購入の決済前状態へ戻す補償を取得します。
     * 装備対価を含む場合も、収納枠・ロードアウト・選択中のホットバーを同じ境界で戻します。
     */
    public @Nullable BooleanSupplier captureShopPurchaseInventoryRollback(@NotNull UUID accountId) {
        PlayerInventoryState state = getState(accountId);
        if (state == null) return null;
        Runnable rollback = state.captureProgressionPresetRollback();
        return () -> {
            synchronized (state) {
                if (getState(accountId) != state) return false;
                rollback.run();
                return true;
            }
        };
    }

    /**
     * 合計ゴールド値から低額面を優先して指定量を消費します。
     * 低額面だけで不足する場合に限り、必要な上位額面を崩して釣り銭を作ります。
     *
     * @param accountId 対象アカウントID
     * @param amount 消費する基本ゴールド値
     * @return 全量を消費できた場合はtrue
     */
    public boolean consumeGold(@NotNull UUID accountId, long amount) {
        if (amount <= 0L) {
            return true;
        }
        PlayerInventoryState state = getState(accountId);
        if (state == null) {
            return false;
        }
        InventoryModel inventory = state.findInventory(DEFAULT_PROFILE, InventoryType.CURRENCY);
        if (inventory == null || !inventory.isEnabled()) {
            return false;
        }
        synchronized (state) {
            long ownedGold = getGoldAmount(accountId);
            long reservedGold = reservedGoldAmount(accountId);
            if (ownedGold < reservedGold || ownedGold - reservedGold < amount) {
                return false;
            }
            Map<GoldDenomination, Long> remainingBalances = GoldCurrencyCalculator.spendSmallestFirst(
                denomination -> {
                    return getGoldDenominationAmount(accountId, denomination);
                },
                amount
            );
            if (remainingBalances == null) {
                return false;
            }
            InventoryStateSnapshot snapshot = snapshotState(accountId);
            if (snapshot == null || !removeAllGoldCurrency(state, inventory)) {
                return false;
            }
            for (Map.Entry<GoldDenomination, Long> entry : remainingBalances.entrySet()) {
                if (!addCurrencyAmountToInventory(state, inventory, entry.getKey().itemId(), entry.getValue())) {
                    restoreState(snapshot);
                    return false;
                }
            }
            compactInventoryEntries(state, inventory.getInventoryId());
            return true;
        }
    }

    /**
     * 指定した通貨を通貨インベントリから減算します。
     * <p>
     * 基本通貨 {@code 99a00001} は旧互換 ID {@code gold} / {@code ast_gold} の残高も合算して消費します。
     *
     * @param accountId 対象アカウント ID
     * @param itemId 通貨アイテム ID
     * @param amount 消費数量
     * @return 全量を消費できた場合 {@code true}
     */
    public boolean consumeCurrency(
        @NotNull UUID accountId,
        @NotNull String itemId,
        long amount
    ) {
        if (amount <= 0L) {
            return true;
        }
        String normalizedItemId = itemId.trim();
        if (normalizedItemId.isBlank()) {
            return false;
        }
        if (ItemService.DEFAULT_CURRENCY_ITEM_ID.equalsIgnoreCase(normalizedItemId)
            || ItemService.LEGACY_PREVIOUS_DEFAULT_CURRENCY_ITEM_ID.equalsIgnoreCase(normalizedItemId)) {
            return consumeGold(accountId, amount);
        }
        PlayerInventoryState state = getState(accountId);
        if (state == null) {
            return false;
        }
        synchronized (state) {
            InventoryModel inventory = state.findInventory(DEFAULT_PROFILE, InventoryType.CURRENCY);
            GoldDenomination denomination = GoldDenomination.findByItemId(normalizedItemId);
            if (denomination != null) {
                long unitValue = denomination.goldValue();
                long requestedValue;
                try {
                    requestedValue = Math.multiplyExact(unitValue, amount);
                } catch (ArithmeticException overflow) {
                    return false;
                }
                long ownedGold = getGoldAmount(accountId);
                long reservedGold = reservedGoldAmount(accountId);
                if (ownedGold < reservedGold || ownedGold - reservedGold < requestedValue) {
                    return false;
                }

                if (inventory == null || !inventory.isEnabled()) {
                    return false;
                }
                return consumeExactCurrencyAmount(state, inventory, denomination, amount) == amount;
            }
            if (inventory == null
                || !inventory.isEnabled()
                || getCurrencyAmount(accountId, normalizedItemId) < amount) {
                return false;
            }
            return consumeItemAmountFromInventory(state, inventory, normalizedItemId, amount) == amount;
        }
    }

    /**
     * 価値が等しい組み込みゴールド額面を、同一トランザクション内で交換します。
     * 基本額面の交換元には正本 ID {@code 99a00001} と旧互換 ID {@code gold} / {@code ast_gold} を使用します。
     *
     * @param accountId 対象アカウントID
     * @param sourceItemId 交換元額面ID
     * @param sourceAmount 交換元数量
     * @param targetItemId 交換先額面ID
     * @param targetAmount 交換先数量
     * @return 等価交換が完了した場合はtrue
     */
    public boolean exchangeCurrency(
        @NotNull UUID accountId,
        @NotNull String sourceItemId,
        long sourceAmount,
        @NotNull String targetItemId,
        long targetAmount
    ) {
        GoldDenomination source = GoldDenomination.findByItemId(sourceItemId);
        GoldDenomination target = GoldDenomination.findByItemId(targetItemId);
        if (source == null || target == null || source == target
            || sourceAmount <= 0L || targetAmount <= 0L
            || !hasEqualGoldValue(source, sourceAmount, target, targetAmount)) {
            return false;
        }
        PlayerInventoryState state = getState(accountId);
        if (state == null) {
            return false;
        }
        InventoryModel inventory = state.findInventory(DEFAULT_PROFILE, InventoryType.CURRENCY);
        if (inventory == null || !inventory.isEnabled()) {
            return false;
        }
        synchronized (state) {
            long available = getGoldDenominationAmount(accountId, source);
            if (available < sourceAmount) {
                return false;
            }
            InventoryStateSnapshot snapshot = snapshotState(accountId);
            if (snapshot == null
                || consumeExactCurrencyAmount(state, inventory, source, sourceAmount) != sourceAmount
                || !addCurrencyAmountToInventory(state, inventory, target.itemId(), targetAmount)) {
                restoreState(snapshot);
                return false;
            }
            compactInventoryEntries(state, inventory.getInventoryId());
            return true;
        }
    }

    /**
     * 指定プレイヤーの通貨インベントリへゴールドを加算します。
     *
     * @param astPlayer 加算対象プレイヤー
     * @param amount 加算量
     * @return 全量を加算できた場合は {@code true}
     */
    public boolean addGold(@NotNull AstPlayer astPlayer, long amount) {
        return addGoldStateOnly(astPlayer.getAccount().getUuid(), amount);
    }

    /**
     * GUI 上で確定した個体の廃棄を、売却代金と同じプレイヤー状態に記録します。
     * @param astPlayer 廃棄・売却する所持品の所有者
     * @param items GUI で保護状態を確認済みの確定対象
     * @param saleValue 加算する売却代金。ゴミ箱では 0
     * @return ローカル状態で確定できた場合は true。呼び出し元で GUI 確定後に保存を予約します
     */
    public boolean finalizeOwnedItemDisposal(@NotNull AstPlayer astPlayer, @NotNull List<ItemStack> items,
                                             long saleValue) {
        UUID accountId = astPlayer.getAccount().getUuid();
        PlayerInventoryState state = getState(accountId);
        if (state == null) return false;

        Set<UUID> equipmentIds = new HashSet<>();
        Set<UUID> petIds = new HashSet<>();
        for (ItemStack item : items) {
            UUID petId = PetItemView.instanceId(item);
            if (petId != null) {
                petIds.add(petId);
                continue;
            }
            String equipmentKey = ItemStackFactory.getEquipmentInstanceId(item);
            UUID equipmentId = equipmentKey == null ? null : parseUuidOrNull(equipmentKey);
            if (equipmentId != null) equipmentIds.add(equipmentId);
        }

        synchronized (state) {
            try {
                return saveCoordinator.executeLocalMutation(accountId, () -> {
                    if (getState(accountId) != state || !addGoldStateOnly(accountId, saleValue)) return false;
                    state.queueInstanceDeletions(equipmentIds, petIds);
                    return true;
                });
            } catch (InventorySaveCoordinator.ExternalOperationPendingException pending) {
                return false;
            }
        }
    }

    /** Bukkit API を呼ばず、重要操作の保存 lane 内でゴールドを加算します。 */
    public boolean addGoldStateOnly(@NotNull UUID accountId, long amount) {
        if (amount <= 0L) {
            return true;
        }

        PlayerInventoryState state = getState(accountId);
        if (state == null) {
            return false;
        }
        InventoryModel inventory = state.findInventory(DEFAULT_PROFILE, InventoryType.CURRENCY);
        if (inventory == null || !inventory.isEnabled()) {
            return false;
        }
        synchronized (state) {
            InventoryStateSnapshot snapshot = snapshotState(accountId);
            if (snapshot == null || !addGoldValue(state, inventory, amount)) {
                restoreState(snapshot);
                return false;
            }
            compactInventoryEntries(state, inventory.getInventoryId());
            return true;
        }
    }

    /**
     * Bukkit APIを呼ばず、指定通貨を通貨インベントリへ加算します。
     * 呼び出し元は player-state のローカル変更境界内で実行してください。
     *
     * @param accountId 対象アカウントID
     * @param itemId 通貨アイテムID
     * @param amount 加算量
     * @return 全量を加算できた場合は {@code true}
     */
    public boolean addCurrencyStateOnly(
        @NotNull UUID accountId,
        @NotNull String itemId,
        long amount
    ) {
        if (amount <= 0L) {
            return true;
        }
        PlayerInventoryState state = getState(accountId);
        if (state == null) {
            return false;
        }
        InventoryModel inventory = state.findInventory(DEFAULT_PROFILE, InventoryType.CURRENCY);
        if (inventory == null || !inventory.isEnabled()) {
            return false;
        }
        ItemModel model = itemService.findLoadedById(itemId);
        if (model == null || ItemCategory.fromApiValue(model.getCategory()) != ItemCategory.CURRENCY) {
            return false;
        }
        synchronized (state) {
            InventoryStateSnapshot snapshot = snapshotState(accountId);
            if (snapshot == null || !addCurrencyAmountToInventory(state, inventory, model, amount)) {
                restoreState(snapshot);
                return false;
            }
            compactInventoryEntries(state, inventory.getInventoryId());
            return true;
        }
    }

    private boolean removeAllGoldCurrency(
        @NotNull PlayerInventoryState state,
        @NotNull InventoryModel inventory
    ) {
        for (GoldDenomination denomination : GoldDenomination.values()) {
            long amount = getCurrencyAmount(state.getAccountId(), denomination.itemId());
            if (consumeItemAmountFromInventory(state, inventory, denomination.itemId(), amount) != amount) {
                return false;
            }
            for (String legacyItemId : denomination.legacyItemIds()) {
                long legacyAmount = getCurrencyAmount(state.getAccountId(), legacyItemId);
                if (consumeItemAmountFromInventory(state, inventory, legacyItemId, legacyAmount) != legacyAmount) {
                    return false;
                }
            }
        }
        return true;
    }

    private boolean addGoldValue(
        @NotNull PlayerInventoryState state,
        @NotNull InventoryModel inventory,
        long goldValue
    ) {
        for (Map.Entry<GoldDenomination, Long> entry : GoldCurrencyCalculator.decompose(goldValue).entrySet()) {
            if (!addCurrencyAmountToInventory(state, inventory, entry.getKey().itemId(), entry.getValue())) {
                return false;
            }
        }
        return true;
    }

    private boolean addCurrencyAmountToInventory(
        @NotNull PlayerInventoryState state,
        @NotNull InventoryModel inventory,
        @NotNull String itemId,
        long amount
    ) {
        if (amount <= 0L) {
            return true;
        }
        ItemModel model = itemService.loadItem(itemId);
        if (model == null || ItemCategory.fromApiValue(model.getCategory()) != ItemCategory.CURRENCY) {
            return false;
        }
        return addCurrencyAmountToInventory(state, inventory, model, amount);
    }

    private boolean addCurrencyAmountToInventory(
        @NotNull PlayerInventoryState state,
        @NotNull InventoryModel inventory,
        @NotNull ItemModel model,
        long amount
    ) {
        String itemId = model.getId();
        List<InventoryEntryModel> entries = new ArrayList<>(normalizeCurrencyEntries(state, inventory));
        for (int index = 0; index < entries.size(); index++) {
            InventoryEntryModel entry = entries.get(index);
            if (!isNormalItemEntry(entry) || !entry.getItemId().equalsIgnoreCase(itemId)) {
                continue;
            }
            if (entry.getQuantity() > Long.MAX_VALUE - amount) {
                return false;
            }
            entries.set(index, withQuantity(entry, entry.getQuantity() + amount, state.getAccountId()));
            state.replaceEntries(inventory.getInventoryId(), entries);
            return true;
        }
        Set<Integer> usedSlots = collectUsedSlots(state, inventory);
        Integer slot = findNextFreeSlot(inventory, usedSlots);
        if (slot == null) {
            return false;
        }
        entries.add(newEntry(
            inventory.getInventoryId(),
            slot,
            model.getCategory(),
            model.getId(),
            null,
            null,
            amount,
            null,
            state.getAccountId()
        ));
        state.replaceEntries(inventory.getInventoryId(), entries);
        return true;
    }

    private long consumeExactCurrencyAmount(
        @NotNull PlayerInventoryState state,
        @NotNull InventoryModel inventory,
        @NotNull GoldDenomination source,
        long amount
    ) {
        long remaining = amount;
        remaining -= consumeItemAmountFromInventory(state, inventory, source.itemId(), remaining);
        if (remaining > 0L) {
            for (String legacyItemId : source.legacyItemIds()) {
                if (remaining <= 0L) {
                    break;
                }
                remaining -= consumeItemAmountFromInventory(state, inventory, legacyItemId, remaining);
            }
        }
        return amount - remaining;
    }

    private boolean hasEqualGoldValue(
        @NotNull GoldDenomination source,
        long sourceAmount,
        @NotNull GoldDenomination target,
        long targetAmount
    ) {
        try {
            return Math.multiplyExact(source.goldValue(), sourceAmount)
                == Math.multiplyExact(target.goldValue(), targetAmount);
        } catch (ArithmeticException ignored) {
            return false;
        }
    }

    /**
     * 所持品・ホットバー・装備にある装備品から、指定 ID に一致するものを返します。
     * @param accountId 読み込み済みプレイヤーのアカウント ID
     * @param itemIds 小文字の装備品マスター ID
     * @return 一致するマスター ID。含まれなければ null
     */
    public @Nullable String findHeldEquipmentItemId(@NotNull UUID accountId, @NotNull Set<String> itemIds) {
        PlayerInventoryState state = getState(accountId);
        if (state == null) return null;
        synchronized (state) {
            for (InventoryType type : List.of(InventoryType.BAG, InventoryType.HOTBAR,
                InventoryType.EQUIP_SLOT, InventoryType.ACCESSORY_SLOT)) {
                InventoryModel inventory = state.findInventory(DEFAULT_PROFILE, type);
                if (inventory == null || !inventory.isEnabled() || inventory.isDeleted()) continue;
                for (InventoryEntryModel entry : state.snapshotEntries(inventory.getInventoryId())) {
                    if (entry.isDeleted() || entry.getQuantity() <= 0) continue;
                    if (entry.getInstanceId() == null) {
                        String id = entry.getItemId();
                        if (id != null && itemIds.contains(id.toLowerCase(Locale.ROOT))) return id.toLowerCase(Locale.ROOT);
                        continue;
                    }
                    String match = matchingHeldEquipmentId(accountId, entry.getInstanceId(), itemIds);
                    if (match != null) return match;
                }
            }
            for (EquipmentLoadoutModel loadout : state.snapshotLoadouts(DEFAULT_PROFILE)) {
                if (loadout.isDeleted()) continue;
                for (EquipmentLoadoutSlotModel slot : loadout.getSlots()) {
                    if (slot.isDeleted()) continue;
                    String match = matchingHeldEquipmentId(accountId, slot.getEquipmentInstanceId(), itemIds);
                    if (match != null) return match;
                }
            }
            return null;
        }
    }

    /** 読み込み済み装備個体について、所有者とマスター ID を照合します。 */
    private @Nullable String matchingHeldEquipmentId(UUID accountId, UUID instanceId, Set<String> itemIds) {
        EquipmentInstance instance = itemService.findLoadedEquipmentInstanceById(instanceId.toString());
        if (instance == null || !accountId.toString().equalsIgnoreCase(instance.getAccountId())) return null;
        String id = instance.getItemId().toLowerCase(Locale.ROOT);
        return itemIds.contains(id) ? id : null;
    }

    /** ショップの装備対価に使える個体数を返します。 */
    public long getSpendableEquipmentCostAmount(
        @NotNull UUID accountId, @NotNull String itemId, boolean includeStorage
    ) {
        PlayerInventoryState state = getState(accountId);
        if (state == null) return 0L;
        synchronized (state) {
            return spendableEquipmentCostIds(state, itemId, includeStorage).size();
        }
    }

    /**
     * 購入操作内で装備個体への参照とキャッシュを破棄します。
     * 呼び出し側は購入前のインベントリと装備キャッシュの補償を用意します。
     */
    public boolean consumeEquipmentCostStateOnly(
        @NotNull UUID accountId, @NotNull String itemId, int amount, boolean includeStorage
    ) {
        if (amount <= 0) return true;
        PlayerInventoryState state = getState(accountId);
        if (state == null) return false;
        synchronized (state) {
            List<UUID> available = spendableEquipmentCostIds(state, itemId, includeStorage);
            if (available.size() < amount) return false;
            Set<UUID> consumed = new LinkedHashSet<>(available.subList(0, amount));
            InventoryModel hotbar = state.findInventory(DEFAULT_PROFILE, InventoryType.HOTBAR);
            if (hotbar != null && state.snapshotEntries(hotbar.getInventoryId()).stream()
                .anyMatch(entry -> !entry.isDeleted() && consumed.contains(equipmentProtectionInstanceId(entry))
                    && Objects.equals(entry.getSlotIndex(), state.getSelectedHotbarSlot()))) {
                state.setSelectedHotbarSlot(null);
            }
            state.discardUnavailableEquipmentInstances(consumed);
            state.queueInstanceDeletions(consumed, Set.of());
            consumed.forEach(id -> itemService.evictEquipmentInstanceFromCache(id.toString()));
            return true;
        }
    }

    /** プレビューと決済で共通の装備候補を、通常の消費順に返します。 */
    private @NotNull List<UUID> spendableEquipmentCostIds(
        @NotNull PlayerInventoryState state, @NotNull String itemId, boolean includeStorage
    ) {
        UUID accountId = state.getAccountId();
        List<InventoryType> sources = includeStorage
            ? List.of(InventoryType.BAG, InventoryType.HOTBAR, InventoryType.STORAGE)
            : List.of(InventoryType.BAG, InventoryType.HOTBAR);
        Set<UUID> candidates = new LinkedHashSet<>();
        Set<UUID> reserved = new HashSet<>();
        for (InventoryType type : sources) {
            InventoryModel inventory = state.findInventory(DEFAULT_PROFILE, type);
            if (inventory == null || !inventory.isEnabled() || inventory.isDeleted()) continue;
            List<InventoryEntryModel> orderedEntries = orderNormalItemConsumptionEntries(
                state.snapshotEntries(inventory.getInventoryId()), List.of(inventory.getInventoryId()));
            for (InventoryEntryModel entry : orderedEntries) {
                UUID instanceId = equipmentProtectionInstanceId(entry);
                if (instanceId == null || entry.isDeleted() || entry.getQuantity() != 1L) continue;
                UUID entryId = entry.getInventoryEntryId();
                if (reservedQuantity(accountId, entryId) > 0 || reservedEntryAmount(accountId, entryId) > 0) {
                    reserved.add(instanceId);
                    continue;
                }
                EquipmentInstance instance = itemService.findLoadedEquipmentInstanceById(instanceId.toString());
                if (instance != null && !instance.isProtected()
                    && instance.getNexusRegisteredBooks().isEmpty()
                    && (!NexusScripture.ITEM_ID.equals(instance.getItemId()) || !instance.getNexusOrigins().isEmpty())
                    && accountId.toString().equalsIgnoreCase(instance.getAccountId())
                    && itemId.equalsIgnoreCase(instance.getItemId())) {
                    candidates.add(instanceId);
                }
            }
        }
        candidates.removeAll(reserved);
        return List.copyOf(candidates);
    }

    public boolean consumeNormalItem(@NotNull UUID accountId, @NotNull String itemId, long amount) {
        if (amount <= 0L) {
            return true;
        }
        PlayerInventoryState state = getState(accountId);
        if (state == null) {
            return false;
        }
        synchronized (state) {
            if (!hasUnreservedNormalItem(accountId, itemId, amount)) {
                return false;
            }
            long remaining = amount;
            InventoryModel normalInventory = state.findInventory(DEFAULT_PROFILE, InventoryType.BAG);
            if (normalInventory != null && normalInventory.isEnabled()) {
                remaining -= consumeItemAmountFromInventory(state, normalInventory, itemId, remaining);
            }
            InventoryModel hotbarInventory = state.findInventory(DEFAULT_PROFILE, InventoryType.HOTBAR);
            if (remaining > 0L && hotbarInventory != null && hotbarInventory.isEnabled()) {
                remaining -= consumeItemAmountFromInventory(state, hotbarInventory, itemId, remaining);
            }
            return remaining <= 0L;
        }
    }

    /**
     * ショップ決済用の通常アイテムをBAG・HOTBAR・STORAGEの順で消費します。
     * オーブ操作で予約済みのBAG・HOTBAR数量は消費しません。
     *
     * @param accountId 対象アカウントID
     * @param itemId 対象アイテムID
     * @param amount 消費数量
     * @return 全量を消費できた場合はtrue
     */
    public boolean consumeNormalItemIncludingStorage(
        @NotNull UUID accountId,
        @NotNull String itemId,
        long amount
    ) {
        if (amount <= 0L) {
            return true;
        }
        PlayerInventoryState state = getState(accountId);
        if (state == null) {
            return false;
        }
        String normalizedItemId = itemId.trim();
        if (normalizedItemId.isBlank()) {
            return false;
        }
        synchronized (state) {
            long ownedAmount = getSpendableNormalItemAmount(accountId, normalizedItemId);
            long storageAmount = getItemAmount(state, InventoryType.STORAGE, normalizedItemId);
            if (addAmountsSaturated(ownedAmount, storageAmount) < amount) {
                return false;
            }

            long remaining = amount;
            long ownedRemaining = Math.min(remaining, ownedAmount);
            for (InventoryType inventoryType : List.of(InventoryType.BAG, InventoryType.HOTBAR)) {
                if (ownedRemaining <= 0L) {
                    break;
                }
                InventoryModel inventory = state.findInventory(DEFAULT_PROFILE, inventoryType);
                if (inventory == null || !inventory.isEnabled()) {
                    continue;
                }
                long consumed = consumeItemAmountFromInventory(
                    state,
                    inventory,
                    normalizedItemId,
                    ownedRemaining
                );
                ownedRemaining -= consumed;
                remaining -= consumed;
            }

            InventoryModel storage = state.findInventory(DEFAULT_PROFILE, InventoryType.STORAGE);
            if (remaining > 0L && storage != null && storage.isEnabled()) {
                remaining -= consumeItemAmountFromInventory(
                    state,
                    storage,
                    normalizedItemId,
                    remaining
                );
            }
            return remaining <= 0L;
        }
    }

    /**
     * ショップ決済用の通貨をCURRENCY・STORAGEの順で消費します。
     * goldの額面換算は既存のgold決済へ委譲し、このAPIでは指定itemIdの数量を対象にします。
     *
     * @param accountId 対象アカウントID
     * @param itemId 対象通貨アイテムID
     * @param amount 消費数量
     * @return 全量を消費できた場合はtrue
     */
    public boolean consumeCurrencyIncludingStorage(
        @NotNull UUID accountId,
        @NotNull String itemId,
        long amount
    ) {
        if (amount <= 0L) {
            return true;
        }
        PlayerInventoryState state = getState(accountId);
        if (state == null) {
            return false;
        }
        String normalizedItemId = itemId.trim();
        if (normalizedItemId.isBlank()) {
            return false;
        }
        synchronized (state) {
            long currencyAmount = getCurrencyAmount(accountId, normalizedItemId);
            long storageAmount = getItemAmount(state, InventoryType.STORAGE, normalizedItemId);
            if (addAmountsSaturated(currencyAmount, storageAmount) < amount) {
                return false;
            }

            long remaining = amount;
            long currencyConsumption = Math.min(remaining, currencyAmount);
            if (currencyConsumption > 0L) {
                if (!consumeCurrency(accountId, normalizedItemId, currencyConsumption)) {
                    return false;
                }
                remaining -= currencyConsumption;
            }

            InventoryModel storage = state.findInventory(DEFAULT_PROFILE, InventoryType.STORAGE);
            if (remaining > 0L && storage != null && storage.isEnabled()) {
                remaining -= consumeItemAmountFromInventory(
                    state,
                    storage,
                    normalizedItemId,
                    remaining
                );
            }
            return remaining <= 0L;
        }
    }

    /**
     * 指定アカウントの即時保存をアカウント別キューへ登録します。
     * <p>
     * API I/O は保存コーディネーターの非同期 executor 上で実行されます。
     * 呼び出し元で同期待機すると同じ executor 上ではデッドロックし得るため、必要な後続処理は
     * 返却された future へ接続してください。
     *
     * @param accountId 対象アカウント ID
     * @return 保存に成功した場合 {@code true} となる future
     */
    public @NotNull CompletableFuture<Boolean> saveNow(@NotNull UUID accountId) {
        return saveCoordinator.saveNow(accountId);
    }

    public InventoryType resolveInventoryType(@NotNull ItemModel model) {
        return resolveTargetInventoryType(model);
    }

    /**
     * トレード等の容量判定中だけ、指定した通常 inventory entry の予約数量を local state から差し引きます。
     * <p>
     * 呼び出し側は先に {@link #snapshotState(UUID)} を取得し、必ず {@link #restoreState(InventoryStateSnapshot)}
     * で復元してください。BAG/HOTBAR の source entry が全て現在の数量内にある場合だけ反映し、部分送付は
     * stack の残量を維持します。Bukkit 表示や API 保存は行いません。
     *
     * @param astPlayer 判定対象のプレイヤー状態
     * @param reservedAmounts source entry ID ごとの予約送付数量
     * @return 全予約を仮差引できた場合は {@code true}
     */
    public boolean removeOwnedEntryAmountsForCapacityCheck(
        @NotNull AstPlayer astPlayer,
        @NotNull Map<UUID, Long> reservedAmounts
    ) {
        if (reservedAmounts.isEmpty()) {
            return true;
        }
        PlayerInventoryState state = getState(astPlayer.getAccount().getUuid());
        if (state == null) {
            return false;
        }
        Map<UUID, Long> remaining = new HashMap<>();
        for (Map.Entry<UUID, Long> reservation : reservedAmounts.entrySet()) {
            if (reservation.getValue() == null || reservation.getValue() <= 0L) {
                return false;
            }
            remaining.put(reservation.getKey(), reservation.getValue());
        }
        synchronized (state) {
            Map<UUID, List<InventoryEntryModel>> replacements = new LinkedHashMap<>();
            for (InventoryType type : List.of(InventoryType.BAG, InventoryType.HOTBAR)) {
                InventoryModel inventory = state.findInventory(DEFAULT_PROFILE, type);
                if (inventory == null || !inventory.isEnabled()) {
                    continue;
                }
                List<InventoryEntryModel> nextEntries = new ArrayList<>();
                for (InventoryEntryModel entry : state.snapshotEntries(inventory.getInventoryId())) {
                    Long reservedAmount = remaining.remove(entry.getInventoryEntryId());
                    if (reservedAmount == null) {
                        nextEntries.add(entry);
                    } else if (entry.isDeleted() || reservedAmount > entry.getQuantity()) {
                        return false;
                    } else if (reservedAmount < entry.getQuantity()) {
                        nextEntries.add(withQuantity(entry, entry.getQuantity() - reservedAmount, state.getAccountId()));
                    }
                }
                replacements.put(inventory.getInventoryId(), nextEntries);
            }
            if (!remaining.isEmpty()) {
                return false;
            }
            replacements.forEach(state::replaceEntries);
            return true;
        }
    }

    /**
     * 新規獲得アイテムの全量を自動収納先または通常インベントリへ追加できるか判定します。
     *
     * @param astPlayer 獲得先プレイヤー
     * @param model 獲得アイテム
     * @param amount 獲得数量。1未満は1に補正
     * @return 新規獲得先へ全量収納できる場合 true
     */
    public boolean canAddItemToNormalInventory(
        @NotNull AstPlayer astPlayer,
        @NotNull ItemModel model,
        int amount
    ) {
        PlayerInventoryState state = getState(astPlayer.getAccount().getUuid());
        if (state == null) {
            return false;
        }
        int safeAmount = Math.max(1, amount);
        synchronized (state) {
            return canAutoStoreAcquiredOrb(state, model, safeAmount)
                || canAddItemToNormalInventory(state, model, safeAmount, true);
        }
    }

    /**
     * 状態を変更せず、装備対価の消費後に商品が収まるかを判定します。
     */
    public boolean canAddItemAfterEquipmentCosts(
        @NotNull AstPlayer astPlayer, @NotNull ItemModel model, int amount,
        @NotNull Map<String, Integer> costs, boolean includeStorage
    ) {
        PlayerInventoryState state = getState(astPlayer.getAccount().getUuid());
        if (state == null) return false;
        synchronized (state) {
            Set<UUID> consumed = new HashSet<>();
            for (Map.Entry<String, Integer> cost : costs.entrySet()) {
                List<UUID> candidates = spendableEquipmentCostIds(state, cost.getKey(), includeStorage);
                int take = Math.clamp(cost.getValue(), 0, candidates.size());
                consumed.addAll(candidates.subList(0, take));
            }
            int safeAmount = Math.max(1, amount);
            return canAutoStoreAcquiredOrb(state, model, safeAmount)
                || canAddItemToNormalInventory(state, model, safeAmount, false, consumed);
        }
    }

    /** シジル脱着の事前確認結果です。実際の消費と返却は保存 lane で行います。 */
    public enum SigilReturnPreview {
        READY,
        ORB_UNAVAILABLE,
        NO_BAG_CAPACITY
    }

    /**
     * 指定の脱着オーブを1個消費した直後、シジルをBAGへ返せるかを所持状態の変更なしに判定します。
     *
     * @param accountId 対象アカウント
     * @param orbEntryId 通常のオーブ消費順で選ばれた entry
     * @param sigil 返却するシジル
     * @return 現在のスナップショットに対する消費・容量の判定
     */
    public @NotNull SigilReturnPreview previewSigilReturnAfterOrbConsumption(
        @NotNull UUID accountId, @NotNull UUID orbEntryId, @NotNull ItemModel sigil
    ) {
        PlayerInventoryState state = getState(accountId);
        if (state == null) return SigilReturnPreview.ORB_UNAVAILABLE;
        synchronized (state) {
            InventoryEntryModel orb = findOwnedGameEntryForSkillPayment(accountId, orbEntryId);
            if (orb == null || ItemCategory.fromApiValue(orb.getItemCategory()) != ItemCategory.ORB) {
                return SigilReturnPreview.ORB_UNAVAILABLE;
            }
            InventoryModel source = state.findInventoryById(orb.getInventoryId());
            if (source == null || (source.getInventoryType() != InventoryType.BAG
                && source.getInventoryType() != InventoryType.HOTBAR)) {
                return SigilReturnPreview.ORB_UNAVAILABLE;
            }
            var reservations = orbPaymentReservationsByAccount.getOrDefault(accountId, Map.of()).values().stream()
                .filter(reservation -> reservation.stateGeneration() == state).toList();
            if (!hasAvailableEntryPayment(accountId, Map.of(orbEntryId, 1L), reservations)) {
                return SigilReturnPreview.ORB_UNAVAILABLE;
            }
            boolean fits = source.getInventoryType() == InventoryType.BAG && orb.getQuantity() == 1L
                ? canReturnSigilAfterBagRemoval(state, source, orbEntryId, sigil)
                : canAddItemToNormalInventory(state, sigil, 1, false);
            return fits ? SigilReturnPreview.READY : SigilReturnPreview.NO_BAG_CAPACITY;
        }
    }

    /** BAG の詰め直し後に管理範囲に残る entry だけを対象に、空き枠と既存スタックを判定します。 */
    private boolean canReturnSigilAfterBagRemoval(
        PlayerInventoryState state, InventoryModel bag, UUID consumedEntryId, ItemModel sigil
    ) {
        int usableSlots = inventoryCapacity(bag) - reservedManagedBagSlotIndexes(state, bag).size();
        var entries = state.snapshotEntries(bag.getInventoryId()).stream()
            .filter(entry -> !entry.isDeleted() && !entry.getInventoryEntryId().equals(consumedEntryId))
            .sorted(DISPLAYED_ENTRY_SLOT_ORDER)
            .limit(usableSlots)
            .toList();
        int maxStack = Math.max(1, sigil.getMaxStack());
        return entries.size() < usableSlots || entries.stream().anyMatch(entry -> isStackableEntry(entry, sigil, maxStack));
    }

    /**
     * 所有済みアイテムの返却容量を判定します。新規獲得のオーブ自動収納は適用しません。
     *
     * @param astPlayer 返却先プレイヤー
     * @param model 返却アイテム
     * @param amount 返却数量。1未満は1に補正
     * @return カテゴリ標準の通常格納先へ全量返却できる場合 true
     */
    public boolean canReturnItemToNormalInventory(
        @NotNull AstPlayer astPlayer, @NotNull ItemModel model, int amount
    ) {
        PlayerInventoryState state = getState(astPlayer.getAccount().getUuid());
        if (state == null) {
            return false;
        }
        synchronized (state) {
            return canAddItemToNormalInventory(state, model, Math.max(1, amount), true);
        }
    }

    /**
     * 通常インベントリへの追加可否を、呼び出し側が保持する state lock 内で判定します。
     *
     * @param state 対象 state
     * @param model 追加するアイテム
     * @param safeAmount 1 以上に補正済みの追加数
     * @param createMissingInventory 対象インベントリがない場合に作成するか
     * @return 全量追加できる場合は true
     */
    private boolean canAddItemToNormalInventory(
        @NotNull PlayerInventoryState state,
        @NotNull ItemModel model,
        int safeAmount,
        boolean createMissingInventory
    ) {
        return canAddItemToNormalInventory(state, model, safeAmount, createMissingInventory, Set.of());
    }

    private boolean canAddItemToNormalInventory(
        @NotNull PlayerInventoryState state,
        @NotNull ItemModel model,
        int safeAmount,
        boolean createMissingInventory,
        @NotNull Set<UUID> consumedEquipment
    ) {
        InventoryType targetType = resolveTargetInventoryType(model);
        if (targetType == InventoryType.CURRENCY) {
            return true;
        }
        InventoryModel inventory = state.findInventory(DEFAULT_PROFILE, targetType);
        if (inventory == null) {
            if (!createMissingInventory) {
                return canAddItemToEmptyNormalInventory(state, model, safeAmount, targetType);
            }
            inventory = ensureInventory(state, targetType);
        }
        List<InventoryEntryModel> entries = state.snapshotEntries(inventory.getInventoryId());
        if (!consumedEquipment.isEmpty()) {
            entries = entries.stream()
                .filter(entry -> !consumedEquipment.contains(equipmentProtectionInstanceId(entry))).toList();
        }
        Set<Integer> usedSlots = collectUsedSlots(state, inventory, entries);
        ItemCategory category = ItemCategory.fromApiValue(model.getCategory());
        if (category == ItemCategory.EQUIPMENT || category == ItemCategory.PET || category == ItemCategory.PET_EGG) {
            int freeSlots = 0;
            Set<Integer> simulatedUsed = new HashSet<>(usedSlots);
            for (int i = 0; i < safeAmount; i++) {
                Integer freeSlot = findNextFreeSlot(inventory, simulatedUsed);
                if (freeSlot == null) {
                    break;
                }
                simulatedUsed.add(freeSlot);
                freeSlots++;
            }
            return freeSlots >= safeAmount;
        }

        int maxStack = Math.max(1, model.getMaxStack());
        int capacityLimit = inventoryCapacity(inventory);
        long capacity = entries.stream()
            .filter(entry -> !entry.isDeleted())
            .filter(entry -> isManagedNormalInventoryEntry(entry, capacityLimit))
            .filter(entry -> isStackableEntry(entry, model, maxStack))
            .mapToLong(entry -> Math.max(0L, maxStack - entry.getQuantity()))
            .sum();
        Set<Integer> simulatedUsed = new HashSet<>(usedSlots);
        while (capacity < safeAmount) {
            Integer freeSlot = findNextFreeSlot(inventory, simulatedUsed);
            if (freeSlot == null) {
                break;
            }
            simulatedUsed.add(freeSlot);
            capacity += maxStack;
        }
        return capacity >= safeAmount;
    }

    /** 未作成の BAG を仮定した通常アイテムの容量判定です。state や API を変更しません。 */
    private boolean canAddItemToEmptyNormalInventory(
        @NotNull PlayerInventoryState state,
        @NotNull ItemModel model,
        int safeAmount,
        @NotNull InventoryType targetType
    ) {
        if (targetType != InventoryType.BAG) {
            return false;
        }
        int bagCapacity = state.getBagSlotCapacity();
        ItemCategory category = ItemCategory.fromApiValue(model.getCategory());
        if (category == ItemCategory.EQUIPMENT || category == ItemCategory.PET || category == ItemCategory.PET_EGG) {
            return bagCapacity >= safeAmount;
        }
        long capacity = (long) bagCapacity * Math.max(1, model.getMaxStack());
        return capacity >= safeAmount;
    }

    private long getItemAmount(
        @NotNull PlayerInventoryState state,
        @NotNull InventoryType inventoryType,
        @NotNull String itemId
    ) {
        InventoryModel inventory = state.findInventory(DEFAULT_PROFILE, inventoryType);
        if (inventory == null || !inventory.isEnabled()) {
            return 0L;
        }
        long totalAmount = 0L;
        for (InventoryEntryModel entry : state.snapshotEntries(inventory.getInventoryId())) {
            if (entry.isDeleted()
                || !isNormalItemEntry(entry)
                || !entry.getItemId().equalsIgnoreCase(itemId)) {
                continue;
            }
            totalAmount = addAmountsSaturated(totalAmount, entry.getQuantity());
        }
        return totalAmount;
    }

    private long addAmountsSaturated(long first, long second) {
        long safeFirst = Math.max(0L, first);
        long safeSecond = Math.max(0L, second);
        return safeFirst > Long.MAX_VALUE - safeSecond
            ? Long.MAX_VALUE
            : safeFirst + safeSecond;
    }

    // ---------------------------------------------------------------
    // Loadouts
    // ---------------------------------------------------------------

    /** 所持品を含む進行プリセットの更新結果です。 */
    public enum ProgressionPresetInventoryResult { APPLIED, UNAVAILABLE, INVALID, BAG_FULL }

    /**
     * 配置と個体を準備してから、バッグ・ホットバー・装備枠と進行度を同じ保存ロック内で更新します。
     * @param player 対象のオンラインプレイヤー
     * @param gear プリセット枠名から使用する装備への対応
     * @param hotbarHoldings ホットバーの追加所持品
     * @param bagHoldings バッグの所持品
     * @param applyProgress 検証済みの進行度を反映する処理。失敗時は呼出元が進行度を復元します
     * @return 所持品と進行度の更新結果
     */
    public ProgressionPresetInventoryResult applyProgressionPresetEquipment(
        @NotNull AstPlayer player, @NotNull Map<String, ProgressionPresetGear> gear,
        @NotNull List<Holding> hotbarHoldings, @NotNull List<Holding> bagHoldings, @NotNull Runnable applyProgress
    ) {
        UUID accountId = player.getAccount().getUuid();
        PlayerInventoryState state = getState(accountId);
        if (state == null) return ProgressionPresetInventoryResult.UNAVAILABLE;
        InventoryModel bag = state.findInventory(DEFAULT_PROFILE, InventoryType.BAG);
        InventoryModel hotbar = state.findInventory(DEFAULT_PROFILE, InventoryType.HOTBAR);
        if (bag == null || !bag.isEnabled() || bag.isDeleted()
            || hotbar == null || !hotbar.isEnabled() || hotbar.isDeleted()) {
            return ProgressionPresetInventoryResult.UNAVAILABLE;
        }

        List<InventoryEntryModel> oldEntries = Stream.concat(
                state.snapshotEntries(bag.getInventoryId()).stream(), state.snapshotEntries(hotbar.getInventoryId()).stream())
            .filter(entry -> !entry.isDeleted()).toList();
        if (!reservedBagSlotIndexes(state, bag).isEmpty() || oldEntries.stream().anyMatch(entry ->
            reservedQuantity(accountId, entry.getInventoryEntryId()) > 0
                || reservedEntryAmount(accountId, entry.getInventoryEntryId()) > 0)) {
            return ProgressionPresetInventoryResult.UNAVAILABLE;
        }
        List<InventoryEntryModel> pets = oldEntries.stream().filter(entry -> {
            var type = InventoryInstanceType.fromCode(entry.getInstanceType());
            return entry.getInstanceId() != null && (type == InventoryInstanceType.PET || type == InventoryInstanceType.PET_EGG);
        }).toList();
        Map<String, ItemModel> models = new HashMap<>();
        Map<String, ProgressionPresetHoldingPlan.StackRule> rules = new HashMap<>();
        for (Holding holding : Stream.concat(hotbarHoldings.stream(), bagHoldings.stream()).toList()) {
            String reference = holding.item();
            if (models.containsKey(reference)) continue;
            if (!reference.startsWith("item:")) return ProgressionPresetInventoryResult.INVALID;
            ItemModel item = itemService.findLoadedById(reference.substring("item:".length()));
            if (item == null) return ProgressionPresetInventoryResult.INVALID;
            ItemCategory category = ItemCategory.fromApiValue(item.getCategory());
            if (category == ItemCategory.CURRENCY || category == ItemCategory.PET || category == ItemCategory.PET_EGG
                || category == ItemCategory.UNKNOWN || category == ItemCategory.EQUIPMENT && item.getEquipment() == null) {
                return ProgressionPresetInventoryResult.INVALID;
            }
            models.put(reference, item);
            rules.put(reference, new ProgressionPresetHoldingPlan.StackRule(
                Math.max(1, item.getMaxStack()), category == ItemCategory.EQUIPMENT));
        }
        var plan = ProgressionPresetHoldingPlan.plan(hotbarHoldings, bagHoldings, rules, state.getBagSlotCapacity(), pets.size());
        switch (plan.status()) {
            case INVALID -> { return ProgressionPresetInventoryResult.INVALID; }
            case BAG_FULL -> { return ProgressionPresetInventoryResult.BAG_FULL; }
            case READY -> { }
        }

        Runnable rollback = state.captureProgressionPresetRollback();
        List<UUID> created = new ArrayList<>();
        boolean applied = false;
        try {
            if (state.findActiveLoadout(DEFAULT_PROFILE) == null) syncCurrentEquipmentState(player);
            EquipmentLoadoutModel loadout = state.findActiveLoadout(DEFAULT_PROFILE);
            if (loadout == null) return ProgressionPresetInventoryResult.UNAVAILABLE;

            Map<String, ProgressionPresetLoadoutSlot> loadoutSlots = progressionPresetLoadoutSlots();
            Map<String, InventoryEntryModel> equipped = new LinkedHashMap<>();
            InventoryEntryModel mainHand = findHotbarEntryBySlot(state, HotbarLayout.DB_SLOT_START);
            if (mainHand != null) equipped.put("MAIN_HAND", mainHand);
            for (var target : loadoutSlots.entrySet()) {
                loadout.getSlots().stream()
                    .filter(slot -> !slot.isDeleted() && slot.getSlotIndex() == target.getValue().slotIndex()
                        && target.getValue().slotType().equalsIgnoreCase(slot.getSlotType()))
                    .findFirst()
                    .ifPresent(slot -> equipped.put(target.getKey(), toInventoryEntry(slot)));
            }
            Set<UUID> retainedElsewhere = progressionPresetEquipmentOutsideHoldings(state, bag, hotbar);
            equipped.values().removeIf(entry -> retainedElsewhere.contains(entry.getInstanceId()));
            var ownedEquipment = oldEntries.stream().filter(entry -> {
                UUID id = equipmentProtectionInstanceId(entry);
                return id != null && !retainedElsewhere.contains(id);
            }).toList();
            Map<String, InventoryEntryModel> reused = ProgressionPresetEquipmentMatcher.reuse(
                equipped, gear.keySet(), (slot, entry) -> matchesProgressionPresetGear(entry, gear.get(slot)),
                InventoryEntryModel::getInstanceId);
            Set<UUID> claimed = reused.values().stream()
                .map(InventoryEntryModel::getInstanceId).collect(Collectors.toCollection(HashSet::new));

            Map<String, UUID> instanceIds = new LinkedHashMap<>();
            for (var target : gear.entrySet()) {
                var desired = target.getValue();
                InventoryEntryModel existing = reused.get(target.getKey());
                if (existing == null) existing = claimProgressionPresetEquipment(ownedEquipment, desired, claimed);
                UUID id = progressionPresetInstanceId(accountId, desired, existing, created);
                if (id == null) return ProgressionPresetInventoryResult.UNAVAILABLE;
                instanceIds.put(target.getKey(), id);
            }
            UUID weaponId = instanceIds.get("MAIN_HAND");
            var weapon = gear.get("MAIN_HAND").model();
            List<InventoryEntryModel> hotbarEntries = new ArrayList<>();
            hotbarEntries.add(mainHand != null && weaponId.equals(mainHand.getInstanceId())
                ? mainHand : newEntry(hotbar.getInventoryId(), HotbarLayout.DB_SLOT_START, weapon.getCategory(),
                    weapon.getId(), InventoryInstanceType.EQUIPMENT.getCode(), weaponId, 1L, null, accountId));
            List<InventoryEntryModel> bagEntries = new ArrayList<>();
            if (!createProgressionPresetHoldings(hotbar, plan.hotbar(), models, ownedEquipment, claimed, created, hotbarEntries)
                || !createProgressionPresetHoldings(bag, plan.bag(), models, ownedEquipment, claimed, created, bagEntries)) {
                return ProgressionPresetInventoryResult.UNAVAILABLE;
            }
            for (int index = 0; index < pets.size(); index++) {
                var pet = pets.get(index);
                int slot = plan.petSlots().get(index);
                bagEntries.add(bag.getInventoryId().equals(pet.getInventoryId()) && Objects.equals(pet.getSlotIndex(), slot)
                    ? pet : copyEntryWithSlot(pet, bag.getInventoryId(), slot, accountId));
            }

            Set<UUID> discarded = ownedEquipment.stream().map(InventoryEntryModel::getInstanceId)
                .collect(Collectors.toCollection(HashSet::new));
            loadout.getSlots().stream().filter(slot -> !slot.isDeleted()).map(EquipmentLoadoutSlotModel::getEquipmentInstanceId)
                .filter(Objects::nonNull).forEach(discarded::add);
            InventoryModel legacyEquip = state.findInventory(DEFAULT_PROFILE, InventoryType.EQUIP_SLOT);
            if (legacyEquip != null) {
                // 旧装備欄の装備はロードアウトへ移行済み。ペットなど装備以外の枠は保持します。
                var legacyEntries = state.snapshotEntries(legacyEquip.getInventoryId());
                var remaining = legacyEntries.stream().filter(entry -> {
                    UUID id = equipmentProtectionInstanceId(entry);
                    if (id == null || entry.isDeleted()) return true;
                    discarded.add(id);
                    return false;
                }).toList();
                if (remaining.size() != legacyEntries.size()) state.replaceEntries(legacyEquip.getInventoryId(), remaining);
            }
            discarded.removeAll(claimed);
            discarded.removeAll(retainedElsewhere);

            state.replaceEntries(bag.getInventoryId(), bagEntries);
            state.replaceEntries(hotbar.getInventoryId(), hotbarEntries);
            state.discardUnavailableEquipmentInstances(discarded);
            for (var target : loadoutSlots.entrySet()) {
                state.upsertActiveLoadoutSlot(DEFAULT_PROFILE, target.getValue().slotType(), target.getValue().slotIndex(),
                    instanceIds.get(target.getKey()), accountId);
            }
            for (var oldSlot : loadout.getSlots()) {
                var slot = new ProgressionPresetLoadoutSlot(oldSlot.getSlotType().toUpperCase(Locale.ROOT), oldSlot.getSlotIndex());
                if (!oldSlot.isDeleted() && !loadoutSlots.containsValue(slot)) {
                    state.upsertActiveLoadoutSlot(DEFAULT_PROFILE, slot.slotType(), slot.slotIndex(), null, accountId);
                }
            }
            state.setSelectedHotbarSlot(null);
            applyProgress.run();
            discarded.forEach(id -> itemService.evictEquipmentInstanceFromCache(id.toString()));
            state.queueInstanceDeletions(discarded, Set.of());
            applied = true;
            return ProgressionPresetInventoryResult.APPLIED;
        } finally {
            if (!applied) {
                rollback.run();
                created.forEach(id -> itemService.evictEquipmentInstanceFromCache(id.toString()));
            }
        }
    }

    /** 置き換え対象の外にある個体は移動・破棄しません。 */
    private Set<UUID> progressionPresetEquipmentOutsideHoldings(
        PlayerInventoryState state, InventoryModel bag, InventoryModel hotbar
    ) {
        return state.snapshotInventories().stream()
            .filter(inventory -> !inventory.getInventoryId().equals(bag.getInventoryId())
                && !inventory.getInventoryId().equals(hotbar.getInventoryId())
                && !(inventory.getInventoryType() == InventoryType.EQUIP_SLOT
                    && DEFAULT_PROFILE.getCode().equalsIgnoreCase(inventory.getInventoryProfile())))
            .flatMap(inventory -> state.snapshotEntries(inventory.getInventoryId()).stream())
            .map(InventoryService::equipmentProtectionInstanceId).filter(Objects::nonNull)
            .collect(Collectors.toSet());
    }

    private @Nullable InventoryEntryModel claimProgressionPresetEquipment(
        List<InventoryEntryModel> candidates, ProgressionPresetGear gear, Set<UUID> claimed
    ) {
        for (InventoryEntryModel entry : candidates) {
            if (!claimed.contains(entry.getInstanceId()) && matchesProgressionPresetGear(entry, gear)) {
                claimed.add(entry.getInstanceId());
                return entry;
            }
        }
        return null;
    }

    private @Nullable UUID progressionPresetInstanceId(
        UUID accountId, ProgressionPresetGear gear, @Nullable InventoryEntryModel reused, List<UUID> created
    ) {
        if (reused != null) return reused.getInstanceId();
        UUID id = createEquipmentInstanceId(gear.model(), accountId, gear.enhanceLevel(), gear.enchants());
        if (id != null) created.add(id);
        return id;
    }

    private boolean createProgressionPresetHoldings(
        InventoryModel inventory, List<ProgressionPresetHoldingPlan.Placement> placements,
        Map<String, ItemModel> models, List<InventoryEntryModel> candidates,
        Set<UUID> claimed, List<UUID> created, List<InventoryEntryModel> entries
    ) {
        UUID accountId = inventory.getAccountId();
        for (var placement : placements) {
            ItemModel model = models.get(placement.item());
            if (ItemCategory.fromApiValue(model.getCategory()) == ItemCategory.EQUIPMENT) {
                var desired = new ProgressionPresetGear(model, 0, List.of());
                InventoryEntryModel reused = claimProgressionPresetEquipment(candidates, desired, claimed);
                UUID id = progressionPresetInstanceId(accountId, desired, reused, created);
                if (id == null) return false;
                entries.add(reused != null && inventory.getInventoryId().equals(reused.getInventoryId())
                    && Objects.equals(reused.getSlotIndex(), placement.slot()) ? reused
                    : newEntry(inventory.getInventoryId(), placement.slot(), model.getCategory(), model.getId(),
                        InventoryInstanceType.EQUIPMENT.getCode(), id, 1L, null, accountId));
            } else {
                entries.add(newEntry(inventory.getInventoryId(), placement.slot(), model.getCategory(),
                    model.getId(), null, null, placement.amount(), null, accountId));
            }
        }
        return true;
    }

    private record ProgressionPresetLoadoutSlot(String slotType, int slotIndex) { }

    /** プリセット枠をアクティブな装備ロードアウトの保存枠へ対応付けます。 */
    private static Map<String, ProgressionPresetLoadoutSlot> progressionPresetLoadoutSlots() {
        Map<String, ProgressionPresetLoadoutSlot> slots = new LinkedHashMap<>();
        slots.put("OFF_HAND", new ProgressionPresetLoadoutSlot(SLOT_TYPE_ACCESSORY, 0));
        slots.put("HEAD", new ProgressionPresetLoadoutSlot(SLOT_TYPE_HEAD, 0));
        slots.put("CHEST", new ProgressionPresetLoadoutSlot(SLOT_TYPE_CHEST, 0));
        slots.put("LEGS", new ProgressionPresetLoadoutSlot(SLOT_TYPE_LEGS, 0));
        slots.put("FEET", new ProgressionPresetLoadoutSlot(SLOT_TYPE_FEET, 0));
        slots.put("SKILLBOOK", new ProgressionPresetLoadoutSlot(SLOT_TYPE_SKILLBOOK, 0));
        for (AccessorySlotType type : AccessorySlotType.values()) {
            if (type.isAccessory()) {
                slots.put(type.name(), new ProgressionPresetLoadoutSlot(SLOT_TYPE_ACCESSORY, type.getSlotIndex() - 1));
            }
        }
        return slots;
    }

    /** 検証済みの装備マスター、初期強化値、付与効果です。 */
    public record ProgressionPresetGear(@NotNull ItemModel model, int enhanceLevel,
                                       @NotNull List<PresetEquipmentEnchant> enchants) { }

    /** 個体や付与効果を変更せず、指定された構成を再利用できるか判定します。 */
    private boolean matchesProgressionPresetGear(
        @NotNull InventoryEntryModel entry, @Nullable ProgressionPresetGear gear
    ) {
        if (gear == null || entry.getInstanceId() == null
            || !InventoryInstanceType.EQUIPMENT.getCode().equals(entry.getInstanceType())) return false;
        var instance = itemService.findLoadedEquipmentInstanceById(entry.getInstanceId().toString());
        return instance != null && instance.getItemId().equalsIgnoreCase(gear.model().getId())
            && instance.getDurabilityValue() == instance.getDurabilityMax()
            && instance.getEnhanceLevel() == gear.enhanceLevel() && instance.getTranscendenceRank() == 0
            && instance.getRunes().isEmpty()
            && PresetEquipmentEnchant.matchesAll(gear.enchants(), instance.getEnchants());
    }

    /**
     * プリセットの確定済み装備とホットバーをメインスレッドで再描画します。
     * @param player 対象プレイヤー
     */
    public void refreshProgressionPresetEquipment(@NotNull AstPlayer player) {
        PlayerInventory inventory = player.getBukkit().getInventory();
        inventory.setHeldItemSlot(HotbarLayout.BUKKIT_SLOT_START);
        for (EquipmentType type : List.of(EquipmentType.HEAD, EquipmentType.CHEST,
                EquipmentType.LEGS, EquipmentType.FEET, EquipmentType.OFF_HAND)) {
            type.applyTo(inventory, null);
        }
        applyActiveEquipmentLoadoutToGui(player);
        refreshManagedInventoryUi(player);
        saveEquipSlotSnapshot(player);
    }

    /**
     * バッグ、ホットバー、装備中の保護対象を個体単位の表示用アイテムとして返します。
     *
     * @param astPlayer 所持品を表示する通常プレイヤー
     * @return ロード済みで選択可能な装備の一覧
     */
    public @NotNull List<ItemStack> snapshotEquipmentProtectionItems(@NotNull AstPlayer astPlayer) {
        PlayerInventoryState state = getEquipmentProtectionState(astPlayer);
        if (state == null) {
            return List.of();
        }
        synchronized (state) {
            return equipmentProtectionEntries(state).values().stream()
                .map(entry -> itemStackResolver.resolve(entry, state.getAccountId()))
                .filter(Objects::nonNull)
                .toList();
        }
    }

    /**
     * 選択した装備が現在も操作可能か確認し、現在の保護状態を返します。
     *
     * @param astPlayer 所有者
     * @param equipmentInstanceId 対象装備の個体ID
     * @return 保護状態。未ロード、予約中、または選択可能な所有装備でなければ null
     */
    public @Nullable Boolean getEquipmentProtection(
        @NotNull AstPlayer astPlayer,
        @NotNull String equipmentInstanceId
    ) {
        PlayerInventoryState state = getEquipmentProtectionState(astPlayer);
        UUID instanceId = parseUuidOrNull(equipmentInstanceId);
        if (state == null || instanceId == null) {
            return null;
        }
        synchronized (state) {
            if (!equipmentProtectionEntries(state).containsKey(instanceId)) {
                return null;
            }
            EquipmentInstance instance = itemService.findLoadedEquipmentInstanceById(instanceId.toString());
            return instance != null && state.getAccountId().toString().equalsIgnoreCase(instance.getAccountId())
                ? instance.isProtected() : null;
        }
    }

    /**
     * メインスレッドで現在の所有装備を検証して保護設定を反映し、保存を非同期キューに登録します。
     *
     * @param astPlayer 操作する所有者
     * @param equipmentInstanceId 対象装備の個体ID
     * @param protectedItem 設定する保護状態
     * @return 設定を受理した場合 true
     */
    public boolean setEquipmentProtected(
        @NotNull AstPlayer astPlayer,
        @NotNull String equipmentInstanceId,
        boolean protectedItem
    ) {
        PlayerInventoryState state = getEquipmentProtectionState(astPlayer);
        UUID instanceId = parseUuidOrNull(equipmentInstanceId);
        if (state == null || instanceId == null) {
            return false;
        }
        UUID accountId = state.getAccountId();
        EquipmentInstance updated;
        try {
            synchronized (state) {
                updated = saveCoordinator.executeLocalMutation(accountId, () -> {
                    if (getState(accountId) != state || !equipmentProtectionEntries(state).containsKey(instanceId)) {
                        return null;
                    }
                    return itemService.setLoadedEquipmentProtection(accountId, instanceId.toString(), protectedItem);
                });
            }
        } catch (InventorySaveCoordinator.ExternalOperationPendingException ignored) {
            return false;
        }
        if (updated == null) {
            return false;
        }
        saveNow(accountId);
        refreshEquipmentInstanceDisplay(astPlayer, updated);
        return true;
    }

    /** 操作するプレイヤーが現在の通常プレイ用アカウントを保持している場合だけ state を返します。 */
    private @Nullable PlayerInventoryState getEquipmentProtectionState(@NotNull AstPlayer astPlayer) {
        return AccountModeGuard.isGameplayPlayer(astPlayer) && AstPlayerCache.get(astPlayer.getBukkit()) == astPlayer
            ? getState(astPlayer.getAccount().getUuid()) : null;
    }

    /** 通常インベントリとアクティブな装備枠から、予約されていない個体を重複なく集めます。 */
    private @NotNull Map<UUID, InventoryEntryModel> equipmentProtectionEntries(@NotNull PlayerInventoryState state) {
        Map<UUID, InventoryEntryModel> equipment = new LinkedHashMap<>();
        EquipmentLoadoutModel loadout = state.findActiveLoadout(DEFAULT_PROFILE);
        boolean usesLoadout = loadout != null && !loadout.getSlots().isEmpty();
        List<InventoryType> sources = usesLoadout
            ? List.of(InventoryType.BAG, InventoryType.HOTBAR)
            : List.of(InventoryType.BAG, InventoryType.HOTBAR, InventoryType.EQUIP_SLOT);
        for (InventoryType type : sources) {
            InventoryModel inventory = state.findInventory(DEFAULT_PROFILE, type);
            if (inventory == null || !inventory.isEnabled() || inventory.isDeleted()) {
                continue;
            }
            for (InventoryEntryModel entry : state.snapshotEntries(inventory.getInventoryId())) {
                UUID instanceId = equipmentProtectionInstanceId(entry);
                if (instanceId != null && !entry.isDeleted() && entry.getQuantity() > 0
                    && reservedQuantity(state.getAccountId(), entry.getInventoryEntryId()) == 0) {
                    equipment.putIfAbsent(instanceId, entry);
                }
            }
        }
        if (usesLoadout) {
            for (EquipmentLoadoutSlotModel slot : loadout.getSlots()) {
                if (!slot.isDeleted() && slot.getEquipmentInstanceId() != null) {
                    equipment.putIfAbsent(slot.getEquipmentInstanceId(), toInventoryEntry(slot));
                }
            }
        }
        return equipment;
    }

    /** 通常品やペットの識別子と区別して、装備の個体IDを取得します。 */
    private static @Nullable UUID equipmentProtectionInstanceId(@Nullable InventoryEntryModel entry) {
        return entry != null && InventoryInstanceType.EQUIPMENT.getCode().equalsIgnoreCase(entry.getInstanceType())
            ? entry.getInstanceId() : null;
    }

    /**
     * 破棄・移管対象の装備個体が保護されているか判定します。
     *
     * @param equipmentInstanceId 装備の個体ID。通常品は null
     * @return 保護中、または装備の保存状態を確認できない場合は true
     */
    public boolean isEquipmentProtected(@Nullable String equipmentInstanceId) {
        if (equipmentInstanceId == null) {
            return false;
        }
        EquipmentInstance instance = itemService.findLoadedEquipmentInstanceById(equipmentInstanceId);
        return instance == null || instance.isProtected() || !instance.getNexusRegisteredBooks().isEmpty();
    }

    /**
     * 破棄・移管候補に保持された装備の最新の保護状態を確認します。
     *
     * @param item 装備IDを持つ表示アイテム、または通常品
     * @return 保護中、または装備の保存状態を確認できない場合は true
     */
    public boolean isEquipmentProtected(@Nullable ItemStack item) {
        return item != null && isEquipmentProtected(ItemStackFactory.getEquipmentInstanceId(item));
    }

    /**
     * Bukkit の表示スロットに対応する所有エントリから装備の保護状態を確認します。
     *
     * @param astPlayer 対象プレイヤー
     * @param bukkitSlot バッグまたはホットバーの Bukkit スロット番号
     * @return 保護中、または装備の保存状態を確認できない場合は true
     */
    public boolean isOwnedEquipmentProtected(@NotNull AstPlayer astPlayer, int bukkitSlot) {
        UUID instanceId = equipmentProtectionInstanceId(getOwnedEntryAtBukkitSlot(astPlayer, bukkitSlot));
        return instanceId != null && isEquipmentProtected(instanceId.toString());
    }

    /**
     * ゴミ箱・売却の投入で、保護判定と所有エントリの取り出しを同じ state lock 内で行います。
     *
     * @param astPlayer 操作する所有者
     * @param bukkitSlot バッグまたはホットバーの Bukkit スロット番号
     * @param amount 取り出す数量
     * @param matchAllOwned 通常品の同種スタックも対象にする場合 true
     * @return 取り出したアイテム。保護中または取り出し不可の場合は null
     */
    public @Nullable ItemStack takeUnprotectedOwnedItemAmount(
        @NotNull AstPlayer astPlayer,
        int bukkitSlot,
        int amount,
        boolean matchAllOwned
    ) {
        PlayerInventoryState state = getEquipmentProtectionState(astPlayer);
        if (state == null) {
            return null;
        }
        synchronized (state) {
            if (isOwnedEquipmentProtected(astPlayer, bukkitSlot)) {
                return null;
            }
            return matchAllOwned
                ? takeOwnedMatchingItemAmount(astPlayer, bukkitSlot, amount)
                : takeOwnedItemAmount(astPlayer, bukkitSlot, amount);
        }
    }

    public List<EquipmentLoadoutModel> getEquipmentLoadouts(@NotNull UUID accountId) {
        PlayerInventoryState state = getState(accountId);
        return state == null ? List.of() : state.snapshotLoadouts(DEFAULT_PROFILE);
    }

    public @Nullable EquipmentLoadoutModel getActiveEquipmentLoadout(@NotNull UUID accountId) {
        PlayerInventoryState state = getState(accountId);
        return state == null ? null : state.findActiveLoadout(DEFAULT_PROFILE);
    }

    public @Nullable EquipmentLoadoutModel ensureActiveEquipmentLoadout(@NotNull UUID accountId) {
        PlayerInventoryState state = getState(accountId);
        if (state == null) {
            return null;
        }
        synchronized (state) {
            EquipmentLoadoutModel active = state.findActiveLoadout(DEFAULT_PROFILE);
            if (active != null) {
                return active;
            }
            List<EquipmentLoadoutModel> existing = state.snapshotLoadouts(DEFAULT_PROFILE).stream()
                .filter(loadout -> !loadout.isDeleted())
                .sorted(Comparator.comparingInt(EquipmentLoadoutModel::getSortOrder)
                    .thenComparing(EquipmentLoadoutModel::getEquipmentLoadoutId))
                .toList();
            if (!existing.isEmpty()) {
                EquipmentLoadoutModel selected = existing.getFirst();
                EquipmentLoadoutModel activated = withLoadoutActive(selected, true, accountId);
                state.putLoadout(activated);
                for (int index = 1; index < existing.size(); index++) {
                    EquipmentLoadoutModel other = existing.get(index);
                    if (other.isActive()) state.putLoadout(withLoadoutActive(other, false, accountId));
                }
                state.markDirty();
                return activated;
            }
            LocalDateTime now = LocalDateTime.now();
            EquipmentLoadoutModel created = new EquipmentLoadoutModel(
                stableStateId("loadout", accountId, DEFAULT_PROFILE.getCode(), DEFAULT_LOADOUT_NAME),
                accountId,
                DEFAULT_PROFILE.getCode(),
                DEFAULT_LOADOUT_NAME,
                0,
                true,
                null,
                List.of(),
                now,
                now,
                accountId,
                accountId,
                false
            );
            state.putLoadout(created);
            state.markDirty();
            return created;
        }
    }

    private static @NotNull EquipmentLoadoutModel withLoadoutActive(
        @NotNull EquipmentLoadoutModel loadout,
        boolean active,
        @NotNull UUID updatedBy
    ) {
        return new EquipmentLoadoutModel(
            loadout.getEquipmentLoadoutId(), loadout.getAccountId(), loadout.getLoadoutProfile(),
            loadout.getLoadoutName(), loadout.getSortOrder(), active, loadout.getMetadataJson(),
            loadout.getSlots(), loadout.getCreatedAt(), loadout.getUpdatedAt(), loadout.getCreatedBy(),
            updatedBy, loadout.isDeleted()
        );
    }

    private static @NotNull UUID stableStateId(
        @NotNull String kind,
        @NotNull UUID accountId,
        @NotNull String profile,
        @NotNull String name
    ) {
        String identity = "astralrecord:" + kind + ":v1:" + accountId + ":"
            + profile.toUpperCase(Locale.ROOT) + ":" + name.toUpperCase(Locale.ROOT);
        return UUID.nameUUIDFromBytes(identity.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * 現在の装備状態を業務ロジック向けのアイテム参照一覧として返します。
     * <p>
     * 防具・アクセサリはアクティブ loadout を正本として解決し、主武器は現在選択中の
     * HOTBAR スロットから補完します。Bukkit の見た目 ItemStack を直接走査せず、
     * state / loadout ベースでステータス系ロジックから利用する想定です。
     *
     * @param astPlayer 対象プレイヤー
     * @return 現在装備中として扱うアイテム参照一覧
     */
    public @NotNull List<ItemReference> getEquippedItemReferences(@NotNull AstPlayer astPlayer) {
        PlayerInventoryState state = getState(astPlayer.getAccount().getUuid());
        if (state == null) {
            return List.of();
        }

        List<ItemReference> references = new ArrayList<>();
        EquipmentLoadoutModel loadout = getActiveEquipmentLoadout(astPlayer.getAccount().getUuid());
        if (loadout != null) {
            for (EquipmentLoadoutSlotModel slot : loadout.getSlots()) {
                if (slot.isDeleted()) {
                    continue;
                }
                ItemReference reference = resolveItemReference(toInventoryEntry(slot));
                if (reference != null) {
                    references.add(reference);
                }
            }
        }

        InventoryEntryModel mainHandEntry = findHotbarEntryBySlot(
            state,
            HotbarLayout.toDbSlot(astPlayer.getBukkit().getInventory().getHeldItemSlot())
        );
        ItemReference mainHandReference = mainHandEntry == null ? null : resolveItemReference(mainHandEntry);
        if (mainHandReference != null) {
            references.add(mainHandReference);
        }
        return references;
    }

    /**
     * 通常プレイモードで、指定した手に対応する HOTBAR 正本 entry を返します。
     * 管理者インベントリの選択スロットから通常プレイ用の entry を参照しません。
     *
     * @param astPlayer 対象プレイヤー
     * @param hand 主手またはオフハンド
     * @return 正本 entry。通常プレイモードでない場合や未設定時は null
     */
    public @Nullable InventoryEntryModel getHotbarEntryInHand(
        @NotNull AstPlayer astPlayer,
        @NotNull EquipmentSlot hand
    ) {
        if (!AccountModeGuard.isGameplayPlayer(astPlayer)) {
            return null;
        }
        PlayerInventoryState state = getState(astPlayer.getAccount().getUuid());
        if (state == null) {
            return null;
        }
        return findHotbarEntryBySlot(state, toHotbarDbSlot(astPlayer, hand));
    }

    /**
     * 通常プレイモードで、指定した手に対応する HOTBAR 正本の参照情報を返します。
     *
     * @param astPlayer 対象プレイヤー
     * @param hand 主手またはオフハンド
     * @return 参照情報。通常プレイモードでない場合や未設定時は null
     */
    public @Nullable ItemReference getItemReferenceInHand(
        @NotNull AstPlayer astPlayer,
        @NotNull EquipmentSlot hand
    ) {
        return resolveItemReference(getHotbarEntryInHand(astPlayer, hand));
    }

    /**
     * 主手またはオフハンドの equipment entry metadata を、現在の個体・metadata と一致する場合だけ更新します。
     * <p>
     * metadata 全体の一致を条件にするため、同じ装備個体の持ち替え・移動後に古い入力が状態を上書きしません。
     * state 更新は通常の autosave 対象です。
     *
     * @param astPlayer 対象プレイヤー
     * @param hand 対象の手
     * @param expectedEquipmentInstanceId 期待する equipment instance ID
     * @param expectedMetadataJson 期待する metadata
     * @param updatedMetadataJson 保存する metadata
     * @return 現在の entry を更新できた場合は true
     */
    public boolean updateHotbarEquipmentMetadata(
        @NotNull AstPlayer astPlayer,
        @NotNull EquipmentSlot hand,
        @NotNull String expectedEquipmentInstanceId,
        @Nullable String expectedMetadataJson,
        @Nullable String updatedMetadataJson
    ) {
        PlayerInventoryState state = getState(astPlayer.getAccount().getUuid());
        if (state == null) {
            return false;
        }
        synchronized (state) {
            InventoryEntryModel entry = findHotbarEntryBySlot(state, toHotbarDbSlot(astPlayer, hand));
            if (!matchesEquipmentMetadata(entry, expectedEquipmentInstanceId, expectedMetadataJson)) {
                return false;
            }
            replaceEntryMetadata(state, entry, updatedMetadataJson);
            return true;
        }
    }

    /**
     * 通常素材の消費と、手持ち equipment entry metadata の更新を同じ state lock で確定します。
     * <p>
     * 素材不足・個体の持ち替え・metadata 競合のいずれでも state は変更しません。
     *
     * @param astPlayer 対象プレイヤー
     * @param hand 対象の手
     * @param expectedEquipmentInstanceId 期待する equipment instance ID
     * @param expectedMetadataJson 期待する metadata
     * @param updatedMetadataJson 保存する metadata
     * @param consumedItemId 消費する通常アイテム ID
     * @param amount 消費数
     * @return 素材と metadata の両方を更新できた場合は true
     */
    public boolean consumeNormalItemAndUpdateHotbarEquipmentMetadata(
        @NotNull AstPlayer astPlayer,
        @NotNull EquipmentSlot hand,
        @NotNull String expectedEquipmentInstanceId,
        @Nullable String expectedMetadataJson,
        @Nullable String updatedMetadataJson,
        @NotNull String consumedItemId,
        long amount
    ) {
        if (amount <= 0L) {
            return updateHotbarEquipmentMetadata(
                astPlayer,
                hand,
                expectedEquipmentInstanceId,
                expectedMetadataJson,
                updatedMetadataJson
            );
        }
        UUID accountId = astPlayer.getAccount().getUuid();
        PlayerInventoryState state = getState(accountId);
        if (state == null) {
            return false;
        }
        synchronized (state) {
            InventoryEntryModel entry = findHotbarEntryBySlot(state, toHotbarDbSlot(astPlayer, hand));
            if (!matchesEquipmentMetadata(entry, expectedEquipmentInstanceId, expectedMetadataJson)
                || !hasUnreservedNormalItem(accountId, consumedItemId, amount)) {
                return false;
            }
            if (!consumeNormalItem(accountId, consumedItemId, amount)) {
                return false;
            }
            replaceEntryMetadata(state, entry, updatedMetadataJson);
            return true;
        }
    }

    /**
     * 通常プレイモードで、指定した手に対応する HOTBAR 正本のアイテムモデルを返します。
     *
     * @param astPlayer 対象プレイヤー
     * @param hand 主手またはオフハンド
     * @return アイテムモデル。通常プレイモードでない場合や未設定時は null
     */
    public @Nullable ItemModel getItemModelInHand(
        @NotNull AstPlayer astPlayer,
        @NotNull EquipmentSlot hand
    ) {
        return itemReferenceResolver.resolveItemModel(getItemReferenceInHand(astPlayer, hand));
    }

    /**
     * 通常プレイで、実際に選択中のメインハンドが両手武器かを判定します。専用の下段表示中は HOTBAR の装備を参照します。
     *
     * @param astPlayer 対象プレイヤー。未ロードの場合は null
     * @return 選択中のメインハンドが両手武器の場合は true
     */
    public boolean hasTwoHandedMainHand(@Nullable AstPlayer astPlayer) {
        return hasTwoHandedMainHand(astPlayer, null);
    }

    /**
     * 装備集計で確定した基本能力値を再利用して、選択中の両手武器の効力を判定します。
     * @param astPlayer 対象プレイヤー
     * @param current 装備を除いた基本能力値。未計算なら null
     * @return 選択中の両手武器が補助装備を無効化する場合は true
     */
    public boolean hasTwoHandedMainHand(@Nullable AstPlayer astPlayer, @Nullable Map<StatusType, Double> current) {
        if (!AccountModeGuard.isGameplayPlayer(astPlayer)) {
            return false;
        }
        Player player = astPlayer.getBukkit();
        if (!PlayerInventoryOverlaySupport.isActive(player.getOpenInventory().getTopInventory())) {
            return isUsableTwoHandedWeapon(astPlayer, resolveLoadedEquipment(player.getInventory().getItemInMainHand()), current);
        }

        InventoryEntryModel entry = getHotbarEntryInHand(astPlayer, EquipmentSlot.HAND);
        if (entry == null) {
            return false;
        }
        String itemId = entry.getItemId();
        if ((itemId == null || itemId.isBlank()) && entry.getInstanceId() != null) {
            EquipmentInstance instance = itemService.findLoadedEquipmentInstanceById(entry.getInstanceId().toString());
            itemId = instance == null ? null : instance.getItemId();
        }
        ItemModel model = itemId == null ? null : itemService.findLoadedById(itemId);
        return isUsableTwoHandedWeapon(astPlayer, model == null ? null : model.getEquipment(), current);
    }

    /** 必要能力値を失った両手武器のために補助装備を無効化しません。 */
    private boolean isUsableTwoHandedWeapon(AstPlayer player, @Nullable ItemEquipment equipment,
                                           @Nullable Map<StatusType, Double> current) {
        if (equipment == null || !equipment.isTwoHandedWeapon()) return false;
        if (equipment.getRequiredStatuses().isEmpty()) return true;
        if (current != null) return EquipmentRequirementService.check(player, equipment, current).allowed();
        if (org.bukkit.Bukkit.isPrimaryThread()) return EquipmentRequirementService.check(player, equipment).allowed();
        var snapshot = equipmentRequirementDisplayStates.get(player.getAccount().getUuid());
        Map<StatusType, Double> published = snapshot == null ? Map.of() : snapshot.values();
        return EquipmentRequirementService.check(player, equipment, published).allowed();
    }

    /**
     * 実際の手持ちの組み合わせから、オフハンド補助装備を使用できないか判定します。
     *
     * @param astPlayer 対象プレイヤー。未ロードの場合は null
     * @return 両手武器と補助装備を同時に手に持つ通常プレイヤーの場合は true
     */
    public boolean isOffhandUseBlocked(@Nullable AstPlayer astPlayer) {
        return hasTwoHandedMainHand(astPlayer)
            && isOffhandEquipment(astPlayer.getBukkit().getInventory().getItemInOffHand());
    }

    /**
     * 公開済みの装備マスタから、両手武器かを判定します。
     *
     * @param stack 実アイテム。空枠の場合は null または AIR
     * @return AstralRecord の両手武器の場合は true
     */
    public boolean isTwoHandedWeapon(@Nullable ItemStack stack) {
        ItemEquipment equipment = resolveLoadedEquipment(stack);
        return equipment != null && equipment.isTwoHandedWeapon();
    }

    /**
     * 公開済みの装備マスタから、オフハンド用の補助装備かを判定します。
     *
     * @param stack 実アイテム。空枠の場合は null または AIR
     * @return AstralRecord の補助装備の場合は true
     */
    public boolean isOffhandEquipment(@Nullable ItemStack stack) {
        ItemEquipment equipment = resolveLoadedEquipment(stack);
        return equipment != null && equipment.isOffhandEquipment();
    }

    /** 表示・入力判定向けに、手持ちのアイテム ID をロード済みマスタで解決します。 */
    private @Nullable ItemEquipment resolveLoadedEquipment(@Nullable ItemStack stack) {
        String itemId = stack == null || stack.getType().isAir() ? null : ItemStackFactory.getAstralItemId(stack);
        ItemModel model = itemId == null ? null : itemService.findLoadedById(itemId);
        return model == null ? null : model.getEquipment();
    }

    private boolean applyActiveEquipmentLoadoutToGui(@NotNull AstPlayer astPlayer) {
        if (!astPlayer.getAccount().getMode().shouldReflectInventoryToGui()) {
            return false;
        }
        EquipmentLoadoutModel loadout = getActiveEquipmentLoadout(astPlayer.getAccount().getUuid());
        if (loadout == null || loadout.getSlots().isEmpty()) {
            return false;
        }
        PlayerInventory inventory = astPlayer.getBukkit().getInventory();
        inventory.setHelmet(new ItemStack(Material.AIR));
        inventory.setChestplate(new ItemStack(Material.AIR));
        inventory.setLeggings(new ItemStack(Material.AIR));
        inventory.setBoots(new ItemStack(Material.AIR));

        ItemStack desiredOffHand = new ItemStack(Material.AIR);
        for (EquipmentLoadoutSlotModel slot : loadout.getSlots()) {
            if (slot.isDeleted()) {
                continue;
            }
            ItemStack itemStack = itemStackResolver.resolveForEquippedDisplay(
                toInventoryEntry(slot),
                astPlayer.getAccount().getUuid(),
                equippedSetCounts(astPlayer.getAccount().getUuid()));
            if (itemStack == null) {
                continue;
            }
            if (SLOT_TYPE_ACCESSORY.equalsIgnoreCase(slot.getSlotType()) && slot.getSlotIndex() == 0) {
                desiredOffHand = itemStack;
                continue;
            }
            applyLoadoutSlot(inventory, slot.getSlotType(), slot.getSlotIndex(), itemStack);
        }
        if (!isSameItemStack(inventory.getItemInOffHand(), desiredOffHand)) {
            inventory.setItemInOffHand(desiredOffHand);
        }
        astPlayer.getBukkit().updateInventory();
        return true;
    }

    /**
     * アクティブロードアウトの装備状態を Bukkit 装備欄に基づいて state に反映します。
     * <p>
     * state.upsertActiveLoadoutSlot は自動的に markDirty するため、次回オートセーブで API へ反映されます。
     *
     * @param astPlayer 対象プレイヤー
     */
    public void syncCurrentEquipmentState(@NotNull AstPlayer astPlayer) {
        PlayerInventoryState state = getState(astPlayer.getAccount().getUuid());
        if (state == null) {
            return;
        }
        PlayerInventory inventory = astPlayer.getBukkit().getInventory();
        ItemStack[] accessories = getAccessorySnapshotItems(astPlayer);
        accessories[AccessorySlotLayout.SLOT_OFF_HAND] = inventory.getItemInOffHand();
        applyLoadoutDiff(
            state,
            inventory.getHelmet(),
            inventory.getChestplate(),
            inventory.getLeggings(),
            inventory.getBoots(),
            accessories,
            getSkillbookInstanceId(astPlayer)
        );
    }

    /**
     * Bukkit 装備欄と専用 GUI 枠をアクティブなロードアウトへ反映します。
     *
     * @param state 更新対象のローカル状態
     * @param head 頭装備
     * @param chest 胴装備
     * @param legs 脚装備
     * @param feet 足装備
     * @param accessories アクセサリ一覧
     * @param skillbookInstanceId スキルブック個体 ID。未装備なら null
     */
    private void applyLoadoutDiff(
        @NotNull PlayerInventoryState state,
        @Nullable ItemStack head,
        @Nullable ItemStack chest,
        @Nullable ItemStack legs,
        @Nullable ItemStack feet,
        @NotNull ItemStack[] accessories,
        @Nullable UUID skillbookInstanceId
    ) {
        if (ensureActiveEquipmentLoadout(state.getAccountId()) == null) {
            return;
        }
        UUID actor = state.getAccountId();
        state.upsertActiveLoadoutSlot(DEFAULT_PROFILE, SLOT_TYPE_HEAD, 0, readEquipmentInstanceId(head), actor);
        state.upsertActiveLoadoutSlot(DEFAULT_PROFILE, SLOT_TYPE_CHEST, 0, readEquipmentInstanceId(chest), actor);
        state.upsertActiveLoadoutSlot(DEFAULT_PROFILE, SLOT_TYPE_LEGS, 0, readEquipmentInstanceId(legs), actor);
        state.upsertActiveLoadoutSlot(DEFAULT_PROFILE, SLOT_TYPE_FEET, 0, readEquipmentInstanceId(feet), actor);
        state.upsertActiveLoadoutSlot(DEFAULT_PROFILE, SLOT_TYPE_SKILLBOOK, 0,
            skillbookInstanceId, actor);
        for (int slotIndex = AccessorySlotLayout.SLOT_MIN; slotIndex <= AccessorySlotLayout.SLOT_MAX; slotIndex++) {
            ItemStack itemStack = accessories.length > slotIndex ? accessories[slotIndex] : null;
            state.upsertActiveLoadoutSlot(
                DEFAULT_PROFILE,
                SLOT_TYPE_ACCESSORY,
                toAccessoryLoadoutSlotIndex(slotIndex),
                readEquipmentInstanceId(itemStack),
                actor
            );
        }
    }

    /**
     * 装備 GUI の内容を Bukkit 装備欄と state へ反映します。
     *
     * @param astPlayer 対象プレイヤー
     * @param head 頭装備
     * @param chest 胴装備
     * @param legs 脚装備
     * @param feet 足装備
     * @param accessories slotIndex と配列 index が一致するオフハンド・アクセサリ一覧
     * @param skillbook スキルブック。未装備なら null
     * @return 装備状態が変更された場合 true
     */
    public boolean saveEquipmentGui(
        @NotNull AstPlayer astPlayer,
        @Nullable ItemStack head,
        @Nullable ItemStack chest,
        @Nullable ItemStack legs,
        @Nullable ItemStack feet,
        @NotNull ItemStack[] accessories,
        @Nullable ItemStack skillbook
    ) {
        PlayerInventoryState state = getState(astPlayer.getAccount().getUuid());
        if (state == null) {
            return false;
        }
        PlayerInventory bukkitInventory = astPlayer.getBukkit().getInventory();
        if (!hasEquipmentGuiChanges(astPlayer, bukkitInventory, head, chest, legs, feet, accessories, skillbook)) {
            return false;
        }
        bukkitInventory.setHelmet(itemOrAir(head));
        bukkitInventory.setChestplate(itemOrAir(chest));
        bukkitInventory.setLeggings(itemOrAir(legs));
        bukkitInventory.setBoots(itemOrAir(feet));
        bukkitInventory.setItemInOffHand(itemOrAir(accessoryAt(accessories, AccessorySlotLayout.SLOT_OFF_HAND)));

        ItemStack[] equipSnapshot = new ItemStack[EquipSlotLayout.SLOT_MAX + 1];
        equipSnapshot[EquipSlotLayout.SLOT_HEAD] = itemOrAir(head);
        equipSnapshot[EquipSlotLayout.SLOT_CHEST] = itemOrAir(chest);
        equipSnapshot[EquipSlotLayout.SLOT_LEGS] = itemOrAir(legs);
        equipSnapshot[EquipSlotLayout.SLOT_FEET] = itemOrAir(feet);
        equipSnapshot[EquipSlotLayout.SLOT_SKILLBOOK] = itemOrAir(skillbook);
        InventoryModel equipInventory = ensureInventory(state, InventoryType.EQUIP_SLOT,
            EquipSlotLayout.SLOT_MAX, state.getAccountId(), DEFAULT_PROFILE);
        state.updateInventoryMetadata(equipInventory.getInventoryId(),
            snapshotCodec.encode(equipSnapshot), state.getAccountId());

        applyLoadoutDiff(state, head, chest, legs, feet, accessories, readEquipmentInstanceId(skillbook));

        astPlayer.getBukkit().updateInventory();
        return true;
    }

    /**
     * GUI と現在の装備状態の差分を判定します。
     *
     * @param astPlayer 対象プレイヤー
     * @param bukkitInventory Bukkit の装備欄
     * @param head 頭装備
     * @param chest 胴装備
     * @param legs 脚装備
     * @param feet 足装備
     * @param accessories アクセサリ一覧
     * @param skillbook スキルブック
     * @return 装備状態に差分がある場合 true
     */
    private boolean hasEquipmentGuiChanges(
        @NotNull AstPlayer astPlayer,
        @NotNull PlayerInventory bukkitInventory,
        @Nullable ItemStack head,
        @Nullable ItemStack chest,
        @Nullable ItemStack legs,
        @Nullable ItemStack feet,
        @NotNull ItemStack[] accessories,
        @Nullable ItemStack skillbook
    ) {
        if (!isSameEquipmentItem(head, bukkitInventory.getHelmet())
            || !isSameEquipmentItem(chest, bukkitInventory.getChestplate())
            || !isSameEquipmentItem(legs, bukkitInventory.getLeggings())
            || !isSameEquipmentItem(feet, bukkitInventory.getBoots())
            || !isSameEquipmentItem(skillbook, getSkillbookSnapshotItem(astPlayer))
            || !isSameEquipmentItem(
                accessoryAt(accessories, AccessorySlotLayout.SLOT_OFF_HAND),
                bukkitInventory.getItemInOffHand()
            )) {
            return true;
        }
        for (int slotIndex = AccessorySlotLayout.SLOT_AMULET; slotIndex <= AccessorySlotLayout.SLOT_MAX; slotIndex++) {
            if (!isSameEquipmentItem(
                accessoryAt(accessories, slotIndex),
                getAccessorySnapshotItem(astPlayer, slotIndex)
            )) {
                return true;
            }
        }
        return false;
    }

    private @Nullable ItemStack accessoryAt(@NotNull ItemStack[] accessories, int slotIndex) {
        return accessories.length > slotIndex ? accessories[slotIndex] : null;
    }

    private boolean isSameEquipmentItem(@Nullable ItemStack expected, @Nullable ItemStack current) {
        UUID expectedInstanceId = readEquipmentInstanceId(expected);
        UUID currentInstanceId = readEquipmentInstanceId(current);
        if (expectedInstanceId != null || currentInstanceId != null) {
            return expectedInstanceId != null && expectedInstanceId.equals(currentInstanceId);
        }
        return itemOrAir(expected).getType() == itemOrAir(current).getType();
    }

    private boolean isSameEquipmentInstance(@Nullable ItemStack itemStack, @NotNull String instanceId) {
        UUID expectedInstanceId = parseUuidOrNull(instanceId);
        UUID currentInstanceId = readEquipmentInstanceId(itemStack);
        return expectedInstanceId != null && expectedInstanceId.equals(currentInstanceId);
    }

    // ---------------------------------------------------------------
    // EQUIP_SLOT
    // ---------------------------------------------------------------

    public void applyEquipSlotInventoryToGui(@NotNull AstPlayer astPlayer) {
        if (!astPlayer.getAccount().getMode().shouldReflectInventoryToGui()) {
            return;
        }
        PlayerInventoryState state = getState(astPlayer.getAccount().getUuid());
        if (state == null) {
            return;
        }
        Player bukkitPlayer = astPlayer.getBukkit();
        PlayerInventory playerInventory = bukkitPlayer.getInventory();
        playerInventory.setHelmet(new ItemStack(Material.AIR));
        playerInventory.setChestplate(new ItemStack(Material.AIR));
        playerInventory.setLeggings(new ItemStack(Material.AIR));
        playerInventory.setBoots(new ItemStack(Material.AIR));
        InventoryModel inventory = state.findInventory(DEFAULT_PROFILE, InventoryType.EQUIP_SLOT);
        if (inventory != null) {
            List<InventoryEntryModel> entries = state.snapshotEntries(inventory.getInventoryId());
            if (inventory.getMetadataJson() != null && !inventory.getMetadataJson().isBlank()) {
                var snapshot = snapshotCodec.decode(inventory.getMetadataJson());
                if (snapshot != null) {
                    EquipSlotLayout.applySnapshot(
                        bukkitPlayer,
                        resolveEquipmentSnapshotForDisplay(state.getAccountId(), snapshot)
                    );
                }
            }
            // Metadata is only a raw slot-layout fallback for vanilla/unmanaged items.
            // Managed entries remain authoritative and must always overlay it so that a
            // quit-time snapshot cannot resurrect pre-operation NBT/lore on next login.
            if (!entries.isEmpty()) {
                EquipSlotLayout.applyEntriesToPlayer(
                    bukkitPlayer,
                    entries,
                    entry -> resolveEquipSlotEntryForGui(state.getAccountId(), entry));
            }
        }
        bukkitPlayer.updateInventory();
    }

    private @Nullable ItemStack resolveEquipSlotEntryForGui(
        @NotNull UUID accountId,
        @NotNull InventoryEntryModel entry
    ) {
        EquipmentType equipmentType = EquipmentType.fromEquipSlotIndex(
            entry.getSlotIndex() == null ? -1 : entry.getSlotIndex());
        if (!canPlaceInEquipmentGuiSlot(entry, equipmentType, null)) {
            return null;
        }
        return itemStackResolver.resolveForEquippedDisplay(entry, accountId, equippedSetCounts(accountId));
    }

    public void saveEquipSlotSnapshot(@NotNull AstPlayer astPlayer) {
        PlayerInventoryState state = getState(astPlayer.getAccount().getUuid());
        if (state == null) {
            return;
        }
        InventoryModel inventory = ensureInventory(state, InventoryType.EQUIP_SLOT,
            EquipSlotLayout.SLOT_MAX, state.getAccountId(), DEFAULT_PROFILE);
        var snapshot = EquipSlotLayout.createSnapshot(astPlayer.getBukkit());
        state.updateInventoryMetadata(inventory.getInventoryId(),
            snapshotCodec.encode(snapshot), state.getAccountId());
    }

    public void equipToSlot(
        @NotNull AstPlayer astPlayer,
        @NotNull InventoryEntryModel entry,
        int slotIndex
    ) {
        if (!EquipSlotLayout.isManagedSlot(slotIndex)) {
            return;
        }
        EquipmentType equipmentType = EquipmentType.fromEquipSlotIndex(slotIndex);
        if (!canPlaceInEquipmentGuiSlot(entry, equipmentType, null)) {
            return;
        }
        PlayerInventoryState state = getState(astPlayer.getAccount().getUuid());
        if (state == null) {
            return;
        }
        InventoryModel equipInventory = ensureInventory(state, InventoryType.EQUIP_SLOT,
            EquipSlotLayout.SLOT_MAX, state.getAccountId(), DEFAULT_PROFILE);
        List<InventoryEntryModel> entries = new ArrayList<>(state.snapshotEntries(equipInventory.getInventoryId()).stream()
            .filter(e -> !e.isDeleted())
            .filter(e -> e.getSlotIndex() == null || e.getSlotIndex() != slotIndex)
            .toList());
        entries.add(copyEntryWithSlot(entry, equipInventory.getInventoryId(), slotIndex, state.getAccountId()));
        state.replaceEntries(equipInventory.getInventoryId(), entries);
        equipmentType.applyTo(
            astPlayer.getBukkit().getInventory(),
            itemStackResolver.resolveForEquippedDisplay(
                entry, state.getAccountId(), equippedSetCounts(state.getAccountId())));
        astPlayer.getBukkit().updateInventory();
    }

    // ---------------------------------------------------------------
    // HOTBAR
    // ---------------------------------------------------------------

    public void applyHotbarInventoryToGui(@NotNull AstPlayer astPlayer) {
        if (!astPlayer.getAccount().getMode().shouldReflectInventoryToGui()) {
            return;
        }
        PlayerInventoryState state = getState(astPlayer.getAccount().getUuid());
        if (state == null) {
            return;
        }
        ensureInventory(state, InventoryType.HOTBAR, HotbarLayout.CAPACITY, state.getAccountId(), DEFAULT_PROFILE);
        renderHotbarInventory(astPlayer);
    }

    public void saveHotbarSnapshot(@NotNull AstPlayer astPlayer) {
        PlayerInventoryState state = getState(astPlayer.getAccount().getUuid());
        if (state == null) {
            return;
        }
        ensureInventory(state, InventoryType.HOTBAR, HotbarLayout.CAPACITY, state.getAccountId(), DEFAULT_PROFILE);
    }

    /**
     * ホットバーの選択や内容変更を一時的に止める判定を起動時に接続します。
     * @param lock メインスレッドで判定する操作制限
     */
    public void setHotbarSlotLock(@NotNull Predicate<Player> lock) {
        hotbarSlotLock = Objects.requireNonNull(lock, "lock");
    }

    /**
     * ホットバーを操作できない状態かをメインスレッドで判定します。
     * @param player 操作対象のプレイヤー
     * @return ホットバー操作を一時的に拒否する場合はtrue
     */
    public boolean isHotbarSlotLocked(@NotNull Player player) {
        return hotbarSlotLock.test(player);
    }

    /**
     * ホットバースロットのクリックを処理します。制限中は主手スロットを変更しません。
     * <p>
     * オフハンドに HOTBAR entry がない場合でも、実際に管理中の装備があれば
     * 所有インベントリへ返却します。返却に失敗した場合は、実オフハンドを変更しません。
     * 空のオフハンドは割当先として選択せず、選択状態も変更しません。
     *
     * @param astPlayer 対象プレイヤー
     * @param hotbarSlotIndex HOTBAR の DB slot_index
     * @return クリックを状態へ反映できた場合は true
     */
    public boolean handleHotbarSlotClick(@NotNull AstPlayer astPlayer, int hotbarSlotIndex) {
        if (!HotbarLayout.isManagedSlot(hotbarSlotIndex)
            || HotbarLayout.isMainHotbarSlot(hotbarSlotIndex) && isHotbarSlotLocked(astPlayer.getBukkit())) {
            return false;
        }
        if (!astPlayer.getAccount().getMode().shouldReflectInventoryToGui()) {
            return false;
        }
        PlayerInventoryState state = getState(astPlayer.getAccount().getUuid());
        if (state == null) {
            return false;
        }
        synchronized (state) {
            InventoryEntryModel entry = findHotbarEntryBySlot(state, hotbarSlotIndex);
            if (entry != null) {
                boolean returned = returnHotbarEntryToInventory(astPlayer, state, entry);
                if (returned) {
                    state.setSelectedHotbarSlot(null);
                    if (HotbarLayout.isOffhandSlot(hotbarSlotIndex)
                        && clearReturnedOffhandItem(astPlayer, entry)) {
                        if (isAuxiliaryEquipmentEntry(entry)) {
                            syncCurrentEquipmentState(astPlayer);
                        } else {
                            applyActiveEquipmentLoadoutToGui(astPlayer);
                        }
                    }
                }
                renderHotbarInventory(astPlayer);
                return returned;
            }

            if (HotbarLayout.isOffhandSlot(hotbarSlotIndex)) {
                ItemStack currentOffhand = getEquipmentItem(
                    astPlayer.getBukkit().getInventory(), EquipmentType.OFF_HAND);
                if (currentOffhand != null) {
                    if (!isAuxiliaryEquipmentItem(currentOffhand)) {
                        return false;
                    }
                    if (returnItemToOwnedInventory(astPlayer, currentOffhand.clone()) == null) {
                        return false;
                    }
                    state.setSelectedHotbarSlot(null);
                    astPlayer.getBukkit().getInventory().setItemInOffHand(new ItemStack(Material.AIR));
                    syncCurrentEquipmentState(astPlayer);
                    renderHotbarInventory(astPlayer);
                    return true;
                }
                return false;
            }

            Integer currentSelected = state.getSelectedHotbarSlot();
            if (Integer.valueOf(hotbarSlotIndex).equals(currentSelected)) {
                state.setSelectedHotbarSlot(null);
                renderHotbarInventory(astPlayer);
                return true;
            }
            state.setSelectedHotbarSlot(hotbarSlotIndex);
            if (HotbarLayout.isMainHotbarSlot(hotbarSlotIndex)) {
                astPlayer.getBukkit().getInventory().setHeldItemSlot(
                    HotbarLayout.toBukkitSlot(hotbarSlotIndex)
                );
            }
            renderHotbarInventory(astPlayer);
            return true;
        }
    }

    /**
     * inventory entry を指定した HOTBAR slot へ移動します。
     *
     * @param astPlayer 対象プレイヤー
     * @param entry 移動対象 entry
     * @param hotbarSlotIndex 移動先 HOTBAR の DB slot_index
     */
    public void moveToHotbar(
        @NotNull AstPlayer astPlayer,
        @NotNull InventoryEntryModel entry,
        int hotbarSlotIndex
    ) {
        if (!HotbarLayout.isManagedSlot(hotbarSlotIndex)) {
            return;
        }
        if (HotbarLayout.isOffhandSlot(hotbarSlotIndex)) {
            // オフハンドは装備ロードアウトと同時管理になるため、装備移動経路だけを使用します。
            return;
        }
        PlayerInventoryState state = getState(astPlayer.getAccount().getUuid());
        if (state == null) {
            return;
        }
        synchronized (state) {
            ItemStack itemStack = itemStackResolver.resolve(entry, state.getAccountId());
            if (itemStack == null) {
                return;
            }
            upsertHotbarEntry(state, entry, hotbarSlotIndex);
            renderHotbarInventory(astPlayer);
        }
    }

    /**
     * 手持ちスロットの hotbar エントリを消費します。
     *
     * @param astPlayer       対象プレイヤー
     * @param hand            消費元の手
     * @param expectedItemId  期待するアイテムID
     * @param amount          消費数
     * @return 消費成功時は {@code true}
     */
    public boolean consumeHotbarItemInHand(
        @NotNull AstPlayer astPlayer,
        @NotNull EquipmentSlot hand,
        @NotNull String expectedItemId,
        int amount
    ) {
        InventoryEntryModel entry = getHotbarEntryInHand(astPlayer, hand);
        if (entry == null) {
            return false;
        }
        boolean consumed = consumeHotbarEntryStateOnly(
            astPlayer.getAccount().getUuid(), entry.getInventoryEntryId(), expectedItemId, amount);
        if (consumed) {
            renderHotbarInventory(astPlayer);
        }
        return consumed;
    }

    /**
     * Bukkit API を呼ばず、指定した HOTBAR entry をローカル state から消費します。
     * critical save lane で使用し、表示更新は ACK 後に main thread で行います。
     */
    public boolean consumeHotbarEntryStateOnly(
        @NotNull UUID accountId,
        @NotNull UUID inventoryEntryId,
        @NotNull String expectedItemId,
        int amount
    ) {
        PlayerInventoryState state = getState(accountId);
        if (state == null) {
            return false;
        }
        synchronized (state) {
            int safeAmount = Math.max(1, amount);
            InventoryModel hotbarInventory = state.findInventory(DEFAULT_PROFILE, InventoryType.HOTBAR);
            if (hotbarInventory == null || !hotbarInventory.isEnabled() || hotbarInventory.isDeleted()) {
                return false;
            }
            InventoryEntryModel entry = state.snapshotEntries(hotbarInventory.getInventoryId()).stream()
                .filter(candidate -> candidate.getInventoryEntryId().equals(inventoryEntryId))
                .findFirst()
                .orElse(null);
            if (entry == null || entry.isDeleted()) {
                return false;
            }
            if (!isNormalItemEntry(entry) || !entry.getItemId().equalsIgnoreCase(expectedItemId)) {
                return false;
            }
            if (entry.getQuantity() < safeAmount) {
                return false;
            }
            long reservedAmount = reservedEntryAmount(
                state.getAccountId(),
                entry.getInventoryEntryId()
            );
            if (!hasUnreservedNormalItem(state.getAccountId(), expectedItemId, safeAmount)
                || entry.getQuantity() - reservedAmount < safeAmount) {
                return false;
            }

            List<InventoryEntryModel> entries = new ArrayList<>(
                state.snapshotEntries(hotbarInventory.getInventoryId()).stream()
                    .filter(e -> !e.isDeleted())
                    .toList()
            );
            for (int index = 0; index < entries.size(); index++) {
                InventoryEntryModel candidate = entries.get(index);
                if (!candidate.getInventoryEntryId().equals(entry.getInventoryEntryId())) {
                    continue;
                }

                long remaining = candidate.getQuantity() - safeAmount;
                if (remaining > 0) {
                    entries.set(index, withQuantity(candidate, remaining, state.getAccountId()));
                } else {
                    entries.remove(index);
                }
                state.replaceEntries(hotbarInventory.getInventoryId(), entries);
                return true;
            }

            return false;
        }
    }

    /**
     * 同一ホットバースロットへの再装備で entry が複製していたバグの修正点。
     * <p>
     * 旧実装では coalescer の窓中に楽観反映キャッシュがズレ、複数 entry が API へ書かれることがありました。
     * 本実装では state.replaceEntries() を同期的に呼ぶ単一トランザクションのため、複製は構造的に発生しません。
     */
    private void upsertHotbarEntry(
        @NotNull PlayerInventoryState state,
        @NotNull InventoryEntryModel sourceEntry,
        int targetDbSlot
    ) {
        InventoryModel hotbarInventory = ensureInventory(state, InventoryType.HOTBAR,
            HotbarLayout.CAPACITY, state.getAccountId(), DEFAULT_PROFILE);
        List<InventoryEntryModel> entries = new ArrayList<>(state.snapshotEntries(hotbarInventory.getInventoryId()).stream()
            .filter(e -> !e.isDeleted())
            .filter(e -> e.getSlotIndex() == null || e.getSlotIndex() != targetDbSlot)
            .toList());
        entries.add(copyEntryWithSlot(sourceEntry, hotbarInventory.getInventoryId(), targetDbSlot, state.getAccountId()));
        state.replaceEntries(hotbarInventory.getInventoryId(), entries);
    }

    private boolean returnHotbarEntryToInventory(
        @NotNull AstPlayer astPlayer,
        @NotNull PlayerInventoryState state,
        @NotNull InventoryEntryModel hotbarEntry
    ) {
        InventoryType targetType = resolveTargetInventoryType(hotbarEntry);
        InventoryModel targetInventory = ensureInventory(state, targetType,
            resolveSlotCapacity(targetType), state.getAccountId(), DEFAULT_PROFILE);
        ItemCategory category = ItemCategory.fromApiValue(hotbarEntry.getItemCategory());
        if (category == ItemCategory.EQUIPMENT || category == ItemCategory.RUNE
            || category == ItemCategory.PET || category == ItemCategory.PET_EGG) {
            List<InventoryEntryModel> targetEntries = state.snapshotEntries(targetInventory.getInventoryId());
            Set<Integer> usedSlots = collectUsedSlots(state, targetInventory);
            Integer targetSlot = findNextFreeSlot(targetInventory, usedSlots);
            if (targetSlot == null) {
                return false;
            }
            List<InventoryEntryModel> newTargetEntries = new ArrayList<>(targetEntries.stream()
                .filter(e -> !e.isDeleted())
                .toList());
            newTargetEntries.add(copyEntryWithSlot(hotbarEntry, targetInventory.getInventoryId(), targetSlot, state.getAccountId()));
            state.replaceEntries(targetInventory.getInventoryId(), newTargetEntries);
        } else {
            ItemModel model = resolveItemModel(hotbarEntry);
            if (model == null) {
                return false;
            }
            int amount = Math.max(1, (int) hotbarEntry.getQuantity());
            if (addStackedItems(state, targetInventory, model, amount) != amount) {
                return false;
            }
        }

        InventoryModel hotbarInventory = ensureInventory(state, InventoryType.HOTBAR,
            HotbarLayout.CAPACITY, state.getAccountId(), DEFAULT_PROFILE);
        List<InventoryEntryModel> hotbarEntries = state.snapshotEntries(hotbarInventory.getInventoryId()).stream()
            .filter(e -> !e.isDeleted())
            .filter(e -> !e.getInventoryEntryId().equals(hotbarEntry.getInventoryEntryId()))
            .toList();
        state.replaceEntries(hotbarInventory.getInventoryId(), hotbarEntries);
        autoSwitchDisplayedInventory(astPlayer, targetType);
        return true;
    }

    private boolean prepareOffhandHotbarEntryForEquipmentChange(
        @NotNull AstPlayer astPlayer,
        @NotNull PlayerInventoryState state,
        @Nullable ItemStack previous
    ) {
        InventoryEntryModel offhandEntry = findHotbarEntryBySlot(state, HotbarLayout.DB_SLOT_OFFHAND);
        if (offhandEntry == null) {
            return true;
        }
        ItemReference previousReference = resolveItemReference(previous);
        if (previousReference != null
            && sameItemReference(previousReference, resolveItemReference(offhandEntry))) {
            removeHotbarEntryAfterMove(state, offhandEntry);
            return true;
        }
        return returnHotbarEntryToInventory(astPlayer, state, offhandEntry);
    }

    private boolean clearReturnedOffhandItem(
        @NotNull AstPlayer astPlayer,
        @NotNull InventoryEntryModel returnedEntry
    ) {
        ItemStack currentOffhand = getEquipmentItem(
            astPlayer.getBukkit().getInventory(), EquipmentType.OFF_HAND);
        if (currentOffhand == null
            || !sameItemReference(resolveItemReference(returnedEntry), resolveItemReference(currentOffhand))) {
            return false;
        }
        astPlayer.getBukkit().getInventory().setItemInOffHand(new ItemStack(Material.AIR));
        return true;
    }

    private boolean isAuxiliaryEquipmentEntry(@NotNull InventoryEntryModel entry) {
        return isAuxiliaryEquipmentModel(resolveItemModel(entry));
    }

    private boolean isAuxiliaryEquipmentItem(@NotNull ItemStack itemStack) {
        return isAuxiliaryEquipmentModel(itemReferenceResolver.resolveItemModel(
            resolveItemReference(itemStack)));
    }

    private boolean isAuxiliaryEquipmentModel(@Nullable ItemModel model) {
        return model != null
            && model.getEquipment() != null
            && model.getEquipment().getSlot() == ItemEquipmentSlot.SUBWEAPON;
    }

    private boolean sameItemReference(
        @Nullable ItemReference expected,
        @Nullable ItemReference actual
    ) {
        if (expected == null || actual == null
            || !expected.itemId().equalsIgnoreCase(actual.itemId())
            || !expected.category().equalsIgnoreCase(actual.category())) {
            return false;
        }
        return sameOptionalReferenceValue(expected.equipmentInstanceId(), actual.equipmentInstanceId());
    }

    private boolean sameOptionalReferenceValue(@Nullable String expected, @Nullable String actual) {
        if (expected == null || actual == null) {
            return expected == null && actual == null;
        }
        return expected.equalsIgnoreCase(actual);
    }

    private int findNextHotbarSlot(@NotNull PlayerInventoryState state) {
        InventoryModel hotbarInventory = state.findInventory(DEFAULT_PROFILE, InventoryType.HOTBAR);
        if (hotbarInventory == null) {
            return HotbarLayout.DB_SLOT_START;
        }
        Set<Integer> used = new HashSet<>();
        for (InventoryEntryModel entry : state.snapshotEntries(hotbarInventory.getInventoryId())) {
            if (entry.isDeleted()) {
                continue;
            }
            Integer slot = entry.getSlotIndex();
            if (slot != null) {
                used.add(slot);
            }
        }
        for (int slot = HotbarLayout.DB_SLOT_START; slot <= HotbarLayout.DB_SLOT_END; slot++) {
            if (!used.contains(slot)) {
                return slot;
            }
        }
        return -1;
    }

    private @Nullable InventoryEntryModel findHotbarEntryBySlot(@NotNull PlayerInventoryState state, int hotbarSlotIndex) {
        InventoryModel hotbarInventory = state.findInventory(DEFAULT_PROFILE, InventoryType.HOTBAR);
        if (hotbarInventory == null) {
            return null;
        }
        for (InventoryEntryModel entry : state.snapshotEntries(hotbarInventory.getInventoryId())) {
            if (entry.isDeleted()) {
                continue;
            }
            Integer slot = entry.getSlotIndex();
            if (slot != null && slot == hotbarSlotIndex) {
                return entry;
            }
        }
        return null;
    }

    /**
     * 同一通常アイテムのホットバー entry を DB slot 順で最初に返します。
     * 個体アイテムは {@link #isSameStackableItem(InventoryEntryModel, InventoryEntryModel)}
     * の判定により統合対象になりません。
     */
    private @Nullable InventoryEntryModel findFirstMatchingHotbarStack(
        @NotNull PlayerInventoryState state,
        @NotNull InventoryEntryModel sourceEntry
    ) {
        for (int slot = HotbarLayout.DB_SLOT_START; slot <= HotbarLayout.DB_SLOT_END; slot++) {
            InventoryEntryModel candidate = findHotbarEntryBySlot(state, slot);
            if (candidate != null && isSameStackableItem(candidate, sourceEntry)) {
                return candidate;
            }
        }
        return null;
    }

    private boolean matchesEquipmentMetadata(
        @Nullable InventoryEntryModel entry,
        @NotNull String expectedEquipmentInstanceId,
        @Nullable String expectedMetadataJson
    ) {
        return entry != null
            && !entry.isDeleted()
            && entry.getInstanceId() != null
            && entry.getInstanceId().toString().equalsIgnoreCase(expectedEquipmentInstanceId)
            && Objects.equals(entry.getMetadataJson(), expectedMetadataJson);
    }

    private void replaceEntryMetadata(
        @NotNull PlayerInventoryState state,
        @NotNull InventoryEntryModel entry,
        @Nullable String metadataJson
    ) {
        List<InventoryEntryModel> entries = new ArrayList<>(state.snapshotEntries(entry.getInventoryId()));
        for (int index = 0; index < entries.size(); index++) {
            InventoryEntryModel candidate = entries.get(index);
            if (!candidate.getInventoryEntryId().equals(entry.getInventoryEntryId())) {
                continue;
            }
            entries.set(index, withMetadata(candidate, metadataJson, state.getAccountId()));
            state.replaceEntries(entry.getInventoryId(), entries);
            return;
        }
        throw new IllegalStateException("Current hotbar entry disappeared while its state lock was held");
    }

    /** 通常インベントリを反映するモードの場合だけ、ホットバーとオフハンドを描画します。 */
    private void renderHotbarInventory(@NotNull AstPlayer astPlayer) {
        if (!astPlayer.getAccount().getMode().shouldReflectInventoryToGui()) {
            return;
        }
        if (io.github.maaasu.astralRecord.shared.gui.playerinventory.PlayerInventoryOverlaySupport.renderIfActive(astPlayer.getBukkit())) {
            return;
        }
        PlayerInventoryState state = getState(astPlayer.getAccount().getUuid());
        if (state == null) {
            return;
        }
        InventoryModel hotbarInventory = state.findInventory(DEFAULT_PROFILE, InventoryType.HOTBAR);
        Map<Integer, InventoryEntryModel> bySlot = new HashMap<>();
        if (hotbarInventory != null) {
            for (InventoryEntryModel source : state.snapshotEntries(hotbarInventory.getInventoryId())) {
                InventoryEntryModel entry = displayEntryForGui(state.getAccountId(), source);
                if (entry == null) {
                    continue;
                }
                Integer slot = entry.getSlotIndex();
                if (slot != null && HotbarLayout.isManagedSlot(slot) && !entry.isDeleted()) {
                    bySlot.put(slot, entry);
                }
            }
        }
        hotbarRenderer.renderHotbarInventory(
            astPlayer,
            bySlot,
            state.getSelectedHotbarSlot(),
            equippedSetCounts(state.getAccountId())
        );
    }

    public void setHotbarShortcutMode(@NotNull AstPlayer astPlayer, boolean on) {
        PlayerInventoryState state = getState(astPlayer.getAccount().getUuid());
        if (state == null) {
            return;
        }
        if (state.setHotbarShortcutMode(on)) {
            applyDisplayedInventoryToGui(astPlayer);
            renderHotbarInventory(astPlayer);
        }
    }

    public boolean isHotbarShortcutMode(@NotNull AstPlayer astPlayer) {
        PlayerInventoryState state = getState(astPlayer.getAccount().getUuid());
        return state != null && state.isHotbarShortcutMode();
    }

    public boolean hasHotbarEntry(@NotNull AstPlayer astPlayer, int hotbarSlotIndex) {
        PlayerInventoryState state = getState(astPlayer.getAccount().getUuid());
        return state != null && findHotbarEntryBySlot(state, hotbarSlotIndex) != null;
    }

    // ---------------------------------------------------------------
    // equip / assign clicked item
    // ---------------------------------------------------------------

    /**
     * 表示中インベントリ上のアイテムを、その entry を正本として装備または HOTBAR へ割り当てます。
     * 明示選択した空スロットを優先し、未選択なら現在保持中の空スロットへ割り当てます。
     * どちらもない場合、同一の通常アイテムが HOTBAR にあれば最初の stack へ加算し、
     * 最大値を超える分は元の BAG entry に残します。既存 stack が満杯の場合は空き HOTBAR slot へ移動します。
     *
     * @param astPlayer 対象プレイヤー
     * @param sourceBukkitSlot 表示中インベントリ上の Bukkit スロット
     * @return 処理に成功した場合 true
     */
    public boolean equipOrAssignClickedItem(
        @NotNull AstPlayer astPlayer,
        int sourceBukkitSlot
    ) {
        PlayerInventoryState state = getState(astPlayer.getAccount().getUuid());
        if (state == null) {
            return false;
        }
        InventoryEntryModel sourceEntry = getDisplayedEntryAtBukkitSlot(astPlayer, sourceBukkitSlot);
        if (sourceEntry == null) {
            return false;
        }
        ItemStack sourceItem = itemStackResolver.resolve(sourceEntry, state.getAccountId());
        if (sourceItem == null || sourceItem.getType() == Material.AIR) {
            return false;
        }
        ItemCategory category = ItemCategory.fromApiValue(sourceEntry.getItemCategory());
        ItemModel model = resolveItemModel(sourceEntry);
        if (model == null) {
            return false;
        }

        if (category == ItemCategory.EQUIPMENT) {
            if (model.getEquipment() == null) {
                return false;
            }
            ItemEquipmentSlot itemSlot = model.getEquipment().getSlot();
            if (!EquipmentRequirementService.checkAndNotify(astPlayer, model.getEquipment())) {
                return false;
            }
            if (itemSlot == ItemEquipmentSlot.HEAD || itemSlot == ItemEquipmentSlot.CHEST
                || itemSlot == ItemEquipmentSlot.LEGS || itemSlot == ItemEquipmentSlot.FEET
                || itemSlot == ItemEquipmentSlot.SUBWEAPON) {
                return equipArmorItem(astPlayer, state, sourceEntry, sourceItem, sourceBukkitSlot,
                    EquipmentType.fromItemEquipmentSlot(itemSlot));
            }
            if (itemSlot == ItemEquipmentSlot.ACCESSORY) {
                return equipAccessoryItem(astPlayer, state, sourceEntry, sourceItem, sourceBukkitSlot);
            }
            if (itemSlot == ItemEquipmentSlot.WEAPON || itemSlot == ItemEquipmentSlot.TOOL) {
                return assignHotbarItem(astPlayer, state, sourceEntry, model);
            }
            return false;
        }
        if (category == ItemCategory.BUNDLE || category == ItemCategory.CONSUMABLE) {
            return assignHotbarItem(astPlayer, state, sourceEntry, model);
        }
        if (category == ItemCategory.PET && sourceEntry.getInstanceId() != null) {
            return requestPetEquipmentChange(astPlayer, sourceEntry.getInstanceId());
        }
        return false;
    }

    private boolean equipArmorItem(
        @NotNull AstPlayer astPlayer,
        @NotNull PlayerInventoryState state,
        @NotNull InventoryEntryModel sourceEntry,
        @NotNull ItemStack clickedItem,
        int sourceBukkitSlot,
        @NotNull EquipmentType equipmentType
    ) {
        if (equipmentType == EquipmentType.UNSUPPORTED) {
            return false;
        }
        PlayerInventory inventory = astPlayer.getBukkit().getInventory();
        ItemStack previous = getEquipmentItem(inventory, equipmentType);
        if (!canReturnReplacedEquipment(state, sourceEntry, false, previous)) {
            return false;
        }
        InventoryStateSnapshot stateSnapshot = snapshotState(state.getAccountId());
        if (stateSnapshot == null) {
            return false;
        }
        Integer selectedHotbarSlotBefore = state.getSelectedHotbarSlot();
        removeDisplayedEntryAfterMove(state, sourceEntry);
        boolean offhandHotbarPrepared = equipmentType != EquipmentType.OFF_HAND
            || prepareOffhandHotbarEntryForEquipmentChange(astPlayer, state, previous);
        if (!offhandHotbarPrepared || !returnReplacedItemToOwnedInventory(astPlayer, previous)) {
            restoreState(stateSnapshot);
            state.setSelectedHotbarSlot(selectedHotbarSlotBefore);
            requestManagedInventoryUiRefresh(astPlayer, false);
            return false;
        }
        equipmentType.applyTo(inventory, clickedItem.clone());
        inventory.setItem(sourceBukkitSlot, new ItemStack(Material.AIR));

        saveEquipSlotSnapshot(astPlayer);
        syncCurrentEquipmentState(astPlayer);
        requestManagedInventoryUiRefresh(astPlayer, false);
        return true;
    }

    private boolean equipAccessoryItem(
        @NotNull AstPlayer astPlayer,
        @NotNull PlayerInventoryState state,
        @NotNull InventoryEntryModel sourceEntry,
        @NotNull ItemStack clickedItem,
        int sourceBukkitSlot
    ) {
        ItemModel model = resolveItemModel(sourceEntry);
        if (model == null || model.getEquipment() == null) {
            return false;
        }
        int accessorySlot = findAccessoryTargetSlot(astPlayer, model.getEquipment().getTag());
        if (!AccessorySlotLayout.isManagedSlot(accessorySlot)
            || accessorySlot == AccessorySlotLayout.SLOT_OFF_HAND
            || getAccessorySnapshotItem(astPlayer, accessorySlot) != null) {
            return false;
        }
        PlayerInventory inventory = astPlayer.getBukkit().getInventory();
        inventory.setItem(sourceBukkitSlot, new ItemStack(Material.AIR));
        updateAccessorySnapshotSlot(state, accessorySlot, clickedItem.clone());
        removeDisplayedEntryAfterMove(state, sourceEntry);
        syncCurrentEquipmentState(astPlayer);
        requestManagedInventoryUiRefresh(astPlayer, false);
        return true;
    }

    /**
     * 明示選択、保持中の空スロット、既存スタック、左からの空き枠の順で割り当てます。
     * Bukkit メインスレッドから呼び出し、移動量に応じて元 entry と HOTBAR を更新・再描画します。
     * 空き枠も統合余地もなければ state を変更しません。
     *
     * @param astPlayer 対象プレイヤー
     * @param state 対象アカウントの読み込み済み状態
     * @param sourceEntry 表示中インベントリの移動元 entry
     * @param sourceModel 移動元アイテムの定義
     * @return 割当または既存スタックへの統合に成功した場合 true
     */
    private boolean assignHotbarItem(
        @NotNull AstPlayer astPlayer,
        @NotNull PlayerInventoryState state,
        @NotNull InventoryEntryModel sourceEntry,
        @NotNull ItemModel sourceModel
    ) {
        Integer selectedHotbarSlotIndex = state.getSelectedHotbarSlot();
        if (selectedHotbarSlotIndex != null
            && (!HotbarLayout.isMainHotbarSlot(selectedHotbarSlotIndex)
                || findHotbarEntryBySlot(state, selectedHotbarSlotIndex) != null)) {
            selectedHotbarSlotIndex = null;
        }
        if (selectedHotbarSlotIndex == null) {
            int heldDbSlot = HotbarLayout.toDbSlot(astPlayer.getBukkit().getInventory().getHeldItemSlot());
            if (findHotbarEntryBySlot(state, heldDbSlot) == null) {
                selectedHotbarSlotIndex = heldDbSlot;
            }
        }

        if (selectedHotbarSlotIndex == null) {
            InventoryEntryModel existingStack = findFirstMatchingHotbarStack(state, sourceEntry);
            if (existingStack != null) {
                long maxStack = Math.max(1L, sourceModel.getMaxStack());
                long existingQuantity = Math.max(0L, existingStack.getQuantity());
                long sourceQuantity = Math.max(0L, sourceEntry.getQuantity());
                long availableQuantity = maxStack - existingQuantity;
                if (availableQuantity > 0L && sourceQuantity > 0L) {
                    long movedQuantity = Math.min(availableQuantity, sourceQuantity);
                    replaceEntryQuantity(state, existingStack, existingQuantity + movedQuantity);
                    if (movedQuantity < sourceQuantity) {
                        reduceDisplayedEntryQuantity(state, sourceEntry, sourceQuantity - movedQuantity);
                    } else {
                        removeDisplayedEntryAfterMove(state, sourceEntry);
                    }
                    requestManagedInventoryUiRefresh(astPlayer, true);
                    return true;
                }
            }
        }

        int targetDbSlot = selectedHotbarSlotIndex != null
            ? selectedHotbarSlotIndex
            : findNextHotbarSlot(state);
        if (!HotbarLayout.isMainHotbarSlot(targetDbSlot)) {
            return false;
        }
        state.setSelectedHotbarSlot(null);
        upsertHotbarEntry(state, sourceEntry, targetDbSlot);
        removeDisplayedEntryAfterMove(state, sourceEntry);
        requestManagedInventoryUiRefresh(astPlayer, true);
        return true;
    }

    /**
     * BAG またはホットバーのアイテムを装備 GUI へ移動します。
     *
     * @param astPlayer 対象プレイヤー
     * @param sourceBukkitSlot Bukkit PlayerInventory のスロット番号
     * @param replacedItem GUI 側で置き換えられる既存アイテム
     * @return 移動できた場合 true
     */
    public boolean moveOwnedItemToEquipmentGui(
        @NotNull AstPlayer astPlayer,
        int sourceBukkitSlot,
        @Nullable ItemStack replacedItem
    ) {
        PlayerInventoryState state = getState(astPlayer.getAccount().getUuid());
        if (state == null) {
            return false;
        }
        synchronized (state) {
            boolean hotbarSlot = sourceBukkitSlot >= 0 && sourceBukkitSlot <= 8;
            InventoryEntryModel sourceEntry = hotbarSlot
                ? findHotbarEntryBySlot(state, sourceBukkitSlot + 1)
                : findDisplayedEntryAtBukkitSlot(state, sourceBukkitSlot);
            if (sourceEntry == null) {
                return false;
            }
            boolean hasReplacedItem = replacedItem != null && replacedItem.getType() != Material.AIR;
            if (hasReplacedItem && itemReferenceResolver.resolve(replacedItem) == null) {
                return false;
            }
            if (!canReturnReplacedEquipment(state, sourceEntry, hotbarSlot, replacedItem)) {
                return false;
            }
            List<InventoryEntryModel> sourceInventoryEntries = state.snapshotEntries(sourceEntry.getInventoryId());
            if (hotbarSlot) {
                List<InventoryEntryModel> remaining = state.snapshotEntries(sourceEntry.getInventoryId()).stream()
                    .filter(entry -> !entry.isDeleted())
                    .filter(entry -> !entry.getInventoryEntryId().equals(sourceEntry.getInventoryEntryId()))
                    .toList();
                state.replaceEntries(sourceEntry.getInventoryId(), remaining);
                state.setSelectedHotbarSlot(null);
            } else {
                removeDisplayedEntryAfterMove(state, sourceEntry);
            }
            if (hasReplacedItem && returnItemToOwnedInventory(astPlayer, replacedItem.clone()) == null) {
                state.replaceEntries(sourceEntry.getInventoryId(), sourceInventoryEntries);
                requestManagedInventoryUiRefresh(astPlayer, hotbarSlot);
                return false;
            }
            requestManagedInventoryUiRefresh(astPlayer, hotbarSlot);
            return true;
        }
    }

    public @Nullable ItemStack takeDisplayedItem(
        @NotNull AstPlayer astPlayer,
        int sourceBukkitSlot
    ) {
        return takeDisplayedItemAmount(astPlayer, sourceBukkitSlot, 0);
    }

    /**
     * BAG またはホットバーからアイテムを1エントリ取り出します。
     *
     * @param astPlayer 対象プレイヤー
     * @param sourceBukkitSlot Bukkit PlayerInventory のスロット番号
     * @return 取り出した ItemStack。対象がなければ null
     */
    public @Nullable ItemStack takeOwnedItem(@NotNull AstPlayer astPlayer, int sourceBukkitSlot) {
        return takeOwnedItemAmount(astPlayer, sourceBukkitSlot, 0);
    }

    /**
     * BAG またはホットバーから指定数量のアイテムを取り出します。
     *
     * @param astPlayer 対象プレイヤー
     * @param sourceBukkitSlot Bukkit PlayerInventory のスロット番号
     * @param amount 取り出す数量。0以下または所持数以上なら全量
     * @return 取り出した ItemStack。対象がなければ null
     */
    public @Nullable ItemStack takeOwnedItemAmount(
        @NotNull AstPlayer astPlayer,
        int sourceBukkitSlot,
        int amount
    ) {
        PlayerInventoryState state = getState(astPlayer.getAccount().getUuid());
        if (state == null) {
            return null;
        }
        synchronized (state) {
            boolean hotbarSlot = sourceBukkitSlot >= 0 && sourceBukkitSlot <= 8;
            InventoryEntryModel sourceEntry = hotbarSlot
                ? findHotbarEntryBySlot(state, sourceBukkitSlot + 1)
                : findDisplayedEntryAtBukkitSlot(state, sourceBukkitSlot);
            if (sourceEntry == null) {
                return null;
            }
            ItemStack sourceItem = itemStackResolver.resolve(sourceEntry, state.getAccountId());
            if (sourceItem == null || sourceItem.getType() == Material.AIR) {
                return null;
            }
            int totalAmount = sourceItem.getAmount();
            boolean takeAll = amount <= 0
                || amount >= totalAmount
                || sourceEntry.getInstanceType() != null;
            int takeAmount = takeAll ? totalAmount : amount;
            if (isNormalItemEntry(sourceEntry)
                && (!hasUnreservedNormalItem(
                    state.getAccountId(), sourceEntry.getItemId(), takeAmount)
                    || sourceEntry.getQuantity() - reservedEntryAmount(
                        state.getAccountId(), sourceEntry.getInventoryEntryId()) < takeAmount)) {
                return null;
            }
            if (takeAll && hotbarSlot) {
                removeHotbarEntryAfterMove(state, sourceEntry);
            } else if (takeAll) {
                removeDisplayedEntryAfterMove(state, sourceEntry);
            } else {
                reduceDisplayedEntryQuantity(state, sourceEntry, sourceEntry.getQuantity() - takeAmount);
            }
            requestManagedInventoryUiRefresh(astPlayer, hotbarSlot);
            ItemStack result = sourceItem.clone();
            result.setAmount(takeAmount);
            return result;
        }
    }

    /**
     * BAG またはホットバーから、指定スロットと同じ通常アイテムを共通消費順で取り出します。
     *
     * <p>通常アイテムはクリック位置を種類の特定にだけ使い、BAG、HOTBAR の順、
     * 各 inventory の slotIndex 降順で指定数量を消費します。装備など個体 ID を持つ
     * アイテムは、指定スロットの entry だけを対象にします。</p>
     *
     * @param astPlayer 対象プレイヤー
     * @param sourceBukkitSlot 同一アイテムの種類を特定する Bukkit PlayerInventory スロット
     * @param amount 取り出す数量。0 以下は同一通常アイテムの未予約分全量
     * @return 取り出した ItemStack。対象がなければ null
     */
    public @Nullable ItemStack takeOwnedMatchingItemAmount(
        @NotNull AstPlayer astPlayer,
        int sourceBukkitSlot,
        int amount
    ) {
        PlayerInventoryState state = getState(astPlayer.getAccount().getUuid());
        if (state == null) {
            return null;
        }
        synchronized (state) {
            boolean hotbarSlot = sourceBukkitSlot >= 0 && sourceBukkitSlot <= 8;
            InventoryEntryModel sourceEntry = hotbarSlot
                ? findHotbarEntryBySlot(state, sourceBukkitSlot + 1)
                : findDisplayedEntryAtBukkitSlot(state, sourceBukkitSlot);
            if (sourceEntry == null) {
                return null;
            }
            if (!isNormalItemEntry(sourceEntry)) {
                return takeOwnedItemAmount(astPlayer, sourceBukkitSlot, amount);
            }
            ItemStack sourceItem = itemStackResolver.resolve(sourceEntry, state.getAccountId());
            if (sourceItem == null || sourceItem.getType() == Material.AIR) {
                return null;
            }
            OwnedItemBatch batch = collectOwnedItemBatch(state, sourceBukkitSlot);
            if (batch == null) {
                return null;
            }
            int availableAmount = availableOwnedItemBatchAmount(state, batch);
            int takeAmount = amount <= 0
                ? availableAmount
                : Math.min(Math.max(0, amount), availableAmount);
            if (takeAmount <= 0) {
                return null;
            }
            int consumed = consumeOwnedItemBatch(state, batch, takeAmount);
            if (consumed != takeAmount) {
                return null;
            }
            requestManagedInventoryUiRefresh(astPlayer, batch.includesHotbar());
            ItemStack result = sourceItem.clone();
            result.setAmount(takeAmount);
            return result;
        }
    }

    /**
     * 表示中インベントリの指定スロットから、指定数量だけアイテムを取り出します。
     *
     * @param astPlayer 対象プレイヤー
     * @param sourceBukkitSlot 表示中インベントリ上の Bukkit スロット
     * @param amount 取り出す数量。0 以下、または entry の数量を超える場合は entry 全量を取り出す。
     *               entry がインスタンス系（装備）の場合は常に全量を取り出す。
     * @return 取り出した ItemStack（指定数量分）。対象が存在しない場合は null。
     */
    public @Nullable ItemStack takeDisplayedItemAmount(
        @NotNull AstPlayer astPlayer,
        int sourceBukkitSlot,
        int amount
    ) {
        PlayerInventoryState state = getState(astPlayer.getAccount().getUuid());
        if (state == null) {
            return null;
        }
        synchronized (state) {
            InventoryEntryModel sourceEntry = findDisplayedEntryAtBukkitSlot(state, sourceBukkitSlot);
            if (sourceEntry == null) {
                return null;
            }
            ItemStack sourceItem = itemStackResolver.resolve(sourceEntry, state.getAccountId());
            if (sourceItem == null || sourceItem.getType() == Material.AIR) {
                return null;
            }
            int totalAmount = sourceItem.getAmount();
            boolean takeAll = amount <= 0
                || amount >= totalAmount
                || sourceEntry.getInstanceType() != null;
            int takeAmount = takeAll ? totalAmount : amount;
            if (isNormalItemEntry(sourceEntry)
                && (!hasUnreservedNormalItem(
                    state.getAccountId(), sourceEntry.getItemId(), takeAmount)
                    || sourceEntry.getQuantity() - reservedEntryAmount(
                        state.getAccountId(), sourceEntry.getInventoryEntryId()) < takeAmount)) {
                return null;
            }
            if (takeAll) {
                removeDisplayedEntryAfterMove(state, sourceEntry);
            } else {
                reduceDisplayedEntryQuantity(state, sourceEntry, sourceEntry.getQuantity() - takeAmount);
            }
            requestManagedInventoryUiRefresh(astPlayer, false);
            ItemStack result = sourceItem.clone();
            result.setAmount(takeAmount);
            return result;
        }
    }

    private void replaceEntryQuantity(
        @NotNull PlayerInventoryState state,
        @NotNull InventoryEntryModel targetEntry,
        long newQuantity
    ) {
        List<InventoryEntryModel> entries = new ArrayList<>(state.snapshotEntries(targetEntry.getInventoryId()).stream()
            .filter(e -> !e.isDeleted())
            .toList());
        for (int index = 0; index < entries.size(); index++) {
            InventoryEntryModel candidate = entries.get(index);
            if (!candidate.getInventoryEntryId().equals(targetEntry.getInventoryEntryId())) {
                continue;
            }
            entries.set(index, withQuantity(candidate, newQuantity, state.getAccountId()));
            state.replaceEntries(targetEntry.getInventoryId(), entries);
            return;
        }
    }

    private void reduceDisplayedEntryQuantity(
        @NotNull PlayerInventoryState state,
        @NotNull InventoryEntryModel sourceEntry,
        long newQuantity
    ) {
        replaceEntryQuantity(state, sourceEntry, newQuantity);
    }

    private void removeHotbarEntryAfterMove(
        @NotNull PlayerInventoryState state,
        @NotNull InventoryEntryModel sourceEntry
    ) {
        List<InventoryEntryModel> remaining = state.snapshotEntries(sourceEntry.getInventoryId()).stream()
            .filter(entry -> !entry.isDeleted())
            .filter(entry -> !entry.getInventoryEntryId().equals(sourceEntry.getInventoryEntryId()))
            .toList();
        state.replaceEntries(sourceEntry.getInventoryId(), remaining);
        state.setSelectedHotbarSlot(null);
    }

    private void removeDisplayedEntryAfterMove(
        @NotNull PlayerInventoryState state,
        @NotNull InventoryEntryModel sourceEntry
    ) {
        List<InventoryEntryModel> remaining = state.snapshotEntries(sourceEntry.getInventoryId()).stream()
            .filter(e -> !e.isDeleted())
            .filter(e -> !e.getInventoryEntryId().equals(sourceEntry.getInventoryEntryId()))
            .sorted(DISPLAYED_ENTRY_SLOT_ORDER)
            .toList();
        state.replaceEntries(sourceEntry.getInventoryId(), remaining);
        compactInventoryEntriesAfterRemoval(state, sourceEntry.getInventoryId());
    }

    /**
     * 装備交換で外れる装備を、BAG の利用可能範囲へ安全に戻せるか判定します。
     * 容量外スロットのアイテムを移動しても通常範囲は空かないため、空きがなければ交換を拒否します。
     */
    private boolean canReturnReplacedEquipment(
        @NotNull PlayerInventoryState state,
        @NotNull InventoryEntryModel sourceEntry,
        boolean sourceIsHotbar,
        @Nullable ItemStack replacedItem
    ) {
        if (replacedItem == null || replacedItem.getType() == Material.AIR) {
            return true;
        }
        ItemReference replacedReference = itemReferenceResolver.resolve(replacedItem);
        if (replacedReference == null || itemReferenceResolver.resolveItemModel(replacedReference) == null) {
            return false;
        }
        InventoryModel bag = state.findInventory(DEFAULT_PROFILE, InventoryType.BAG);
        if (bag == null || !bag.isEnabled()) {
            return false;
        }
        int capacity = state.getBagSlotCapacity();
        Set<Integer> usedSlots = collectUsedSlots(state, bag);
        if (!sourceIsHotbar && sourceEntry.getInventoryId().equals(bag.getInventoryId())) {
            Integer sourceSlot = sourceEntry.getSlotIndex();
            if (sourceSlot != null && NormalInventoryLayout.isManagedSlot(sourceSlot, capacity)) {
                usedSlots.remove(sourceSlot);
            }
        }
        return findNextFreeSlot(bag, usedSlots) != null;
    }

    private boolean returnReplacedItemToOwnedInventory(
        @NotNull AstPlayer astPlayer,
        @Nullable ItemStack replacedItem
    ) {
        if (replacedItem == null || replacedItem.getType() == Material.AIR) {
            return true;
        }
        return returnItemToOwnedInventory(astPlayer, replacedItem.clone()) != null;
    }

    /**
     * オーブ等の state 差分 mutation 後に、現在表示中の BAG と HOTBAR を Bukkit inventory へ再描画します。
     * 装備ロードアウトを保存し直さず、次 tick の再同期も既存共通経路へ委譲します。
     * 通常インベントリを反映しないモードでは、即時描画も次 tick の予約も行いません。
     *
     * @param astPlayer 対象プレイヤー
     */
    public void refreshManagedInventoryUi(@NotNull AstPlayer astPlayer) {
        requestManagedInventoryUiRefresh(astPlayer, true);
    }

    /** APIで削除・譲渡済みと確定した装備参照を、保存対象stateから破棄します。 */
    public void discardUnavailableEquipmentInstance(
        @NotNull UUID accountId,
        @NotNull UUID equipmentInstanceId
    ) {
        PlayerInventoryState state = getState(accountId);
        if (state == null) {
            throw new IllegalStateException("Inventory state is unavailable for account " + accountId);
        }
        state.discardUnavailableEquipmentInstance(equipmentInstanceId);
    }

    /**
     * 外部原子操作の照合で生じたstate cleanupを、現在実行中のaccount lane内から直接保存します。
     * 呼び出し側は同laneへ再enqueueせず、成功するまでoperationIdを保持して再試行します。
     */
    public boolean persistReconciledStateNow(@NotNull UUID accountId) {
        PlayerInventoryState state = getState(accountId);
        if (state == null) {
            throw new IllegalStateException("Inventory state is unavailable for account " + accountId);
        }
        return persistence.saveNow(state);
    }

    /** 即時と次 tick の両方でモードを検証して、通常プレイ用の所持品だけを再描画します。 */
    private void requestManagedInventoryUiRefresh(@NotNull AstPlayer astPlayer, boolean includeHotbar) {
        if (!astPlayer.getAccount().getMode().shouldReflectInventoryToGui()) {
            return;
        }
        applyDisplayedInventoryToGui(astPlayer);
        if (includeHotbar) {
            renderHotbarInventory(astPlayer);
        }
        astPlayer.getBukkit().updateInventory();

        io.github.maaasu.astralRecord.AstralRecord plugin = io.github.maaasu.astralRecord.AstralRecord.getInstance();
        if (plugin == null) {
            return;
        }
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (!astPlayer.getAccount().getMode().shouldReflectInventoryToGui()
                || !astPlayer.getBukkit().isOnline()) {
                return;
            }
            applyDisplayedInventoryToGui(astPlayer);
            if (includeHotbar) {
                renderHotbarInventory(astPlayer);
            }
            astPlayer.getBukkit().updateInventory();
        });
    }

    /** 表示予約を反映した entry。予約で全量が隠れる場合は {@code null} を返します。 */
    private @Nullable InventoryEntryModel displayEntryForGui(
        @NotNull UUID accountId,
        @NotNull InventoryEntryModel entry
    ) {
        if (entry.isDeleted()) {
            return null;
        }
        int reserved = reservedQuantity(accountId, entry.getInventoryEntryId());
        if (reserved <= 0) {
            return entry;
        }
        long remaining = entry.getQuantity() - reserved;
        return remaining <= 0 ? null : withQuantity(entry, remaining, accountId);
    }

    /** 表示予約を差し引き、BAG は見た目だけを通常の前詰め規則へ並べ替えます。 */
    private @NotNull List<InventoryEntryModel> displayEntriesForGui(
        @NotNull PlayerInventoryState state,
        @NotNull InventoryModel inventory,
        @NotNull List<InventoryEntryModel> sourceEntries
    ) {
        List<InventoryEntryModel> visible = sourceEntries.stream()
            .map(entry -> displayEntryForGui(state.getAccountId(), entry))
            .filter(Objects::nonNull)
            .sorted(Comparator.<InventoryEntryModel, Integer>comparing(
                entry -> entry.getSlotIndex() == null ? Integer.MAX_VALUE : entry.getSlotIndex()
            ).thenComparing(InventoryEntryModel::getCreatedAt))
            .toList();
        if (inventory.getInventoryType() != InventoryType.BAG) {
            return visible;
        }
        List<InventoryEntryModel> compacted = new ArrayList<>(visible.size());
        int nextSlot = NormalInventoryLayout.DB_SLOT_START;
        for (InventoryEntryModel entry : visible) {
            compacted.add(withSlot(entry, nextSlot++, state.getAccountId()));
        }
        return compacted;
    }

    private int reservedQuantity(@NotNull UUID accountId, @NotNull UUID inventoryEntryId) {
        Map<UUID, Integer> reserved = temporarilyHiddenEntryQuantitiesByAccount.get(accountId);
        return reserved == null ? 0 : Math.max(0, reserved.getOrDefault(inventoryEntryId, 0));
    }

    /** 通常インベントリを反映するモードの場合だけ、保持中の BAG を描画します。 */
    private void applyDisplayedInventoryToGui(@NotNull AstPlayer astPlayer) {
        if (!astPlayer.getAccount().getMode().shouldReflectInventoryToGui()) {
            return;
        }
        PlayerInventoryState state = getState(astPlayer.getAccount().getUuid());
        if (state == null) {
            return;
        }
        InventoryModel inventory = state.findInventory(DEFAULT_PROFILE, InventoryType.BAG);
        applyInventoryToBukkit(astPlayer, state, inventory);
    }

    /**
     * 表示中インベントリ上の Bukkit スロットに対応する正本 entry を返します。
     *
     * @param astPlayer 対象プレイヤー
     * @param sourceBukkitSlot 表示中インベントリ上の Bukkit スロット
     * @return 対応する entry。見つからない場合は null
     */
    public @Nullable InventoryEntryModel getDisplayedEntryAtBukkitSlot(
        @NotNull AstPlayer astPlayer,
        int sourceBukkitSlot
    ) {
        PlayerInventoryState state = getState(astPlayer.getAccount().getUuid());
        if (state == null) {
            return null;
        }
        return findDisplayedEntryAtBukkitSlot(state, sourceBukkitSlot);
    }

    /**
     * BAG またはホットバーの Bukkit スロットに対応する正本 entry を返します。
     *
     * @param astPlayer 対象プレイヤー
     * @param sourceBukkitSlot Bukkit PlayerInventory のスロット番号
     * @return 対応する entry。対象がなければ null
     */
    public @Nullable InventoryEntryModel getOwnedEntryAtBukkitSlot(
        @NotNull AstPlayer astPlayer,
        int sourceBukkitSlot
    ) {
        PlayerInventoryState state = getState(astPlayer.getAccount().getUuid());
        if (state == null) {
            return null;
        }
        return sourceBukkitSlot >= 0 && sourceBukkitSlot <= 8
            ? findHotbarEntryBySlot(state, sourceBukkitSlot + 1)
            : findDisplayedEntryAtBukkitSlot(state, sourceBukkitSlot);
    }

    /**
     * 表示中インベントリ上の Bukkit スロットに対応する正本 entry からアイテムモデルを返します。
     *
     * @param astPlayer 対象プレイヤー
     * @param sourceBukkitSlot 表示中インベントリ上の Bukkit スロット
     * @return 対応するアイテムモデル。見つからない場合は null
     */
    public @Nullable ItemModel getDisplayedItemModelAtBukkitSlot(
        @NotNull AstPlayer astPlayer,
        int sourceBukkitSlot
    ) {
        return resolveItemModel(getDisplayedEntryAtBukkitSlot(astPlayer, sourceBukkitSlot));
    }

    /**
     * BAG またはホットバーの Bukkit スロットにあるアイテムモデルを返します。
     *
     * @param astPlayer 対象プレイヤー
     * @param sourceBukkitSlot Bukkit PlayerInventory のスロット番号
     * @return 対応するモデル。対象がなければ null
     */
    public @Nullable ItemModel getOwnedItemModelAtBukkitSlot(
        @NotNull AstPlayer astPlayer,
        int sourceBukkitSlot
    ) {
        PlayerInventoryState state = getState(astPlayer.getAccount().getUuid());
        if (state == null) {
            return null;
        }
        InventoryEntryModel entry = sourceBukkitSlot >= 0 && sourceBukkitSlot <= 8
            ? findHotbarEntryBySlot(state, sourceBukkitSlot + 1)
            : findDisplayedEntryAtBukkitSlot(state, sourceBukkitSlot);
        return resolveItemModel(entry);
    }

    private @Nullable InventoryEntryModel findDisplayedEntryAtBukkitSlot(
        @NotNull PlayerInventoryState state,
        int sourceBukkitSlot
    ) {
        if (!NormalInventoryLayout.isManagedGuiSlot(sourceBukkitSlot)) {
            return null;
        }
        InventoryModel inventory = state.findInventory(DEFAULT_PROFILE, InventoryType.BAG);
        if (inventory == null) {
            return null;
        }
        int dbSlot = NormalInventoryLayout.toDbSlotIndex(sourceBukkitSlot, state.getBagScrollRow());
        for (InventoryEntryModel entry : displayEntriesForGui(
            state,
            inventory,
            state.snapshotEntries(inventory.getInventoryId())
        )) {
            if (entry.isDeleted()) {
                continue;
            }
            if (entry.getSlotIndex() != null && entry.getSlotIndex() == dbSlot) {
                return entry;
            }
        }
        return null;
    }

    // ---------------------------------------------------------------
    // ACCESSORY_SLOT
    // ---------------------------------------------------------------

    public void applyAccessorySlotInventoryToGui(@NotNull AstPlayer astPlayer) {
        if (!astPlayer.getAccount().getMode().shouldReflectInventoryToGui()) {
            return;
        }
        Player bukkitPlayer = astPlayer.getBukkit();
        ItemStack[] snapshot = new ItemStack[AccessorySlotLayout.SLOT_MAX + 1];
        snapshot[AccessorySlotLayout.SLOT_OFF_HAND] = itemOrAir(getAccessorySnapshotItem(astPlayer, AccessorySlotLayout.SLOT_OFF_HAND));
        AccessorySlotLayout.applySnapshot(bukkitPlayer, snapshot);
        bukkitPlayer.updateInventory();
    }

    public void saveAccessorySlotSnapshot(@NotNull AstPlayer astPlayer) {
        syncCurrentEquipmentState(astPlayer);
    }

    /**
     * アクティブなロードアウトのスキルブックを表示用 ItemStack として返します。
     *
     * @param astPlayer 対象プレイヤー
     * @return 装備中のスキルブック。未装備または解決不能なら null
     */
    public @Nullable ItemStack getSkillbookSnapshotItem(@NotNull AstPlayer astPlayer) {
        EquipmentLoadoutSlotModel slot = getSkillbookLoadoutSlot(astPlayer);
        if (slot == null) {
            return null;
        }
        return itemStackResolver.resolveForEquippedDisplay(toInventoryEntry(slot),
            astPlayer.getAccount().getUuid(), equippedSetCounts(astPlayer.getAccount().getUuid()));
    }

    /**
     * 装備中のスキルブックのマスタが指定する使用許可を返します。
     *
     * @param astPlayer 対象プレイヤー
     * @return スキル参照一覧。未装備またはマスタ解決不能なら空
     */
    public @NotNull List<String> getEquippedSkillbookUsableSkills(@NotNull AstPlayer astPlayer) {
        EquipmentLoadoutSlotModel slot = getSkillbookLoadoutSlot(astPlayer);
        if (slot == null) {
            return List.of();
        }
        EquipmentInstance instance = itemService.findLoadedEquipmentInstanceById(
            slot.getEquipmentInstanceId().toString());
        if (instance == null) {
            return List.of();
        }
        ItemModel model = itemService.findLoadedById(instance.getItemId());
        if (model == null || model.getEquipment() == null
            || model.getEquipment().getSlot() != ItemEquipmentSlot.SKILLBOOK
            || !EquipmentRequirementService.check(astPlayer, model.getEquipment()).allowed()) {
            return List.of();
        }
        if (!NexusScripture.ITEM_ID.equals(model.getId())) {
            return model.getEquipment().getUsableSkills();
        }
        Set<String> skills = new LinkedHashSet<>();
        for (var book : instance.getNexusRegisteredBooks()) {
            ItemModel registered = itemService.findLoadedById(book.getItemId());
            if (registered != null && registered.getEquipment() != null
                && registered.getEquipment().getSlot() == ItemEquipmentSlot.SKILLBOOK
                && EquipmentRequirementService.check(astPlayer, registered.getEquipment()).allowed()) {
                skills.addAll(registered.getEquipment().getUsableSkills());
            }
        }
        return List.copyOf(skills);
    }

    /** 装備交換や保管を経由せず編集画面から選べる、通常所持品のスキルブック一覧です。 */
    public @NotNull List<EquipmentInstance> getInventorySkillbooks(@NotNull UUID accountId) {
        PlayerInventoryState state = getState(accountId);
        if (state == null) return List.of();
        synchronized (state) {
            List<EquipmentInstance> result = new ArrayList<>();
            for (InventoryType type : List.of(InventoryType.BAG, InventoryType.HOTBAR)) {
                InventoryModel inventory = state.findInventory(DEFAULT_PROFILE, type);
                if (inventory == null || inventory.isDeleted() || !inventory.isEnabled()) continue;
                for (InventoryEntryModel entry : state.snapshotEntries(inventory.getInventoryId())) {
                    if (entry.isDeleted() || entry.getInstanceId() == null) continue;
                    EquipmentInstance instance = itemService.findLoadedEquipmentInstanceById(entry.getInstanceId().toString());
                    ItemModel item = instance == null ? null : itemService.findLoadedById(instance.getItemId());
                    if (item != null && item.getEquipment() != null
                        && item.getEquipment().getSlot() == ItemEquipmentSlot.SKILLBOOK
                        && accountId.toString().equalsIgnoreCase(instance.getAccountId())) {
                        result.add(instance);
                    }
                }
            }
            return List.copyOf(result);
        }
    }

    /**
     * アクティブなスキルブックスロットをローカル状態から取得します。
     *
     * @param astPlayer 対象プレイヤー
     * @return 有効なスロット。未装備なら null
     */
    private @Nullable EquipmentLoadoutSlotModel getSkillbookLoadoutSlot(@NotNull AstPlayer astPlayer) {
        EquipmentLoadoutModel loadout = getActiveEquipmentLoadout(astPlayer.getAccount().getUuid());
        if (loadout == null) {
            return null;
        }
        for (EquipmentLoadoutSlotModel slot : loadout.getSlots()) {
            if (!slot.isDeleted() && SLOT_TYPE_SKILLBOOK.equalsIgnoreCase(slot.getSlotType())
                && slot.getSlotIndex() == 0 && slot.getEquipmentInstanceId() != null) {
                return slot;
            }
        }
        return null;
    }

    /**
     * 描画用 ItemStack を生成せず現在のスキルブック個体 ID を返します。
     *
     * @param astPlayer 対象プレイヤー
     * @return 装備中の個体 ID。未装備なら null
     */
    private @Nullable UUID getSkillbookInstanceId(@NotNull AstPlayer astPlayer) {
        EquipmentLoadoutSlotModel slot = getSkillbookLoadoutSlot(astPlayer);
        return slot == null ? null : slot.getEquipmentInstanceId();
    }

    public @Nullable ItemStack getAccessorySnapshotItem(@NotNull AstPlayer astPlayer, int slotIndex) {
        if (!AccessorySlotLayout.isManagedSlot(slotIndex)) {
            return null;
        }
        int loadoutSlotIndex = toAccessoryLoadoutSlotIndex(slotIndex);
        if (loadoutSlotIndex < 0) {
            return null;
        }
        EquipmentLoadoutModel loadout = getActiveEquipmentLoadout(astPlayer.getAccount().getUuid());
        if (loadout == null || loadout.getSlots().isEmpty()) {
            return null;
        }
        for (EquipmentLoadoutSlotModel slot : loadout.getSlots()) {
            if (slot.isDeleted()) {
                continue;
            }
            if (!SLOT_TYPE_ACCESSORY.equalsIgnoreCase(slot.getSlotType())) {
                continue;
            }
            if (slot.getSlotIndex() != loadoutSlotIndex) {
                continue;
            }
            if (slot.getEquipmentInstanceId() == null) {
                continue;
            }
            ItemStack item = itemStackResolver.resolveForEquippedDisplay(
                toInventoryEntry(slot),
                astPlayer.getAccount().getUuid(),
                equippedSetCounts(astPlayer.getAccount().getUuid()));
            if (item == null || item.getType() == Material.AIR) {
                continue;
            }
            return item;
        }
        return null;
    }

    /**
     * オフハンドを含む全アクセサリスロットのスナップショットを返します。
     *
     * @param astPlayer 対象プレイヤー
     * @return slotIndex と配列 index が一致するスナップショット
     */
    public @NotNull ItemStack[] getAccessorySnapshotItems(@NotNull AstPlayer astPlayer) {
        ItemStack[] items = new ItemStack[AccessorySlotLayout.SLOT_MAX + 1];
        for (int slotIndex = AccessorySlotLayout.SLOT_MIN; slotIndex <= AccessorySlotLayout.SLOT_MAX; slotIndex++) {
            items[slotIndex] = getAccessorySnapshotItem(astPlayer, slotIndex);
        }
        return items;
    }

    public @NotNull List<ItemStack> getEquippedAccessorySnapshotItems(@NotNull AstPlayer astPlayer) {
        List<ItemStack> items = new ArrayList<>();
        for (int slot = AccessorySlotLayout.SLOT_OFF_HAND; slot <= AccessorySlotLayout.SLOT_MAX; slot++) {
            ItemStack item = getAccessorySnapshotItem(astPlayer, slot);
            if (item != null && item.getType() != Material.AIR) {
                items.add(item);
            }
        }
        return items;
    }

    public void refreshEquipmentInstanceDisplay(
        @NotNull AstPlayer astPlayer,
        @NotNull EquipmentInstance instance
    ) {
        ItemModel model = itemService.findLoadedById(instance.getItemId());
        if (model == null) {
            return;
        }
        UUID accountId = astPlayer.getAccount().getUuid();
        String metadataJson = findEquipmentMetadata(accountId, instance.getEquipmentInstanceId());
        ItemStack updated = itemStackFactory.create(
            model,
            instance,
            1,
            metadataJson
        );
        ItemStack equippedUpdated = itemStackFactory.create(
            model,
            instance,
            1,
            metadataJson,
            equippedSetCounts(accountId)
        );
        if (equippedUpdated == null) {
            equippedUpdated = updated;
        }
        String instanceId = instance.getEquipmentInstanceId();
        PlayerInventory inventory = astPlayer.getBukkit().getInventory();
        int heldSlot = inventory.getHeldItemSlot();
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            if (isSameEquipmentInstance(inventory.getItem(slot), instanceId)) {
                inventory.setItem(slot, slot == heldSlot ? equippedUpdated.clone() : updated.clone());
            }
        }
        if (isSameEquipmentInstance(inventory.getHelmet(), instanceId)) {
            inventory.setHelmet(equippedUpdated.clone());
        }
        if (isSameEquipmentInstance(inventory.getChestplate(), instanceId)) {
            inventory.setChestplate(equippedUpdated.clone());
        }
        if (isSameEquipmentInstance(inventory.getLeggings(), instanceId)) {
            inventory.setLeggings(equippedUpdated.clone());
        }
        if (isSameEquipmentInstance(inventory.getBoots(), instanceId)) {
            inventory.setBoots(equippedUpdated.clone());
        }
        if (isSameEquipmentInstance(inventory.getItemInOffHand(), instanceId)) {
            inventory.setItemInOffHand(equippedUpdated.clone());
        }
        astPlayer.getBukkit().updateInventory();
    }

    /**
     * logout/disable保存直前に、raw ItemStack内の装備個体をロード済みAPI正本から再構築します。
     * managed装備が譲渡・削除済み、所有者不一致、cache欠落ならraw snapshotを信用せず除去します。
     *
     * @param astPlayer 保存対象プレイヤー
     */
    public void refreshEquipmentDisplaysForSave(@NotNull AstPlayer astPlayer) {
        if (!astPlayer.getAccount().getMode().shouldReflectInventoryToGui()) {
            return;
        }
        PlayerInventory inventory = astPlayer.getBukkit().getInventory();
        UUID accountId = astPlayer.getAccount().getUuid();
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            ItemStack current = inventory.getItem(slot);
            UUID instanceId = readEquipmentInstanceId(current);
            if (instanceId == null) {
                continue;
            }
            inventory.setItem(slot, resolveEquipmentItemForDisplay(accountId, instanceId));
        }
        astPlayer.getBukkit().updateInventory();
    }

    /** metadata snapshot内のmanaged装備だけを現在個体へ置換し、vanilla/unmanaged itemは維持します。 */
    private @NotNull ItemStack[] resolveEquipmentSnapshotForDisplay(
        @NotNull UUID accountId,
        @NotNull ItemStack[] snapshot
    ) {
        ItemStack[] resolved = snapshot.clone();
        for (int slot = 0; slot < resolved.length; slot++) {
            UUID instanceId = readEquipmentInstanceId(resolved[slot]);
            if (instanceId != null) {
                resolved[slot] = resolveEquipmentItemForDisplay(accountId, instanceId);
            }
        }
        return resolved;
    }

    /** managed装備の inventory entry metadata を cache-only で解決します。 */
    private @Nullable String findEquipmentMetadata(
        @NotNull UUID accountId,
        @NotNull String equipmentInstanceId
    ) {
        PlayerInventoryState state = getState(accountId);
        if (state == null) {
            return null;
        }
        for (InventoryModel inventory : state.snapshotInventories()) {
            for (InventoryEntryModel entry : state.snapshotEntries(inventory.getInventoryId())) {
                if (entry.isDeleted()
                    || !"EQUIPMENT".equalsIgnoreCase(entry.getInstanceType())
                    || entry.getInstanceId() == null
                    || !equipmentInstanceId.equalsIgnoreCase(entry.getInstanceId().toString())) {
                    continue;
                }
                return entry.getMetadataJson();
            }
        }
        return null;
    }

    /** managed装備をcache-onlyで現在表示へ解決します。 */
    private @NotNull ItemStack resolveEquipmentItemForDisplay(
        @NotNull UUID accountId,
        @NotNull UUID instanceId
    ) {
        EquipmentInstance instance = itemService.findLoadedEquipmentInstanceById(instanceId.toString());
        if (instance == null || !instance.getAccountId().equalsIgnoreCase(accountId.toString())) {
            return new ItemStack(Material.AIR);
        }
        ItemModel model = itemService.findLoadedById(instance.getItemId());
        return model == null
            ? new ItemStack(Material.AIR)
            : itemStackFactory.create(
                model,
                instance,
                1,
                findEquipmentMetadata(accountId, instanceId.toString())
            );
    }

    public void moveToAccessorySlot(
        @NotNull AstPlayer astPlayer,
        @NotNull InventoryEntryModel entry,
        int slotIndex
    ) {
        AccessorySlotType slotType = AccessorySlotType.fromSlotIndex(slotIndex);
        ItemModel model = resolveItemModel(entry);
        if (slotType == null || !slotType.isAccessory() || model == null || model.getEquipment() == null
            || !slotType.matchesEquipmentTag(model.getEquipment().getTag())) {
            return;
        }
        PlayerInventoryState state = getState(astPlayer.getAccount().getUuid());
        if (state == null) {
            return;
        }
        int loadoutSlotIndex = toAccessoryLoadoutSlotIndex(slotIndex);
        if (ensureActiveEquipmentLoadout(state.getAccountId()) != null && loadoutSlotIndex >= 0) {
            ItemStack itemStack = itemStackResolver.resolve(entry, state.getAccountId());
            state.upsertActiveLoadoutSlot(DEFAULT_PROFILE, SLOT_TYPE_ACCESSORY,
                loadoutSlotIndex, readEquipmentInstanceId(itemStack), state.getAccountId());
        }
        EquipmentType.fromAccessorySlotIndex(slotIndex)
            .applyTo(
                astPlayer.getBukkit().getInventory(),
                itemStackResolver.resolveForEquippedDisplay(
                    entry, state.getAccountId(), equippedSetCounts(state.getAccountId())));
        astPlayer.getBukkit().updateInventory();
    }

    private void updateAccessorySnapshotSlot(
        @NotNull PlayerInventoryState state,
        int accessorySlot,
        @Nullable ItemStack itemStack
    ) {
        if (!AccessorySlotLayout.isManagedSlot(accessorySlot)) {
            return;
        }
        int loadoutSlotIndex = toAccessoryLoadoutSlotIndex(accessorySlot);
        if (loadoutSlotIndex < 0) {
            return;
        }
        if (ensureActiveEquipmentLoadout(state.getAccountId()) == null) {
            return;
        }
        state.upsertActiveLoadoutSlot(DEFAULT_PROFILE, SLOT_TYPE_ACCESSORY,
            loadoutSlotIndex, readEquipmentInstanceId(itemStack), state.getAccountId());
    }

    private int toAccessoryLoadoutSlotIndex(int accessorySlot) {
        return AccessorySlotLayout.isManagedSlot(accessorySlot) ? accessorySlot - 1 : -1;
    }

    private int findAccessoryTargetSlot(@NotNull AstPlayer astPlayer, @Nullable String equipmentTag) {
        for (AccessorySlotType type : AccessorySlotType.values()) {
            if (!type.matchesEquipmentTag(equipmentTag)) {
                continue;
            }
            if (getAccessorySnapshotItem(astPlayer, type.getSlotIndex()) == null) {
                return type.getSlotIndex();
            }
        }
        return -1;
    }

    // ---------------------------------------------------------------
    // canPlace / type resolution
    // ---------------------------------------------------------------

    public boolean canPlaceInEquipmentGuiSlot(
        @Nullable ItemStack itemStack,
        @Nullable EquipmentType equipmentType,
        @Nullable AccessorySlotType accessorySlotType
    ) {
        if (itemStack == null || itemStack.getType() == Material.AIR) {
            return true;
        }
        return canPlaceInEquipmentGuiSlot(itemReferenceResolver.resolve(itemStack), equipmentType, accessorySlotType);
    }

    /**
     * ItemStack の装備種別とプレイヤー条件を検証し、条件未達時は理由を通知します。
     *
     * @param astPlayer 判定対象プレイヤー
     * @param itemStack 判定対象 ItemStack
     * @param equipmentType 対象装備種別
     * @param accessorySlotType 種類別アクセサリ枠
     * @return 配置可能な場合は {@code true}
     */
    public boolean canPlaceInEquipmentGuiSlot(
        @NotNull AstPlayer astPlayer,
        @Nullable ItemStack itemStack,
        @Nullable EquipmentType equipmentType,
        @Nullable AccessorySlotType accessorySlotType
    ) {
        if (itemStack == null || itemStack.getType() == Material.AIR) {
            return true;
        }
        return canPlaceInEquipmentGuiSlot(
            astPlayer,
            itemReferenceResolver.resolve(itemStack),
            equipmentType,
            accessorySlotType
        );
    }

    /**
     * inventory entry を正本として、指定装備スロットへ配置可能か判定します。
     *
     * @param entry 判定対象 entry
     * @param equipmentType 対象装備種別
     * @param accessorySlotType 種類別アクセサリ枠。防具・オフハンドの場合は null
     * @return 配置可能な場合 true
     */
    public boolean canPlaceInEquipmentGuiSlot(
        @Nullable InventoryEntryModel entry,
        @Nullable EquipmentType equipmentType,
        @Nullable AccessorySlotType accessorySlotType
    ) {
        if (entry == null) {
            return true;
        }
        return canPlaceInEquipmentGuiSlot(resolveItemReference(entry), equipmentType, accessorySlotType);
    }

    /**
     * inventory entry の装備種別とプレイヤー条件を検証し、条件未達時は理由を通知します。
     *
     * @param astPlayer 判定対象プレイヤー
     * @param entry 判定対象 entry
     * @param equipmentType 対象装備種別
     * @param accessorySlotType 種類別アクセサリ枠
     * @return 配置可能な場合は {@code true}
     */
    public boolean canPlaceInEquipmentGuiSlot(
        @NotNull AstPlayer astPlayer,
        @Nullable InventoryEntryModel entry,
        @Nullable EquipmentType equipmentType,
        @Nullable AccessorySlotType accessorySlotType
    ) {
        if (entry == null) {
            return true;
        }
        return canPlaceInEquipmentGuiSlot(
            astPlayer,
            resolveItemReference(entry),
            equipmentType,
            accessorySlotType
        );
    }

    private boolean canPlaceInEquipmentGuiSlot(
        @NotNull AstPlayer astPlayer,
        @Nullable ItemReference reference,
        @Nullable EquipmentType equipmentType,
        @Nullable AccessorySlotType accessorySlotType
    ) {
        if (!canPlaceInEquipmentGuiSlot(reference, equipmentType, accessorySlotType)) {
            return false;
        }
        ItemModel model = itemReferenceResolver.resolveItemModel(reference);
        return model != null
            && model.getEquipment() != null
            && EquipmentRequirementService.checkAndNotify(astPlayer, model.getEquipment());
    }

    private boolean canPlaceInEquipmentGuiSlot(
        @Nullable ItemReference reference,
        @Nullable EquipmentType equipmentType,
        @Nullable AccessorySlotType accessorySlotType
    ) {
        if (reference == null || ItemCategory.fromApiValue(reference.category()) != ItemCategory.EQUIPMENT) {
            return false;
        }
        ItemModel model = itemReferenceResolver.resolveItemModel(reference);
        if (model == null || model.getEquipment() == null) {
            return false;
        }
        ItemEquipmentSlot itemSlot = model.getEquipment().getSlot();
        if (accessorySlotType != null) {
            return itemSlot == ItemEquipmentSlot.ACCESSORY
                && accessorySlotType.matchesEquipmentTag(model.getEquipment().getTag());
        }
        return EquipmentType.fromItemEquipmentSlot(itemSlot) == equipmentType;
    }

    /**
     * inventory entry の equipment tag からアクセサリ種別を解決します。
     *
     * @param entry 解決対象 entry
     * @return 対応するアクセサリ種別。アクセサリでない場合や tag 未対応の場合は null
     */
    public @Nullable AccessorySlotType getAccessorySlotTypeForEntry(@Nullable InventoryEntryModel entry) {
        if (entry == null) {
            return null;
        }
        ItemModel model = resolveItemModel(entry);
        if (model == null || model.getEquipment() == null
            || model.getEquipment().getSlot() != ItemEquipmentSlot.ACCESSORY) {
            return null;
        }
        return AccessorySlotType.fromEquipmentTag(model.getEquipment().getTag());
    }

    public @NotNull EquipmentType getEquipmentTypeForItem(@Nullable ItemStack itemStack) {
        if (itemStack == null || itemStack.getType() == Material.AIR) {
            return EquipmentType.UNSUPPORTED;
        }
        return getEquipmentType(resolveItemReference(itemStack));
    }

    /**
     * inventory entry を正本として、装備種別を解決します。
     *
     * @param entry 解決対象 entry
     * @return 解決できた装備種別。非装備または未対応の場合は {@link EquipmentType#UNSUPPORTED}
     */
    public @NotNull EquipmentType getEquipmentTypeForEntry(@Nullable InventoryEntryModel entry) {
        return getEquipmentType(resolveItemReference(entry));
    }

    private @NotNull EquipmentType getEquipmentType(@Nullable ItemReference reference) {
        if (reference == null || ItemCategory.fromApiValue(reference.category()) != ItemCategory.EQUIPMENT) {
            return EquipmentType.UNSUPPORTED;
        }
        ItemModel model = itemReferenceResolver.resolveItemModel(reference);
        if (model == null || model.getEquipment() == null) {
            return EquipmentType.UNSUPPORTED;
        }
        return EquipmentType.fromItemEquipmentSlot(model.getEquipment().getSlot());
    }

    // ---------------------------------------------------------------
    // return-to-owned
    // ---------------------------------------------------------------

    public @Nullable InventoryType returnItemToOwnedInventory(
        @NotNull AstPlayer astPlayer,
        @Nullable ItemStack itemStack
    ) {
        if (itemStack == null || itemStack.getType() == Material.AIR) {
            return null;
        }
        ItemStack original = GuiItemState.restoreEquipment(itemStack);
        return returnResolvedItemToOwnedInventory(astPlayer, itemReferenceResolver.resolve(original), original.getAmount());
    }

    /**
     * 確定前に保護が判明した装備を返却します。バッグが満杯でも容量外の枠へ保持します。
     *
     * @param astPlayer 返却先の所有者
     * @param stack 一時保持していた装備
     * @return 返却先。所有者または状態を確認できない場合は null
     */
    public @Nullable InventoryType returnProtectedEquipmentToOwnedInventory(
        @NotNull AstPlayer astPlayer,
        @NotNull ItemStack stack
    ) {
        UUID accountId = astPlayer.getAccount().getUuid();
        PlayerInventoryState state = getState(accountId);
        String instanceKey = ItemStackFactory.getEquipmentInstanceId(stack);
        UUID instanceId = instanceKey == null ? null : parseUuidOrNull(instanceKey);
        if (state == null || instanceId == null || stack.getAmount() != 1) {
            return null;
        }
        synchronized (state) {
            EquipmentInstance instance = itemService.findLoadedEquipmentInstanceById(instanceKey);
            if (instance == null || !accountId.toString().equalsIgnoreCase(instance.getAccountId())) {
                return null;
            }
            for (InventoryModel inventory : state.snapshotInventories()) {
                if (!inventory.isDeleted() && state.snapshotEntries(inventory.getInventoryId()).stream()
                    .anyMatch(entry -> !entry.isDeleted() && instanceId.equals(equipmentProtectionInstanceId(entry)))) {
                    return inventory.getInventoryType();
                }
            }
            for (EquipmentLoadoutModel loadout : state.snapshotLoadouts(DEFAULT_PROFILE)) {
                if (loadout.getSlots().stream().anyMatch(slot ->
                    !slot.isDeleted() && instanceId.equals(slot.getEquipmentInstanceId()))) {
                    return InventoryType.BAG;
                }
            }

            InventoryModel bag = ensureInventory(state, InventoryType.BAG);
            appendEquipmentToBagWithOverflow(state, bag, instanceId, instance.getItemId());
        }
        saveNow(accountId);
        return InventoryType.BAG;
    }

    /** BAGの空きがなければ、受取済みの個体を容量外へ保持します。state lock 内で呼び出します。 */
    private void appendEquipmentToBagWithOverflow(
        PlayerInventoryState state, InventoryModel bag, UUID instanceId, String itemId
    ) {
        List<InventoryEntryModel> entries = new ArrayList<>(state.snapshotEntries(bag.getInventoryId()));
        Set<Integer> occupiedSlots = collectUsedSlots(state, bag);
        Integer slot = findNextFreeSlot(bag, occupiedSlots);
        if (slot == null) {
            entries.stream().filter(entry -> !entry.isDeleted()).map(InventoryEntryModel::getSlotIndex)
                .filter(Objects::nonNull).forEach(occupiedSlots::add);
            slot = findNextBagOverflowSlot(occupiedSlots, inventoryCapacity(bag));
        }
        entries.add(newEntry(bag.getInventoryId(), slot, ItemCategory.EQUIPMENT.name(), itemId,
            InventoryInstanceType.EQUIPMENT.getCode(), instanceId, 1L, null, state.getAccountId()));
        state.replaceEntries(bag.getInventoryId(), entries);
    }

    /**
     * inventory entry を正本として、対象アイテムを所有インベントリへ戻します。
     * instance entry は metadata も引き継ぎます。
     *
     * @param astPlayer 対象プレイヤー
     * @param entry 返却対象 entry
     * @return 返却先のインベントリ種別。返却できなかった場合は null
     */
    public @Nullable InventoryType returnItemToOwnedInventory(
        @NotNull AstPlayer astPlayer,
        @Nullable InventoryEntryModel entry
    ) {
        if (entry == null || entry.getQuantity() < 1L || entry.getQuantity() > Integer.MAX_VALUE) {
            return null;
        }
        return returnResolvedItemToOwnedInventory(
            astPlayer,
            resolveReturnItemReference(entry),
            Math.toIntExact(entry.getQuantity()),
            entry.getMetadataJson()
        );
    }

    /**
     * 参照情報と個数を指定して、対象アイテムを所有インベントリへ返却します。
     *
     * @param astPlayer 対象プレイヤー
     * @param reference 返却対象アイテム参照
     * @param amount 返却個数
     * @return 返却先インベントリ種別。返却できない場合は null
     */
    public @Nullable InventoryType returnItemToOwnedInventory(
        @NotNull AstPlayer astPlayer,
        @Nullable ItemReference reference,
        int amount
    ) {
        return returnResolvedItemToOwnedInventory(astPlayer, reference, amount);
    }

    private @Nullable InventoryType returnResolvedItemToOwnedInventory(
        @NotNull AstPlayer astPlayer,
        @Nullable ItemReference reference,
        int amount
    ) {
        return returnResolvedItemToOwnedInventory(astPlayer, reference, amount, null);
    }

    private @Nullable InventoryType returnResolvedItemToOwnedInventory(
        @NotNull AstPlayer astPlayer,
        @Nullable ItemReference reference,
        int amount,
        @Nullable String metadataJson
    ) {
        if (reference == null) {
            return null;
        }
        PlayerInventoryState state = getState(astPlayer.getAccount().getUuid());
        if (state == null) {
            return null;
        }
        InventoryType targetType = returnResolvedItemToOwnedInventoryState(
            state, reference, amount, metadataJson);
        if (targetType != null) {
            autoSwitchDisplayedInventory(astPlayer, targetType);
        }
        return targetType;
    }

    /** Bukkit GUI を操作せず、共通の所有インベントリ付与処理だけを全量原子的に適用します。 */
    private @Nullable InventoryType returnResolvedItemToOwnedInventoryState(
        @NotNull PlayerInventoryState state,
        @Nullable ItemReference reference,
        int amount,
        @Nullable String metadataJson
    ) {
        if (reference == null || amount < 1) {
            return null;
        }
        ItemModel model = itemReferenceResolver.resolveItemModel(reference);
        return returnResolvedItemToOwnedInventoryState(
            state, reference, model, amount, metadataJson, true);
    }

    /** 解決済みmodelを使い、必要に応じて未作成inventoryへのAPI I/Oを禁止して共通付与します。 */
    private @Nullable InventoryType returnResolvedItemToOwnedInventoryState(
        @NotNull PlayerInventoryState state,
        @Nullable ItemReference reference,
        @Nullable ItemModel model,
        int amount,
        @Nullable String metadataJson,
        boolean createMissingInventory
    ) {
        if (reference == null || model == null || amount < 1) {
            return null;
        }
        ItemCategory category = ItemCategory.fromApiValue(reference.category());
        InventoryType targetType = resolveTargetInventoryType(model);
        synchronized (state) {
            InventoryModel targetInventory = state.findInventory(DEFAULT_PROFILE, targetType);
            if (targetInventory == null && createMissingInventory) {
                targetInventory = ensureInventory(state, targetType,
                    resolveSlotCapacity(targetType), state.getAccountId(), DEFAULT_PROFILE);
            }
            if (targetInventory == null) {
                return null;
            }
            List<InventoryEntryModel> beforeEntries = state.snapshotEntries(targetInventory.getInventoryId());

            boolean fullyAdded = switch (category) {
                case EQUIPMENT -> addExistingInstanceEntry(state, targetInventory, model,
                    InventoryInstanceType.EQUIPMENT, reference.equipmentInstanceId(), metadataJson) && amount == 1;
                case PET, PET_EGG -> addExistingInstanceEntry(state,targetInventory,model,
                    category==ItemCategory.PET?InventoryInstanceType.PET:InventoryInstanceType.PET_EGG,
                    reference.equipmentInstanceId(),metadataJson)&&amount==1;
                // ルーンは itemId / quantity で管理する通常stack itemです。
                case RUNE -> addStackedItems(state, targetInventory, model, amount) == amount;
                default -> addStackedItems(state, targetInventory, model, amount) == amount;
            };
            if (!fullyAdded) {
                if (!beforeEntries.equals(state.snapshotEntries(targetInventory.getInventoryId()))) {
                    state.replaceEntries(targetInventory.getInventoryId(), beforeEntries);
                }
                return null;
            }
            compactInventoryEntries(state, targetInventory.getInventoryId());
        }
        return targetType;
    }

    private boolean addExistingInstanceEntry(
        @NotNull PlayerInventoryState state,
        @NotNull InventoryModel inventory,
        @NotNull ItemModel model,
        @NotNull InventoryInstanceType instanceType,
        @Nullable String instanceIdValue,
        @Nullable String metadataJson
    ) {
        UUID instanceId = instanceIdValue == null ? null : parseUuidOrNull(instanceIdValue);
        if (instanceId == null) {
            return false;
        }
        Set<Integer> usedSlots = collectUsedSlots(state, inventory);
        Integer slot = findNextFreeSlot(inventory, usedSlots);
        if (slot == null) {
            return false;
        }
        List<InventoryEntryModel> entries = new ArrayList<>(state.snapshotEntries(inventory.getInventoryId()).stream()
            .filter(e -> !e.isDeleted())
            .toList());
        entries.add(newEntry(inventory.getInventoryId(), slot, model.getCategory(),
            model.getId(), instanceType.getCode(), instanceId, 1L, metadataJson, state.getAccountId()));
        state.replaceEntries(inventory.getInventoryId(), entries);
        return true;
    }

    /**
     * 指定インベントリの entry を slot_index を連続値に詰め直します。
     *
     * @param inventoryId 対象 inventoryId
     * @param accountId 操作アカウント
     */
    public void compactInventoryEntries(@NotNull UUID inventoryId, @NotNull UUID accountId) {
        PlayerInventoryState state = getState(accountId);
        if (state == null) {
            return;
        }
        synchronized (state) {
            compactInventoryEntries(state, inventoryId);
        }
    }

    /**
     * BAG を除く通常の圧縮規則で entry の slotIndex を詰め直します。
     *
     * @param state 対象プレイヤーのインベントリ状態
     * @param inventoryId 対象インベントリ ID
     */
    private void compactInventoryEntries(@NotNull PlayerInventoryState state, @NotNull UUID inventoryId) {
        compactInventoryEntries(state, inventoryId, false);
    }

    /**
     * entry の全量移動後に、BAG の容量外 entry も保持したまま表示順を前詰めします。
     * 固定位置に意味がある HOTBAR などは通常の圧縮規則に従います。
     *
     * @param state 対象プレイヤーのインベントリ状態
     * @param inventoryId 全量移動が発生したインベントリ ID
     */
    private void compactInventoryEntriesAfterRemoval(
        @NotNull PlayerInventoryState state,
        @NotNull UUID inventoryId
    ) {
        compactInventoryEntries(state, inventoryId, true);
    }

    /**
     * 指定インベントリの有効 entry を slotIndex 順の連続スロットへ詰め直します。
     *
     * @param state 対象プレイヤーのインベントリ状態
     * @param inventoryId 対象インベントリ ID
     * @param includeBag BAG を圧縮対象に含める場合 true
     */
    private void compactInventoryEntries(
        @NotNull PlayerInventoryState state,
        @NotNull UUID inventoryId,
        boolean includeBag
    ) {
        InventoryModel inventory = state.findInventoryById(inventoryId);
        if (inventory != null && inventory.getInventoryType() == InventoryType.BAG && !includeBag) {
            return;
        }
        List<InventoryEntryModel> entries = state.snapshotEntries(inventoryId).stream()
            .filter(e -> !e.isDeleted())
            .sorted(DISPLAYED_ENTRY_SLOT_ORDER)
            .toList();
        boolean preserveEntriesBeyondCapacity = inventory != null
            && (inventory.getInventoryType() == InventoryType.CURRENCY
                || inventory.getInventoryType() == InventoryType.BAG);
        if (inventory != null && inventory.getInventoryType() == InventoryType.CURRENCY) {
            entries = normalizeCurrencyEntries(state, inventory);
        }
        Set<Integer> reservedBagSlots = inventory != null && inventory.getInventoryType() == InventoryType.BAG
            ? reservedBagSlotIndexes(state, inventory)
            : Set.of();
        int next = NormalInventoryLayout.DB_SLOT_START;
        List<InventoryEntryModel> compacted = new ArrayList<>();
        boolean changed = false;
        for (InventoryEntryModel entry : entries) {
            next = nextUnreservedBagSlot(next, reservedBagSlots);
            if (!preserveEntriesBeyondCapacity && inventory != null && next > inventoryCapacity(inventory)) {
                break;
            }
            Integer current = entry.getSlotIndex();
            if (current != null && current == next) {
                compacted.add(entry);
                next++;
                continue;
            }
            compacted.add(withSlot(entry, next, state.getAccountId()));
            changed = true;
            next++;
        }
        if (changed) {
            state.replaceEntries(inventoryId, compacted);
        }
    }

    private void autoSwitchDisplayedInventory(@NotNull AstPlayer astPlayer, @NotNull InventoryType targetType) {
        if (!astPlayer.getAccount().getMode().shouldReflectInventoryToGui()) {
            return;
        }
        PlayerInventoryState state = getState(astPlayer.getAccount().getUuid());
        if (state == null) {
            return;
        }
        if (targetType == InventoryType.CURRENCY) {
            return;
        }
        if (state.getDisplayedType() == targetType) {
            applyDisplayedInventoryToGui(astPlayer);
            return;
        }
        applyInventoryToGuiNextTick(astPlayer, targetType);
    }

    private void applyInventoryToGuiNextTick(@NotNull AstPlayer astPlayer, @NotNull InventoryType targetType) {
        io.github.maaasu.astralRecord.AstralRecord plugin = io.github.maaasu.astralRecord.AstralRecord.getInstance();
        if (plugin == null) {
            applyInventoryToGui(astPlayer, targetType);
            return;
        }
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (!astPlayer.getBukkit().isOnline()) {
                return;
            }
            applyInventoryToGui(astPlayer, targetType);
        });
    }

    // ---------------------------------------------------------------
    // legacy save / flush integration (kept for backward-compatible callers)
    // ---------------------------------------------------------------

    /**
     * 旧 API: ログアウト直前の即時 flush 用フックです。新実装ではログアウト時の通常 save に統合済みのため、
     * 互換のためのスタブとして残しています。マーケットなど即時整合性が必要な処理は
     * {@link #saveNow(UUID)} を呼び、アカウント別保存キューへ登録してください。
     *
     * @param accountId 対象アカウントID
     */
    public void flushPendingCoalescedWrites(@NotNull UUID accountId) {
        // no-op: 旧実装の coalescer 窓は廃止。LOGOUT 時の save に統合済み。
    }

    /**
     * プラグイン停止時に未完了書き込みの完了待ちを行います。新実装では BukkitScheduler 経由の async save が
     * メインスレッド外で完結するため、特に待機処理は不要ですが、互換のためのフックを残しています。
     *
     * @param timeoutMillis 最大待機時間（ミリ秒）
     */
    public void awaitPendingWrites(long timeoutMillis) {
        persistence.awaitShutdown(timeoutMillis);
    }

    // ---------------------------------------------------------------
    // GUI helpers (Bukkit-side)
    // ---------------------------------------------------------------

    private void clearGuiInventory(@NotNull Player bukkitPlayer) {
        var inventory = bukkitPlayer.getInventory();
        inventory.clear();
        var storage = inventory.getStorageContents();
        Arrays.fill(storage, new ItemStack(Material.AIR));
        inventory.setStorageContents(storage);
        inventory.setArmorContents(new ItemStack[] {
            new ItemStack(Material.AIR),
            new ItemStack(Material.AIR),
            new ItemStack(Material.AIR),
            new ItemStack(Material.AIR),
        });
        inventory.setItemInMainHand(new ItemStack(Material.AIR));
        inventory.setItemInOffHand(new ItemStack(Material.AIR));
    }

    private void resetGuiInteractionState(@NotNull PlayerInventoryState state) {
        state.setSelectedHotbarSlot(null);
        state.setHotbarShortcutMode(false);
    }

    private void clearManagedStorageSlots(@NotNull Player bukkitPlayer) {
        PlayerInventory inventory = bukkitPlayer.getInventory();
        for (int guiSlot = NormalInventoryLayout.GUI_SLOT_START;
             guiSlot <= NormalInventoryLayout.GUI_SLOT_END;
             guiSlot++) {
            setStorageItemIfChanged(inventory, guiSlot, null);
        }
    }

    private void purgeUnknownAstralItemsFromReflectedSlots(@NotNull AstPlayer astPlayer) {
        PlayerInventory inventory = astPlayer.getBukkit().getInventory();
        boolean changed = false;

        for (int guiSlot = NormalInventoryLayout.GUI_SLOT_START;
             guiSlot <= NormalInventoryLayout.GUI_SLOT_END;
             guiSlot++) {
            changed |= purgeUnknownAstralItemAtStorageSlot(inventory, guiSlot);
        }
        for (int dbSlot = HotbarLayout.DB_SLOT_START; dbSlot <= HotbarLayout.DB_SLOT_END; dbSlot++) {
            changed |= purgeUnknownAstralItemAtStorageSlot(inventory, HotbarLayout.toBukkitSlot(dbSlot));
        }

        if (shouldPurgeUnknownAstralItem(inventory.getHelmet())) {
            inventory.setHelmet(new ItemStack(Material.AIR));
            changed = true;
        }
        if (shouldPurgeUnknownAstralItem(inventory.getChestplate())) {
            inventory.setChestplate(new ItemStack(Material.AIR));
            changed = true;
        }
        if (shouldPurgeUnknownAstralItem(inventory.getLeggings())) {
            inventory.setLeggings(new ItemStack(Material.AIR));
            changed = true;
        }
        if (shouldPurgeUnknownAstralItem(inventory.getBoots())) {
            inventory.setBoots(new ItemStack(Material.AIR));
            changed = true;
        }
        if (shouldPurgeUnknownAstralItem(inventory.getItemInOffHand())) {
            inventory.setItemInOffHand(new ItemStack(Material.AIR));
            changed = true;
        }

        if (changed) {
            astPlayer.getBukkit().updateInventory();
        }
    }

    private boolean purgeUnknownAstralItemAtStorageSlot(@NotNull PlayerInventory inventory, int bukkitSlot) {
        if (!shouldPurgeUnknownAstralItem(inventory.getItem(bukkitSlot))) {
            return false;
        }
        inventory.setItem(bukkitSlot, new ItemStack(Material.AIR));
        return true;
    }

    private boolean shouldPurgeUnknownAstralItem(@Nullable ItemStack itemStack) {
        ItemReference reference = itemReferenceResolver.resolve(itemStack);
        return reference != null && itemReferenceResolver.resolveItemModel(reference) == null;
    }

    private boolean setStorageItemIfChanged(
        @NotNull PlayerInventory inventory,
        int bukkitSlot,
        @Nullable ItemStack itemStack
    ) {
        ItemStack next = itemOrAir(itemStack);
        ItemStack current = inventory.getItem(bukkitSlot);
        if (isSameItemStack(current, next)) {
            return false;
        }
        inventory.setItem(bukkitSlot, next);
        return true;
    }

    private boolean isSameItemStack(@Nullable ItemStack current, @Nullable ItemStack next) {
        boolean currentEmpty = current == null || current.getType() == Material.AIR;
        boolean nextEmpty = next == null || next.getType() == Material.AIR;
        if (currentEmpty || nextEmpty) {
            return currentEmpty == nextEmpty;
        }
        return current.getAmount() == next.getAmount() && current.isSimilar(next);
    }

    private @Nullable ItemStack getEquipmentItem(@NotNull PlayerInventory inventory, @NotNull EquipmentType equipmentType) {
        return switch (equipmentType) {
            case MAIN_HAND -> inventory.getItemInMainHand();
            case HEAD -> inventory.getHelmet();
            case CHEST -> inventory.getChestplate();
            case LEGS -> inventory.getLeggings();
            case FEET -> inventory.getBoots();
            case OFF_HAND -> actualEquipmentItem(inventory.getItemInOffHand());
            case SKILLBOOK -> null;
            case UNSUPPORTED -> null;
        };
    }

    private @Nullable ItemStack actualEquipmentItem(@Nullable ItemStack itemStack) {
        return HotbarRenderer.isHotbarDummy(itemStack) ? null : itemStack;
    }

    // ---------------------------------------------------------------
    // model / draft helpers
    // ---------------------------------------------------------------

    private @NotNull InventoryEntryModel newEntry(
        @NotNull UUID inventoryId,
        @Nullable Integer slotIndex,
        @NotNull String itemCategory,
        @Nullable String itemId,
        @Nullable String instanceType,
        @Nullable UUID instanceId,
        long quantity,
        @Nullable String metadataJson,
        @NotNull UUID actor
    ) {
        LocalDateTime now = LocalDateTime.now();
        return new InventoryEntryModel(
            UUID.randomUUID(),
            inventoryId,
            slotIndex,
            itemCategory,
            itemId,
            instanceType,
            instanceId,
            quantity,
            metadataJson,
            now,
            now,
            actor,
            actor,
            false
        );
    }

    private @NotNull InventoryEntryModel copyEntryWithSlot(
        @NotNull InventoryEntryModel entry,
        @NotNull UUID targetInventoryId,
        @Nullable Integer slotIndex,
        @NotNull UUID actor
    ) {
        LocalDateTime now = LocalDateTime.now();
        return new InventoryEntryModel(
            UUID.randomUUID(),
            targetInventoryId,
            slotIndex,
            entry.getItemCategory(),
            entry.getItemId(),
            entry.getInstanceType(),
            entry.getInstanceId(),
            entry.getQuantity(),
            entry.getMetadataJson(),
            now,
            now,
            actor,
            actor,
            false
        );
    }

    private @NotNull InventoryEntryModel copyEntryToStorage(
        @NotNull InventoryEntryModel entry,
        @NotNull UUID storageInventoryId,
        int quantity,
        @NotNull UUID actor
    ) {
        LocalDateTime now = LocalDateTime.now();
        return new InventoryEntryModel(
            UUID.randomUUID(),
            storageInventoryId,
            nextStorageSlot(storageInventoryId),
            entry.getItemCategory(),
            entry.getItemId(),
            entry.getInstanceType(),
            entry.getInstanceId(),
            Math.max(1L, quantity),
            storageMetadataJson(entry),
            now,
            now,
            actor,
            actor,
            false
        );
    }

    private int storageMaxEntryCount(@NotNull PlayerInventoryState state) {
        long expansionTokenCount = getItemAmount(
            state,
            InventoryType.CURRENCY,
            ItemService.STORAGE_EXPANSION_TOKEN_ITEM_ID
        );
        return StorageCapacity.maxEntryCount(expansionTokenCount);
    }

    /**
     * state lock 内で、新規獲得オーブの全量をストレージへ収納できるか判定します。
     * 同種の既存 stack には空き枠を使わず加算し、満杯・無効時は通常インベントリへ戻します。
     *
     * @param state 所持状態
     * @param model 獲得アイテム
     * @param amount 正の獲得数量
     * @return トークンと収納余地の両方がある場合は true。状態は変更しません
     */
    private boolean canAutoStoreAcquiredOrb(
        @NotNull PlayerInventoryState state, @NotNull ItemModel model, int amount
    ) {
        if (amount <= 0 || ItemCategory.fromApiValue(model.getCategory()) != ItemCategory.ORB
            || !hasOrbRemoteAccessToken(state.getAccountId())) {
            return false;
        }
        InventoryModel storage = state.findInventory(DEFAULT_PROFILE, InventoryType.STORAGE);
        if (storage == null) {
            return true;
        }
        if (!storage.isEnabled() || storage.isDeleted()) {
            return false;
        }
        List<InventoryEntryModel> entries = state.snapshotEntries(storage.getInventoryId()).stream()
            .filter(entry -> !entry.isDeleted()).toList();
        int index = findStackableStorageEntryIndex(entries, model);
        return index >= 0
            ? entries.get(index).getQuantity() <= Long.MAX_VALUE - amount
            : entries.size() < storageMaxEntryCount(state);
    }

    /**
     * 新規獲得の格納先を決めます。既存所持品の移動・取り出しには使用しません。
     *
     * @param state state lock を保持中の所持状態
     * @param model 獲得アイテム
     * @param amount 獲得数量
     * @return 自動収納可能なら STORAGE、それ以外はカテゴリ標準の格納先
     */
    private @NotNull InventoryType resolveAcquisitionInventoryType(
        @NotNull PlayerInventoryState state, @NotNull ItemModel model, int amount
    ) {
        return canAutoStoreAcquiredOrb(state, model, amount)
            ? InventoryType.STORAGE : resolveTargetInventoryType(model);
    }

    /**
     * 新規獲得 stack を格納します。STORAGE は種類ごとに1枠を使い、通常最大stackを適用しません。
     *
     * @param state state lock を保持中の所持状態
     * @param inventory 判定済みの獲得先
     * @param model 獲得アイテム
     * @param amount 正の獲得数量
     * @return 格納数。ストレージ容量不足時は状態を変えず 0
     */
    private int addAcquiredStackedItems(
        @NotNull PlayerInventoryState state, @NotNull InventoryModel inventory,
        @NotNull ItemModel model, int amount
    ) {
        if (inventory.getInventoryType() != InventoryType.STORAGE) {
            return addStackedItems(state, inventory, model, amount);
        }
        if (!canAutoStoreAcquiredOrb(state, model, amount)) {
            return 0;
        }
        List<InventoryEntryModel> entries = new ArrayList<>(
            state.snapshotEntries(inventory.getInventoryId()).stream()
                .filter(entry -> !entry.isDeleted()).toList());
        int index = findStackableStorageEntryIndex(entries, model);
        if (index >= 0) {
            InventoryEntryModel existing = entries.get(index);
            entries.set(index, withQuantity(existing, Math.addExact(existing.getQuantity(), amount),
                state.getAccountId()));
        } else {
            JsonObject metadata = new JsonObject();
            metadata.addProperty(STORAGE_ACQUIRED_AT_KEY, LocalDateTime.now().toString());
            entries.add(newEntry(inventory.getInventoryId(), nextStorageSlot(inventory.getInventoryId()),
                model.getCategory(), model.getId(), null, null, amount, metadata.toString(), state.getAccountId()));
        }
        state.replaceEntries(inventory.getInventoryId(), entries);
        return amount;
    }

    private @Nullable OwnedItemBatch collectOwnedItemBatch(
        @NotNull PlayerInventoryState state,
        int sourceBukkitSlot
    ) {
        InventoryEntryModel sourceEntry = sourceBukkitSlot >= 0 && sourceBukkitSlot <= 8
            ? findHotbarEntryBySlot(state, sourceBukkitSlot + 1)
            : findDisplayedEntryAtBukkitSlot(state, sourceBukkitSlot);
        if (sourceEntry == null) {
            return null;
        }
        if (!isStackableByItemId(sourceEntry)) {
            int amount = (int) Math.clamp(sourceEntry.getQuantity(), 1L, Integer.MAX_VALUE);
            boolean includesHotbar = sourceBukkitSlot >= 0 && sourceBukkitSlot <= 8;
            return new OwnedItemBatch(sourceEntry, List.of(sourceEntry), amount, includesHotbar);
        }

        List<InventoryEntryModel> entries = new ArrayList<>();
        List<UUID> inventoryOrder = new ArrayList<>();
        long totalAmount = 0L;
        boolean includesHotbar = false;
        for (InventoryType inventoryType : List.of(InventoryType.BAG, InventoryType.HOTBAR)) {
            InventoryModel inventory = state.findInventory(DEFAULT_PROFILE, inventoryType);
            if (inventory == null || !inventory.isEnabled()) {
                continue;
            }
            inventoryOrder.add(inventory.getInventoryId());
            for (InventoryEntryModel entry : state.snapshotEntries(inventory.getInventoryId())) {
                if (entry.isDeleted() || !isSameStackableItem(entry, sourceEntry)) {
                    continue;
                }
                entries.add(entry);
                totalAmount += Math.max(0L, entry.getQuantity());
                includesHotbar |= inventoryType == InventoryType.HOTBAR;
            }
        }
        long spendableAmount = getSpendableNormalItemAmount(
            state.getAccountId(),
            sourceEntry.getItemId()
        );
        long availableAmount = Math.min(totalAmount, spendableAmount);
        if (entries.isEmpty() || availableAmount <= 0L || availableAmount > Integer.MAX_VALUE) {
            return null;
        }
        return new OwnedItemBatch(
            sourceEntry,
            orderNormalItemConsumptionEntries(entries, inventoryOrder),
            (int) availableAmount,
            includesHotbar
        );
    }

    /**
     * 同一通常アイテムを予約済み数量を除いた共通消費順で指定数だけ減算し、
     * 全量消費した BAG entry を前詰めします。
     *
     * @param state 更新対象のインベントリ状態
     * @param batch 後方スロット優先で並んだ同一アイテム群
     * @param amount 減算する数量
     */
    private int consumeOwnedItemBatch(
        @NotNull PlayerInventoryState state,
        @NotNull OwnedItemBatch batch,
        int amount
    ) {
        int remaining = Math.max(0, amount);
        InventoryModel hotbarInventory = state.findInventory(DEFAULT_PROFILE, InventoryType.HOTBAR);
        UUID hotbarInventoryId = hotbarInventory == null ? null : hotbarInventory.getInventoryId();
        for (InventoryEntryModel entry : batch.entries()) {
            if (remaining <= 0) {
                break;
            }
            long reserved = reservedEntryAmount(state.getAccountId(), entry.getInventoryEntryId());
            int available = (int) Math.clamp(
                entry.getQuantity() - reserved,
                0L,
                Integer.MAX_VALUE
            );
            int consumed = Math.min(available, remaining);
            if (consumed <= 0) {
                continue;
            }
            remaining -= consumed;
            if (consumed >= entry.getQuantity()) {
                if (entry.getInventoryId().equals(hotbarInventoryId)) {
                    removeHotbarEntryAfterMove(state, entry);
                } else {
                    removeDisplayedEntryAfterMove(state, entry);
                }
            } else {
                reduceDisplayedEntryQuantity(state, entry, entry.getQuantity() - consumed);
            }
        }
        return amount - remaining;
    }

    private int availableOwnedItemBatchAmount(
        @NotNull PlayerInventoryState state,
        @NotNull OwnedItemBatch batch
    ) {
        long total = 0L;
        long spendable = getSpendableNormalItemAmount(
            state.getAccountId(),
            batch.sourceEntry().getItemId()
        );
        if (spendable <= 0L) {
            return 0;
        }
        for (InventoryEntryModel entry : batch.entries()) {
            long available = entry.getQuantity()
                - reservedEntryAmount(state.getAccountId(), entry.getInventoryEntryId());
            total = Math.min(Integer.MAX_VALUE, total + Math.max(0L, available));
        }
        return (int) Math.min(total, spendable);
    }

    private @Nullable InventoryModel findExistingStorageInventory(@NotNull PlayerInventoryState state) {
        InventoryModel storageInventory = state.findInventory(DEFAULT_PROFILE, InventoryType.STORAGE);
        return storageInventory != null && storageInventory.isEnabled() && !storageInventory.isDeleted()
            ? storageInventory
            : null;
    }

    private int findStackableStorageEntryIndex(
        @NotNull List<InventoryEntryModel> storageEntries,
        @NotNull InventoryEntryModel sourceEntry
    ) {
        if (!isStackableByItemId(sourceEntry)) {
            return -1;
        }
        for (int index = 0; index < storageEntries.size(); index++) {
            if (isSameStackableItem(storageEntries.get(index), sourceEntry)) {
                return index;
            }
        }
        return -1;
    }

    private int findStackableStorageEntryIndex(
        @NotNull List<InventoryEntryModel> storageEntries,
        @NotNull ItemModel model
    ) {
        for (int index = 0; index < storageEntries.size(); index++) {
            if (isSameStackableItem(storageEntries.get(index), model)) {
                return index;
            }
        }
        return -1;
    }

    private boolean isSameStackableItem(
        @NotNull InventoryEntryModel existing,
        @NotNull InventoryEntryModel sourceEntry
    ) {
        if (!isStackableByItemId(existing) || !isStackableByItemId(sourceEntry)) {
            return false;
        }
        return existing.getItemCategory().equals(sourceEntry.getItemCategory())
            && existing.getItemId() != null
            && existing.getItemId().equals(sourceEntry.getItemId());
    }

    private boolean isSameStackableItem(
        @NotNull InventoryEntryModel existing,
        @NotNull ItemModel model
    ) {
        return isStackableByItemId(existing)
            && existing.getItemCategory() != null
            && existing.getItemCategory().equalsIgnoreCase(model.getCategory())
            && existing.getItemId().equalsIgnoreCase(model.getId());
    }

    private boolean isStackableByItemId(@NotNull InventoryEntryModel entry) {
        return isNormalItemEntry(entry);
    }

    /** itemId が併記される個体 entry と、通常 stack entry を区別します。 */
    private boolean isNormalItemEntry(@NotNull InventoryEntryModel entry) {
        return entry.getItemId() != null
            && !entry.getItemId().isBlank()
            && entry.getInstanceId() == null
            && (entry.getInstanceType() == null || entry.getInstanceType().isBlank());
    }

    private record OwnedItemBatch(
        @NotNull InventoryEntryModel sourceEntry,
        @NotNull List<InventoryEntryModel> entries,
        int amount,
        boolean includesHotbar
    ) {
    }

    private int nextStorageSlot(@NotNull UUID storageInventoryId) {
        int next = 1;
        for (PlayerInventoryState state : stateRegistry.all()) {
            InventoryModel inventory = state.findInventoryById(storageInventoryId);
            if (inventory == null) {
                continue;
            }
            for (InventoryEntryModel entry : state.snapshotEntries(storageInventoryId)) {
                if (entry.isDeleted() || entry.getSlotIndex() == null) {
                    continue;
                }
                next = Math.max(next, entry.getSlotIndex() + 1);
            }
            return next;
        }
        return next;
    }

    private @NotNull String storageMetadataJson(@NotNull InventoryEntryModel sourceEntry) {
        JsonObject object = parseMetadataObject(sourceEntry.getMetadataJson());
        object.addProperty(STORAGE_ACQUIRED_AT_KEY, sourceEntry.getCreatedAt().toString());
        return object.toString();
    }

    private @NotNull JsonObject parseMetadataObject(@Nullable String metadataJson) {
        if (metadataJson == null || metadataJson.isBlank()) {
            return new JsonObject();
        }
        try {
            JsonElement parsed = JsonParser.parseString(metadataJson);
            if (parsed.isJsonObject()) {
                return parsed.getAsJsonObject();
            }
        } catch (JsonSyntaxException | IllegalStateException ignored) {
            // 不正な既存metadataは従来どおり storage 固有情報だけへ置き換える。
        }
        return new JsonObject();
    }

    private @Nullable StorageViewEntry toStorageViewEntry(
        @NotNull InventoryEntryModel entry,
        @NotNull UUID accountId
    ) {
        ItemStack itemStack = itemStackResolver.resolve(entry, accountId);
        ItemModel itemModel = resolveItemModel(entry);
        if (itemStack == null || itemStack.getType() == Material.AIR || itemModel == null) {
            return null;
        }
        itemStack.setAmount((int) Math.min(Integer.MAX_VALUE, Math.max(1L, entry.getQuantity())));
        return new StorageViewEntry(entry, itemStack, itemModel, storageAcquiredAt(entry));
    }

    private @NotNull LocalDateTime storageAcquiredAt(@NotNull InventoryEntryModel entry) {
        String metadataJson = entry.getMetadataJson();
        if (metadataJson == null || metadataJson.isBlank()) {
            return entry.getCreatedAt();
        }
        try {
            JsonObject object = JsonParser.parseString(metadataJson).getAsJsonObject();
            if (object.has(STORAGE_ACQUIRED_AT_KEY) && !object.get(STORAGE_ACQUIRED_AT_KEY).isJsonNull()) {
                return LocalDateTime.parse(object.get(STORAGE_ACQUIRED_AT_KEY).getAsString());
            }
        } catch (JsonSyntaxException | IllegalStateException | java.time.format.DateTimeParseException ignored) {
            return entry.getCreatedAt();
        }
        return entry.getCreatedAt();
    }

    private boolean matchesStorageFilters(
        @NotNull StorageViewEntry entry,
        @NotNull StorageViewOptions options
    ) {
        if (options.tagFilter() != null && !entry.itemModel().getTags().contains(options.tagFilter())) {
            return false;
        }
        String categoryFilter = options.categoryFilter();
        if (categoryFilter != null
            && !categoryFilter.isBlank()
            && !entry.itemModel().getCategory().equalsIgnoreCase(categoryFilter)) {
            return false;
        }
        String rarityFilter = options.rarityFilter();
        return rarityFilter == null
            || rarityFilter.isBlank()
            || entry.itemModel().getRarity().equalsIgnoreCase(rarityFilter);
    }

    private @NotNull Comparator<StorageViewEntry> storageComparator(@NotNull StorageViewOptions options) {
        Comparator<StorageViewEntry> primary = switch (options.sortKey()) {
            case STORED_ORDER -> Comparator.comparingInt(this::storageSequence);
            case ACQUIRED_ORDER -> Comparator.comparing(StorageViewEntry::acquiredAt);
            case RARITY -> Comparator.comparingInt(entry -> rarityRank(entry.itemModel().getRarity()));
            case SALE_VALUE -> Comparator.comparingInt(entry -> Math.max(0, entry.itemModel().getSaleValue()));
        };
        if (options.sortDirection() == StorageSortDirection.DESC) {
            primary = primary.reversed();
        }
        return primary.thenComparingInt(this::storageSequence)
            .thenComparing(entry -> entry.entry().getInventoryEntryId());
    }

    private int storageSequence(@NotNull StorageViewEntry entry) {
        Integer slotIndex = entry.entry().getSlotIndex();
        return slotIndex == null ? Integer.MAX_VALUE : slotIndex;
    }

    private int rarityRank(@NotNull String rarity) {
        return ItemRarity.rankOf(rarity);
    }

    /**
     * ローカル状態だけで entry のスロットを変更します。
     * <p>
     * {@code updatedAt} は API が採番する楽観ロック版のため、保存成功応答を受け取るまで
     * 更新しません。ここで現在時刻へ置き換えると、次回の一括保存が古い版として拒否されます。
     *
     * @param entry 変更前 entry
     * @param slotIndex 変更後スロット番号
     * @param actor 操作アカウント
     * @return スロット変更後のローカル entry
     */
    private @NotNull InventoryEntryModel withSlot(
        @NotNull InventoryEntryModel entry,
        @Nullable Integer slotIndex,
        @NotNull UUID actor
    ) {
        if (entry.getSlotIndex() != null && entry.getSlotIndex().equals(slotIndex)) {
            return entry;
        }
        return new InventoryEntryModel(
            entry.getInventoryEntryId(),
            entry.getInventoryId(),
            slotIndex,
            entry.getItemCategory(),
            entry.getItemId(),
            entry.getInstanceType(),
            entry.getInstanceId(),
            entry.getQuantity(),
            entry.getMetadataJson(),
            entry.getCreatedAt(),
            entry.getUpdatedAt(),
            entry.getCreatedBy(),
            actor,
            entry.isDeleted()
        );
    }

    /**
     * ローカル状態だけで entry の数量を変更します。
     * <p>
     * {@code updatedAt} は API が採番する楽観ロック版のため、保存成功応答を受け取るまで
     * 更新しません。ここで現在時刻へ置き換えると、次回の一括保存が古い版として拒否されます。
     *
     * @param entry 変更前 entry
     * @param quantity 変更後数量
     * @param actor 操作アカウント
     * @return 数量変更後のローカル entry
     */
    private @NotNull InventoryEntryModel withQuantity(
        @NotNull InventoryEntryModel entry,
        long quantity,
        @NotNull UUID actor
    ) {
        return new InventoryEntryModel(
            entry.getInventoryEntryId(),
            entry.getInventoryId(),
            entry.getSlotIndex(),
            entry.getItemCategory(),
            entry.getItemId(),
            entry.getInstanceType(),
            entry.getInstanceId(),
            quantity,
            entry.getMetadataJson(),
            entry.getCreatedAt(),
            entry.getUpdatedAt(),
            entry.getCreatedBy(),
            actor,
            entry.isDeleted()
        );
    }

    private @NotNull InventoryEntryModel withMetadata(
        @NotNull InventoryEntryModel entry,
        @Nullable String metadataJson,
        @NotNull UUID actor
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
            metadataJson,
            entry.getCreatedAt(),
            entry.getUpdatedAt(),
            entry.getCreatedBy(),
            actor,
            entry.isDeleted()
        );
    }

    private @NotNull List<InventoryEntryModel> normalizeCurrencyEntries(
        @NotNull PlayerInventoryState state,
        @NotNull InventoryModel inventory
    ) {
        if (inventory.getInventoryType() != InventoryType.CURRENCY) {
            return state.snapshotEntries(inventory.getInventoryId()).stream()
                .filter(entry -> !entry.isDeleted())
                .toList();
        }

        List<InventoryEntryModel> entries = state.snapshotEntries(inventory.getInventoryId()).stream()
            .filter(entry -> !entry.isDeleted())
            .sorted(Comparator.<InventoryEntryModel, Integer>comparing(
                entry -> entry.getSlotIndex() == null ? Integer.MAX_VALUE : entry.getSlotIndex()
            ).thenComparing(InventoryEntryModel::getCreatedAt))
            .toList();
        Map<String, InventoryEntryModel> mergedByItemId = new LinkedHashMap<>();
        boolean changed = false;

        for (InventoryEntryModel entry : entries) {
            String itemId = entry.getItemId();
            if (!isNormalItemEntry(entry)) {
                mergedByItemId.put("__entry__:" + entry.getInventoryEntryId(), entry);
                continue;
            }

            InventoryEntryModel existing = mergedByItemId.get(itemId);
            if (existing == null) {
                mergedByItemId.put(itemId, entry);
                continue;
            }

            mergedByItemId.put(
                itemId,
                withQuantity(
                    existing,
                    addAmountsSaturated(existing.getQuantity(), entry.getQuantity()),
                    state.getAccountId()
                )
            );
            changed = true;
        }

        List<InventoryEntryModel> normalized = new ArrayList<>();
        int slot = NormalInventoryLayout.DB_SLOT_START;
        for (InventoryEntryModel entry : mergedByItemId.values()) {
            InventoryEntryModel normalizedEntry = withSlot(entry, slot, state.getAccountId());
            if (normalizedEntry != entry) {
                changed = true;
            }
            normalized.add(normalizedEntry);
            slot++;
        }

        if (changed) {
            state.replaceEntries(inventory.getInventoryId(), normalized);
        }
        return normalized;
    }

    private long consumeItemAmountFromInventory(
        @NotNull PlayerInventoryState state,
        @NotNull InventoryModel inventory,
        @NotNull String itemId,
        long amount
    ) {
        if (amount <= 0L) {
            return 0L;
        }
        synchronized (state) {
            List<InventoryEntryModel> sourceEntries = inventory.getInventoryType() == InventoryType.CURRENCY
                ? normalizeCurrencyEntries(state, inventory)
                : state.snapshotEntries(inventory.getInventoryId()).stream()
                    .filter(entry -> !entry.isDeleted())
                    .toList();
            List<InventoryEntryModel> entries = new ArrayList<>(sourceEntries);
            List<InventoryEntryModel> consumptionOrder = inventory.getInventoryType() == InventoryType.CURRENCY
                ? sourceEntries
                : orderNormalItemConsumptionEntries(sourceEntries, List.of(inventory.getInventoryId()));
            long remaining = amount;
            for (InventoryEntryModel entry : consumptionOrder) {
                if (remaining <= 0L) {
                    break;
                }
                int index = entries.indexOf(entry);
                if (index < 0) {
                    continue;
                }
                if (!isNormalItemEntry(entry) || !entry.getItemId().equalsIgnoreCase(itemId)) {
                    continue;
                }
                long reserved = inventory.getInventoryType() == InventoryType.CURRENCY
                    ? 0L
                    : reservedEntryAmount(state.getAccountId(), entry.getInventoryEntryId());
                long available = entry.getQuantity() - reserved;
                if (available <= 0L) {
                    continue;
                }
                long consumed = Math.min(available, remaining);
                long nextQuantity = entry.getQuantity() - consumed;
                remaining -= consumed;
                if (nextQuantity > 0L) {
                    entries.set(index, withQuantity(entry, nextQuantity, state.getAccountId()));
                } else {
                    entries.remove(index);
                }
            }
            long consumedTotal = amount - remaining;
            if (consumedTotal > 0L) {
                state.replaceEntries(inventory.getInventoryId(), entries);
            }
            return consumedTotal;
        }
    }

    /**
     * 通常 itemId 消費の候補を inventory の優先順、slotIndex の降順で並べます。
     * 通常 inventory の横断順は BAG、HOTBAR の順で、未指定 slot は最後に扱います。
     */
    private static @NotNull List<InventoryEntryModel> orderNormalItemConsumptionEntries(
        @NotNull List<InventoryEntryModel> entries,
        @NotNull Collection<UUID> inventoryOrder
    ) {
        Map<UUID, Integer> inventoryOrderById = new HashMap<>();
        int order = 0;
        for (UUID inventoryId : inventoryOrder) {
            inventoryOrderById.putIfAbsent(inventoryId, order++);
        }
        return entries.stream()
            .sorted(Comparator.comparingInt((InventoryEntryModel entry) ->
                inventoryOrderById.getOrDefault(entry.getInventoryId(), Integer.MAX_VALUE))
                .thenComparing(NORMAL_ITEM_CONSUMPTION_ENTRY_ORDER))
            .toList();
    }

    private boolean isStackableEntry(@NotNull InventoryEntryModel entry, @NotNull ItemModel model, int maxStack) {
        boolean isCurrency = ItemCategory.fromApiValue(model.getCategory()) == ItemCategory.CURRENCY;
        if (!isCurrency && maxStack <= 1) return false;
        if (entry.getItemId() == null || !entry.getItemId().equals(model.getId())) return false;
        if (!entry.getItemCategory().equalsIgnoreCase(model.getCategory())) return false;
        if (!isNormalItemEntry(entry)) return false;
        return isCurrency || entry.getQuantity() < maxStack;
    }

    private boolean hasCurrencyEntry(@NotNull List<InventoryEntryModel> entries, @NotNull String itemId) {
        return entries.stream()
            .filter(entry -> !entry.isDeleted())
            .filter(this::isNormalItemEntry)
            .anyMatch(entry -> entry.getItemId().equalsIgnoreCase(itemId));
    }

    private long getGoldDenominationAmount(
        @NotNull UUID accountId,
        @NotNull GoldDenomination denomination
    ) {
        long amount = getCurrencyAmount(accountId, denomination.itemId());
        for (String legacyItemId : denomination.legacyItemIds()) {
            amount = addAmountsSaturated(amount, getCurrencyAmount(accountId, legacyItemId));
        }
        return amount;
    }

    private @NotNull List<ItemStack> goldCurrencyDisplay(long amount) {
        ItemModel gold = itemService.loadItem(ItemService.DEFAULT_CURRENCY_ITEM_ID);
        if (gold == null) {
            return List.of();
        }
        return List.of(itemStackResolver.resolveCurrencyDisplay(gold, amount));
    }

    private @Nullable UUID createEquipmentInstanceId(
        @NotNull ItemModel model,
        @NotNull UUID accountId,
        @NotNull String source
    ) {
        return createEquipmentInstanceId(model, accountId, 0, List.of());
    }

    /** 次回保存する装備個体を生成し、インベントリへ紐づける識別子を返します。 */
    private @Nullable UUID createEquipmentInstanceId(
        @NotNull ItemModel model, @NotNull UUID accountId, int enhanceLevel,
        @NotNull List<PresetEquipmentEnchant> enchants
    ) {
        EquipmentInstance instance = itemService.createLocalEquipmentInstance(model, accountId, enhanceLevel, enchants);
        String instanceId = instance == null ? null : instance.getEquipmentInstanceId();
        return instanceId == null ? null : parseUuidOrNull(instanceId);
    }

    private @Nullable UUID parseUuidOrNull(@NotNull String value) {
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private @NotNull ItemStack createManagedSlotFiller(boolean bedrock) {
        ItemStack itemStack = new ItemStack(bedrock ? Material.GLOW_LICHEN : Material.GRAY_STAINED_GLASS_PANE);
        ItemMeta meta = itemStack.getItemMeta();
        if (meta != null) {
            meta.displayName(Component.text(" "));
            meta.addItemFlags(ItemFlag.values());
            itemStack.setItemMeta(meta);
        }
        return itemStack;
    }

    private @NotNull ItemStack createOverflowSlotFiller() {
        ItemStack itemStack = new ItemStack(Material.BLACK_STAINED_GLASS_PANE);
        ItemMeta meta = itemStack.getItemMeta();
        if (meta != null) {
            meta.displayName(Component.text("容量外", NamedTextColor.DARK_GRAY));
            meta.lore(List.of(Component.text("新しいアイテムは配置できません", NamedTextColor.GRAY)));
            meta.addItemFlags(ItemFlag.values());
            itemStack.setItemMeta(meta);
        }
        return itemStack;
    }

    private @NotNull ItemStack createOverflowItem(@NotNull ItemStack source) {
        ItemStack itemStack = source.clone();
        ItemMeta meta = itemStack.getItemMeta();
        if (meta == null) {
            return itemStack;
        }
        List<Component> lore = meta.lore() == null
            ? new ArrayList<>()
            : new ArrayList<>(meta.lore());
        lore.add(Component.text("容量外: 移動・破棄のみ", NamedTextColor.RED));
        meta.lore(lore);
        itemStack.setItemMeta(meta);
        return itemStack;
    }

    private @NotNull ItemStack createScrollIcon(
        @NotNull AstPlayer astPlayer,
        boolean up,
        boolean enabled
    ) {
        PlayerInventoryState state = getState(astPlayer.getAccount().getUuid());
        int availableMoves = 0;
        if (state != null) {
            InventoryModel bag = state.findInventory(DEFAULT_PROFILE, InventoryType.BAG);
            List<InventoryEntryModel> entries = bag == null
                ? List.of()
                : state.snapshotEntries(bag.getInventoryId());
            int displayCapacity = NormalInventoryLayout.displayCapacity(entries, state.getBagSlotCapacity());
            int current = Math.min(state.getBagScrollRow(), NormalInventoryLayout.maxScrollRow(displayCapacity));
            availableMoves = up ? current : NormalInventoryLayout.maxScrollRow(displayCapacity) - current;
        }
        return GuiItems.scrollButton(
            up,
            Component.text(up ? "上へスクロール" : "下へスクロール",
                enabled ? NamedTextColor.YELLOW : NamedTextColor.DARK_GRAY),
            List.of(Component.text(
                enabled ? "クリックで1行移動" : "これ以上スクロールできません",
                enabled ? NamedTextColor.GRAY : NamedTextColor.DARK_GRAY
            )),
            availableMoves,
            enabled
        );
    }

    /**
     * 容量・表示行と、通常オーブ検索および所持権限に応じた遠隔アクセスの案内を描画します。
     *
     * @param accountId トークン所持を判定するアカウント
     * @param entries 表示インベントリの正本entry
     * @param capacity BAGの利用可能容量
     * @param displayCapacity 容量外entryも含む表示容量
     * @param scrollRow 現在の先頭表示行。0始まり
     * @return 情報チェストアイコン
     */
    private @NotNull ItemStack createInventoryInfoIcon(
        @NotNull UUID accountId,
        @NotNull List<InventoryEntryModel> entries,
        int capacity,
        int displayCapacity,
        int scrollRow
    ) {
        long used = entries.stream()
            .filter(entry -> !entry.isDeleted())
            .map(InventoryEntryModel::getSlotIndex)
            .filter(slotIndex -> slotIndex != null && NormalInventoryLayout.isManagedSlot(slotIndex, capacity))
            .count();
        long overflow = NormalInventoryLayout.overflowCount(entries, capacity);
        int totalRows = NormalInventoryLayout.totalRows(displayCapacity);
        int firstRow = scrollRow + 1;
        int lastRow = Math.min(totalRows, scrollRow + NormalInventoryLayout.VISIBLE_ROWS);
        ItemStack itemStack = new ItemStack(Material.CHEST);
        ItemMeta meta = itemStack.getItemMeta();
        if (meta != null) {
            meta.displayName(Component.text("インベントリ情報", NamedTextColor.GOLD));
            List<Component> lore = new ArrayList<>();
            lore.add(Component.text("使用: " + used + " / " + capacity, NamedTextColor.GRAY));
            if (overflow > 0) {
                lore.add(Component.text("容量外: " + overflow, NamedTextColor.RED));
            }
            lore.add(Component.text("表示行: " + firstRow + " - " + lastRow + " / " + totalRows,
                NamedTextColor.GRAY));
            lore.add(PlayerMsgResource.getComponent(PlayerMsgId.P_5986.getId()));
            if (hasOrbRemoteAccessToken(accountId)) {
                lore.add(PlayerMsgResource.getComponent(PlayerMsgId.P_5994.getId()));
            }
            meta.lore(lore);
            meta.addItemFlags(ItemFlag.values());
            itemStack.setItemMeta(meta);
        }
        return io.github.maaasu.astralRecord.shared.gui.GuiResourcePackIcons.apply(itemStack, "inventory");
    }

    /** 実スロットや保存へ渡す際に、装備の表示用コピーがあれば復元します。 */
    private @NotNull ItemStack itemOrAir(@Nullable ItemStack itemStack) {
        ItemStack original = GuiItemState.restoreEquipment(itemStack);
        return original == null || original.getType() == Material.AIR ? new ItemStack(Material.AIR) : original;
    }

    private @Nullable UUID readEquipmentInstanceId(@Nullable ItemStack itemStack) {
        if (itemStack == null || itemStack.getType() == Material.AIR) {
            return null;
        }
        ItemReference reference = itemReferenceResolver.resolve(itemStack);
        if (reference == null || !reference.hasEquipmentInstanceId()) {
            return null;
        }
        return parseUuidOrNull(reference.equipmentInstanceId());
    }

    private ItemModel resolveItemModel(@NotNull String itemId) {
        ItemModel loaded = itemService.findLoadedById(itemId);
        if (loaded != null) {
            return loaded;
        }
        return itemService.loadItem(itemId);
    }

    private @Nullable ItemModel resolveItemModel(@NotNull InventoryEntryModel entry) {
        return itemReferenceResolver.resolveItemModel(resolveItemReference(entry));
    }

    private @Nullable ItemReference resolveItemReference(@Nullable ItemStack itemStack) {
        return itemReferenceResolver.resolve(itemStack);
    }

    private @Nullable ItemReference resolveItemReference(@Nullable InventoryEntryModel entry) {
        if (entry == null) {
            return null;
        }
        boolean hasInstanceType = entry.getInstanceType() != null && !entry.getInstanceType().isBlank();
        boolean hasInstanceId = entry.getInstanceId() != null;
        if (hasInstanceType != hasInstanceId) {
            return null;
        }
        InventoryInstanceType instanceType = hasInstanceType
            ? InventoryInstanceType.fromCode(entry.getInstanceType())
            : null;
        if (hasInstanceType && instanceType == null) {
            return null;
        }
        if (instanceType != null) {
            String entryItemId = entry.getItemId();
            ItemModel entryModel = entryItemId == null || entryItemId.isBlank()
                ? null
                : resolveItemModel(entryItemId);
            EquipmentInstance instance = entryModel == null
                ? itemService.findEquipmentInstanceById(entry.getInstanceId().toString())
                : null;
            ItemModel model = entryModel != null
                ? entryModel
                : instance == null ? null : resolveItemModel(instance.getItemId());
            return model == null ? null : new ItemReference(
                model.getId(),
                model.getCategory(),
                entry.getInstanceId().toString()
            );
        }
        if (entry.getItemId() != null && !entry.getItemId().isBlank()) {
            String category = entry.getItemCategory();
            if (category == null || category.isBlank()) {
                ItemModel model = resolveItemModel(entry.getItemId());
                if (model == null) {
                    return null;
                }
                category = model.getCategory();
            }
            return new ItemReference(entry.getItemId(), category, null);
        }
        return null;
    }

    /** 返却対象の個体 entry では itemId より instanceType / instanceId を優先して参照を組み立てます。 */
    private @Nullable ItemReference resolveReturnItemReference(@Nullable InventoryEntryModel entry) {
        if (entry == null) {
            return null;
        }
        InventoryInstanceType instanceType = InventoryInstanceType.fromCode(entry.getInstanceType());
        if (instanceType == null || entry.getInstanceId() == null) {
            return resolveItemReference(entry);
        }
        String entryItemId = entry.getItemId();
        ItemModel entryModel = entryItemId == null || entryItemId.isBlank()
            ? null
            : resolveItemModel(entryItemId);
        EquipmentInstance instance = entryModel == null
            ? itemService.findEquipmentInstanceById(entry.getInstanceId().toString())
            : null;
        ItemModel model = entryModel != null
            ? entryModel
            : instance == null ? null : resolveItemModel(instance.getItemId());
        return model == null ? null : new ItemReference(
            model.getId(),
            model.getCategory(),
            entry.getInstanceId().toString()
        );
    }

    private int toHotbarDbSlot(@NotNull AstPlayer astPlayer, @NotNull EquipmentSlot hand) {
        return hand == EquipmentSlot.OFF_HAND
            ? HotbarLayout.DB_SLOT_OFFHAND
            : HotbarLayout.toDbSlot(astPlayer.getBukkit().getInventory().getHeldItemSlot());
    }

    private @NotNull InventoryEntryModel toInventoryEntry(@NotNull EquipmentLoadoutSlotModel slot) {
        LocalDateTime now = LocalDateTime.now();
        return new InventoryEntryModel(
            slot.getEquipmentLoadoutSlotId(),
            slot.getEquipmentLoadoutId(),
            slot.getSlotIndex(),
            ItemCategory.EQUIPMENT.name(),
            null,
            InventoryInstanceType.EQUIPMENT.getCode(),
            slot.getEquipmentInstanceId(),
            1L,
            null,
            now,
            now,
            slot.getCreatedBy(),
            slot.getUpdatedBy(),
            false
        );
    }

    private void applyLoadoutSlot(
        @NotNull PlayerInventory inventory,
        @NotNull String slotType,
        int slotIndex,
        @NotNull ItemStack itemStack
    ) {
        switch (slotType.toUpperCase(java.util.Locale.ROOT)) {
            case "WEAPON" -> {
            }
            case SLOT_TYPE_HEAD -> inventory.setHelmet(itemStack);
            case SLOT_TYPE_CHEST -> inventory.setChestplate(itemStack);
            case SLOT_TYPE_LEGS -> inventory.setLeggings(itemStack);
            case SLOT_TYPE_FEET -> inventory.setBoots(itemStack);
            case SLOT_TYPE_ACCESSORY -> {
                if (slotIndex == 0) {
                    inventory.setItemInOffHand(itemStack);
                }
            }
            default -> {
            }
        }
    }

    // ---------------------------------------------------------------
    // slot util
    // ---------------------------------------------------------------

    private @NotNull InventoryType resolveTargetInventoryType(@NotNull ItemModel model) {
        return switch (ItemCategory.fromApiValue(model.getCategory())) {
            case CURRENCY -> InventoryType.CURRENCY;
            default -> InventoryType.BAG;
        };
    }

    private @NotNull InventoryType resolveTargetInventoryType(@NotNull InventoryEntryModel entry) {
        return switch (ItemCategory.fromApiValue(entry.getItemCategory())) {
            case CURRENCY -> InventoryType.CURRENCY;
            default -> InventoryType.BAG;
        };
    }

    private @NotNull Set<Integer> collectUsedSlots(
        @NotNull PlayerInventoryState state,
        @NotNull InventoryModel inventory
    ) {
        return collectUsedSlots(state, inventory, state.snapshotEntries(inventory.getInventoryId()));
    }

    private @NotNull Set<Integer> collectUsedSlots(
        @NotNull PlayerInventoryState state,
        @NotNull InventoryModel inventory,
        @NotNull List<InventoryEntryModel> entries
    ) {
        if (inventory.getInventoryType() != InventoryType.CURRENCY) {
            Set<Integer> usedSlots = NormalInventoryLayout.collectUsedSlots(entries, inventoryCapacity(inventory));
            if (inventory.getInventoryType() == InventoryType.BAG) {
                usedSlots.addAll(reservedManagedBagSlotIndexes(state, inventory));
            }
            return usedSlots;
        }
        Set<Integer> usedSlots = new HashSet<>();
        for (InventoryEntryModel entry : entries) {
            Integer slotIndex = entry.getSlotIndex();
            if (slotIndex != null && slotIndex > 0 && !entry.isDeleted()) {
                usedSlots.add(slotIndex);
            }
        }
        return usedSlots;
    }

    /** 通常 inventory の実効容量内にある entry か判定します。 */
    private boolean isManagedNormalInventoryEntry(
        @NotNull InventoryEntryModel entry,
        int capacity
    ) {
        Integer slotIndex = entry.getSlotIndex();
        return slotIndex != null && NormalInventoryLayout.isManagedSlot(slotIndex, capacity);
    }

    /** BAG の実効容量内で、予約済み枠を含めずに残る slot 数を返します。 */
    private int remainingBagSlotCount(@NotNull PlayerInventoryState state, @NotNull InventoryModel bag) {
        if (bag.getInventoryType() != InventoryType.BAG) {
            return -1;
        }
        return Math.max(0, inventoryCapacity(bag) - collectUsedSlots(state, bag).size());
    }

    /** 指定 state / BAG でまだ entry 化されていない slot 予約を収集します。 */
    private @NotNull Set<Integer> reservedBagSlotIndexes(
        @NotNull PlayerInventoryState state,
        @NotNull InventoryModel bag
    ) {
        Map<UUID, PendingBagSlotReservation> reservations = pendingBagSlotReservationsByAccount.get(
            state.getAccountId()
        );
        if (reservations == null || reservations.isEmpty()) {
            return Set.of();
        }
        Set<Integer> slots = new HashSet<>();
        for (PendingBagSlotReservation reservation : reservations.values()) {
            if (reservation.stateGeneration() == state
                && reservation.inventoryId().equals(bag.getInventoryId())) {
                slots.add(reservation.slotIndex());
            }
        }
        return slots;
    }

    /** 現在の BAG 実効容量内にある予約 slot だけを、空き判定用に収集します。 */
    private @NotNull Set<Integer> reservedManagedBagSlotIndexes(
        @NotNull PlayerInventoryState state,
        @NotNull InventoryModel bag
    ) {
        int capacity = inventoryCapacity(bag);
        return reservedBagSlotIndexes(state, bag).stream()
            .filter(slot -> NormalInventoryLayout.isManagedSlot(slot, capacity))
            .collect(java.util.stream.Collectors.toCollection(HashSet::new));
    }

    /** account 単位の予約表から、指定済みの未確定 BAG slot 予約を取得します。 */
    private @Nullable PendingBagSlotReservation findPendingBagSlotReservation(
        @NotNull PreparedInstanceSlotReservation reservation
    ) {
        Map<UUID, PendingBagSlotReservation> reservations = pendingBagSlotReservationsByAccount.get(
            reservation.accountId()
        );
        return reservations == null ? null : reservations.get(reservation.reservationId());
    }

    /** 指定 reservation が有効な場合だけ、account 単位の予約表から取り出します。 */
    private void removePendingBagSlotReservation(@NotNull PreparedInstanceSlotReservation reservation) {
        pendingBagSlotReservationsByAccount.computeIfPresent(reservation.accountId(), (ignored, reservations) -> {
            reservations.remove(reservation.reservationId());
            return reservations.isEmpty() ? null : reservations;
        });
    }

    /** BAG 圧縮時に、非同期個体生成へ確保済みの slot を飛ばして次の配置先を返します。 */
    private int nextUnreservedBagSlot(int candidate, @NotNull Set<Integer> reservedBagSlots) {
        int next = candidate;
        while (reservedBagSlots.contains(next)) {
            next++;
        }
        return next;
    }

    private @Nullable Integer findNextFreeSlot(@NotNull InventoryModel inventory, @NotNull Set<Integer> usedSlots) {
        if (inventory.getInventoryType() != InventoryType.CURRENCY) {
            return NormalInventoryLayout.findNextFreeSlot(usedSlots, inventoryCapacity(inventory));
        }
        int candidate = NormalInventoryLayout.DB_SLOT_START;
        while (candidate > 0) {
            if (!usedSlots.contains(candidate)) {
                return candidate;
            }
            candidate++;
        }
        return null;
    }

    private @Nullable Integer resolveSlotCapacity(@NotNull InventoryType inventoryType) {
        if (inventoryType == InventoryType.CURRENCY || inventoryType == InventoryType.BAG) {
            return null;
        }
        return inventoryType.isSlotted() ? NormalInventoryLayout.DEFAULT_CAPACITY : null;
    }

    private int inventoryCapacity(@NotNull InventoryModel inventory) {
        if (inventory.getInventoryType() == InventoryType.BAG) {
            PlayerInventoryState state = stateRegistry.get(inventory.getAccountId());
            return state == null ? 0 : state.getBagSlotCapacity();
        }
        return NormalInventoryLayout.effectiveCapacity(
            inventory.getInventoryType(), inventory.getSlotCapacity());
    }

    /**
     * 通常インベントリ付与を state lock 内で確定した結果です。
     *
     * @param requestedAmount 依頼数（1 未満を補正後）
     * @param grantedAmount 実際に追加できた数
     * @param newlyOccupiedBagSlots 今回新しく占有した BAG slot 数
     * @param remainingBagSlots 付与後の BAG 空き slot 数。通貨または state 未登録時は {@code -1}
     */
    public record NormalInventoryGrantResult(
        int requestedAmount,
        int grantedAmount,
        int newlyOccupiedBagSlots,
        int remainingBagSlots
    ) {
        /** @return 依頼数の一部または全部を追加できなかった場合 {@code true} */
        public boolean hasShortfall() {
            return grantedAmount < requestedAmount;
        }

        /** @return 今回の付与で新しい BAG slot を使用した場合 {@code true} */
        public boolean consumedNewBagSlot() {
            return newlyOccupiedBagSlots > 0;
        }
    }

    /**
     * STORAGE 優先の通常アイテム付与結果です。
     *
     * @param requestedAmount 依頼数（1 未満を補正後）
     * @param grantedAmount 実際に追加できた数
     * @param storedInStorage 既存 STORAGE entry へ加算した場合は true
     */
    public record StorageFallbackGrantResult(
        int requestedAmount,
        int grantedAmount,
        boolean storedInStorage
    ) {
        /** @return 依頼数の一部または全部を追加できなかった場合 true */
        public boolean hasShortfall() {
            return grantedAmount < requestedAmount;
        }
    }

    /**
     * API 個体生成の前に確保した BAG slot を識別する予約です。
     *
     * @param reservationId 予約を一意に識別する ID
     * @param accountId 予約対象アカウント ID
     */
    public record PreparedInstanceSlotReservation(
        @NotNull UUID reservationId,
        @NotNull UUID accountId
    ) {
    }

    /**
     * 装備個体をローカル生成する前の BAG slot 予約結果です。
     *
     * @param reservation 予約成功時の予約情報。空きなしまたは state 未登録時は {@code null}
     * @param remainingBagSlots 判定後の BAG 空き slot 数。state 未登録または対象外カテゴリでは {@code -1}
     */
    public record PreparedInstanceSlotReservationResult(
        @Nullable PreparedInstanceSlotReservation reservation,
        int remainingBagSlots
    ) {
        /** @return BAG slot の予約に成功した場合 {@code true} */
        public boolean reserved() {
            return reservation != null;
        }
    }

    /**
     * 予約済み個体を BAG へ確定追加した結果です。
     *
     * @param completed 予約 slot への追加に成功した場合 {@code true}
     * @param remainingBagSlots 確定追加後の BAG 空き slot 数。失敗時は {@code -1}
     */
    public record PreparedInstanceReservationCompletion(
        boolean completed,
        int remainingBagSlots
    ) {
    }

    /**
     * critical mutation 内でローカル生成したインスタンス参照です。
     *
     * @param instanceType インスタンス種別
     * @param instanceId インスタンス ID
     */
    public record PreparedInventoryInstance(
        @NotNull InventoryInstanceType instanceType,
        @NotNull UUID instanceId
    ) {
    }

    /**
     * インベントリ公開前に解決した報酬です。
     *
     * @param model アイテム定義
     * @param amount 追加数
     * @param instances 装備品またはルーンの生成済みインスタンス
     */
    public record PreparedInventoryReward(
        @NotNull ItemModel model,
        int amount,
        @NotNull List<PreparedInventoryInstance> instances
    ) {
        public PreparedInventoryReward {
            instances = List.copyOf(instances);
        }
    }

    /**
     * state lock 内で個体生成から開始する原子的な報酬付与入力です。
     *
     * @param model アイテム定義
     * @param amount 追加数
     */
    public record NormalInventoryReward(@NotNull ItemModel model, int amount) {
    }

    /**
     * 1 回の報酬追加で増加した数量を識別する差分です。
     *
     * @param entryId 追加時の entry ID
     * @param instanceId インスタンス ID。スタック品では {@code null}
     * @param quantity 増加数量
     */
    public record InventoryGrantMutation(
        @NotNull UUID entryId,
        @Nullable UUID instanceId,
        long quantity
    ) {
    }

    /**
     * 報酬追加の補償に使用する受取票です。
     *
     * @param accountId 対象アカウント ID
     * @param mutations 今回の追加で発生した差分
     */
    public record InventoryGrantReceipt(
        @NotNull UUID accountId,
        @NotNull List<InventoryGrantMutation> mutations
    ) {
        public InventoryGrantReceipt {
            mutations = List.copyOf(mutations);
        }
    }

    private record LocatedGrantMutation(
        @NotNull UUID inventoryId,
        @NotNull InventoryEntryModel entry,
        @NotNull InventoryGrantMutation mutation
    ) {
    }

    /**
     * inventory entry の補償用スナップショットです。
     *
     * @param accountId 対象アカウントID
     * @param entriesByInventoryId inventoryId ごとの entry 一覧
     * @param displayedType 取得時点の表示 inventory 種別
     * @param dirty 取得時点の未保存状態
     */
    public record InventoryStateSnapshot(
        @NotNull UUID accountId,
        @NotNull Map<UUID, List<InventoryEntryModel>> entriesByInventoryId,
        @NotNull InventoryType displayedType,
        boolean dirty
    ) {
        public InventoryStateSnapshot {
            Map<UUID, List<InventoryEntryModel>> immutableEntries = new LinkedHashMap<>();
            entriesByInventoryId.forEach((inventoryId, entries) ->
                immutableEntries.put(inventoryId, List.copyOf(entries))
            );
            entriesByInventoryId = Map.copyOf(immutableEntries);
        }
    }

    /** ショップ購入失敗時に返却する itemId・category・数量です。 */
    public record InventoryRefundItem(
        @NotNull String itemId,
        @NotNull String category,
        int amount
    ) {
        /** @return 通貨インベントリへ返却する項目である場合は {@code true} */
        public boolean currency() {
            return ItemCategory.CURRENCY.getApiValue().equalsIgnoreCase(category);
        }
    }

    /** オーブ装備操作が要求する通常アイテム数量です。 */
    public record InventoryItemRequirement(@NotNull String itemId, long amount) {
    }

    private record OrbPaymentReservation(
        @NotNull UUID operationId,
        @NotNull PlayerInventoryState stateGeneration,
        @NotNull Map<String, Long> normalItemAmounts,
        @NotNull Map<UUID, Long> normalEntryAmounts,
        boolean baselineAllocated,
        long goldAmount
    ) {
    }

    /** 非同期個体生成が完了するまで保持する内部 BAG slot 予約です。 */
    private record PendingBagSlotReservation(
        @NotNull UUID reservationId,
        @NotNull PlayerInventoryState stateGeneration,
        @NotNull UUID inventoryId,
        int slotIndex
    ) {
    }

}
