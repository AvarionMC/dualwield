package org.avarion.dualwield.nms;

import com.google.common.collect.Iterables;
import com.google.common.collect.Multimap;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/**
 * Uses Paper's public API only, so it needs no copy for every new Minecraft version.
 */
public final class NMS_Paper implements NMS {
    @Override
    public void handAnimation(Player player, EquipmentSlot equipmentSlot) {
        player.swingHand(equipmentSlot);
    }

    @Override
    public void blockBreakAnimation(Player player, Block block, int animationID, int stage) {
        // Stage -1 (no cracks) to 9, as the progress of 0 to 1 that the server turns back into that stage.
        player.sendBlockDamage(block.getLocation(), (stage + 1) / 10F, animationID);
    }

    @Override
    public void blockCrackParticle(Block block) {
        block.getWorld().spawnParticle(Particle.BLOCK, block.getLocation().add(0.5, 0, 0.5),
                10, block.getBlockData());
    }

    @Override
    public float getToolStrength(Block block, ItemStack itemStack) {
        return block.getDestroySpeed(itemStack);
    }

    @Override
    public double getAttackDamage(ItemStack itemStack) {
        return getItemStackAttribute(itemStack, Attribute.GENERIC_ATTACK_DAMAGE);
    }

    @Override
    public double getAttackSpeed(ItemStack itemStack) {
        return getItemStackAttribute(itemStack, Attribute.GENERIC_ATTACK_SPEED);
    }

    private double getItemStackAttribute(ItemStack itemStack, Attribute attribute) {
        Multimap<Attribute, AttributeModifier> modifiers = hasOwnModifiers(itemStack)
                ? itemStack.getItemMeta().getAttributeModifiers(EquipmentSlot.HAND)
                : itemStack.getType().getDefaultAttributeModifiers(EquipmentSlot.HAND);
        AttributeModifier attributeModifier = Iterables.getFirst(modifiers.get(attribute), null);

        return attributeModifier != null ? attributeModifier.getAmount() : 0;
    }

    /**
     * An item has the modifiers of its type, unless it has a list of its own. That list can be empty too, but ItemMeta
     * doesn't tell. It does show when the list gets cleared: that changes only one of these two kinds of items.
     */
    private boolean hasOwnModifiers(ItemStack itemStack) {
        if (itemStack.isEmpty()) {
            return false;
        }

        ItemMeta itemMeta = itemStack.getItemMeta();

        return itemMeta.hasAttributeModifiers()
                || isClear(itemMeta) != isClear(new ItemStack(itemStack.getType()).getItemMeta());
    }

    private boolean isClear(ItemMeta itemMeta) {
        ItemMeta cleared = itemMeta.clone();
        cleared.setAttributeModifiers(null);

        return cleared.equals(itemMeta);
    }

    @Override
    public Sound getHitSound(Block block) {
        return block.getBlockData().getSoundGroup().getHitSound();
    }

    @Override
    public float getBlockHardness(Block block) {
        return block.getType().getHardness();
    }

    @Override
    public boolean breakBlock(Player player, Block block) {
        return keepModifiers(player, () -> player.breakBlock(block));
    }

    /**
     * Since 1.21.3 an item that breaks takes the modifiers of its hand along. Here the hands are swapped, so these belong
     * to the item that goes back to the main hand.
     */
    private boolean keepModifiers(Player player, BooleanSupplier action) {
        ItemStack usedItem = player.getInventory().getItemInMainHand();
        boolean armed = !usedItem.isEmpty();
        Map<AttributeInstance, Collection<AttributeModifier>> modifiers = new HashMap<>();

        for (Attribute attribute : Registry.ATTRIBUTE) {
            AttributeInstance attributeInstance = player.getAttribute(attribute);

            if (attributeInstance != null) {
                modifiers.put(attributeInstance, attributeInstance.getModifiers());
            }
        }

        boolean result = action.getAsBoolean();

        if (armed && usedItem.isEmpty()) {
            modifiers.forEach((attributeInstance, before) -> {
                Collection<AttributeModifier> left = attributeInstance.getModifiers();

                before.stream().filter(modifier -> !left.contains(modifier))
                        .forEach(attributeInstance::addTransientModifier);
            });
        }

        return result;
    }

    private AttributeModifier createModifier(UUID uuid, double amount) {
        try {
            return new AttributeModifier(new NamespacedKey("dualwield", uuid.toString()), amount,
                    AttributeModifier.Operation.ADD_NUMBER, EquipmentSlotGroup.ANY);
        } catch (NoSuchMethodError ignored) {
            // 1.20.5 and 1.20.6 identify a modifier by its UUID, newer versions by a key.
            return new AttributeModifier(uuid, "Weapon modifier", amount, AttributeModifier.Operation.ADD_NUMBER);
        }
    }

    @Override
    public void setModifier(Player player, double damage, double speed, UUID uuid) {
        player.getAttribute(Attribute.GENERIC_ATTACK_DAMAGE).addTransientModifier(createModifier(uuid, damage));
        player.getAttribute(Attribute.GENERIC_ATTACK_SPEED).addTransientModifier(createModifier(uuid, speed));
    }

    @Override
    public void removeModifier(Player player, UUID uuid) {
        AttributeModifier modifier = createModifier(uuid, 0);

        player.getAttribute(Attribute.GENERIC_ATTACK_DAMAGE).removeModifier(modifier);
        player.getAttribute(Attribute.GENERIC_ATTACK_SPEED).removeModifier(modifier);
    }

    @Override
    public void attack(Player player, Entity entity) {
        PlayerInventory inventory = player.getInventory();
        ItemStack weapon = inventory.getItemInMainHand();
        ItemStack before = weapon.clone();
        ItemStack otherItem = inventory.getItemInOffHand().clone();

        keepModifiers(player, () -> {
            player.attack(entity);
            return true;
        });

        ItemStack held = inventory.getItemInMainHand();

        if (before.isEmpty() || held.equals(weapon)) {
            return;
        }

        // During an off-hand attack EntityDamageByEntityListener replaces the items in both hands by copies. Since 1.21
        // the server wears out the original weapon after that, and empties the other hand when the weapon breaks.
        boolean isSameItem = held.getType() == before.getType();

        if (weapon.isEmpty()) {
            // It stays if another plugin has repaired or replaced it in the meantime.
            if (isSameItem && getWear(held) >= getWear(before)) {
                inventory.setItemInMainHand(null);
            }

            if (inventory.getItemInOffHand().isEmpty()) {
                inventory.setItemInOffHand(otherItem);
            }
        } else if (held.equals(before)) {
            inventory.setItemInMainHand(weapon);
        } else if (isSameItem && getWear(weapon) > getWear(before)) {
            // Another plugin has changed the copy, so that one only gets the wear.
            ItemMeta itemMeta = held.getItemMeta();
            ((Damageable) itemMeta).setDamage(getWear(held) + getWear(weapon) - getWear(before));
            held.setItemMeta(itemMeta);
        }
    }

    private int getWear(ItemStack itemStack) {
        ItemMeta itemMeta = itemStack.getItemMeta();

        return itemMeta instanceof Damageable ? ((Damageable) itemMeta).getDamage() : 0;
    }
}
