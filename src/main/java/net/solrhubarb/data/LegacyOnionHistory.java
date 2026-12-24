package net.solrhubarb.data;

import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.common.util.INBTSerializable;

import java.util.ArrayList;
import java.util.List;

/**
 * Reads Spice of Life Onion's saved food list ("solonion:foodlist", a list of item stacks, newest first)
 * so it can be moved into our history the first time a player logs in after the switch.
 */
public final class LegacyOnionHistory implements INBTSerializable<ListTag> {
    public final List<Item> items = new ArrayList<>();

    @Override
    public ListTag serializeNBT(HolderLookup.Provider provider) {
        return new ListTag();
    }

    @Override
    public void deserializeNBT(HolderLookup.Provider provider, ListTag tag) {
        items.clear();
        for (int i = 0; i < tag.size(); i++) {
            CompoundTag stack = tag.getCompound(i);
            ResourceLocation id = ResourceLocation.tryParse(stack.getString("id"));
            if (id == null) continue;
            Item item = BuiltInRegistries.ITEM.get(id);
            if (item != Items.AIR) items.add(item);
        }
    }
}
