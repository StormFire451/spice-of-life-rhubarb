package net.solrhubarb.food;

import net.minecraft.world.item.Item;

/**
 * One entry of the eaten list. {@code onionValue} is set (not NaN) for meals carried over from
 * Spice of Life Onion: they keep counting at the value Onion gave them until they drop off the list.
 */
public record Meal(Item item, float onionValue) {
    public static Meal of(Item item) {
        return new Meal(item, Float.NaN);
    }

    public boolean fromOnion() {
        return !Float.isNaN(onionValue);
    }
}
