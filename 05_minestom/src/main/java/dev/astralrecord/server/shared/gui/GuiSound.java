package dev.astralrecord.server.shared.gui;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.minestom.server.entity.Player;
import net.minestom.server.tag.Tag;

/** ダークファンタジー RPG 調の共通操作音。接続に適用済みのカスタム音源を優先し、未適用時は落ち着いたバニラ音へフォールバックする。 */
public enum GuiSound {
    OPEN("open", "block.chest.open", .50f, .92f),
    SELECT("select", "ui.button.click", .50f, 1.15f),
    CURSOR(null, "ui.button.click", .25f, 1.65f),
    PAGE("page", "item.book.page_turn", .60f, 1.05f),
    TOGGLE("toggle", "block.lever.click", .50f, .95f),
    CONFIRM("confirm", "block.amethyst_block.chime", .65f, 1.05f),
    CANCEL("close", "block.iron_trapdoor.close", .45f, 1.10f),
    PURCHASE("purchase", "item.armor.equip_chain", .65f, 1.25f),
    SUCCESS("success", "entity.player.levelup", .55f, .92f),
    DENY("deny", "block.note_block.bass", .48f, .62f),
    DISCARD(null, "block.grindstone.use", .42f, .80f),
    PROTECT_LOCK(null, "block.iron_trapdoor.close", .58f, .82f),
    PROTECT_UNLOCK(null, "block.iron_trapdoor.open", .55f, 1.05f),
    QUEST_ACCEPT("confirm", "item.book.page_turn", .70f, .88f),
    QUEST_COMPLETE("success", "ui.toast.challenge_complete", .52f, 1.05f),
    QUEST_ABANDON("close", "item.book.page_turn", .55f, .65f),
    RING_OPEN(null, "item.book.page_turn", .55f, 1.25f),
    RING_SWITCH("ring_switch", "item.book.page_turn", .42f, 1.55f),
    SKILL_LEARN(null, "block.enchantment_table.use", .68f, 1.05f),
    SKILL_RELOCK(null, "block.grindstone.use", .55f, .95f),
    GUIDE_STEP(null, "block.amethyst_block.chime", .60f, 1.20f),
    EQUIP(null, "item.armor.equip_generic", .70f, .95f),
    UNEQUIP(null, "item.armor.equip_leather", .60f, .88f),
    CLAIM(null, "item.armor.equip_generic", .58f, 1.05f),
    DUMMY("dummy", "block.note_block.hat", .26f, .80f),
    CLOSE("close", "block.chest.close", .50f, .85f);

    private static final Tag<Boolean> APPLIED = Tag.Boolean("astralrecord:gui_sounds_applied").defaultValue(false);
    private static final Tag<Long> TRANSITION_OPEN_TICK = Tag.Transient("astralrecord:gui_transition_open_tick");
    private static final Tag<Boolean> SUPPRESS_CLOSE_SOUND = Tag.Transient("astralrecord:gui_suppress_close_sound");
    private final Key packed;
    private final Key vanilla;
    private final float volume;
    private final float vanillaPitch;

    GuiSound(String event, String fallback, float volume, float pitch) {
        packed = event == null ? null : Key.key("astralrecord", "gui." + event);
        vanilla = Key.key("minecraft", fallback);
        this.volume = volume;
        vanillaPitch = pitch;
    }

    public static void applied(Player player, boolean supported) {
        player.setTag(APPLIED, supported);
    }

    public static boolean isApplied(Player player) {
        return player.getTag(APPLIED);
    }

    /** GUI から別 GUI への遷移時に、直後の OPEN 音を自動抑止する。 */
    public static void recordOpen(Player player, boolean fromGui) {
        if (player == null) return;
        if (fromGui) player.setTag(TRANSITION_OPEN_TICK, player.getAliveTicks());
        else player.removeTag(TRANSITION_OPEN_TICK);
    }

    /** GUI 差し替えに伴う内部クローズ処理の CLOSE 音を抑止する。 */
    public static void runWithoutCloseSound(Player player, Runnable action) {
        if (player == null) {
            action.run();
            return;
        }
        boolean previous = Boolean.TRUE.equals(player.getTag(SUPPRESS_CLOSE_SOUND));
        player.setTag(SUPPRESS_CLOSE_SOUND, Boolean.TRUE);
        try {
            action.run();
        } finally {
            if (previous) player.setTag(SUPPRESS_CLOSE_SOUND, Boolean.TRUE);
            else player.removeTag(SUPPRESS_CLOSE_SOUND);
        }
    }

    public void play(Player player) {
        if (this == OPEN && java.util.Objects.equals(player.getTag(TRANSITION_OPEN_TICK), player.getAliveTicks())) return;
        if (this == CLOSE && Boolean.TRUE.equals(player.getTag(SUPPRESS_CLOSE_SOUND))) return;
        boolean custom = packed != null && isApplied(player) && !BedrockInventoryBridge.isBedrock(player);
        var pos = player.getPosition();
        player.playSound(Sound.sound(custom ? packed : vanilla, Sound.Source.PLAYER,
                volume, custom ? 1f : vanillaPitch), pos.x(), pos.y(), pos.z());
        if (!custom) {
            if (this == PURCHASE) {
                player.playSound(Sound.sound(Key.key("minecraft", "block.amethyst_block.chime"), Sound.Source.PLAYER,
                        .55f, 1.35f), pos.x(), pos.y(), pos.z());
            } else if (this == PROTECT_LOCK) {
                player.playSound(Sound.sound(Key.key("minecraft", "block.amethyst_block.chime"), Sound.Source.PLAYER,
                        .38f, .90f), pos.x(), pos.y(), pos.z());
            } else if (this == QUEST_ACCEPT) {
                player.playSound(Sound.sound(Key.key("minecraft", "block.amethyst_block.chime"), Sound.Source.PLAYER,
                        .45f, 1.12f), pos.x(), pos.y(), pos.z());
            }
        }
    }
}
