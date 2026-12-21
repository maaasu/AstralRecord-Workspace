package dev.astralrecord.server.feature.account;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.astralrecord.server.feature.account.character.CharacterState;
import dev.astralrecord.server.feature.player.playerclass.ClassSelection;
import dev.astralrecord.server.feature.quest.service.QuestRewardProgress;
import dev.astralrecord.server.feature.skill.SkillDefinition;
import dev.astralrecord.server.feature.skill.SkillLoadout;
import dev.astralrecord.server.infrastructure.master.MasterData;
import java.util.*;

public final class ProgressionBuild {
    private ProgressionBuild() {}

    public static JsonObject progress(UUID account, JsonObject saved, MasterData.Snapshot masters,
                                      String classId, int classLevel, int level) {
        var state = ClassSelection.read(saved);
        var changes = new LinkedHashMap<String, Integer>();
        requireClass(masters, classId, classLevel, changes);
        if (changes.get(classId) != classLevel) throw new IllegalArgumentException("職業の前提条件が循環しています");
        var result = new JsonObject();
        result.addProperty("accountId", account.toString());
        result.addProperty("expectedProgressVersion", state.version());
        result.addProperty("clientRevision", (long) state.version() + 1);
        result.addProperty("level", level);
        result.addProperty("totalExperience", QuestRewardProgress.playerThreshold(account, level, false));
        result.addProperty("highestLevel", Math.max(level, state.highest()));
        result.addProperty("rebirthActive", false);
        result.addProperty("rebirthExperienceRemainder", 0);
        result.addProperty("classId", classId);
        result.addProperty("classLevel", classLevel);
        var rows = new JsonArray();
        var classes = new LinkedHashMap<>(state.classes());
        for (var entry : changes.entrySet()) {
            var clazz = masters.characterClass(entry.getKey());
            int rate = clazz.has("expRate") ? Math.max(10, clazz.get("expRate").getAsInt()) : 100;
            long experience = QuestRewardProgress.classThreshold(entry.getValue(), rate);
            classes.put(entry.getKey(), new ClassSelection.Progress(entry.getValue(), experience));
        }
        for (var entry : classes.entrySet()) {
            var row = new JsonObject();
            row.addProperty("classId", entry.getKey());
            row.addProperty("level", entry.getValue().level());
            row.addProperty("experience", entry.getValue().experience());
            rows.add(row);
        }
        result.addProperty("classExperience", classes.get(classId).experience());
        result.add("classProgresses", rows);
        return result;
    }

    private static void requireClass(MasterData.Snapshot masters, String id, int level, Map<String, Integer> changes) {
        var clazz = masters.characterClass(id);
        if (clazz == null || level < 1 || level > (clazz.has("maxLevel") ? clazz.get("maxLevel").getAsInt() : 100))
            throw new IllegalArgumentException("職業または職業レベルが不正です");
        if (changes.getOrDefault(id, 0) >= level) return;
        changes.put(id, level);
        if (clazz.get("unlockClassLevel") instanceof JsonArray requirements)
            for (var value : requirements) {
                var req = value.getAsJsonObject();
                requireClass(masters, SkillDefinition.reference(req.get("class")), req.get("level").getAsInt(), changes);
            }
    }

    /** 進行プリセット適用後のスキル構成と、未習得へ戻す既存スキル個体です。 */
    public record SkillPlan(SkillLoadout loadout, List<CharacterState.Skill> removed) {
        public SkillPlan {
            removed = List.copyOf(removed);
        }
    }

    public static SkillPlan skills(ProgressionPreset.Checkpoint checkpoint, int level, SkillLoadout before,
                                   Set<String> permitted, MasterData.Snapshot masters) {
        var remaining = new ArrayList<>(before.skills());
        var instances = new ArrayList<CharacterState.Skill>();
        var ids = new HashMap<String, String>();
        var toLearn = new LinkedHashMap<String, ProgressionPreset.SkillConfiguration>();
        if (checkpoint.learnedSkills() == null) {
            for (var bindings : List.of(checkpoint.skills(), checkpoint.passives()))
                for (var binding : bindings) toLearn.put(binding.skill(), binding.configuration());
            for (var id : permitted) {
                var raw = masters.skill(id);
                if (raw == null) continue;
                var skill = new SkillDefinition(raw);
                if (skill.passive() && !skill.bindRequired() && skill.requiredLevel() <= level)
                    toLearn.putIfAbsent("skill:" + id, null);
            }
        } else {
            for (var learn : checkpoint.learnedSkills()) toLearn.put(learn.skill(), learn.configuration());
        }
        for (var entry : toLearn.entrySet()) {
            String id = entry.getKey().substring("skill:".length());
            var model = masters.skill(id);
            if (model == null) throw new IllegalArgumentException("スキルが未定義です: " + id);
            var skill = new SkillDefinition(model);
            var config = entry.getValue();
            int desired = config == null ? 1 : config.level();
            if (skill.requiredLevel() > level || desired > skill.maxLevel()
                    || skill.passive() && !skill.bindRequired() && config != null && (desired != 1 || !config.sigils().isEmpty()))
                throw new IllegalArgumentException("スキルレベルが不正です");
            var sigils = new ArrayList<CharacterState.Sigil>();
            var groups = new HashSet<String>();
            if (config != null) {
                for (var spec : config.sigils()) {
                    String item = spec.item().substring("item:".length());
                    var sigil = masters.item(item);
                    if (sigil == null || !(sigil.get("sigil") instanceof JsonObject data)
                            || !skill.allowedSigils().contains(item) || spec.slot() > skill.sigilSlots(desired))
                        throw new IllegalArgumentException("シジルの装着条件が不正です");
                    String group = data.get("equipGroupId").getAsString();
                    if (group.isBlank() || !groups.add(group.toLowerCase(Locale.ROOT))) throw new IllegalArgumentException("シジルが重複しています");
                    sigils.add(new CharacterState.Sigil(UUID.randomUUID(), item, group, spec.slot() - 1));
                }
            }
            var instance = remaining.stream().filter(old -> old.learnedId() != null && old.id().equalsIgnoreCase(id)
                            && desired == old.level() && matchSigils(old.sigils(), sigils))
                    .min(Comparator.comparing(CharacterState.Skill::learnedId))
                    .orElse(null);
            if (instance != null) {
                remaining.remove(instance);
            } else {
                instance = new CharacterState.Skill(id, desired, UUID.randomUUID(), 0, sigils);
            }
            instances.add(instance);
            ids.put(entry.getKey(), instance.learnedId().toString());
        }
        var removedIds = new HashSet<String>();
        for (var removed : remaining) {
            if (removed.learnedId() != null) removedIds.add(removed.learnedId().toString().toLowerCase(Locale.ROOT));
        }
        var active = slots(checkpoint.skills(), SkillLoadout.ACTIVE_SLOTS, false, permitted, ids, masters);
        var passive = slots(checkpoint.passives(), SkillLoadout.PASSIVE_SLOTS, true, permitted, ids, masters);
        var current = before.selectedPreset();
        var presets = new ArrayList<SkillLoadout.Preset>(before.presets().size());
        for (var preset : before.presets()) {
            if (preset.index() == current.index()) {
                presets.add(new SkillLoadout.Preset(preset.index(), active, SkillLoadout.NORMAL_ATTACK,
                        passive, preset.unlocked(), preset.persistedUnlocked(), preset.version()));
            } else {
                presets.add(clearRemovedBindings(preset, removedIds));
            }
        }
        var loadout = new SkillLoadout(before.accountId(), instances, presets, current.index(),
                before.revision() + 1, before.activeSlotCount(), before.passiveSlotCount());
        return new SkillPlan(loadout, remaining);
    }

    private static SkillLoadout.Preset clearRemovedBindings(SkillLoadout.Preset preset, Set<String> removedIds) {
        if (removedIds.isEmpty()) return preset;
        var active = clearRemovedSlots(preset.active(), removedIds);
        var passive = clearRemovedSlots(preset.passive(), removedIds);
        String leftClick = preset.leftClick() != null
                && removedIds.contains(preset.leftClick().toLowerCase(Locale.ROOT))
                ? SkillLoadout.NORMAL_ATTACK : preset.leftClick();
        return new SkillLoadout.Preset(preset.index(), active, leftClick, passive,
                preset.unlocked(), preset.persistedUnlocked(), preset.version());
    }

    private static List<String> clearRemovedSlots(List<String> slots, Set<String> removedIds) {
        var result = new ArrayList<String>(slots.size());
        for (var value : slots) {
            result.add(value != null && removedIds.contains(value.toLowerCase(Locale.ROOT)) ? null : value);
        }
        return result;
    }

    private static boolean matchSigils(List<CharacterState.Sigil> a, List<CharacterState.Sigil> b) {
        return a.size() == b.size() && a.stream().allMatch(left -> b.stream().anyMatch(right ->
                left.id().equalsIgnoreCase(right.id()) && left.equipGroupId().equalsIgnoreCase(right.equipGroupId())
                        && left.slotIndex() == right.slotIndex()));
    }

    private static List<String> slots(List<ProgressionPreset.SkillBinding> specs, int size, boolean passive,
                                      Set<String> permitted, Map<String, String> ids, MasterData.Snapshot masters) {
        var slots = new ArrayList<String>(Collections.nCopies(size, null));
        for (var spec : specs) {
            String id = spec.skill().substring("skill:".length());
            var definition = new SkillDefinition(masters.skill(id));
            if (!permitted.contains(id) || !ids.containsKey(spec.skill()) || definition.passive() != passive
                    || passive && !definition.bindRequired()) throw new IllegalArgumentException("スキルを指定枠に設定できません: " + id);
            slots.set(spec.slot() - 1, ids.get(spec.skill()));
        }
        return slots;
    }
}
