package net.solrhubarb.food;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Reads item, tag and fluid references out of any recipe or loot JSON, whatever mod wrote it.
 * Used when a recipe's Java API doesn't say what goes in or comes out (fluids, custom result fields).
 */
final class JsonScan {
    static final Set<String> RESULT_KEYS = Set.of("result", "results", "output", "outputs", "output_item", "outputitem",
            "result_item", "resultitem", "mainoutput", "main_output", "bonus", "byproduct", "byproducts", "secondary", "set_block",
            "give_item", "outputfluid", "output_fluid", "resultfluid", "result_fluid", "fluid_result", "fluidresult");
    private static final Set<String> SKIP_KEYS = Set.of("conditions", "neoforge:conditions", "fabric:load_conditions", "type", "category",
            "group", "sound", "particles", "animation", "color", "advancement");
    static final Set<String> TOOL_KEYS = Set.of("tool", "tools", "knife", "required_tool", "requiredtool");

    enum Kind { ITEM, TAG, FLUID, FLUID_TAG }

    record Ref(Kind kind, ResourceLocation id, double amount, boolean result, boolean tool) {
        /** The item this stands for; fluids become their bucket. Null if none. */
        Item item() {
            switch (kind) {
                case ITEM -> {
                    Item i = BuiltInRegistries.ITEM.get(id);
                    return i == Items.AIR ? null : i;
                }
                case FLUID -> {
                    return bucket(BuiltInRegistries.FLUID.get(id));
                }
                case FLUID_TAG -> {
                    for (var h : BuiltInRegistries.FLUID.getTagOrEmpty(TagKey.create(Registries.FLUID, id))) {
                        Item b = bucket(h.value());
                        if (b != null) return b;
                    }
                    return null;
                }
                default -> {
                    return null;
                }
            }
        }

        /** How many of item() this is: fluids in buckets (1000 mB), items as their count. */
        double quantity() {
            return kind == Kind.FLUID || kind == Kind.FLUID_TAG ? amount / 1000.0 : amount;
        }
    }

    static Item bucket(Fluid f) {
        if (f == null || f == Fluids.EMPTY) return null;
        try {
            Item b = f.getBucket();
            if (b != null && b != Items.AIR) return b;
        } catch (Throwable ignored) {
        }
        // some mods never link the fluid to its bucket: look for <mod>:<fluid>_bucket
        ResourceLocation id = BuiltInRegistries.FLUID.getKey(f);
        String path = id.getPath().replace("flowing_", "").replace("_still", "").replace("_source", "");
        ResourceLocation guess = ResourceLocation.fromNamespaceAndPath(id.getNamespace(), path + "_bucket");
        return BuiltInRegistries.ITEM.containsKey(guess) ? BuiltInRegistries.ITEM.get(guess) : null;
    }

    static List<Ref> refs(JsonElement e) {
        List<Ref> out = new ArrayList<>();
        walk(e, false, false, null, out, 0);
        return out;
    }

    private static void walk(JsonElement e, boolean inResult, boolean inTool, String key, List<Ref> out, int depth) {
        if (e == null || depth > 12) return;
        if (e.isJsonArray()) {
            for (JsonElement c : e.getAsJsonArray()) walk(c, inResult, inTool, key, out, depth + 1);
            return;
        }
        if (e.isJsonPrimitive()) {
            JsonPrimitive p = e.getAsJsonPrimitive();
            // bare ids: "result": "minecraft:bread", "set_block": "bakery:apple_cupcake_block"
            if (p.isString() && key != null && (inResult || inTool || key.equals("ingredient") || key.equals("ingredients"))) {
                String s = p.getAsString();
                if (s.startsWith("#")) {
                    ResourceLocation rl = ResourceLocation.tryParse(s.substring(1));
                    if (rl != null) out.add(new Ref(Kind.TAG, rl, 1, inResult, inTool));
                } else if (s.indexOf(':') > 0) {
                    ResourceLocation rl = ResourceLocation.tryParse(s);
                    if (rl != null && BuiltInRegistries.ITEM.containsKey(rl)) out.add(new Ref(Kind.ITEM, rl, 1, inResult, inTool));
                    else if (rl != null && key.contains("block") && BuiltInRegistries.BLOCK.containsKey(rl)) {
                        Item bi = BuiltInRegistries.BLOCK.get(rl).asItem();
                        if (bi != Items.AIR) out.add(new Ref(Kind.ITEM, BuiltInRegistries.ITEM.getKey(bi), 1, inResult, inTool));
                    }
                }
            }
            return;
        }
        if (!e.isJsonObject()) return;
        JsonObject o = e.getAsJsonObject();
        double count = num(o, "count", num(o, "amount", 1));
        String fluid = str(o, "fluid");
        if (fluid == null && o.has("FluidName")) fluid = str(o, "FluidName");
        if (fluid == null && o.has("fluids")) {
            // NeoForge fluid ingredients: "fluids": "id" | "#tag" | ["id", ...]
            JsonElement fl = o.get("fluids");
            if (fl.isJsonPrimitive()) fluid = fl.getAsString();
            else if (fl.isJsonArray() && !fl.getAsJsonArray().isEmpty() && fl.getAsJsonArray().get(0).isJsonPrimitive()) fluid = fl.getAsJsonArray().get(0).getAsString();
            else if (fl.isJsonObject() && str(fl.getAsJsonObject(), "tag") != null) fluid = "#" + str(fl.getAsJsonObject(), "tag");
        }
        boolean fluidCtx = fluid != null || (key != null && key.toLowerCase(Locale.ROOT).contains("fluid"));
        if (fluid != null) {
            ResourceLocation rl = ResourceLocation.tryParse(fluid.startsWith("#") ? fluid.substring(1) : fluid);
            if (rl != null) out.add(new Ref(fluid.startsWith("#") ? Kind.FLUID_TAG : Kind.FLUID, rl, num(o, "amount", 1000), inResult, inTool));
        } else if (str(o, "fluid_tag") != null || str(o, "fluidTag") != null) {
            String t = str(o, "fluid_tag") != null ? str(o, "fluid_tag") : str(o, "fluidTag");
            ResourceLocation rl = ResourceLocation.tryParse(t);
            if (rl != null) out.add(new Ref(Kind.FLUID_TAG, rl, num(o, "amount", 1000), inResult, inTool));
        } else if (str(o, "tag") != null) {
            ResourceLocation rl = ResourceLocation.tryParse(str(o, "tag"));
            if (rl != null) out.add(new Ref(fluidCtx ? Kind.FLUID_TAG : Kind.TAG, rl, fluidCtx ? num(o, "amount", 1000) : count, inResult, inTool));
        } else {
            String id = str(o, "item") != null ? str(o, "item") : str(o, "id");
            if (id != null) {
                ResourceLocation rl = ResourceLocation.tryParse(id);
                if (rl != null && BuiltInRegistries.ITEM.containsKey(rl)) out.add(new Ref(Kind.ITEM, rl, count, inResult, inTool));
                // Create writes fluid stacks as {"id": fluid, "amount": mB}
                else if (rl != null && o.has("amount") && BuiltInRegistries.FLUID.containsKey(rl))
                    out.add(new Ref(Kind.FLUID, rl, num(o, "amount", 1000), inResult, inTool));
            }
        }
        for (var en : o.entrySet()) {
            String k = en.getKey();
            String lk = k.toLowerCase(Locale.ROOT);
            if (SKIP_KEYS.contains(lk) || lk.equals("item") || lk.equals("id") || lk.equals("tag") || lk.equals("fluid") || lk.equals("fluids")) continue;
            boolean res = inResult || RESULT_KEYS.contains(lk);
            boolean tool = inTool || TOOL_KEYS.contains(lk);
            walk(en.getValue(), res, tool, lk, out, depth + 1);
        }
    }

    /** Processing time in ticks from fields like cookingtime, processingTime, fermentation_time (seconds converted). 0 if none. */
    static double timeTicks(JsonElement e) {
        if (e == null || !e.isJsonObject()) return 0;
        double best = 0;
        for (var en : e.getAsJsonObject().entrySet()) {
            String k = en.getKey().toLowerCase(Locale.ROOT);
            JsonElement v = en.getValue();
            if (v.isJsonObject()) {
                // one level down, e.g. "processing": {"time": 200}
                for (var en2 : v.getAsJsonObject().entrySet()) {
                    double t = timeField(en2.getKey().toLowerCase(Locale.ROOT), en2.getValue());
                    if (t > best) best = t;
                }
            } else {
                double t = timeField(k, v);
                if (t > best) best = t;
            }
        }
        return best;
    }

    private static double timeField(String k, JsonElement v) {
        if (!v.isJsonPrimitive() || !v.getAsJsonPrimitive().isNumber()) return 0;
        if (k.contains("exp") || k.contains("xp") || k.contains("amount") || k.contains("chance")) return 0;
        boolean timeLike = k.contains("time") || k.contains("duration") || k.contains("ticks");
        if (!timeLike) return 0;
        double d = v.getAsDouble();
        if (k.contains("second")) d *= 20;
        else if (k.contains("minute")) d *= 1200;
        else if (k.contains("day")) d *= 24000;
        return Math.max(0, d);
    }

    static String str(JsonObject o, String k) {
        JsonElement e = o.get(k);
        return e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isString() ? e.getAsString() : null;
    }

    static double num(JsonObject o, String k, double def) {
        JsonElement e = o.get(k);
        if (e == null) return def;
        if (e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber()) return e.getAsDouble();
        // loot number providers: {"min":1,"max":3} or {"type":"minecraft:uniform",...}
        if (e.isJsonObject()) {
            JsonObject p = e.getAsJsonObject();
            if (p.has("min") && p.has("max")) return (num(p, "min", 0) + num(p, "max", 0)) / 2.0;
            if (p.has("value")) return num(p, "value", def);
        }
        return def;
    }

    static JsonArray arr(JsonObject o, String k) {
        JsonElement e = o.get(k);
        return e != null && e.isJsonArray() ? e.getAsJsonArray() : new JsonArray();
    }

    private JsonScan() {}
}
