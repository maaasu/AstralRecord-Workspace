package dev.astralrecord.server.feature.inventory.item;

import dev.astralrecord.server.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.server.feature.inventory.orb.OrbRules;
import dev.astralrecord.server.infrastructure.master.MasterData;
import dev.astralrecord.server.shared.item.ItemAppearance;
import java.io.IOException;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

/** 管理コマンドから所持装備を選び、強化値と耐久値をまとめて変更する。 */
public final class ItemEnhancement {
    private static final Pattern LEVEL_INPUT = Pattern.compile("[+-]?[0-9]+");
    private static final Pattern BAG_SELECTION = Pattern.compile("^\\[(\\d+)]\\s+(.+)$");

    private ItemEnhancement() {}

    public record Candidate(int slot, UUID instanceId, String itemId, String name, int maxLevel) {
        public String selection() {
            return "[" + slot + "] " + name;
        }
    }

    public record Change(InventoryStore.View view, String name, int previousLevel, int level, int maxLevel) {}

    public static List<Candidate> candidates(InventoryStore.View view, MasterData.Snapshot definitions) {
        if (view == null || definitions == null) return List.of();
        var bag = view.container("BAG");
        if (bag == null || !bag.enabled()) return List.of();

        var choices = new ArrayList<Candidate>();
        for (var entry : bag.rows()) {
            if (entry.slot() == null || entry.slot() < 1 || entry.quantity() != 1 || entry.itemId() == null
                    || !isEquipment(entry.category()) || !isEquipment(entry.instanceType())) continue;
            UUID id = entry.instanceId();
            var instance = view.equipmentInstance(id);
            if (instance == null || !id.toString().equalsIgnoreCase(OrbRules.text(instance, "equipmentInstanceId"))
                    || !view.accountId().toString().equalsIgnoreCase(OrbRules.text(instance, "accountId"))
                    || !entry.itemId().equalsIgnoreCase(OrbRules.text(instance, "itemId"))) continue;
            var master = definitions.item(entry.itemId());
            if (!isEquipment(OrbRules.text(master, "category"))) continue;
            var target = new OrbRules.Target(id, master, instance, false);
            if (OrbRules.text(target.equipment(), "slot").isBlank()) continue;
            int maxLevel = OrbRules.reachableEnhanceLevel(target);
            if (maxLevel <= 0) continue;
            String name = ItemAppearance.plainName(master, entry.itemId(), target.name(), instance);
            if (!name.isBlank()) {
                choices.add(new Candidate(entry.slot(), id, entry.itemId(), name, maxLevel));
            }
        }
        choices.sort(Comparator.comparingInt(Candidate::slot));
        return List.copyOf(choices);
    }

    public static Candidate find(List<Candidate> candidates, String selection) {
        if (selection == null) return null;
        String value = selection.strip();
        var numbered = BAG_SELECTION.matcher(value);
        if (numbered.matches()) {
            final int slot;
            try {
                slot = Integer.parseInt(numbered.group(1));
            } catch (NumberFormatException invalidSlot) {
                return null;
            }
            String name = numbered.group(2).strip();
            return candidates.stream().filter(candidate -> candidate.slot() == slot
                    && candidate.name().equalsIgnoreCase(name)).findFirst().orElse(null);
        }
        return candidates.stream().filter(candidate -> candidate.name().equalsIgnoreCase(value))
                .findFirst().orElse(null);
    }

    public static boolean isLevelInput(String input) {
        return input != null && LEVEL_INPUT.matcher(input).matches();
    }

    public static Change apply(InventoryStore.View view, MasterData.Snapshot definitions, String selection,
                               String levelInput) throws IOException {
        return apply(view, definitions, find(candidates(view, definitions), selection), levelInput);
    }

    public static Change apply(InventoryStore.View view, MasterData.Snapshot definitions, Candidate candidate,
                               String levelInput) throws IOException {
        if (candidate == null || !isLevelInput(levelInput)) return null;
        var target = new OrbRules.Target(candidate.instanceId(), definitions.item(candidate.itemId()),
                view.equipmentInstance(candidate.instanceId()), false);
        int previousLevel = target.level();
        var requested = new BigInteger(levelInput);
        if (levelInput.startsWith("+") || levelInput.startsWith("-")) {
            requested = requested.add(BigInteger.valueOf(previousLevel));
        }
        int level = requested.max(BigInteger.ZERO).min(BigInteger.valueOf(candidate.maxLevel())).intValueExact();
        var updated = view;
        if (level != previousLevel) {
            try {
                updated = view.withEquipment(candidate.instanceId(), OrbRules.withEnhanceLevel(target, level));
            } catch (ArithmeticException outOfRange) {
                throw new IOException("装備の耐久値が範囲を超えています", outOfRange);
            }
        }
        return new Change(updated, candidate.name(), previousLevel, level, candidate.maxLevel());
    }

    private static boolean isEquipment(String kind) {
        return "EQUIPMENT".equalsIgnoreCase(kind);
    }
}
