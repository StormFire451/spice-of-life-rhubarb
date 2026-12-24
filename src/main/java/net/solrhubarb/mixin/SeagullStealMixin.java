package net.solrhubarb.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;
import net.solrhubarb.SolRhubarb;
import net.solrhubarb.item.FoodContainerItem;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Alex's Mobs seagulls steal items that have a food component from a player's inventory.
 * Make them also go for a lunch bag that has food in it (the whole bag is taken).
 * Lunchboxes and golden lunchboxes are not food, so seagulls keep ignoring them.
 */
@Pseudo
@Mixin(targets = "com.github.alexthe666.alexsmobs.entity.ai.SeagullAIStealFromPlayers", remap = false)
public abstract class SeagullStealMixin {
    @WrapOperation(method = {"hasFoods", "getFoodItemFrom"},
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/ItemStack;has(Lnet/minecraft/core/component/DataComponentType;)Z"),
            remap = false)
    private boolean solrhubarb$lunchBagIsFood(ItemStack stack, DataComponentType<?> type, Operation<Boolean> original) {
        if (original.call(stack, type)) return true;
        return type == DataComponents.FOOD && SolRhubarb.isStealableBag(stack);
    }
}
