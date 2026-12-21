package dev.astralrecord.server.feature.skill;

import dev.astralrecord.server.feature.account.character.CharacterState;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.server.feature.skill.effect.SkillBuffs;
import net.minestom.server.entity.Player;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** 選択中のキャラクターが保持する習得個体とプリセットの保存単位です。 */
public record SkillLoadout(UUID accountId, List<CharacterState.Skill> skills, List<Preset> presets,
                           int selectedPresetIndex, long revision, int activeSlotCount, int passiveSlotCount) {
    public static final String NORMAL_ATTACK = "__weapon_normal_attack__";
    public static final String PRESET_UNLOCK_TOKEN = "99a00018";
    public static final String PASSIVE_SLOT_UNLOCK_TOKEN = "99a00019";
    public static final String ACTIVE_SLOT_UNLOCK_TOKEN = "99a00020";
    public static final int DEFAULT_UNLOCKED_PRESETS = 3;
    public static final int DEFAULT_ACTIVE_SLOTS = 9;
    public static final int DEFAULT_PASSIVE_SLOTS = 5;
    public static final int RING_SLOTS = 8;
    public static final int ACTIVE_SLOTS = 12;
    public static final int PASSIVE_SLOTS = 12;
    public static final int PRESET_COUNT = 9;

    public enum Slot { ACTIVE, LEFT_CLICK, PASSIVE }

    public record Preset(int index, List<String> active, String leftClick, List<String> passive,
                         boolean unlocked, boolean persistedUnlocked, int version) {
        public Preset(int index, List<String> active, String leftClick, List<String> passive,
                      boolean unlocked, int version) {
            this(index, active, leftClick, passive, unlocked, unlocked, version);
        }

        public Preset {
            active = paddedSlots(active, ACTIVE_SLOTS);
            leftClick = normalize(leftClick);
            passive = paddedSlots(passive, PASSIVE_SLOTS);
            if (index < 1 || index > PRESET_COUNT || version < 0 || version == Integer.MAX_VALUE) {
                throw new IllegalArgumentException("スキルプリセットの番号または保存版が不正です");
            }
        }

        private Preset bind(Slot slot, int index, String binding) {
            return switch (slot) {
                case LEFT_CLICK -> new Preset(this.index, active, binding, passive, unlocked, persistedUnlocked, version);
                case ACTIVE -> new Preset(this.index, replaceSlot(active, index, binding), leftClick,
                        passive, unlocked, persistedUnlocked, version);
                case PASSIVE -> new Preset(this.index, active, leftClick, replaceSlot(passive, index, binding),
                        unlocked, persistedUnlocked, version);
            };
        }

        private Preset withUnlocked(boolean effectiveUnlocked) {
            return unlocked == effectiveUnlocked ? this
                    : new Preset(index, active, leftClick, passive, effectiveUnlocked, persistedUnlocked, version);
        }
    }

    public SkillLoadout {
        Objects.requireNonNull(accountId);
        skills = List.copyOf(skills);
        presets = List.copyOf(presets);
        if (presets.size() != PRESET_COUNT || selectedPresetIndex < 1 || selectedPresetIndex > PRESET_COUNT
                || revision < 0 || activeSlotCount < RING_SLOTS || activeSlotCount > ACTIVE_SLOTS
                || passiveSlotCount < 0 || passiveSlotCount > PASSIVE_SLOTS) {
            throw new IllegalArgumentException("スキルプリセットの構成が不正です");
        }
        for (int index = 0; index < PRESET_COUNT; index++) {
            if (presets.get(index).index() != index + 1) {
                throw new IllegalArgumentException("スキルプリセットの番号が重複または欠落しています");
            }
        }
    }

    /** 解放状態はトークンの所持数によって変わるため、使用前に unlocked を確認します。 */
    public Preset selectedPreset() {
        return presets.get(selectedPresetIndex - 1);
    }

    public CharacterState.Skill learned(String binding) {
        if (binding == null) return null;
        for (var skill : skills) {
            if (skill.learnedId() != null && skill.learnedId().toString().equalsIgnoreCase(binding)) return skill;
        }
        return null;
    }

    public SkillLoadout select(int presetIndex) {
        requireUnlocked(presetIndex);
        return presetIndex == selectedPresetIndex ? this : changed(presets, presetIndex);
    }

    public int usablePassiveSlots(Player player) {
        return SkillBuffs.slots(player, "PASSIVE_SKILL_SLOTS", passiveSlotCount, PASSIVE_SLOTS);
    }

    /** 最新のトークン所持数・クラス基礎枠から解放状態を同期し、変化がない場合は自身を返す。 */
    public SkillLoadout withTokenState(CharacterState character, InventoryStore.View view) {
        if (character == null || !accountId.equals(character.accountId())) return this;
        InventoryStore.View matchingView = view != null && accountId.equals(view.accountId()) ? view : null;
        int remainingUnlocks = currencyTokens(character, matchingView, PRESET_UNLOCK_TOKEN,
                PRESET_COUNT - DEFAULT_UNLOCKED_PRESETS);
        var updatedPresets = new ArrayList<Preset>(presets.size());
        boolean presetChanged = false;
        for (var preset : presets) {
            boolean unlocked = preset.index() <= DEFAULT_UNLOCKED_PRESETS || preset.persistedUnlocked();
            if (!unlocked && remainingUnlocks > 0) {
                unlocked = true;
                remainingUnlocks--;
            }
            var adjusted = preset.withUnlocked(unlocked);
            presetChanged |= adjusted != preset;
            updatedPresets.add(adjusted);
        }
        int nextActiveSlots = DEFAULT_ACTIVE_SLOTS + currencyTokens(character, matchingView, ACTIVE_SLOT_UNLOCK_TOKEN,
                ACTIVE_SLOTS - DEFAULT_ACTIVE_SLOTS);
        int passiveBase = DEFAULT_PASSIVE_SLOTS + (int) Math.clamp(
                character.classBonuses().getOrDefault("PASSIVE_SKILL_SLOTS", 0d),
                0, PASSIVE_SLOTS - DEFAULT_PASSIVE_SLOTS);
        int nextPassiveSlots = passiveBase + currencyTokens(character, matchingView, PASSIVE_SLOT_UNLOCK_TOKEN,
                PASSIVE_SLOTS - passiveBase);
        if (!presetChanged && nextActiveSlots == activeSlotCount && nextPassiveSlots == passiveSlotCount) return this;
        return new SkillLoadout(accountId, skills, updatedPresets, selectedPresetIndex, revision,
                nextActiveSlots, nextPassiveSlots);
    }

    private static int currencyTokens(CharacterState character, InventoryStore.View view, String itemId, int limit) {
        if (limit <= 0) return 0;
        int count = 0;
        if (view != null) {
            var currency = view.container("CURRENCY");
            if (currency == null || !currency.enabled()) return 0;
            for (var row : currency.rows()) {
                if (row.quantity() > 0 && row.instanceId() == null
                        && (row.instanceType() == null || row.instanceType().isBlank())
                        && itemId.equalsIgnoreCase(row.itemId())) {
                    count += (int) Math.min(limit - count, row.quantity());
                    if (count >= limit) return limit;
                }
            }
            return count;
        }
        for (var entry : character.entries()) {
            if ("CURRENCY".equals(entry.inventory()) && entry.instanceId() == null
                    && itemId.equalsIgnoreCase(entry.itemId()) && entry.quantity() > 0) {
                count += (int) Math.min(limit - count, entry.quantity());
                if (count >= limit) return limit;
            }
        }
        return count;
    }

    public SkillLoadout bind(int presetIndex, Slot slot, int index, String binding) {
        return bind(presetIndex, slot, index, binding, passiveSlotCount);
    }

    public SkillLoadout bind(int presetIndex, Slot slot, int index, String binding, int usablePassiveSlots) {
        Preset preset = requireUnlocked(presetIndex);
        String value = normalize(binding);
        int max = switch (slot) {
            case ACTIVE -> value == null ? ACTIVE_SLOTS : activeSlotCount;
            case PASSIVE -> value == null ? PASSIVE_SLOTS : Math.min(usablePassiveSlots, PASSIVE_SLOTS);
            case LEFT_CLICK -> 1;
        };
        if (index < 0 || index >= max) throw new IllegalArgumentException("使用できないスキル枠です");
        String previous = switch (slot) {
            case ACTIVE -> preset.active().get(index);
            case PASSIVE -> preset.passive().get(index);
            case LEFT_CLICK -> preset.leftClick();
        };
        if (Objects.equals(previous, value)) return this;
        if (value != null && NORMAL_ATTACK.equals(value)) {
            if (slot == Slot.PASSIVE) throw new IllegalArgumentException("通常攻撃はパッシブ枠に設定できません");
        } else if (value != null) {
            var learned = learned(value);
            if (learned == null) throw new IllegalArgumentException("習得済みのスキル個体を指定してください");
            value = learned.learnedId().toString();
            if (slot == Slot.PASSIVE && preset.passive().contains(value)) {
                throw new IllegalArgumentException("同じ個体を複数のパッシブ枠に設定できません");
            }
        }
        var next = new ArrayList<>(presets);
        next.set(presetIndex - 1, preset.bind(slot, index, value));
        return changed(next, selectedPresetIndex);
    }

    private SkillLoadout changed(List<Preset> next, int selection) {
        return new SkillLoadout(accountId, skills, next, selection, Math.incrementExact(revision),
                activeSlotCount, passiveSlotCount);
    }

    private Preset requireUnlocked(int index) {
        if (index < 1 || index > PRESET_COUNT || !presets.get(index - 1).unlocked()) {
            throw new IllegalArgumentException("このスキルプリセットは使用できません");
        }
        return presets.get(index - 1);
    }

    private static List<String> paddedSlots(List<String> slots, int length) {
        if (slots.size() > length) throw new IllegalArgumentException("スキル枠数が既存の保存仕様を超えています");
        var result = new ArrayList<String>(length);
        for (int index = 0; index < length; index++) {
            result.add(index < slots.size() ? normalize(slots.get(index)) : null);
        }
        return Collections.unmodifiableList(result);
    }

    private static String normalize(String binding) {
        return binding == null || binding.isBlank() ? null : binding.trim();
    }

    private static List<String> replaceSlot(List<String> slots, int index, String binding) {
        var values = new ArrayList<>(slots);
        values.set(index, binding);
        return values;
    }
}
