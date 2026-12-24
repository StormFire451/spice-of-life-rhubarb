package net.solrhubarb.food;

import net.solrhubarb.CuisineConfig;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.Item;

/** Spice of Life Onion's own per-food value, used for meals carried over from it. */
public final class OnionFormula {
    public static float value(Item item) {
        CuisineConfig.OnionValues c = CuisineConfig.get().onionValues;
        Double o = c.overrides.get(BuiltInRegistries.ITEM.getKey(item).toString());
        if (o != null) return o.floatValue();
        FoodProperties p = ComplexityCalculator.foodOf(item);
        if (p == null) return 0;
        if (c.disableCalculations) return (float) c.disabledDefault;
        double d = p.nutrition() / c.standardNutrition * (p.saturation() / c.standardSaturation);
        for (FoodProperties.PossibleEffect pe : p.effects()) {
            MobEffectInstance inst = pe.effect();
            if (inst == null) continue;
            double m = switch (inst.getEffect().value().getCategory()) {
                case BENEFICIAL -> c.beneficialEffect;
                case NEUTRAL -> c.neutralEffect;
                case HARMFUL -> c.harmfulEffect;
            };
            d += (inst.getAmplifier() + 1) * m * pe.probability();
        }
        return (float) d;
    }

    private OnionFormula() {}
}
