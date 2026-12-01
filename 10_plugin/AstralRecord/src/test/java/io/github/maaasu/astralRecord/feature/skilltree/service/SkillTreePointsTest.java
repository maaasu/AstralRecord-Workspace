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
import io.github.maaasu.astralRecord.feature.skilltree.model.SkillTreePosition;
import io.github.maaasu.astralRecord.feature.skilltree.model.SkillTreeUnlockCondition;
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
import static org.junit.jupiter.api.Assertions.assertNull;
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

    /** 保存済み解放行のCP消費元を優先し、未記録の職業固定ノードだけ定義に従います。 */
    @Test
    void resolvesCommittedClassPointSourcesForSharedAndLegacyNodes() throws ReflectiveOperationException {
        Fixture fixture = new Fixture("adventurer");
        SkillTreeNodeDefinition shared = new SkillTreeNodeDefinition("1000", "共通", Material.PAPER, List.of(),
                SkillTreePointType.CLASS_POINT, 1, List.of());
        SkillTreeNodeDefinition fixed = new SkillTreeNodeDefinition("1001", "固定", Material.PAPER, List.of(),
                SkillTreePointType.CLASS_POINT, 1, new SkillTreeUnlockCondition("adventurer", 0), List.of());
        SkillTreeNodeDefinition unknownSource = new SkillTreeNodeDefinition("1002", "消費元不明", Material.PAPER, List.of(),
                SkillTreePointType.CLASS_POINT, 1, List.of());
        fixture.addNodes(shared, fixed, unknownSource);
        doReturn(true).when(fixture.tree).isStateReady(fixture.player);
        doReturn(new SkillTreePlayerState(fixture.accountId, List.of(
                new SkillTreeUnlockedNode(shared.nodeId(), "knight"),
                new SkillTreeUnlockedNode(fixed.nodeId(), null),
                new SkillTreeUnlockedNode(unknownSource.nodeId(), null)
        ))).when(fixture.tree).state(fixture.player);

        assertEquals(List.of(
                new SkillTreeService.UnlockedNode(shared, "knight"),
                new SkillTreeService.UnlockedNode(fixed, "adventurer"),
                new SkillTreeService.UnlockedNode(unknownSource, null)
        ), fixture.tree.committedUnlockedNodes(fixture.player));
    }

    /** 冒険者の保存済みレベル・消費元と、公開される CP を確認します。 */
    @Test
    void awardsTwoClassPointsPerAdventurerLevel() {
        Fixture fixture = new Fixture("adventurer");
        assertEquals(4, fixture.tree.availableClassPoints(fixture.player));

        var level10 = new ClassProgressModel("adventurer", 10, 0L);
        when(fixture.player.findClassProgress("adventurer")).thenReturn(level10);
        when(fixture.player.getAllClassProgresses()).thenReturn(List.of(level10));
        assertRuntimePoints(fixture.tree.createRuntimePlayerView(fixture.player), 5, 22);

        var level30 = new ClassProgressModel("adventurer", 30, 0L);
        when(fixture.player.findClassProgress("adventurer")).thenReturn(level30);
        when(fixture.player.getAllClassProgresses()).thenReturn(List.of(level30));
        assertEquals(62, fixture.tree.availableClassPoints(fixture.player));
    }

    /** プリセットの CP 上限を消費元の祖先職のレベルから求めます。 */
    @Test
    void usesSourceClassProgressForPresetPointBudget() throws ReflectiveOperationException {
        Fixture fixture = new Fixture();
        doReturn(true).when(fixture.tree).isStateReady(fixture.player);
        when(fixture.classes.isClassOrAncestor("starter", "adventurer")).thenReturn(true);
        fixture.addPresetRootNode(new SkillTreeNodeDefinition("1000", "CP ノード", Material.PAPER, List.of(),
                SkillTreePointType.CLASS_POINT, 22, new SkillTreeUnlockCondition("adventurer", 0), List.of()));
        assertEquals(List.of(new SkillTreeUnlockedNode("1000", "adventurer", null)),
                fixture.tree.prepareProgressionPresetNodes(fixture.player, "starter", 1,
                        Map.of("starter", 10, "adventurer", 10), List.of(1000)));
        assertNull(fixture.tree.prepareProgressionPresetNodes(fixture.player, "starter", 1,
                Map.of("starter", 10, "adventurer", 9), List.of(1000)));
    }

    /** 複数レベルを一度に上げた場合の通知用 CP 増加量を確認します。 */
    @Test
    void reportsClassPointGainAcrossMultipleLevels() {
        assertEquals(6, SkillTreeService.classPointsGained("adventurer", 7, 10));
        assertEquals(3, SkillTreeService.classPointsGained("other", 7, 10));
        assertEquals(0, SkillTreeService.classPointsGained("adventurer", 10, 10));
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
        final PlayerClassService classes = mock(PlayerClassService.class);
        final SkillTreeService tree;

        Fixture() {
            this("starter");
        }

        Fixture(String classId) {
            when(account.getUuid()).thenReturn(accountId);
            when(account.getLevel()).thenReturn(1);
            when(account.getHighestLevel()).thenReturn(1);
            var bukkit = mock(Player.class);
            when(bukkit.getLocation()).thenReturn(new Location(null, 0, 0, 0));
            when(player.getBukkit()).thenReturn(bukkit);
            when(player.getAccount()).thenReturn(account);
            when(player.getClassId()).thenReturn(classId);
            var initialProgress = new ClassProgressModel(classId, 1, 0L);
            when(player.getAllClassProgresses()).thenReturn(List.of(initialProgress));
            when(player.findClassProgress(classId)).thenReturn(initialProgress);

            var plugin = mock(Plugin.class);
            when(plugin.namespace()).thenReturn("astralrecord");
            tree = spy(new SkillTreeService(plugin, mock(WorldService.class), null,
                    mock(SkillTreeNodeRepository.class), mock(SkillTreeStructureRepository.class),
                    mock(SkillTreePlayerStateRepository.class)));
            when(classes.snapshotLoadedClasses()).thenReturn(Collections.singletonMap(classId, null));
            tree.setPlayerClassService(classes);
            tree.replaceMasterDataSnapshot(new SkillTreeService.SkillTreeMasterDataSnapshot(
                    "1000", List.of(), List.of(), List.of(), SkillTreePluginConfig.DEFAULT));
            doReturn(new SkillTreePlayerState(accountId, Set.<String>of())).when(tree).state(player);
        }

        /** 表示アイテムを組み立てず、プリセットの構造検証に使うルートノードを配置します。 */
        void addPresetRootNode(SkillTreeNodeDefinition node) throws ReflectiveOperationException {
            addNodes(node);
            var snapshot = new SkillTreeService.SkillTreeMasterDataSnapshot(
                    node.nodeId(), List.of(node), List.of(new SkillTreePosition(node.nodeId(), "world", 0, 0, 0)),
                    List.of(), SkillTreePluginConfig.DEFAULT);
            var field = SkillTreeService.class.getDeclaredField("playerStateValidationSnapshot");
            field.setAccessible(true);
            var factory = field.getType().getDeclaredMethod("from", SkillTreeService.SkillTreeMasterDataSnapshot.class);
            factory.setAccessible(true);
            field.set(tree, factory.invoke(null, snapshot));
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
