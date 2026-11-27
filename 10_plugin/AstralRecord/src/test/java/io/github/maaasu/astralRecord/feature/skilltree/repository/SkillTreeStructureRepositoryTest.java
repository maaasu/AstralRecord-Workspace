package io.github.maaasu.astralRecord.feature.skilltree.repository;

import io.github.maaasu.astralRecord.feature.skilltree.config.SkillTreePluginConfig;
import io.github.maaasu.astralRecord.feature.skilltree.model.SkillTreePosition;
import io.github.maaasu.astralRecord.infrastructure.api.RuntimeFilebaseSnapshot;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SkillTreeStructureRepositoryTest {
    private String structureJson;

    /**
     * 相対座標へcenterを加算し無向edge両端をcanonical順へ正規化する。
     */
    @Test
    void loadsRelativeCoordinatesAndCanonicalUndirectedEdges() {
        writeStructure(structureJson(
                "1000",
                """
                        [
                          {"nodeId": "1000", "x": 0, "y": 0, "z": 0},
                          {"nodeId": "1001", "x": -2, "y": 3, "z": 4}
                        ]
                        """,
                "[{\"sourceNodeId\": \"1001\", \"targetNodeId\": \"1000\"}]"
        ));

        var snapshot = repository().load(config());

        assertEquals("1000", snapshot.rootNodeId());
        assertEquals(100, snapshot.positions().getFirst().x());
        assertEquals(64, snapshot.positions().getFirst().y());
        assertEquals(-20, snapshot.positions().getFirst().z());
        assertEquals(98, snapshot.positions().get(1).x());
        assertEquals(67, snapshot.positions().get(1).y());
        assertEquals(-16, snapshot.positions().get(1).z());
        assertEquals("1000", snapshot.edges().getFirst().sourceNodeId());
        assertEquals("1001", snapshot.edges().getFirst().targetNodeId());
    }

    /**
     * 相対座標は0.1ブロック刻みを許可し、centerへ加算して保持する。
     */
    @Test
    void loadsTenthBlockRelativeCoordinates() {
        writeStructure(structureJson(
                "1000",
                """
                        [
                          {"nodeId": "1000", "x": 0, "y": 0, "z": 0},
                          {"nodeId": "1001", "x": -2.1, "y": 3.2, "z": 4.3}
                        ]
                        """,
                "[{\"sourceNodeId\": \"1000\", \"targetNodeId\": \"1001\"}]"
        ));

        var snapshot = repository().load(config());

        assertEquals(97.9D, snapshot.positions().get(1).x());
        assertEquals(67.2D, snapshot.positions().get(1).y());
        assertEquals(-15.7D, snapshot.positions().get(1).z());
    }

    /**
     * 同じ相対座標に配置された別々のノードを、両方読み込めます。
     */
    @Test
    void loadsBothNodesAtTheSameCoordinates() {
        writeStructure(structureJson(
                "1000",
                """
                        [
                          {"nodeId": "1000", "x": 0, "y": 0, "z": 0},
                          {"nodeId": "1001", "x": 0, "y": 0, "z": 0}
                        ]
                        """,
                "[{\"sourceNodeId\": \"1000\", \"targetNodeId\": \"1001\"}]"
        ));

        var snapshot = repository().load(config());

        assertEquals(List.of(
                new SkillTreePosition("1000", "skill_tree", 100, 64, -20),
                new SkillTreePosition("1001", "skill_tree", 100, 64, -20)
        ), snapshot.positions());
    }

    /**
     * node自身へ接続するself edgeを拒否する。
     */
    @Test
    void rejectsSelfConnections() {
        assertInvalid(
                "[{\"nodeId\": \"1000\", \"x\": 0, \"y\": 0, \"z\": 0}]",
                "[{\"sourceNodeId\": \"1000\", \"targetNodeId\": \"1000\"}]",
                "must not connect a node to itself"
        );
    }

    /**
     * 向きだけ違うものを含む同一無向edge重複を拒否する。
     */
    @Test
    void rejectsDuplicateUndirectedEdges() {
        assertInvalid(
                connectedNodes(),
                """
                        [
                          {"sourceNodeId": "1000", "targetNodeId": "1001"},
                          {"sourceNodeId": "1001", "targetNodeId": "1000"}
                        ]
                        """,
                "duplicate undirected edge"
        );
    }

    /**
     * 配置されていないnodeを参照するedgeを拒否する。
     */
    @Test
    void rejectsReferencesToUnplacedNodes() {
        assertInvalid(
                "[{\"nodeId\": \"1000\", \"x\": 0, \"y\": 0, \"z\": 0}]",
                "[{\"sourceNodeId\": \"1000\", \"targetNodeId\": \"9999\"}]",
                "references an unplaced node"
        );
    }

    /**
     * rootから到達不能な配置nodeを拒否する。
     */
    @Test
    void rejectsNodesUnreachableFromRoot() {
        assertInvalid(
                """
                        [
                          {"nodeId": "1000", "x": 0, "y": 0, "z": 0},
                          {"nodeId": "1001", "x": 1, "y": 0, "z": 0},
                          {"nodeId": "1002", "x": 2, "y": 0, "z": 0}
                        ]
                        """,
                "[{\"sourceNodeId\": \"1000\", \"targetNodeId\": \"1001\"}]",
                "unreachable from root"
        );
    }

    private void assertInvalid(String nodes, String edges, String message) {
        writeStructure(structureJson("1000", nodes, edges));

        IllegalStateException error = assertThrows(
                IllegalStateException.class,
                () -> repository().load(config())
        );

        assertTrue(error.getMessage().contains(message));
    }

    private String connectedNodes() {
        return """
                [
                  {"nodeId": "1000", "x": 0, "y": 0, "z": 0},
                  {"nodeId": "1001", "x": 1, "y": 0, "z": 0}
                ]
                """;
    }

    private SkillTreePluginConfig config() {
        return new SkillTreePluginConfig(
                "skill_tree",
                "starter",
                new SkillTreePluginConfig.Center(100, 64, -20),
                SkillTreePluginConfig.DEFAULT_INITIAL_PASSIVE_POINTS,
                SkillTreePluginConfig.DEFAULT_INITIAL_CLASS_POINTS
        );
    }

    private void writeStructure(String json) {
        structureJson = json;
    }

    private SkillTreeStructureRepository repository() {
        return new SkillTreeStructureRepository(() -> new RuntimeFilebaseSnapshot(List.of(
                new RuntimeFilebaseSnapshot.Entry("35.features.skilltree/structures/starter.json", structureJson))));
    }

    private String structureJson(String rootNodeId, String nodes, String edges) {
        return """
                {
                  "$schema": "../schemas/structure.v1.schema.json",
                  "schemaVersion": 1,
                  "structureId": "starter",
                  "name": "Starter",
                  "rootNodeId": "%s",
                  "nodes": %s,
                  "edges": %s
                }
                """.formatted(rootNodeId, nodes, edges);
    }
}
