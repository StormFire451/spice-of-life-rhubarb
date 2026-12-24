package net.solrhubarb.item;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.solrhubarb.SolRhubarb;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.ShapelessRecipe;

/** Shapeless "container + material → bigger container" that keeps the food inside. */
public class UpgradeContainerRecipe extends ShapelessRecipe {
    final Ingredient input;
    final Ingredient material;
    final ItemStack result;

    public UpgradeContainerRecipe(Ingredient input, Ingredient material, ItemStack result) {
        super("", CraftingBookCategory.EQUIPMENT, result, NonNullList.of(Ingredient.EMPTY, input, material));
        this.input = input;
        this.material = material;
        this.result = result;
    }

    @Override
    public ItemStack assemble(CraftingInput grid, HolderLookup.Provider registries) {
        ItemStack out = result.copy();
        for (int i = 0; i < grid.size(); i++) {
            ItemStack s = grid.getItem(i);
            if (!s.isEmpty() && input.test(s)) {
                var contents = s.get(DataComponents.CONTAINER);
                if (contents != null) out.set(DataComponents.CONTAINER, contents);
                if (s.has(DataComponents.CUSTOM_NAME)) out.set(DataComponents.CUSTOM_NAME, s.get(DataComponents.CUSTOM_NAME));
                break;
            }
        }
        return out;
    }

    @Override
    public RecipeSerializer<?> getSerializer() {
        return SolRhubarb.UPGRADE_CONTAINER.get();
    }

    public static final class Serializer implements RecipeSerializer<UpgradeContainerRecipe> {
        private static final MapCodec<UpgradeContainerRecipe> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
                Ingredient.CODEC_NONEMPTY.fieldOf("input").forGetter(r -> r.input),
                Ingredient.CODEC_NONEMPTY.fieldOf("material").forGetter(r -> r.material),
                ItemStack.STRICT_CODEC.fieldOf("result").forGetter(r -> r.result)
        ).apply(i, UpgradeContainerRecipe::new));
        private static final StreamCodec<RegistryFriendlyByteBuf, UpgradeContainerRecipe> STREAM = StreamCodec.composite(
                Ingredient.CONTENTS_STREAM_CODEC, r -> r.input,
                Ingredient.CONTENTS_STREAM_CODEC, r -> r.material,
                ItemStack.STREAM_CODEC, r -> r.result,
                UpgradeContainerRecipe::new);

        @Override
        public MapCodec<UpgradeContainerRecipe> codec() {
            return CODEC;
        }

        @Override
        public StreamCodec<RegistryFriendlyByteBuf, UpgradeContainerRecipe> streamCodec() {
            return STREAM;
        }
    }
}
