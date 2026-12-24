package net.solrhubarb.data;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.common.util.INBTSerializable;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Which attributes we put modifiers on and which effects we granted, so they can be taken off again. */
public final class AppliedBenefits implements INBTSerializable<CompoundTag> {
    public final Set<ResourceLocation> attributes = new HashSet<>();
    public final Map<ResourceLocation, Integer> effects = new HashMap<>();
    /** True while we remove our own effects (so the removal is not cancelled). */
    public transient boolean removing;

    @Override
    public CompoundTag serializeNBT(HolderLookup.Provider provider) {
        CompoundTag tag = new CompoundTag();
        ListTag atts = new ListTag();
        for (ResourceLocation r : attributes) atts.add(StringTag.valueOf(r.toString()));
        tag.put("attributes", atts);
        CompoundTag eff = new CompoundTag();
        for (var e : effects.entrySet()) eff.putInt(e.getKey().toString(), e.getValue());
        tag.put("effects", eff);
        return tag;
    }

    @Override
    public void deserializeNBT(HolderLookup.Provider provider, CompoundTag tag) {
        attributes.clear();
        effects.clear();
        ListTag atts = tag.getList("attributes", 8);
        for (int i = 0; i < atts.size(); i++) {
            ResourceLocation r = ResourceLocation.tryParse(atts.getString(i));
            if (r != null) attributes.add(r);
        }
        CompoundTag eff = tag.getCompound("effects");
        for (String k : eff.getAllKeys()) {
            ResourceLocation r = ResourceLocation.tryParse(k);
            if (r != null) effects.put(r, eff.getInt(k));
        }
    }
}
