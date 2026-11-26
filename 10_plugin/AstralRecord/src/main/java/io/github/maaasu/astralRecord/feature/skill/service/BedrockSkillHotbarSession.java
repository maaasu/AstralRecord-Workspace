package io.github.maaasu.astralRecord.feature.skill.service;

import com.comphenix.protocol.PacketType;
import com.comphenix.protocol.ProtocolLibrary;
import com.comphenix.protocol.events.PacketContainer;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgId;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import io.github.maaasu.astralRecord.feature.skill.model.ActionRingCooldownEntry;
import io.github.maaasu.astralRecord.feature.skill.model.SkillBindPreset;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** 実インベントリの主手を維持したまま、本人に送るホットバーと選択位置を保持します。 */
final class BedrockSkillHotbarSession {
    static final int WEAPON_SLOT = SkillBindPreset.ACTION_RING_SLOT_COUNT;
    static final int CLICK_INTERVAL_TICKS = 3;
    private static final int TICKS_PER_SECOND = 20;
    private static final int MAX_COOLDOWN_COUNT = 64;
    private static final int MAX_PENDING_SLOT_INPUTS = 16;
    private static final int MAX_SLOT_INPUTS_PER_SECOND = 64;

    private final UUID accountId;
    private final UUID worldId;
    private final int actualWeaponSlot;
    private final String weaponId;
    private final @Nullable String equipmentInstanceId;
    private final List<String> bindings;
    private final List<ItemStack> skillIcons;
    private final List<String> skillNames;
    private volatile List<ItemStack> projection;
    private int selectedSlot = WEAPON_SLOT;
    private boolean inventoryDismissalPending;
    private long slotInputWindowStart = System.nanoTime();
    private int slotInputsInWindow;
    private int pendingSlotInputs;
    private volatile boolean invalidSlotInput;

    /**
     * 選択開始時のホットバーと表示名を記録します。
     *
     * @param accountId プレイヤーのアカウント ID
     * @param worldId 選択開始時のワールド ID
     * @param actualWeaponSlot 実際に武器を装備している枠
     * @param weaponId 武器のアイテム ID
     * @param equipmentInstanceId 武器の装備インスタンス ID。保持していない場合は null
     * @param bindings スキル枠順の割り当て
     * @param skillIcons スキル枠順の表示アイコン
     * @param skillNames スキル枠順の表示名。案内に出せる名前がない枠は空文字
     * @param weapon 選択開始時の武器
     */
    BedrockSkillHotbarSession(UUID accountId, UUID worldId, int actualWeaponSlot, String weaponId,
                              @Nullable String equipmentInstanceId, List<String> bindings,
                              List<ItemStack> skillIcons, List<String> skillNames, ItemStack weapon) {
        this.accountId = accountId;
        this.worldId = worldId;
        this.actualWeaponSlot = actualWeaponSlot;
        this.weaponId = weaponId;
        this.equipmentInstanceId = equipmentInstanceId;
        this.bindings = Collections.unmodifiableList(new ArrayList<>(bindings));
        this.skillIcons = List.copyOf(skillIcons);
        this.skillNames = List.copyOf(skillNames);
        List<ItemStack> initial = new ArrayList<>(skillIcons);
        initial.add(weapon.clone());
        projection = List.copyOf(initial);
    }

    boolean matches(AstPlayer player) {
        Player viewer = player.getBukkit();
        return accountId.equals(player.getAccount().getUuid()) && worldId.equals(viewer.getWorld().getUID())
            && SkillActionRingHoldService.matchesHeldWeapon(viewer, actualWeaponSlot, weaponId, equipmentInstanceId);
    }

    List<String> bindings() {
        return bindings;
    }

    int selectedSlot() {
        return selectedSlot;
    }

    /**
     * クールタイム表示でアイコンが変わっていても、選択枠の元の名前を返します。
     *
     * @return 選択中のスキル名。武器枠または案内に出せる名前がない枠では空文字
     */
    String selectedSkillName() {
        return selectedSlot == WEAPON_SLOT ? "" : skillNames.get(selectedSlot);
    }

    /**
     * ホットバー上の選択位置を更新します。
     *
     * @param slot 0 から始まるホットバーの枠番号
     * @return 選択が別の枠へ移った場合は true
     */
    boolean select(int slot) {
        if (slot < 0 || slot > WEAPON_SLOT || slot == selectedSlot) {
            return false;
        }
        selectedSlot = slot;
        return true;
    }

    synchronized boolean beginSlotInput() {
        if (invalidSlotInput) {
            return false;
        }
        long now = System.nanoTime();
        if (now - slotInputWindowStart >= TimeUnit.SECONDS.toNanos(1)) {
            slotInputWindowStart = now;
            slotInputsInWindow = 0;
        }
        if (pendingSlotInputs >= MAX_PENDING_SLOT_INPUTS || slotInputsInWindow >= MAX_SLOT_INPUTS_PER_SECOND) {
            invalidateSlotInput();
            return false;
        }
        pendingSlotInputs++;
        slotInputsInWindow++;
        return true;
    }

    synchronized void endSlotInput() {
        pendingSlotInputs--;
    }

    void invalidateSlotInput() {
        invalidSlotInput = true;
    }

    boolean hasInvalidSlotInput() {
        return invalidSlotInput;
    }

    boolean inventoryDismissalPending() {
        return inventoryDismissalPending;
    }

    void requestInventoryDismissal() {
        inventoryDismissalPending = true;
    }

    List<ItemStack> projection() {
        return projection;
    }

    boolean refresh(ItemStack currentWeapon, List<ActionRingCooldownEntry> cooldowns) {
        List<ItemStack> previous = projection;
        List<ItemStack> next = new ArrayList<>(skillIcons);
        for (ActionRingCooldownEntry cooldown : cooldowns) {
            int index = cooldown.index();
            int count = cooldownCount(cooldown.remainingTicks());
            if (count == 0) {
                continue;
            }
            ItemStack old = previous.get(index);
            if (old != skillIcons.get(index) && old.getAmount() == count) {
                next.set(index, old);
            } else {
                ItemStack clock = new ItemStack(Material.CLOCK, count);
                clock.editMeta(meta -> meta.displayName(SkillActionRingService.bedrockText(PlayerMsgId.P_5891, count)));
                next.set(index, clock);
            }
        }
        ItemStack weapon = previous.get(WEAPON_SLOT);
        next.add(weapon.equals(currentWeapon) ? weapon : currentWeapon.clone());
        if (previous.equals(next)) {
            return false;
        }
        projection = List.copyOf(next);
        return true;
    }

    static int cooldownCount(long remainingTicks) {
        if (remainingTicks <= 0) {
            return 0;
        }
        return (int) Math.min(MAX_COOLDOWN_COUNT, 1 + (remainingTicks - 1) / TICKS_PER_SECOND);
    }

    static boolean isClickCoolingDown(@Nullable Integer lastClickTick, int inputTick) {
        return lastClickTick != null && inputTick - lastClickTick < CLICK_INTERVAL_TICKS;
    }

    static void showHeldSlot(Player player, int slot) {
        var manager = ProtocolLibrary.getProtocolManager();
        PacketContainer packet = manager.createPacket(PacketType.Play.Server.HELD_ITEM_SLOT);
        packet.getIntegers().write(0, slot);
        manager.sendServerPacket(player, packet);
    }
}
