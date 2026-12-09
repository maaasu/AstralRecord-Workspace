package dev.astralrecord.server.shared.gui;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.minestom.server.entity.Player;
import net.minestom.server.tag.Tag;

/** Paper と同じ操作音。画像のテーマとは独立して、接続に適用済みの音源だけを選ぶ。 */
public enum GuiSound {
    OPEN("open", "block.chest.open", .60f, 1.28f),
    SELECT("select", "ui.button.click", .60f, 1.40f),
    CURSOR(null, "ui.button.click", .25f, 1.90f),
    PAGE("page", "item.book.page_turn", .55f, 1.30f),
    TOGGLE("toggle", "block.lever.click", .55f, 1.15f),
    CONFIRM("confirm", "block.note_block.pling", .65f, 1.35f),
    PURCHASE("purchase", "entity.villager.trade", .75f, 1.10f),
    SUCCESS("success", "entity.player.levelup", .65f, 1.15f),
    DENY("deny", "block.note_block.bass", .50f, .70f),
    SKILL_LEARN(null, "block.enchantment_table.use", .70f, 1.25f),
    GUIDE_STEP(null, "block.note_block.chime", .65f, 1.45f),
    EQUIP(null, "item.armor.equip_generic", .70f, 1.0f),
    UNEQUIP(null, "item.armor.equip_leather", .60f, .90f),
    DUMMY("dummy", "block.note_block.hat", .28f, .85f),
    CLOSE("close", "block.chest.close", .60f, 1.16f);

    private static final Tag<Boolean> APPLIED = Tag.Boolean("astralrecord:gui_sounds_applied").defaultValue(false);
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

    public void play(Player player) {
        boolean custom = packed != null && isApplied(player) && !BedrockInventoryBridge.isBedrock(player);
        var pos = player.getPosition();
        player.playSound(Sound.sound(custom ? packed : vanilla, Sound.Source.PLAYER,
                volume, custom ? 1f : vanillaPitch), pos.x(), pos.y(), pos.z());
        if (this == PURCHASE && !custom) {
            player.playSound(Sound.sound(Key.key("minecraft", "block.note_block.chime"), Sound.Source.PLAYER,
                    .85f, 1.5f), pos.x(), pos.y(), pos.z());
        }
    }
}
