package dev.astralrecord.server.feature.quest.guide;

import dev.astralrecord.server.feature.quest.guide.GuideService.Key;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** 旧 Paper 版で配信した手順の完了行を、現在の手順へ追加で反映する。 */
final class LegacyGuideProgress {
    private static final String INTRO = "beginner_onboarding";
    private static final String HUNT = "beginner_grassboar_hunt";
    private static final String ASTRAL_EDGE = "beginner_astral_edge";
    private static final List<String> OLD_INTRO_STEPS = List.of(
            "login", "open_guide", "claim_login_bonus", "receive_welcome_mail", "open_initial_bundle",
            "buy_starter_weapon", "buy_starter_armor_helmet", "buy_starter_armor_chest", "buy_starter_armor_legs",
            "buy_starter_armor_boots", "unlock_free_node", "learn_astral_edge", "learn_smash", "enhance_skill",
            "bind_skill_to_action_ring", "cast_astral_edge", "defeat_grassboar", "buy_hoe", "accept_gathering_quest",
            "report_gathering_quest", "freely_explore_and_change_class");

    private LegacyGuideProgress() {}

    static Set<Key> remaining(Set<Key> saved) {
        var additions = new LinkedHashSet<Key>();
        if (OLD_INTRO_STEPS.stream().allMatch(id -> saved.contains(new Key(INTRO, id)))) {
            additions.add(new Key(INTRO, "open_menu"));
            additions.add(new Key(INTRO, "equip_starter_weapon"));
        }
        boolean reported = saved.contains(new Key(HUNT, "report_grassboar_quest"))
                || saved.contains(new Key(HUNT, "report_nightbone_quest"));
        if (reported || saved.contains(new Key(HUNT, "accept_grassboar_quest"))
                || saved.contains(new Key(HUNT, "accept_nightbone_quest"))) {
            additions.add(new Key(HUNT, "accept_hunt_quest"));
        }
        if (reported) additions.add(new Key(HUNT, "report_hunt_quest"));
        for (String id : List.of("learn_astral_edge", "bind_astral_edge", "cast_astral_edge")) {
            if (saved.contains(new Key(ASTRAL_EDGE, id))) additions.add(new Key(HUNT, id));
        }
        additions.removeAll(saved);
        return additions;
    }
}
