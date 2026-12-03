package io.github.maaasu.astralRecord.feature.mob.command;

import io.github.maaasu.astralRecord.feature.mob.service.MobService;
import io.github.maaasu.astralRecord.feature.mob.service.NpcPlacementService;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import io.github.maaasu.astralRecord.infrastructure.command.AstTabCompleter;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Locale;

/** /npc と /mob npc のタブ補完です。 */
public final class NpcTabCompleter extends AstTabCompleter {
    private final MobService mobService;
    private final NpcPlacementService npcPlacementService;

    public NpcTabCompleter(@NotNull MobService mobService, @NotNull NpcPlacementService npcPlacementService) {
        super(true);
        this.mobService = mobService;
        this.npcPlacementService = npcPlacementService;
    }

    @Override
    protected List<String> getPlayerCompletions(@NotNull AstPlayer player, @NotNull String[] args) {
        if (args.length == 1) {
            return NpcCommand.ACTIONS;
        }
        if (args.length != 2) {
            return List.of();
        }
        return switch (args[0].toLowerCase(Locale.ROOT)) {
            case "place" -> List.copyOf(mobService.getLoadedMobSelectorsByCategory(NpcCommand.NPC_CATEGORIES));
            case "remove" -> List.copyOf(mobService.getLoadedMobSelectors(npcPlacementService.getPlacedNpcIds()));
            default -> List.of();
        };
    }
}
