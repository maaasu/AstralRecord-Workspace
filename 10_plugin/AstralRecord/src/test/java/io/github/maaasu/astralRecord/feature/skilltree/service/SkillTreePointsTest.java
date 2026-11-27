package io.github.maaasu.astralRecord.feature.skilltree.service;

import com.google.gson.JsonObject;
import io.github.maaasu.astralRecord.feature.account.model.AccountModel;
import io.github.maaasu.astralRecord.feature.account.model.ClassProgressModel;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import io.github.maaasu.astralRecord.feature.playerclass.PlayerClassService;
import io.github.maaasu.astralRecord.feature.skilltree.config.SkillTreePluginConfig;
import io.github.maaasu.astralRecord.feature.skilltree.model.SkillTreeNodeDefinition;
import io.github.maaasu.astralRecord.feature.skilltree.model.SkillTreePlayerState;
import io.github.maaasu.astralRecord.feature.skilltree.model.SkillTreePointType;
import io.github.maaasu.astralRecord.feature.skilltree.model.SkillTreeUnlockedNode;
import io.github.maaasu.astralRecord.feature.skilltree.repository.SkillTreeNodeRepository;
import io.github.maaasu.astralRecord.feature.skilltree.repository.SkillTreePlayerStateRepository;
import io.github.maaasu.astralRecord.feature.skilltree.repository.SkillTreeStructureRepository;
import io.github.maaasu.astralRecord.feature.world.service.WorldService;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

class SkillTreePointsTest {
    /** Lv.1 の初期残高と、クラス進行の登録・レベル上昇による残高の変化を検証します。 */
    @Test
    void awardsInitialPointsOnlyForRecordedProgress() {
        Fixture fixture = new Fixture();
        assertEquals(5, fixture.tree.availablePassivePoints(fixture.player));
        assertEquals(4, fixture.tree.availableClassPoints(fixture.player, "starter"));
        assertEquals(0, fixture.tree.availableClassPoints(fixture.player, "other"));
        assertFalse(fixture.tree.cpSourceOptions(fixture.player).stream()
                .anyMatch(option -> option.classId().equals("other")));

        when(fixture.player.findClassProgress("other")).thenReturn(new ClassProgressModel("other", 1, 0L));
        assertEquals(4, fixture.tree.availableClassPoints(fixture.player, "other"));
        when(fixture.player.findClassProgress("other")).thenReturn(new ClassProgressModel("other", 3, 0L));
        when(fixture.account.getHighestLevel()).thenReturn(8);
        assertEquals(6, fixture.tree.availableClassPoints(fixture.player, "other"));
        assertEquals(12, fixture.tree.availablePassivePoints(fixture.player));
        when(fixture.account.getLevel()).thenReturn(9);
        assertEquals(13, fixture.tree.availablePassivePoints(fixture.player));
    }

    /** マスタ公開と復元のたびに、残高・JSON・評価指紋へ初期ポイント設定が反映されます。 */
    @Test
    void publishesAndRestoresInitialPoints() {
        Fixture fixture = new Fixture();
        var published = fixture.tree.snapshotPublishedMasterData();
        var before = fixture.tree.createRuntimePlayerView(fixture.player);
        assertRuntimePoints(before, 5, 4);

        var config = new YamlConfiguration();
        config.set("skilltree.initialPassivePoints", 2);
        config.set("skilltree.initialClassPoints", 7);
        fixture.tree.replaceMasterDataSnapshot(new SkillTreeService.SkillTreeMasterDataSnapshot(
                published.rootNodeId(), published.nodes(), published.positions(), published.edges(),
                SkillTreePluginConfig.load(config)
        ));

        var after = fixture.tree.createRuntimePlayerView(fixture.player);
        assertRuntimePoints(after, 2, 7);
        assertEquals(2, fixture.tree.availablePassivePoints(fixture.player));
        assertEquals(7, fixture.tree.availableClassPoints(fixture.player));
        assertEquals(0, fixture.tree.availableClassPoints(fixture.player, "other"));
        assertNotEquals(before.get("evaluationFingerprint"), after.get("evaluationFingerprint"));

        fixture.tree.replaceMasterDataSnapshot(published);
        var restored = fixture.tree.createRuntimePlayerView(fixture.player);
        assertRuntimePoints(restored, 5, 4);
        assertEquals(before.get("evaluationFingerprint"), restored.get("evaluationFingerprint"));
    }

    /** 初期枠内の PP・CP ノードだけが有効になり、開放していない職業の CP ノードも停止します。 */
    @Test
    void deactivatesOnlyNodesExceedingPointBudgets() throws ReflectiveOperationException {
        Fixture fixture = new Fixture();
        fixture.addNodes(
                new SkillTreeNodeDefinition("1000", "PP 範囲内", Material.PAPER, List.of(),
                        SkillTreePointType.PASSIVE_POINT, 5, List.of()),
                new SkillTreeNodeDefinition("1001", "PP 超過", Material.PAPER, List.of(),
                        SkillTreePointType.PASSIVE_POINT, 1, List.of()),
                new SkillTreeNodeDefinition("1002", "CP 範囲内", Material.PAPER, List.of(),
                        SkillTreePointType.CLASS_POINT, 4, List.of()),
                new SkillTreeNodeDefinition("1003", "CP 超過", Material.PAPER, List.of(),
                        SkillTreePointType.CLASS_POINT, 1, List.of()),
                new SkillTreeNodeDefinition("1004", "未開放クラスの CP", Material.PAPER, List.of(),
                        SkillTreePointType.CLASS_POINT, 1, List.of())
        );
        doReturn(new SkillTreePlayerState(fixture.accountId, List.of(
                new SkillTreeUnlockedNode("1000", null, null),
                new SkillTreeUnlockedNode("1001", null, null),
                new SkillTreeUnlockedNode("1002", "starter", null),
                new SkillTreeUnlockedNode("1003", "starter", null),
                new SkillTreeUnlockedNode("1004", "other", null)
        ))).when(fixture.tree).state(fixture.player);

        var snapshot = fixture.tree.createNodePresentationSnapshot(fixture.player);
        assertEquals(Set.of("1000", "1002"), snapshot.activeUnlockedNodeIds());
        assertEquals(Set.of("1001", "1003", "1004"), snapshot.inactiveUnlockedNodeIds());
        assertEquals(0, snapshot.availablePassivePoints());
        assertEquals(0, snapshot.availableClassPointsByClassId().get("starter"));
    }

    private static void assertRuntimePoints(JsonObject view, int pp, int cp) {
        var points = view.getAsJsonObject("points");
        assertEquals(pp, points.get("earnedPp").getAsInt());
        assertEquals(pp, points.get("pp").getAsInt());
        var classes = points.getAsJsonArray("classes");
        assertEquals(1, classes.size());
        var starter = classes.get(0).getAsJsonObject();
        assertEquals(cp, starter.get("earnedCp").getAsInt());
        assertEquals(cp, starter.get("availableCp").getAsInt());
    }

    private static final class Fixture {
        final UUID accountId = UUID.randomUUID();
        final AccountModel account = mock(AccountModel.class);
        final AstPlayer player = mock(AstPlayer.class);
        final SkillTreeService tree;

        Fixture() {
            when(account.getUuid()).thenReturn(accountId);
            when(account.getLevel()).thenReturn(1);
            when(account.getHighestLevel()).thenReturn(1);
            var bukkit = mock(Player.class);
            when(bukkit.getLocation()).thenReturn(new Location(null, 0, 0, 0));
            when(player.getBukkit()).thenReturn(bukkit);
            when(player.getAccount()).thenReturn(account);
            when(player.getClassId()).thenReturn("starter");
            var starter = new ClassProgressModel("starter", 1, 0L);
            when(player.getAllClassProgresses()).thenReturn(List.of(starter));
            when(player.findClassProgress("starter")).thenReturn(starter);

            var plugin = mock(Plugin.class);
            when(plugin.namespace()).thenReturn("astralrecord");
            tree = spy(new SkillTreeService(plugin, mock(WorldService.class), null,
                    mock(SkillTreeNodeRepository.class), mock(SkillTreeStructureRepository.class),
                    mock(SkillTreePlayerStateRepository.class)));
            var classes = mock(PlayerClassService.class);
            when(classes.snapshotLoadedClasses()).thenReturn(Collections.singletonMap("starter", null));
            tree.setPlayerClassService(classes);
            tree.replaceMasterDataSnapshot(new SkillTreeService.SkillTreeMasterDataSnapshot(
                    "1000", List.of(), List.of(), List.of(), SkillTreePluginConfig.DEFAULT));
            doReturn(new SkillTreePlayerState(accountId, Set.<String>of())).when(tree).state(player);
        }

        /** Bukkit の表示アイテムを組み立てず、ポイント判定に使うノード定義を配置します。 */
        void addNodes(SkillTreeNodeDefinition... definitions) throws ReflectiveOperationException {
            var field = SkillTreeService.class.getDeclaredField("nodesById");
            field.setAccessible(true);
            @SuppressWarnings("unchecked")
            var nodes = (Map<String, SkillTreeNodeDefinition>) field.get(tree);
            for (var node : definitions) {
                nodes.put(node.nodeId(), node);
            }
        }
    }
}
