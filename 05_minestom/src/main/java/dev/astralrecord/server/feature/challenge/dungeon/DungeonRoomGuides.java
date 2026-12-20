package dev.astralrecord.server.feature.challenge.dungeon;

import dev.astralrecord.server.feature.challenge.ChallengeRuns.AltarGuide;
import dev.astralrecord.server.feature.challenge.ChallengeRuns.GateGuide;
import dev.astralrecord.server.feature.challenge.ChallengeRuns.RoomGuide;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.metadata.display.AbstractDisplayMeta.BillboardConstraints;
import net.minestom.server.entity.metadata.display.TextDisplayMeta;
import net.minestom.server.instance.Instance;

public final class DungeonRoomGuides {
    private record Visible(Entity entity, Component text) {}
    private final Map<UUID, Map<Integer, Visible>> runs = new HashMap<>();
    private final Map<UUID, Map<Integer, Visible>> gateRuns = new HashMap<>();
    private final Map<UUID, Map<Integer, Visible>> altarRuns = new HashMap<>();

    public void refresh(UUID run, Instance instance, List<RoomGuide> rooms, MessageCatalog messages, String language) {
        if (rooms.isEmpty()) return;
        var displayed = runs.computeIfAbsent(run, ignored -> new HashMap<>());
        for (var room : rooms) {
            try {
                var text = render(room, messages, language);
                var existing = displayed.get(room.number());
                if (existing == null && instance.isChunkLoaded(room.position())) {
                    var entity = new Entity(EntityType.TEXT_DISPLAY);
                    try {
                        entity.setHasPhysics(false);
                        entity.setNoGravity(true);
                        entity.editEntityMeta(TextDisplayMeta.class, meta -> {
                            meta.setText(text);
                            meta.setSeeThrough(false);
                            meta.setBillboardRenderConstraints(BillboardConstraints.CENTER);
                            meta.setShadow(true);
                            meta.setLineWidth(240);
                            meta.setViewRange(32f);
                            meta.setUseDefaultBackground(false);
                            meta.setBackgroundColor(0);
                        });
                        var mount = entity.setInstance(instance, room.position());
                        if (mount == null || !mount.isDone()) throw new IllegalStateException("部屋案内の配置が未完了です");
                        mount.join();
                        displayed.put(room.number(), new Visible(entity, text));
                    } catch (RuntimeException failure) {
                        entity.remove();
                        throw failure;
                    }
                } else if (existing != null && !text.equals(existing.text())) {
                    existing.entity().editEntityMeta(TextDisplayMeta.class, meta -> meta.setText(text));
                    displayed.put(room.number(), new Visible(existing.entity(), text));
                }
            } catch (RuntimeException failure) {
                report(failure);
            }
        }
    }

    public void refreshGates(UUID run, Instance instance, List<GateGuide> gates, MessageCatalog messages, String language) {
        var displayed = gateRuns.computeIfAbsent(run, ignored -> new HashMap<>());
        var activeIds = new java.util.HashSet<Integer>();
        for (var gate : gates) activeIds.add(gate.connectionId());
        var it = displayed.entrySet().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            if (!activeIds.contains(entry.getKey())) {
                try { entry.getValue().entity().remove(); } catch (RuntimeException failure) { report(failure); }
                it.remove();
            }
        }
        for (var gate : gates) {
            try {
                var text = renderGate(gate, messages, language);
                var existing = displayed.get(gate.connectionId());
                if (existing == null && instance.isChunkLoaded(gate.position())) {
                    var entity = new Entity(EntityType.TEXT_DISPLAY);
                    try {
                        entity.setHasPhysics(false);
                        entity.setNoGravity(true);
                        entity.editEntityMeta(TextDisplayMeta.class, meta -> {
                            meta.setText(text);
                            meta.setSeeThrough(false);
                            meta.setBillboardRenderConstraints(BillboardConstraints.FIXED);
                            meta.setScale(new Vec(0.85, 0.85, 0.85));
                            meta.setBrightness(15, 15);
                            meta.setShadow(true);
                            meta.setLineWidth(240);
                            meta.setViewRange(24f);
                            meta.setUseDefaultBackground(false);
                            meta.setBackgroundColor(0);
                        });
                        var mount = entity.setInstance(instance, gate.position());
                        if (mount == null || !mount.isDone()) throw new IllegalStateException("扉案内の配置が未完了です");
                        mount.join();
                        displayed.put(gate.connectionId(), new Visible(entity, text));
                    } catch (RuntimeException failure) {
                        entity.remove();
                        throw failure;
                    }
                } else if (existing != null && !text.equals(existing.text())) {
                    existing.entity().editEntityMeta(TextDisplayMeta.class, meta -> meta.setText(text));
                    displayed.put(gate.connectionId(), new Visible(existing.entity(), text));
                }
            } catch (RuntimeException failure) {
                report(failure);
            }
        }
    }

    private static Component renderGate(GateGuide gate, MessageCatalog messages, String language) {
        String key = gate.role() == DungeonLayout.RoomRole.TREASURE
                ? (gate.hasKey() ? "dungeon_gate_unlock_treasure" : "dungeon_gate_locked_treasure")
                : (gate.hasKey() ? "dungeon_gate_unlock_elite" : "dungeon_gate_locked_elite");
        return messages.component(language, key);
    }

    public void refreshAltars(UUID run, Instance instance, List<AltarGuide> altars, MessageCatalog messages, String language) {
        var displayed = altarRuns.computeIfAbsent(run, ignored -> new HashMap<>());
        var activeIds = new java.util.HashSet<Integer>();
        for (var altar : altars) activeIds.add(altar.roomId());
        var it = displayed.entrySet().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            if (!activeIds.contains(entry.getKey())) {
                try { entry.getValue().entity().remove(); } catch (RuntimeException failure) { report(failure); }
                it.remove();
            }
        }
        for (var altar : altars) {
            try {
                var text = altar.resolvedName() == null
                        ? messages.component(language, "dungeon_altar_voting",
                                Component.text(altar.votedCount()), Component.text(altar.totalVoters()))
                        : messages.component(language, "dungeon_altar_resolved", Component.text(altar.resolvedName()));
                var existing = displayed.get(altar.roomId());
                if (existing == null && instance.isChunkLoaded(altar.position())) {
                    var entity = new Entity(EntityType.TEXT_DISPLAY);
                    try {
                        entity.setHasPhysics(false);
                        entity.setNoGravity(true);
                        entity.editEntityMeta(TextDisplayMeta.class, meta -> {
                            meta.setText(text);
                            meta.setSeeThrough(false);
                            meta.setBillboardRenderConstraints(BillboardConstraints.CENTER);
                            meta.setShadow(true);
                            meta.setLineWidth(240);
                            meta.setViewRange(28f);
                            meta.setUseDefaultBackground(false);
                            meta.setBackgroundColor(0);
                        });
                        var mount = entity.setInstance(instance, altar.position());
                        if (mount == null || !mount.isDone()) throw new IllegalStateException("祭壇案内の配置が未完了です");
                        mount.join();
                        displayed.put(altar.roomId(), new Visible(entity, text));
                    } catch (RuntimeException failure) {
                        entity.remove();
                        throw failure;
                    }
                } else if (existing != null && !text.equals(existing.text())) {
                    existing.entity().editEntityMeta(TextDisplayMeta.class, meta -> meta.setText(text));
                    displayed.put(altar.roomId(), new Visible(existing.entity(), text));
                }
            } catch (RuntimeException failure) {
                report(failure);
            }
        }
    }

    public void close(UUID run) {
        var displayed = runs.remove(run);
        if (displayed != null) {
            for (var nameplate : displayed.values()) {
                try { nameplate.entity().remove(); } catch (RuntimeException failure) { report(failure); }
            }
        }
        var gates = gateRuns.remove(run);
        if (gates != null) {
            for (var nameplate : gates.values()) {
                try { nameplate.entity().remove(); } catch (RuntimeException failure) { report(failure); }
            }
        }
        var altars = altarRuns.remove(run);
        if (altars != null) {
            for (var nameplate : altars.values()) {
                try { nameplate.entity().remove(); } catch (RuntimeException failure) { report(failure); }
            }
        }
    }

    public static Component render(RoomGuide room, MessageCatalog messages, String language) {
        String role = switch (room.role()) {
            case START -> "P_7054";
            case NORMAL -> "P_7055";
            case TREASURE -> "dungeon_room_role_treasure";
            case REST -> "dungeon_room_role_rest";
            case ELITE -> "dungeon_room_role_elite";
            case BOSS -> "P_7056";
        };
        String status = room.role() == DungeonLayout.RoomRole.START ? "P_7077" : switch (room.state()) {
            case LOCKED -> "P_7078";
            case AVAILABLE -> "P_7079";
            case ACTIVE -> "P_7051";
            case CLEARED -> "P_7052";
        };
        return messages.component(language, "P_7076", Component.text(room.number()), messages.component(language, role))
                .append(Component.newline()).append(messages.component(language, status));
    }

    private static void report(RuntimeException failure) {
        System.getLogger(DungeonRoomGuides.class.getName()).log(System.Logger.Level.WARNING,
                "ダンジョンの部屋案内を更新できませんでした。", failure);
    }
}
