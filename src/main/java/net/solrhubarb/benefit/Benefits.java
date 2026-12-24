package net.solrhubarb.benefit;

import net.solrhubarb.CuisineConfig;
import net.solrhubarb.SolRhubarb;
import net.solrhubarb.data.AppliedBenefits;
import net.solrhubarb.data.FoodHistory;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;


import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/** Turns a player's diversity into attribute modifiers and effects. */
public final class Benefits {
    private static final AttributeModifier.Operation[] OPS = AttributeModifier.Operation.values();
    private static final String[] LEGACY_IDS = {"solonion:add_value", "solonion:add_multiplied_base", "solonion:add_multiplied_total"};

    public static ResourceLocation modifierId(AttributeModifier.Operation op) {
        return ResourceLocation.fromNamespaceAndPath(SolRhubarb.MODID, "diet_" + op.getSerializedName());
    }

    public static AttributeModifier.Operation parseOp(String s) {
        if (s != null) {
            String k = s.toLowerCase(Locale.ROOT);
            for (AttributeModifier.Operation op : OPS) if (op.getSerializedName().equals(k)) return op;
            if (k.equals("add") || k.equals("addition")) return AttributeModifier.Operation.ADD_VALUE;
            if (k.equals("multiply_base")) return AttributeModifier.Operation.ADD_MULTIPLIED_BASE;
            if (k.equals("multiply_total")) return AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL;
        }
        return AttributeModifier.Operation.ADD_VALUE;
    }

    /** The benefit entries active at this diversity, in config order. */
    public static void collect(double diversity, List<CuisineConfig.BenefitEntry> benefits, List<CuisineConfig.BenefitEntry> detriments,
                               List<CuisineConfig.BenefitEntry> out) {
        for (CuisineConfig.BenefitEntry b : benefits) if (diversity >= b.threshold) out.add(b);
        for (CuisineConfig.BenefitEntry b : detriments) if (diversity < b.threshold) out.add(b);
    }

    public static void update(ServerPlayer player, FoodHistory history, AppliedBenefits applied) {
        if (!player.isAlive()) return;
        CuisineConfig cfg = CuisineConfig.get();
        List<CuisineConfig.BenefitEntry> active = new java.util.ArrayList<>();
        if (history.list().size() >= cfg.minFoodsToActivate) collect(history.diversity(), cfg.benefits, cfg.detriments, active);

        record Key(ResourceLocation attribute, AttributeModifier.Operation op) {}
        Map<Key, Double> mods = new HashMap<>();
        Map<ResourceLocation, Integer> effects = new HashMap<>();
        for (CuisineConfig.BenefitEntry b : active) {
            ResourceLocation id = ResourceLocation.tryParse(b.id == null ? "" : b.id);
            if (id == null) continue;
            if ("effect".equalsIgnoreCase(b.type)) {
                effects.merge(id, (int) b.value, Math::max);
            } else {
                AttributeModifier.Operation op = parseOp(b.operation);
                Key key = new Key(id, op);
                if (op == AttributeModifier.Operation.ADD_VALUE) mods.merge(key, b.value, Double::sum);
                else mods.merge(key, b.value, Math::max);
            }
        }

        // attributes: take ours off everything we touched, then put the new set on
        float oldMax = player.getMaxHealth();
        java.util.Set<ResourceLocation> touched = new java.util.HashSet<>(applied.attributes);
        for (Key k : mods.keySet()) touched.add(k.attribute);
        for (ResourceLocation attId : touched) {
            AttributeInstance inst = attribute(player, attId);
            if (inst == null) continue;
            for (AttributeModifier.Operation op : OPS) inst.removeModifier(modifierId(op));
        }
        applied.attributes.clear();
        for (var e : mods.entrySet()) {
            AttributeInstance inst = attribute(player, e.getKey().attribute);
            if (inst == null) continue;
            inst.addPermanentModifier(new AttributeModifier(modifierId(e.getKey().op), e.getValue(), e.getKey().op));
            applied.attributes.add(e.getKey().attribute);
        }
        float newMax = player.getMaxHealth();
        if (newMax != oldMax && oldMax > 0) {
            player.setHealth(Math.min(newMax, player.getHealth() * newMax / oldMax));
        }

        // effects
        applied.removing = true;
        try {
            for (var e : applied.effects.entrySet()) {
                Integer want = effects.get(e.getKey());
                if (want == null || !want.equals(e.getValue())) {
                    effect(e.getKey()).ifPresent(player::removeEffect);
                }
            }
        } finally {
            applied.removing = false;
        }
        applied.effects.clear();
        for (var e : effects.entrySet()) {
            Optional<Holder.Reference<MobEffect>> holder = effect(e.getKey());
            if (holder.isEmpty()) continue;
            MobEffectInstance current = player.getEffect(holder.get());
            if (current == null || !current.isInfiniteDuration() || current.getAmplifier() != e.getValue()) {
                player.addEffect(new MobEffectInstance(holder.get(), MobEffectInstance.INFINITE_DURATION, e.getValue(), true, cfg.effectParticles, true));
            }
            applied.effects.put(e.getKey(), e.getValue());
        }
    }

    /** Removes the max-health (and other) modifiers Spice of Life Onion left on the player. */
    public static void removeLegacyOnion(ServerPlayer player) {
        float oldMax = player.getMaxHealth();
        boolean any = false;
        for (Holder.Reference<Attribute> h : BuiltInRegistries.ATTRIBUTE.holders().toList()) {
            AttributeInstance inst = player.getAttribute(h);
            if (inst == null) continue;
            for (String id : LEGACY_IDS) {
                ResourceLocation rl = ResourceLocation.parse(id);
                if (inst.getModifier(rl) != null) {
                    inst.removeModifier(rl);
                    any = true;
                }
            }
        }
        if (any) {
            float newMax = player.getMaxHealth();
            if (player.getHealth() > newMax) player.setHealth(newMax);
            SolRhubarb.LOGGER.info("Removed Spice of Life Onion modifiers from {} (max health {} -> {})",
                    player.getGameProfile().getName(), oldMax, newMax);
        }
    }

    private static AttributeInstance attribute(ServerPlayer player, ResourceLocation id) {
        Optional<Holder.Reference<Attribute>> h = BuiltInRegistries.ATTRIBUTE.getHolder(id);
        return h.map(player::getAttribute).orElse(null);
    }

    private static Optional<Holder.Reference<MobEffect>> effect(ResourceLocation id) {
        return BuiltInRegistries.MOB_EFFECT.getHolder(id);
    }


    private Benefits() {}
}
