package dev.astralrecord.dev2.feature.mob;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.metadata.display.AbstractDisplayMeta;
import net.minestom.server.entity.metadata.display.TextDisplayMeta;

final class FieldMobOverhead {
    private Entity display;
    private Components last;

    private record Components(double health, double maxHealth, double shield, double maxShield, int castProgress, String castName) {}

    /** テキストだけを更新し、頭への追従はパッセンジャーに任せる。 */
    synchronized void update(CombatMob mob, double health, double maximumHealth, double shield, double maximumShield, int castProgress, String castName) {
        var instance = mob.getInstance();
        if (instance == null || mob.isDead() || mob.isRemoved()) return;
        if (display != null && (display.isRemoved() || display.getInstance() != null && display.getInstance() != instance)) close();
        if (display != null && last != null && last.health() == health && last.maxHealth() == maximumHealth
                && last.shield() == shield && last.maxShield() == maximumShield && last.castProgress() == castProgress
                && java.util.Objects.equals(last.castName(), castName)) return;
        last = new Components(health, maximumHealth, shield, maximumShield, castProgress, castName);
        var values = text(mob.mobLevel(), mob.displayName(), health, maximumHealth, shield, maximumShield);
        final var text = castProgress < 0 ? values : values.append(Component.newline())
                .append(Component.text("CAST [" + "|".repeat(castProgress), NamedTextColor.YELLOW))
                .append(Component.text("|".repeat(12 - castProgress), NamedTextColor.DARK_GRAY))
                .append(Component.text("] ", NamedTextColor.YELLOW))
                .append(Component.text(castName, NamedTextColor.WHITE));
        if (display != null) {
            display.editEntityMeta(TextDisplayMeta.class, meta -> meta.setText(text));
            return;
        }
        display = new Entity(EntityType.TEXT_DISPLAY);
        var label = display;
        label.setNoGravity(true);
        label.setHasPhysics(false);
        label.editEntityMeta(TextDisplayMeta.class, meta -> {
            meta.setText(text);
            meta.setBillboardRenderConstraints(AbstractDisplayMeta.BillboardConstraints.CENTER);
            meta.setTranslation(new Vec(0, .15, 0));
            meta.setLineWidth(240);
            meta.setViewRange(1f);
            meta.setShadow(true);
            meta.setSeeThrough(false);
        });
        label.setInstance(instance, mob.getPosition()).whenComplete((ignored, error) -> {
            synchronized (this) {
                if (error == null && display == label && mob.getInstance() == instance && !mob.isDead() && !mob.isRemoved()) {
                    mob.addPassenger(label);
                } else {
                    if (display == label) display = null;
                    label.remove();
                }
            }
        });
    }

    synchronized void close() {
        var label = display;
        display = null;
        last = null;
        if (label != null && label.getInstance() != null) label.remove();
    }

    static Component text(int level, Component name, double health, double maximumHealth,
                          double shield, double maximumShield) {
        var text = Component.text("Lv." + level + " ", NamedTextColor.GRAY).append(name)
                .append(Component.newline()).append(bar("HP", health, maximumHealth, NamedTextColor.RED));
        return maximumShield > 0 ? text.append(Component.newline())
                .append(bar("SH", shield, maximumShield, NamedTextColor.AQUA)) : text;
    }

    private static Component bar(String label, double current, double max, NamedTextColor color) {
        double ratio = max > 0 && Double.isFinite(current) ? Math.clamp(current / max, 0d, 1d) : 0d;
        int filled = (int) Math.round(ratio * 12);
        return Component.text(label + " [" + "|".repeat(filled), color)
                .append(Component.text("|".repeat(12 - filled), NamedTextColor.DARK_GRAY))
                .append(Component.text("] ", color))
                .append(Component.text(Math.round(Math.max(0d, current)), NamedTextColor.WHITE))
                .append(Component.text("/", NamedTextColor.GRAY))
                .append(Component.text(Math.round(Math.max(0d, max)), NamedTextColor.WHITE));
    }
}
