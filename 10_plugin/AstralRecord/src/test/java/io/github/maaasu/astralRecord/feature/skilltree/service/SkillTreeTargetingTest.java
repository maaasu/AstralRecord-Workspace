package io.github.maaasu.astralRecord.feature.skilltree.service;

import io.github.maaasu.astralRecord.feature.player.AstPlayerCache;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import io.github.maaasu.astralRecord.feature.playerclass.PlayerClassService;
import io.github.maaasu.astralRecord.feature.skilltree.model.SkillTreeNodeDefinition;
import io.github.maaasu.astralRecord.feature.skilltree.model.SkillTreePointType;
import io.github.maaasu.astralRecord.feature.skilltree.model.SkillTreePosition;
import io.github.maaasu.astralRecord.feature.skilltree.model.SkillTreeUnlockCondition;
import io.github.maaasu.astralRecord.feature.skilltree.repository.SkillTreeNodeRepository;
import io.github.maaasu.astralRecord.feature.skilltree.repository.SkillTreePlayerStateRepository;
import io.github.maaasu.astralRecord.feature.skilltree.repository.SkillTreeStructureRepository;
import io.github.maaasu.astralRecord.feature.world.service.WorldService;
import io.github.maaasu.astralRecord.shared.interaction.PlayerInteractionRayTrace;
import io.github.maaasu.astralRecord.shared.interaction.PlayerInteractionSnapshot;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

class SkillTreeTargetingTest {
    /** 非表示の hitbox に当たった入力でも、同じ位置の表示中ノードを選びます。 */
    @Test
    void targetsVisibleCoincidentNodeWhenEventHitsHiddenInteraction() throws ReflectiveOperationException {
        Plugin plugin = mock(Plugin.class);
        when(plugin.namespace()).thenReturn("astralrecord");
        SkillTreeService service = new SkillTreeService(
                plugin, mock(WorldService.class), null, mock(SkillTreeNodeRepository.class),
                mock(SkillTreeStructureRepository.class), mock(SkillTreePlayerStateRepository.class)
        );
        SkillTreePosition hidden = new SkillTreePosition("1000", "skill_tree", 0, 0, 0);
        SkillTreePosition visible = new SkillTreePosition("1001", "skill_tree", 0, 0, 0);
        SkillTreeNodeDefinition hiddenNode = new SkillTreeNodeDefinition(
                hidden.nodeId(), "Hidden", Material.PAPER, List.of(), SkillTreePointType.CLASS_POINT, 1,
                new SkillTreeUnlockCondition("other_class", 0), List.of()
        );
        SkillTreeNodeDefinition visibleNode = new SkillTreeNodeDefinition(
                visible.nodeId(), "Visible", Material.PAPER, List.of(), SkillTreePointType.CLASS_POINT, 1,
                new SkillTreeUnlockCondition("current_class", 0), List.of()
        );
        // 表示アイテムを生成せず、公開済みマスタの位置と定義だけを設定します。
        setLookup(service, "positionsByNodeId", Map.of(hidden.nodeId(), hidden, visible.nodeId(), visible));
        setLookup(service, "nodesById", Map.of(hidden.nodeId(), hiddenNode, visible.nodeId(), visibleNode));

        World world = mock(World.class);
        Player player = mock(Player.class);
        when(player.getWorld()).thenReturn(world);
        AstPlayer astPlayer = mock(AstPlayer.class);
        PlayerClassService classes = mock(PlayerClassService.class);
        when(classes.matchesCurrentClassCondition(astPlayer, "current_class")).thenReturn(true);
        service.setPlayerClassService(classes);

        Interaction interaction = mock(Interaction.class);
        when(interaction.isValid()).thenReturn(true);
        when(interaction.getScoreboardTags()).thenReturn(Set.of(SkillTreeService.NODE_INTERACTION_TAG));
        PersistentDataContainer data = mock(PersistentDataContainer.class);
        when(interaction.getPersistentDataContainer()).thenReturn(data);
        when(data.get(new NamespacedKey(plugin, "skilltree_node_id"), PersistentDataType.STRING))
                .thenReturn(hidden.nodeId());

        PlayerInteractionRayTrace ray = PlayerInteractionRayTrace.create(
                new Vector(0.5, 0.6, -2.5), new Vector(0, 0, 1), 8.0
        );
        var snapshot = new PlayerInteractionSnapshot(
                player, new PlayerInteractEntityEvent(player, interaction), null, null,
                interaction, null, null, false, ray, ray.maxDistance()
        );
        try (var bukkit = mockStatic(Bukkit.class); var cache = mockStatic(AstPlayerCache.class)) {
            bukkit.when(() -> Bukkit.getWorld(visible.worldName())).thenReturn(world);
            cache.when(() -> AstPlayerCache.get(player)).thenReturn(astPlayer);

            assertEquals(visible, service.findTargetedPositionHit(snapshot).orElseThrow().position());
        }
    }

    private static void setLookup(SkillTreeService service, String fieldName, Map<String, ?> entries)
            throws ReflectiveOperationException {
        Field field = SkillTreeService.class.getDeclaredField(fieldName);
        field.setAccessible(true);
        field.set(service, new LinkedHashMap<>(entries));
    }
}
