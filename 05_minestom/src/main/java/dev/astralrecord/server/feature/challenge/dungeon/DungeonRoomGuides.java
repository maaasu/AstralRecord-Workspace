package dev.astralrecord.server.feature.challenge.dungeon;

import dev.astralrecord.server.feature.challenge.ChallengeRuns.RoomGuide;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.metadata.display.AbstractDisplayMeta.BillboardConstraints;
import net.minestom.server.entity.metadata.display.TextDisplayMeta;
import net.minestom.server.instance.Instance;

public final class DungeonRoomGuides {
    private record Visible(Entity entity, Component text) {}
    private final Map<UUID, Map<Integer, Visible>> runs = new HashMap<>();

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

    public void close(UUID run) {
        var displayed = runs.remove(run);
        if (displayed == null) return;
        for (var nameplate : displayed.values()) {
            try { nameplate.entity().remove(); } catch (RuntimeException failure) { report(failure); }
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
