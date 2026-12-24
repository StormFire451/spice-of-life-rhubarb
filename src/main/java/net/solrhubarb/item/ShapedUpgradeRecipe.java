package net.solrhubarb.item;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.solrhubarb.SolRhubarb;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.item.crafting.ShapedRecipePattern;

/**
 * A normal shaped recipe whose result keeps the food (and custom name) of the
 * lunch container used as an ingredient, e.g. lunch bag surrounded by gold → lunchbox.
 */
public class ShapedUpgradeRecipe extends ShapedRecipe {
    final ShapedRecipePattern shape;
    final ItemStack output;

    public ShapedUpgradeRecipe(String group, CraftingBookCategory category, ShapedRecipePattern pattern, ItemStack result, boolean showNotification) {
        super(group, category, pattern, result, showNotification);
        this.shape = pattern;
        this.output = result;
    }

    @Override
    public ItemStack assemble(CraftingInput grid, HolderLookup.Provider registries) {
        ItemStack out = super.assemble(grid, registries);
        for (int i = 0; i < grid.size(); i++) {
            ItemStack s = grid.getItem(i);
            if (s.getItem() instanceof FoodContainerItem) {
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
        return SolRhubarb.SHAPED_UPGRADE_CONTAINER.get();
    }

    public static final class Serializer implements RecipeSerializer<ShapedUpgradeRecipe> {
        private static final MapCodec<ShapedUpgradeRecipe> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
                Codec.STRING.optionalFieldOf("group", "").forGetter(ShapedRecipe::getGroup),
                CraftingBookCategory.CODEC.fieldOf("category").orElse(CraftingBookCategory.EQUIPMENT).forGetter(ShapedRecipe::category),
                ShapedRecipePattern.MAP_CODEC.forGetter(r -> r.shape),
                ItemStack.STRICT_CODEC.fieldOf("result").forGetter(r -> r.output),
                Codec.BOOL.optionalFieldOf("show_notification", true).forGetter(ShapedRecipe::showNotification)
        ).apply(i, ShapedUpgradeRecipe::new));
        private static final StreamCodec<RegistryFriendlyByteBuf, ShapedUpgradeRecipe> STREAM = StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8, ShapedRecipe::getGroup,
                CraftingBookCategory.STREAM_CODEC, ShapedRecipe::category,
                ShapedRecipePattern.STREAM_CODEC, r -> r.shape,
                ItemStack.STREAM_CODEC, r -> r.output,
                ByteBufCodecs.BOOL, ShapedRecipe::showNotification,
                ShapedUpgradeRecipe::new);

        @Override
        public MapCodec<ShapedUpgradeRecipe> codec() {
            return CODEC;
        }

        @Override
        public StreamCodec<RegistryFriendlyByteBuf, ShapedUpgradeRecipe> streamCodec() {
            return STREAM;
        }
    }
}
