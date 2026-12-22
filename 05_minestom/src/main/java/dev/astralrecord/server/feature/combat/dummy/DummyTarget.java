package dev.astralrecord.server.feature.combat.dummy;

import dev.astralrecord.server.feature.combat.CombatDefense;
import dev.astralrecord.server.feature.combat.dummy.TrainingDummyStore.Definition;
import net.kyori.adventure.text.Component;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.EquipmentSlot;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.entity.metadata.display.AbstractDisplayMeta;
import net.minestom.server.entity.metadata.display.TextDisplayMeta;
import net.minestom.server.entity.metadata.other.ArmorStandMeta;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;

/** 固定位置に立ち、非致死の HP とシールドを持つ標的。 */
final class DummyTarget extends LivingEntity {
    private static final double MAX_HEALTH = TrainingDummyStore.MAX_HEALTH;
    private static final double VISIBLE_MAX = 1024d;
    private final Definition definition;
    private final CombatDefense defense;
    private final Entity label;
    private volatile double health = MAX_HEALTH;
    private double shield;

    DummyTarget(Definition definition, Component name) {
        super(EntityType.ARMOR_STAND);
        this.definition = definition;
        this.defense = new CombatDefense(0d, definition.defense(), 0d, 0d, definition.magicDefense());
        setHasPhysics(false);
        setNoGravity(true);
        setInvulnerable(true);
        setSilent(true);
        var meta = (ArmorStandMeta) getEntityMeta();
        meta.setHasArms(true);
        set(DataComponents.CUSTOM_NAME, name);
        setCustomNameVisible(false);
        this.label = createLabel(name);
        setEquipment(EquipmentSlot.HELMET, ItemStack.of(Material.LEATHER_HELMET));
        setEquipment(EquipmentSlot.CHESTPLATE, ItemStack.of(Material.LEATHER_CHESTPLATE));
        setEquipment(EquipmentSlot.LEGGINGS, ItemStack.of(Material.LEATHER_LEGGINGS));
        setEquipment(EquipmentSlot.BOOTS, ItemStack.of(Material.LEATHER_BOOTS));
        if (definition.shield()) setEquipment(EquipmentSlot.OFF_HAND, ItemStack.of(Material.SHIELD));
        getAttribute(Attribute.MAX_HEALTH).setBaseValue(VISIBLE_MAX);
        recover();
    }

    Definition definition() {
        return definition;
    }

    CombatDefense defense() {
        return defense;
    }

    synchronized double actualHealth() {
        return health;
    }

    synchronized TrainingDummies.Hit hit(double damage) {
        if (!Double.isFinite(damage) || damage <= 0d) return TrainingDummies.Hit.NONE;
        double shieldDamage = Math.min(shield, damage);
        shield -= shieldDamage;
        double before = health;
        health = Math.max(1d, health - (damage - shieldDamage));
        double applied = before - health + shieldDamage;
        if (applied > 0d) {
            projectHealth();
            triggerStatus((byte) 2);
        }
        double finalDamage = shieldDamage > 0d ? 0d : damage;
        return new TrainingDummies.Hit((float) Math.min(applied, Float.MAX_VALUE), finalDamage);
    }

    @Override
    public void tick(long time) {
        super.tick(time);
        if (getAliveTicks() % definition.recoveryTicks() == 0) recoverIfDamaged();
    }

    private synchronized void recoverIfDamaged() {
        double maxShield = definition.shield() ? definition.shieldMax() : 0d;
        if (health >= MAX_HEALTH && shield >= maxShield) return;
        recover();
    }

    private synchronized void recover() {
        health = MAX_HEALTH;
        shield = definition.shield() ? definition.shieldMax() : 0d;
        projectHealth();
    }

    private void projectHealth() {
        setHealth((float) Math.max(1d, health / MAX_HEALTH * VISIBLE_MAX));
    }

    /** 壁越しに表示されない TextDisplay 名札を頭上に接続する。 */
    void mountLabel() {
        var instance = getInstance();
        if (instance == null || isRemoved()) return;
        label.setInstance(instance, getPosition()).join();
        if (label.getInstance() != instance || !label.isActive()) {
            throw new IllegalStateException("カカシの名札を配置できません " + definition.id());
        }
        addPassenger(label);
    }

    @Override
    public void remove() {
        if (!label.isRemoved()) label.remove();
        super.remove();
    }

    private static Entity createLabel(Component name) {
        var entity = new Entity(EntityType.TEXT_DISPLAY);
        entity.setNoGravity(true);
        entity.setHasPhysics(false);
        entity.editEntityMeta(TextDisplayMeta.class, meta -> {
            meta.setText(name);
            meta.setBillboardRenderConstraints(AbstractDisplayMeta.BillboardConstraints.CENTER);
            meta.setTranslation(new Vec(0, .15, 0));
            meta.setLineWidth(240);
            meta.setViewRange(1f);
            meta.setShadow(true);
            meta.setUseDefaultBackground(false);
            meta.setBackgroundColor(0);
            meta.setSeeThrough(false);
        });
        return entity;
    }
}
