package net.solrhubarb.data;

import net.solrhubarb.food.Diet;
import net.solrhubarb.food.FoodValues;
import net.solrhubarb.food.Meal;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.common.util.INBTSerializable;

import java.util.ArrayList;
import java.util.List;

/**
 * The player's eaten list, newest first. Stored on the player (server only).
 * Saved as strings for normal meals and {id, onion} for meals carried over from Onion.
 */
public final class FoodHistory implements INBTSerializable<ListTag> {
    private final List<Meal> eaten = new ArrayList<>();
    private double cache = -1;

    public List<Meal> list() {
        return eaten;
    }

    public void add(Item item, int trackCount) {
        eaten.add(0, Meal.of(item));
        trim(trackCount);
        cache = -1;
    }

    public void trim(int trackCount) {
        while (eaten.size() > trackCount) eaten.remove(eaten.size() - 1);
    }

    public void setAll(List<Meal> meals, int trackCount) {
        eaten.clear();
        eaten.addAll(meals);
        trim(trackCount);
        cache = -1;
    }

    public void clear() {
        eaten.clear();
        cache = -1;
    }

    public void invalidate() {
        cache = -1;
    }

    public double diversity() {
        if (cache < 0) cache = Diet.diversity(eaten, false);
        return cache;
    }

    public int onionMeals() {
        int n = 0;
        for (Meal m : eaten) if (m.fromOnion()) n++;
        return n;
    }

    @Override
    public ListTag serializeNBT(HolderLookup.Provider provider) {
        ListTag list = new ListTag();
        for (Meal m : eaten) {
            // ListTag must hold a single tag type: always write compounds (deserialize still reads old string entries).
            CompoundTag t = new CompoundTag();
            t.putString("id", BuiltInRegistries.ITEM.getKey(m.item()).toString());
            if (m.fromOnion()) t.putFloat("onion", m.onionValue());
            list.add(t);
        }
        return list;
    }

    @Override
    public void deserializeNBT(HolderLookup.Provider provider, ListTag tag) {
        eaten.clear();
        for (int i = 0; i < tag.size(); i++) {
            Tag t = tag.get(i);
            String id;
            float onion = Float.NaN;
            if (t instanceof StringTag s) {
                id = s.getAsString();
            } else if (t instanceof CompoundTag c) {
                id = c.getString("id");
                if (c.contains("onion")) onion = c.getFloat("onion");
            } else continue;
            ResourceLocation rl = ResourceLocation.tryParse(id);
            if (rl == null) continue;
            Item item = BuiltInRegistries.ITEM.get(rl);
            if (item != Items.AIR) eaten.add(new Meal(item, onion));
        }
        trim(FoodValues.settings(false).trackCount());
        cache = -1;
    }
}
