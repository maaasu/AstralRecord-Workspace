package dev.astralrecord.server.feature.skill.tree.view;

import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.GuiSound;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.ToDoubleFunction;
import net.kyori.adventure.text.Component;
import net.minestom.server.entity.Player;

/** 1回の表示に紐づく選択のみを確定処理へ渡す。前の画面やキャラのクリックは使わない。 */
public final class SkillTreeUnlockInteraction {
    public record Chosen(AstralApi.SkillTreeOffer offer, String classId, String status) {}

    private SkillTreeUnlockInteraction() {}

    public static void open(Player player, AstralApi.SkillTreeOffer offer, BooleanSupplier active,
                     Function<String, Component> className, ToDoubleFunction<String> statusNow,
                     Consumer<Chosen> completed) {
        if (!active.getAsBoolean()) return;
        var options = offer.options();
        if (options.classChoices().isEmpty()) {
            status(player, offer, options.fixedClass(), active, statusNow, completed);
            return;
        }
        var page = new net.minestom.server.inventory.AbstractInventory[1];
        var menu = SkillTreeUnlockMenus.chooseClass(options, className, picked -> {
            if (page[0] != null && Objects.equals(BedrockInventoryBridge.page(player.getOpenInventory()), page[0])
                    && active.getAsBoolean()) {
                GuiSound.CONFIRM.play(player);
                status(player, offer, picked, active, statusNow, completed);
            }
        });
        page[0] = menu;
        if (BedrockInventoryBridge.open(player, menu) != null) GuiSound.OPEN.play(player);
    }

    private static void status(Player player, AstralApi.SkillTreeOffer offer, String source,
            BooleanSupplier active, ToDoubleFunction<String> statusNow, Consumer<Chosen> completed) {
        var options = offer.options();
        if (options.statusChoices().isEmpty()) {
            if (active.getAsBoolean()) completed.accept(new Chosen(offer, source, null));
            return;
        }
        var page = new net.minestom.server.inventory.AbstractInventory[1];
        Runnable cancel = () -> {
            if (page[0] != null && BedrockInventoryBridge.page(player.getOpenInventory()) == page[0]) {
                GuiSound.CANCEL.play(player);
                player.closeInventory();
            }
        };
        var menu = SkillTreeUnlockMenus.chooseStatus(options, statusNow, picked -> {
            if (page[0] != null && BedrockInventoryBridge.page(player.getOpenInventory()) == page[0]
                    && active.getAsBoolean()) {
                GuiSound.CONFIRM.play(player);
                completed.accept(new Chosen(offer, source, picked));
            }
        }, cancel);
        page[0] = menu;
        if (BedrockInventoryBridge.open(player, menu) != null) GuiSound.OPEN.play(player);
    }
}
