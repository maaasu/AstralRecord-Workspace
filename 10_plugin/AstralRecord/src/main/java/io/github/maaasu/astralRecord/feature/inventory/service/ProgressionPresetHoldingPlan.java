package io.github.maaasu.astralRecord.feature.inventory.service;

import io.github.maaasu.astralRecord.feature.account.model.ProgressionPreset.Holding;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Map;

/** アイテムの配置と既存ペットの退避先を、所持状態を変更せずに計算します。 */
record ProgressionPresetHoldingPlan(Status status, List<Placement> hotbar, List<Placement> bag, List<Integer> petSlots) {
    enum Status { READY, INVALID, BAG_FULL }

    /** 配置可能なアイテムのスロット当たり上限と、装備個体かどうかを表します。 */
    record StackRule(int maxStack, boolean equipment) { }

    /** 1 始まりの枠に入れるアイテム参照と数量です。 */
    record Placement(int slot, String item, int amount) { }

    static ProgressionPresetHoldingPlan plan(
        List<Holding> hotbar, List<Holding> bag, Map<String, StackRule> rules, int capacity, int petCount
    ) {
        List<Placement> hotbarPlacements = new ArrayList<>();
        BitSet usedHotbar = new BitSet();
        for (Holding holding : hotbar) {
            var rule = rules.get(holding.item());
            Integer slot = holding.slot();
            if (rule == null || slot == null || slot <= HotbarLayout.DB_SLOT_START || slot > HotbarLayout.DB_SLOT_END
                || usedHotbar.get(slot)
                || holding.amount() < 1 || holding.amount() > stackSize(rule)) {
                return failure(Status.INVALID);
            }
            usedHotbar.set(slot);
            hotbarPlacements.add(new Placement(slot, holding.item(), holding.amount()));
        }

        List<Placement> bagPlacements = new ArrayList<>();
        BitSet usedBag = new BitSet();
        long requiredSlots = petCount;
        for (Holding holding : bag) {
            var rule = rules.get(holding.item());
            Integer slot = holding.slot();
            if (rule == null || holding.amount() < 1) return failure(Status.INVALID);
            int maxStack = stackSize(rule);
            if (slot != null) {
                if (slot < 1 || slot > capacity || usedBag.get(slot)
                    || holding.amount() > rule.maxStack()) {
                    return failure(Status.INVALID);
                }
                usedBag.set(slot);
                bagPlacements.add(new Placement(slot, holding.item(), Math.min(maxStack, holding.amount())));
            }
            requiredSlots += Math.ceilDiv(holding.amount(), maxStack);
        }
        if (requiredSlots > capacity) return failure(Status.BAG_FULL);

        int nextSlot = 1;
        for (Holding holding : bag) {
            int maxStack = stackSize(rules.get(holding.item()));
            int remaining = holding.amount();
            if (holding.slot() != null) remaining -= Math.min(maxStack, remaining);
            while (remaining > 0) {
                nextSlot = usedBag.nextClearBit(nextSlot);
                int amount = Math.min(remaining, maxStack);
                bagPlacements.add(new Placement(nextSlot, holding.item(), amount));
                remaining -= amount;
                nextSlot++;
            }
        }
        List<Integer> petSlots = new ArrayList<>();
        for (int index = 0; index < petCount; index++) {
            nextSlot = usedBag.nextClearBit(nextSlot);
            petSlots.add(nextSlot++);
        }
        return new ProgressionPresetHoldingPlan(Status.READY, List.copyOf(hotbarPlacements),
            List.copyOf(bagPlacements), List.copyOf(petSlots));
    }

    private static int stackSize(StackRule rule) {
        return rule.equipment() ? 1 : rule.maxStack();
    }

    private static ProgressionPresetHoldingPlan failure(Status status) {
        return new ProgressionPresetHoldingPlan(status, List.of(), List.of(), List.of());
    }
}
