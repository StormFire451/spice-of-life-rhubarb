package net.solrhubarb.food;

import com.google.gson.JsonElement;
import com.mojang.serialization.JsonOps;
import com.mojang.serialization.MapCodec;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.item.crafting.AbstractCookingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.solrhubarb.CuisineConfig;
import net.solrhubarb.ItemMatcher;
import net.solrhubarb.SolRhubarb;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;

/**
 * Works out every food's complexity.
 *
 * <p>Every item gets an <b>effort</b>: the cheapest way to make it, counting each distinct item made along the way
 * (a step), the longest chain, processing time, every gathered ingredient's obtain cost (see {@link ObtainCosts};
 * extra copies count gently), and each station and kept tool used, priced from that station's own recipe tree.
 * A food's score is its effort plus its nutrition, saturation and effects, scaled so the food part is about
 * {@code foodShare} of the total; the anchor food (apple) maps to anchorValue and everything else is proportional.</p>
 */
public final class ComplexityCalculator {
    private static final ResourceLocation SERVING = ResourceLocation.fromNamespaceAndPath("solrhubarb", "serving");
    private static final double DAY = 24000.0;

    private final MinecraftServer server;
    private final RecipeManager recipes;
    private final RegistryAccess access;
    private final CuisineConfig cfg = CuisineConfig.get();
    private final CuisineConfig.Weights w = cfg.weights;
    private final RegistryOps<JsonElement> ops;
    private ObtainCosts obtain;

    private final List<Way> ways = new ArrayList<>();
    private final Map<Item, List<Way>> producedBy = new IdentityHashMap<>();
    private final Map<Item, List<Way>> usedBy = new IdentityHashMap<>();
    private final Map<Item, Node> best = new IdentityHashMap<>();
    private final Set<Item> fixed = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<Item> provisional = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Map<ResourceLocation, Item> stationItems = new HashMap<>();
    private final Map<ResourceLocation, Double> stationPrices = new HashMap<>();
    private final Map<Item, Double> toolPrices = new IdentityHashMap<>();
    private boolean priced;
    private boolean timedOut;
    private long evaluations, deadline;
    private int unreadable, extras;
    private final List<ItemMatcher> rawItems;
    private final List<ItemMatcher> neverRaw;
    private final Set<String> ignoredTypes;
    private final List<String> ignoredRecipes;
    private final Map<Class<?>, Method> toolMethods = new HashMap<>();

    public ComplexityCalculator(MinecraftServer server) {
        this.server = server;
        this.recipes = server.getRecipeManager();
        this.access = server.registryAccess();
        this.ops = RegistryOps.create(JsonOps.INSTANCE, access);
        this.rawItems = ItemMatcher.list(cfg.rawItems);
        this.neverRaw = ItemMatcher.list(cfg.neverRaw);
        this.ignoredTypes = new HashSet<>(cfg.ignoredRecipeTypes);
        this.ignoredRecipes = cfg.ignoredRecipes;
    }

    // ------------------------------------------------------------------ data

    /** One way to make an item. */
    static final class Way {
        final Item output;
        final ResourceLocation id;
        final ResourceLocation station;
        final List<Slot> slots;
        final Set<Item> tools;
        final double time;
        final double outCount;

        Way(Item output, ResourceLocation id, ResourceLocation station, List<Slot> slots, Set<Item> tools, double time, double outCount) {
            this.output = output;
            this.id = id;
            this.station = station;
            this.slots = slots;
            this.tools = tools;
            this.time = time;
            this.outCount = outCount <= 0 ? 1 : outCount;
        }
    }

    /** An ingredient slot: any one of the options, qty of it per craft. */
    record Slot(Item[] options, double qty) {}

    /** The cheapest known way to get an item, with everything it involves. Gathered items have recipe == null. */
    public static final class Node {
        /** Items made along the way (the item itself included) and each one's processing time in ticks. */
        final Map<Item, Double> steps;
        /** Gathered ingredients and how many of each are needed. */
        final Map<Item, Double> raw;
        final Map<ResourceLocation, Double> stations;
        final Map<Item, Double> tools;
        final int depth;
        final ResourceLocation recipe;
        final double cost;

        Node(Map<Item, Double> steps, Map<Item, Double> raw, Map<ResourceLocation, Double> stations, Map<Item, Double> tools,
             int depth, ResourceLocation recipe, double cost) {
            this.steps = steps;
            this.raw = raw;
            this.stations = stations;
            this.tools = tools;
            this.depth = depth;
            this.recipe = recipe;
            this.cost = cost;
        }

        Set<Item> allItems() {
            Set<Item> s = Collections.newSetFromMap(new IdentityHashMap<>());
            s.addAll(steps.keySet());
            s.addAll(raw.keySet());
            return s;
        }

        double timeTicks() {
            double t = 0;
            for (double d : steps.values()) t += d;
            return t;
        }
    }

    private double amountFactor(double q) {
        return Math.max(1, 1 + w.amountExtra * (q - 1));
    }

    private Node node(Map<Item, Double> steps, Map<Item, Double> raw, Map<ResourceLocation, Double> stations, Map<Item, Double> tools,
                      int depth, ResourceLocation recipe) {
        double time = 0;
        for (double d : steps.values()) time += d;
        double cost = w.step * steps.size() + w.depth * depth + w.step * w.timeStepsPerDay * time / DAY;
        for (double d : stations.values()) cost += d;
        for (double d : tools.values()) cost += d;
        for (var e : raw.entrySet()) cost += obtain.cost(e.getKey()) * amountFactor(e.getValue());
        return new Node(steps, raw, stations, tools, depth, recipe, cost);
    }

    private Node rawNode(Item item) {
        Map<Item, Double> raw = new IdentityHashMap<>();
        raw.put(item, 1.0);
        return node(Collections.emptyMap(), raw, Collections.emptyMap(), Collections.emptyMap(), 0, null);
    }

    // ------------------------------------------------------------------ public entry

    public Map<Item, FoodValue> computeAll() {
        long start = System.currentTimeMillis();
        deadline = start + Math.max(1, cfg.scanTimeLimitSeconds) * 1000L;
        obtain = new ObtainCosts(server, cfg.obtain);
        readRecipes();
        Set<Item> madeItems = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Way way : ways) madeItems.add(way.output);
        obtain.compute(madeItems::contains);
        addServings();
        addExtraRecipes();
        index();
        mapStations();

        // pass 1: stations and tools at their flat use cost; pass 2: priced from their own trees
        solve();
        priceStationsAndTools();
        priced = true;
        best.clear();
        fixed.clear();
        provisional.clear();
        solve();

        Map<Item, Raw> raws = new LinkedHashMap<>();
        for (Item item : BuiltInRegistries.ITEM) {
            FoodProperties food = foodOf(item);
            if (food == null) continue;
            try {
                raws.put(item, rawScore(item, food));
            } catch (Throwable t) {
                SolRhubarb.LOGGER.warn("Complexity: skipped {} ({})", BuiltInRegistries.ITEM.getKey(item), t.toString());
            }
        }

        // food part scaled so it is about foodShare of the typical total
        double share = Math.max(0, Math.min(0.95, cfg.weights.foodShare));
        double medE = median(raws.values().stream().mapToDouble(r -> r.process).toArray());
        double medF = median(raws.values().stream().mapToDouble(r -> r.n0 + r.s0 + Math.max(0, r.e0)).toArray());
        double foodK = share <= 0 || medF <= 1e-9 ? 0 : share / (1 - share) * medE / medF;
        for (Raw r : raws.values()) r.scaleFood(foodK);

        CuisineConfig.Scale sc = cfg.scale;
        Item anchor = BuiltInRegistries.ITEM.get(ResourceLocation.tryParse(sc.anchorItem));
        double[] sorted = raws.values().stream().mapToDouble(r -> r.total).sorted().toArray();
        Raw anchorEntry = anchor == null ? null : raws.get(anchor);
        double anchorRaw = anchorEntry != null ? anchorEntry.total : (sorted.length > 0 ? sorted[0] : 1);
        if (anchorRaw <= 1e-9) anchorRaw = 1;
        double topRaw = sorted.length == 0 ? anchorRaw + 1 : percentile(sorted, sc.topPercentile);
        if (topRaw <= anchorRaw + 1e-6) topRaw = anchorRaw + 1;
        double k = sc.pinTop ? (sc.topValue - sc.anchorValue) / (topRaw - anchorRaw) : sc.anchorValue / anchorRaw;

        List<Map.Entry<ItemMatcher, Double>> overrides = new ArrayList<>();
        for (var e : cfg.overrides.entrySet()) overrides.add(Map.entry(ItemMatcher.of(e.getKey()), e.getValue()));
        List<Map.Entry<ItemMatcher, CuisineConfig.Bonus>> ingBonus = bonusList(cfg.ingredientBonuses);
        List<Map.Entry<ItemMatcher, CuisineConfig.Bonus>> foodBonus = bonusList(cfg.foodBonuses);

        Map<Item, FoodValue> out = new IdentityHashMap<>();
        for (var e : raws.entrySet()) {
            Item item = e.getKey();
            Raw r = e.getValue();
            double base = sc.pinTop ? sc.anchorValue + (r.total - anchorRaw) * k : r.total * k;
            double flat = 0, mult = 1;
            List<String> notes = new ArrayList<>();
            Set<Item> tree = r.node.allItems();
            for (var b : ingBonus) {
                Item hit = null;
                for (Item t : tree) {
                    if (t != item && b.getKey().matches(t)) {
                        hit = t;
                        break;
                    }
                }
                if (hit != null) {
                    flat += b.getValue().flat;
                    mult *= b.getValue().multiplier;
                    notes.add(b.getKey() + " (" + BuiltInRegistries.ITEM.getKey(hit) + ")" + bonusText(b.getValue()));
                }
            }
            for (var b : foodBonus) {
                if (b.getKey().matches(item)) {
                    flat += b.getValue().flat;
                    mult *= b.getValue().multiplier;
                    notes.add("food " + b.getKey() + bonusText(b.getValue()));
                }
            }
            Rarity rarity = new ItemStack(item).getRarity();
            if (rarity != Rarity.COMMON) {
                Double rb = cfg.rarityBonus.get(rarity.getSerializedName().toLowerCase(Locale.ROOT));
                if (rb != null && rb != 0) {
                    flat += rb;
                    notes.add("rarity " + rarity.getSerializedName() + " +" + fmt(rb));
                }
            }
            double value = (base + flat) * mult;
            value = Math.max(sc.minValue, Math.min(sc.maxValue, value));
            String override = null;
            for (var o : overrides) {
                if (o.getKey().matches(item)) {
                    value = o.getValue();
                    override = o.getKey().toString();
                    break;
                }
            }
            double scaleF = Math.pow(10, sc.decimals);
            value = Math.round(value * scaleF) / scaleF;
            out.put(item, new FoodValue((float) value, r.total, base, flat, mult, r, notes, override));
        }
        writeStationReport();
        SolRhubarb.LOGGER.info("Complexity: {} foods from {} recipes ({} ways, {} unreadable, {} extra) in {} ms (anchor {}, food part x{})",
                out.size(), recipes.getRecipes().size(), ways.size(), unreadable, extras, System.currentTimeMillis() - start, fmt(anchorRaw), fmt(foodK));
        if (timedOut) SolRhubarb.LOGGER.warn("Complexity: hit the {} s scan limit; some foods use a more expensive recipe than the cheapest. Raise scanTimeLimitSeconds if this keeps happening.", cfg.scanTimeLimitSeconds);
        return out;
    }

    /** Explains how an item (food or not) is obtained, for /rhubarb explain. */
    public String obtainOf(Item item) {
        return obtain == null ? "" : obtain.describe(item);
    }

    private static String bonusText(CuisineConfig.Bonus b) {
        String s = "";
        if (b.flat != 0) s += " +" + fmt(b.flat);
        if (b.multiplier != 1) s += " x" + fmt(b.multiplier);
        return s;
    }

    private static List<Map.Entry<ItemMatcher, CuisineConfig.Bonus>> bonusList(List<CuisineConfig.Bonus> list) {
        List<Map.Entry<ItemMatcher, CuisineConfig.Bonus>> out = new ArrayList<>();
        for (CuisineConfig.Bonus b : list) if (b != null && b.match != null) out.add(Map.entry(ItemMatcher.of(b.match), b));
        return out;
    }

    private static double percentile(double[] sorted, double p) {
        p = Math.max(0, Math.min(100, p));
        double idx = p / 100.0 * (sorted.length - 1);
        int lo = (int) Math.floor(idx), hi = (int) Math.ceil(idx);
        return sorted[lo] + (sorted[hi] - sorted[lo]) * (idx - lo);
    }

    private static double median(double[] v) {
        if (v.length == 0) return 0;
        Arrays.sort(v);
        return percentile(v, 50);
    }

    static String fmt(double d) {
        return String.format(Locale.ROOT, "%.2f", d);
    }

    // ------------------------------------------------------------------ food part

    /** Food properties of an item's default stack; cake counts as one slice. */
    public static FoodProperties foodOf(Item item) {
        if (item == Items.CAKE) return new FoodProperties.Builder().nutrition(2).saturationModifier(0.1f).build();
        try {
            ItemStack stack = new ItemStack(item);
            FoodProperties f = stack.getFoodProperties(null);
            return f != null ? f : stack.get(DataComponents.FOOD);
        } catch (Throwable t) {
            return new ItemStack(item).get(DataComponents.FOOD);
        }
    }

    public static final class Raw {
        public final Node node;
        public final double process;
        final double n0, s0, e0;
        public double nutrition, saturation, effects, total;
        public final String obtained;

        Raw(Node node, double nutrition, double saturation, double effects, String obtained) {
            this.node = node;
            this.process = node.cost;
            this.n0 = nutrition;
            this.s0 = saturation;
            this.e0 = effects;
            this.obtained = obtained;
            scaleFood(1);
        }

        void scaleFood(double k) {
            nutrition = n0 * k;
            saturation = s0 * k;
            effects = e0 * k;
            total = Math.max(0.01, process + nutrition + saturation + effects);
        }

        public int steps() { return node.steps.size(); }
        public int depth() { return node.depth; }
        public int ingredients() { return node.raw.size(); }
        public double minutes() { return node.timeTicks() / 1200.0; }
        public Map<ResourceLocation, Double> stations() { return node.stations; }
        public Map<Item, Double> tools() { return node.tools; }
        public Map<Item, Double> rawItems() { return node.raw; }
        public ResourceLocation recipe() { return node.recipe; }
    }

    private Raw rawScore(Item item, FoodProperties food) {
        Node node = best.get(item);
        if (node == null) node = rawNode(item);
        double effects = 0;
        for (FoodProperties.PossibleEffect pe : food.effects()) {
            MobEffectInstance inst = pe.effect();
            if (inst == null) continue;
            double weight = switch (inst.getEffect().value().getCategory()) {
                case BENEFICIAL -> w.beneficialEffect;
                case NEUTRAL -> w.neutralEffect;
                case HARMFUL -> w.harmfulEffect;
            };
            double minutes = inst.isInfiniteDuration() ? w.effectMinutesCap : Math.min(w.effectMinutesCap, inst.getDuration() / 1200.0);
            minutes = Math.max(minutes, 0.1);
            effects += (inst.getAmplifier() + 1) * minutes * pe.probability() * weight;
        }
        String obtained = node.recipe == null ? obtain.describe(item) : "";
        return new Raw(node, food.nutrition() * w.nutrition, food.saturation() * w.saturation, effects, obtained);
    }

    // ------------------------------------------------------------------ reading recipes

    private void readRecipes() {
        for (RecipeHolder<?> holder : recipes.getRecipes()) {
            Recipe<?> recipe = holder.value();
            ResourceLocation type = BuiltInRegistries.RECIPE_TYPE.getKey(recipe.getType());
            if (type != null && ignoredTypes.contains(type.toString())) continue;
            if (isIgnoredId(holder.id())) continue;
            try {
                Way way = read(holder, type);
                if (way != null) ways.add(way);
            } catch (Throwable t) {
                unreadable++;
            }
        }
        // unpacking a storage block or crate (1 crate -> 9 apples) is not a way to make the food
        Map<Item, List<Way>> byOut = new IdentityHashMap<>();
        for (Way way : ways) byOut.computeIfAbsent(way.output, x -> new ArrayList<>()).add(way);
        ways.removeIf(way -> isUnpacking(way, byOut));
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private JsonElement encode(Recipe<?> recipe) {
        try {
            RecipeSerializer s = recipe.getSerializer();
            MapCodec codec = s.codec();
            return (JsonElement) codec.codec().encodeStart(ops, recipe).result().orElse(null);
        } catch (Throwable t) {
            return null;
        }
    }

    private Way read(RecipeHolder<?> holder, ResourceLocation type) {
        Recipe<?> recipe = holder.value();
        JsonElement json = encode(recipe);
        List<JsonScan.Ref> refs = json == null ? List.of() : JsonScan.refs(json);
        String dbg = System.getProperty("solrhubarb.debugRecipe");
        if (dbg != null && holder.id().toString().contains(dbg)) SolRhubarb.LOGGER.info("DEBUG {}: json={} refs={}", holder.id(), json, refs);

        Item out = null;
        double outCount = 1;
        try {
            ItemStack res = recipe.getResultItem(access);
            if (res != null && !res.isEmpty()) {
                out = res.getItem();
                outCount = res.getCount();
            }
        } catch (Throwable ignored) {
        }
        if (out == null) {
            for (JsonScan.Ref r : refs) {
                if (!r.result()) continue;
                Item i = r.item();
                if (i != null) {
                    out = i;
                    outCount = Math.max(r.quantity(), 0.001);
                    break;
                }
            }
        }
        if (out == null) return null;

        List<Slot> slots = new ArrayList<>();
        Set<Item> tools = new LinkedHashSet<>();
        Ingredient extraTool = toolOf(recipe);
        if (extraTool != null && !extraTool.isEmpty() && extraTool.getItems().length > 0) tools.add(extraTool.getItems()[0].getItem());

        List<Ingredient> ings;
        try {
            ings = recipe.getIngredients();
        } catch (Throwable t) {
            ings = List.of();
        }
        Map<Ingredient, Integer> counts = new IdentityHashMap<>();
        List<Ingredient> order = new ArrayList<>();
        for (Ingredient ing : ings) {
            if (ing == null || ing.isEmpty()) continue;
            if (counts.merge(ing, 1, Integer::sum) == 1) order.add(ing);
        }
        int outRarity = new ItemStack(out).getRarity().ordinal();
        for (Ingredient ing : order) {
            ItemStack[] opts = ing.getItems();
            if (opts.length == 0) return null;
            if (isKeptTool(opts[0])) {
                tools.add(opts[0].getItem());
                continue;
            }
            Slot slot = slot(opts, counts.get(ing), out, outRarity);
            if (slot == null) return null;
            slots.add(slot);
        }
        boolean fromApi = !order.isEmpty();
        Set<Item> jsonSeen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (JsonScan.Ref r : refs) {
            if (r.result()) continue;
            if (r.tool()) {
                Item t = r.kind() == JsonScan.Kind.TAG ? firstOfTag(r.id()) : r.item();
                if (t != null) tools.add(t);
                continue;
            }
            if (r.kind() == JsonScan.Kind.FLUID || r.kind() == JsonScan.Kind.FLUID_TAG) {
                Item b = r.item();
                if (b != null && b != out) slots.add(new Slot(new Item[]{b}, r.quantity()));
            } else if (!fromApi) {
                // the Java API listed nothing (custom recipe class): use the items named in the JSON
                ItemStack[] opts;
                if (r.kind() == JsonScan.Kind.TAG) {
                    List<ItemStack> l = new ArrayList<>();
                    for (var h : BuiltInRegistries.ITEM.getTagOrEmpty(TagKey.create(Registries.ITEM, r.id()))) l.add(new ItemStack(h.value()));
                    opts = l.toArray(new ItemStack[0]);
                } else {
                    Item i = r.item();
                    opts = i == null ? new ItemStack[0] : new ItemStack[]{new ItemStack(i)};
                }
                if (opts.length == 0) return null;
                if (opts.length == 1 && !jsonSeen.add(opts[0].getItem())) continue;
                Slot slot = slot(opts, Math.max(1, r.quantity()), out, outRarity);
                if (slot == null) return null;
                slots.add(slot);
            }
        }
        if (slots.isEmpty()) return null;
        // recycling gear (smelting a sword into nuggets) is not a way to make anything; a shovel in a cooking pot's recipe is fine
        if (slots.stream().allMatch(sl -> Arrays.stream(sl.options()).allMatch(i -> new ItemStack(i).isDamageableItem()))) return null;
        double time = 0;
        if (recipe instanceof AbstractCookingRecipe c) time = c.getCookingTime();
        else time = JsonScan.timeTicks(json);
        if (time <= 0 && type != null) time = cfg.stationTimes.getOrDefault(type.toString(), 0.0);
        return new Way(out, holder.id(), type, slots, tools, time, outCount);
    }

    private Slot slot(ItemStack[] opts, double qty, Item out, int outRarity) {
        // breaking a rarer food down (crushing an enchanted golden apple for gold) is not how the result is made
        if (Arrays.stream(opts).allMatch(o -> o.has(DataComponents.FOOD) && o.getRarity().ordinal() > outRarity)) return null;
        Set<Item> picked = new LinkedHashSet<>();
        for (ItemStack o : opts) {
            if (picked.size() >= cfg.maxIngredientOptions) break;
            if (o.getItem() != out && o.getItem() != Items.AIR) picked.add(o.getItem());
        }
        if (picked.isEmpty()) return null;
        return new Slot(picked.toArray(new Item[0]), qty);
    }

    private static Item firstOfTag(ResourceLocation tag) {
        for (var h : BuiltInRegistries.ITEM.getTagOrEmpty(TagKey.create(Registries.ITEM, tag))) return h.value();
        return null;
    }

    private boolean isUnpacking(Way way, Map<Item, List<Way>> byOut) {
        if (way.slots.size() != 1 || way.outCount < 2 || way.station == null || !way.station.toString().equals("minecraft:crafting")) return false;
        Item[] opts = way.slots.get(0).options();
        if (way.outCount >= 4 && Arrays.stream(opts).allMatch(i -> i instanceof BlockItem)) return true;
        for (Item in : opts) {
            for (Way back : byOut.getOrDefault(in, List.of())) {
                for (Slot s : back.slots) for (Item o : s.options()) if (o == way.output) return true;
            }
        }
        return false;
    }

    private boolean isKeptTool(ItemStack stack) {
        try {
            if (!stack.hasCraftingRemainingItem()) return false;
            ItemStack rem = stack.getCraftingRemainingItem();
            return !rem.isEmpty() && rem.getItem() == stack.getItem();
        } catch (Throwable t) {
            return false;
        }
    }

    /** Farmer's Delight cutting board style recipes keep their tool in a separate field. */
    private Ingredient toolOf(Recipe<?> recipe) {
        Method m = toolMethods.computeIfAbsent(recipe.getClass(), c -> {
            try {
                Method mm = c.getMethod("getTool");
                return Ingredient.class.isAssignableFrom(mm.getReturnType()) ? mm : null;
            } catch (NoSuchMethodException e) {
                return null;
            }
        });
        if (m == null) return null;
        try {
            return (Ingredient) m.invoke(recipe);
        } catch (Throwable t) {
            return null;
        }
    }

    private boolean isIgnoredId(ResourceLocation id) {
        String s = id.toString();
        for (String p : ignoredRecipes) {
            if (p.equals(s)) return true;
            if (p.endsWith("*") && s.startsWith(p.substring(0, p.length() - 1))) return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ other ways

    /**
     * Foods taken from a placed block: Farmer's Delight style feasts and pies (getServingItem / getPieSliceItem),
     * and anything a block drops when that block was itself made by a recipe (My Nether's Delight plates, sauced legs).
     */
    private void addServings() {
        Set<Item> made = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Way way : ways) made.add(way.output);
        Map<Item, Set<Item>> servedFrom = new IdentityHashMap<>();
        Map<Class<?>, Method[]> cache = new HashMap<>();
        for (net.minecraft.world.level.block.Block block : BuiltInRegistries.BLOCK) {
            Item blockItem = block.asItem();
            if (blockItem == Items.AIR) continue;
            Method[] ms = cache.computeIfAbsent(block.getClass(), c -> {
                Method serving = null, slice = null;
                try {
                    serving = c.getMethod("getServingItem", net.minecraft.world.level.block.state.BlockState.class);
                } catch (NoSuchMethodException ignored) {
                }
                try {
                    slice = c.getMethod("getPieSliceItem");
                } catch (NoSuchMethodException ignored) {
                }
                return new Method[]{serving, slice};
            });
            try {
                Object o = null;
                if (ms[0] != null) o = ms[0].invoke(block, block.defaultBlockState());
                else if (ms[1] != null) o = ms[1].invoke(block);
                if (o instanceof ItemStack st && !st.isEmpty() && st.getItem() != blockItem)
                    servedFrom.computeIfAbsent(st.getItem(), k -> new LinkedHashSet<>()).add(blockItem);
            } catch (Throwable ignored) {
            }
        }
        // a made block (its placing item has a recipe) that drops other things when taken apart: plates from a roast
        Map<net.minecraft.world.level.block.Block, List<Item>> placers = new IdentityHashMap<>();
        for (Item it : BuiltInRegistries.ITEM) if (it instanceof BlockItem bi) placers.computeIfAbsent(bi.getBlock(), k -> new ArrayList<>()).add(it);
        for (var e : obtain.blockDrops.entrySet()) {
            List<Item> pl = placers.getOrDefault(e.getKey(), List.of());
            for (Item placer : pl) {
                if (!made.contains(placer)) continue;
                for (Item drop : e.getValue()) if (!pl.contains(drop)) servedFrom.computeIfAbsent(drop, k -> new LinkedHashSet<>()).add(placer);
            }
        }
        for (var e : servedFrom.entrySet()) {
            for (Item block : e.getValue()) {
                ways.add(new Way(e.getKey(), ResourceLocation.fromNamespaceAndPath("solrhubarb", "serving_from/" + BuiltInRegistries.ITEM.getKey(block).getPath()),
                        SERVING, List.of(new Slot(new Item[]{block}, 1)), Collections.emptySet(), 0, 1));
            }
        }
    }

    /** Hand-made foods with no recipe the game knows about (config extraRecipes). Entries naming missing items are skipped. */
    private void addExtraRecipes() {
        int n = 0;
        for (CuisineConfig.ExtraRecipe x : cfg.extraRecipes) {
            if (x == null || x.output == null) continue;
            Item out = item(x.output);
            if (out == null) continue;
            List<Slot> slots = new ArrayList<>();
            boolean ok = true;
            for (String s : x.ingredients) {
                double qty = 1;
                String id = s.trim();
                int sp = id.indexOf("x ");
                if (sp > 0 && id.substring(0, sp).matches("[0-9.]+")) {
                    qty = Double.parseDouble(id.substring(0, sp));
                    id = id.substring(sp + 2).trim();
                }
                Item[] opts;
                if (id.startsWith("#")) {
                    List<Item> l = new ArrayList<>();
                    ResourceLocation rl = ResourceLocation.tryParse(id.substring(1));
                    if (rl != null) for (var h : BuiltInRegistries.ITEM.getTagOrEmpty(TagKey.create(Registries.ITEM, rl))) l.add(h.value());
                    opts = l.stream().limit(cfg.maxIngredientOptions).toArray(Item[]::new);
                } else {
                    Item i = item(id);
                    opts = i == null ? new Item[0] : new Item[]{i};
                }
                if (opts.length == 0) {
                    ok = false;
                    break;
                }
                slots.add(new Slot(opts, qty));
            }
            if (!ok || slots.isEmpty()) continue;
            Set<Item> tools = new LinkedHashSet<>();
            for (String t : x.tools) {
                Item ti = t.startsWith("#") ? firstOfTag(ResourceLocation.tryParse(t.substring(1))) : item(t);
                if (ti != null) tools.add(ti);
            }
            ResourceLocation station = x.station == null || x.station.isEmpty() ? ResourceLocation.fromNamespaceAndPath("solrhubarb", "by_hand")
                    : ResourceLocation.tryParse(x.station);
            ways.add(new Way(out, ResourceLocation.fromNamespaceAndPath("solrhubarb", "extra/" + BuiltInRegistries.ITEM.getKey(out).getPath()),
                    station, slots, tools, x.timeTicks, x.outputCount));
            n++;
        }
        extras = n;
    }

    private static Item item(String id) {
        ResourceLocation rl = ResourceLocation.tryParse(id.trim());
        if (rl == null || !BuiltInRegistries.ITEM.containsKey(rl)) return null;
        Item i = BuiltInRegistries.ITEM.get(rl);
        return i == Items.AIR ? null : i;
    }

    private void index() {
        for (Way way : ways) {
            producedBy.computeIfAbsent(way.output, k -> new ArrayList<>()).add(way);
            for (Slot s : way.slots) for (Item it : s.options()) usedBy.computeIfAbsent(it, k -> new ArrayList<>()).add(way);
        }
    }

    // ------------------------------------------------------------------ stations and tools

    /** Which block each recipe type needs: config stationItems first, else guessed from the type's name (cooking -> cooking_pot). */
    private void mapStations() {
        Set<ResourceLocation> types = new HashSet<>();
        for (Way way : ways) if (way.station != null) types.add(way.station);
        for (ResourceLocation t : types) {
            String conf = cfg.stationItems.get(t.toString());
            Item it = null;
            if (conf != null) it = conf.isEmpty() ? null : item(conf);
            else it = guessStation(t);
            if (it != null) stationItems.put(t, it);
        }
    }

    private static Item guessStation(ResourceLocation type) {
        if (BuiltInRegistries.ITEM.containsKey(type)) return BuiltInRegistries.ITEM.get(type);
        String ns = type.getNamespace();
        List<String> stems = new ArrayList<>();
        for (String tok : type.getPath().split("[/_]")) {
            String s = tok;
            for (String suf : new String[]{"ing", "ion", "s"}) if (s.endsWith(suf) && s.length() - suf.length() >= 3) s = s.substring(0, s.length() - suf.length());
            if (s.length() >= 3) stems.add(s);
        }
        Item bestItem = null;
        int bestScore = Integer.MAX_VALUE;
        for (var e : BuiltInRegistries.ITEM.entrySet()) {
            ResourceLocation id = e.getKey().location();
            if (!id.getNamespace().equals(ns) || !(e.getValue() instanceof BlockItem)) continue;
            String p = id.getPath();
            for (String s : stems) {
                if (!p.contains(s)) continue;
                int score = p.length() + (p.startsWith(s) ? 0 : 10);
                if (score < bestScore) {
                    bestScore = score;
                    bestItem = e.getValue();
                }
            }
        }
        return bestItem;
    }

    private double stationPrice(ResourceLocation station) {
        if (station == null) return 0;
        if (station.equals(SERVING)) return w.servingUse;
        if (!priced) return w.stationUse;
        return stationPrices.computeIfAbsent(station, s -> w.stationUse + w.stationBuild * w.unknownStationEffort);
    }

    private double toolPrice(Item tool) {
        if (!priced) return w.toolUse;
        return toolPrices.computeIfAbsent(tool, t -> w.toolUse + w.toolBuild * w.unknownStationEffort);
    }

    private double effortOf(Item item) {
        Node n = best.get(item);
        return n != null ? n.cost : obtain.cost(item);
    }

    private void priceStationsAndTools() {
        for (var e : stationItems.entrySet()) stationPrices.put(e.getKey(), w.stationUse + w.stationBuild * effortOf(e.getValue()));
        Set<Item> tools = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Way way : ways) tools.addAll(way.tools);
        for (Item t : tools) toolPrices.put(t, w.toolUse + w.toolBuild * effortOf(t));
    }

    private void writeStationReport() {
        try {
            StringBuilder sb = new StringBuilder("recipe_type,station_item,price\n");
            Set<ResourceLocation> types = new TreeSet<>(Comparator.comparing(ResourceLocation::toString));
            for (Way way : ways) if (way.station != null) types.add(way.station);
            for (ResourceLocation t : types) {
                Item it = stationItems.get(t);
                sb.append(t).append(',').append(it == null ? "(none)" : BuiltInRegistries.ITEM.getKey(it)).append(',').append(fmt(stationPrice(t))).append('\n');
            }
            sb.append("\ntool,,price\n");
            List<Map.Entry<Item, Double>> tl = new ArrayList<>(toolPrices.entrySet());
            tl.sort(Comparator.comparing(e -> BuiltInRegistries.ITEM.getKey(e.getKey()).toString()));
            for (var e : tl) sb.append(BuiltInRegistries.ITEM.getKey(e.getKey())).append(",,").append(fmt(e.getValue())).append('\n');
            var dir = CuisineConfig.dir();
            Files.createDirectories(dir);
            Files.writeString(dir.resolve("stations.csv"), sb.toString(), StandardCharsets.UTF_8);
        } catch (Exception ignored) {
        }
    }

    // ------------------------------------------------------------------ solving

    /**
     * Cheapest way to every item. Gathered items are fixed first; then every way is tried and an item's best is
     * replaced whenever something cheaper turns up, re-trying only the ways that use that item. A way never uses
     * an option that was itself made from the way's own output, so nothing gets cheaper by going round a loop.
     */
    private void solve() {
        Set<Item> all = Collections.newSetFromMap(new IdentityHashMap<>());
        all.addAll(usedBy.keySet());
        all.addAll(producedBy.keySet());
        for (Item it : all) {
            if (!producedBy.containsKey(it) || isRaw(it)) {
                best.put(it, rawNode(it));
                fixed.add(it);
            } else if (obtain.isGathered(it)) {
                // farmed, mined, fished or dropped by mobs: a recipe only wins if it's cheaper (rotten flesh from zombies)
                best.put(it, rawNode(it));
            }
        }
        run(new ArrayDeque<>(ways));
        // loops: in rawItems order (crops before vegetables) the most basic form becomes the gathered end
        for (ItemMatcher m : rawItems) settleLeftovers(m);
        settleLeftovers(null);
    }

    private void settleLeftovers(ItemMatcher only) {
        for (Item it : BuiltInRegistries.ITEM) {
            if (timedOut) return;
            if (!producedBy.containsKey(it) || best.containsKey(it)) continue;
            if (only != null && (ItemMatcher.any(neverRaw, it) || !only.matches(it))) continue;
            best.put(it, rawNode(it));
            if (only != null) fixed.add(it);
            else provisional.add(it);
            List<Way> users = usedBy.get(it);
            if (users != null) run(new ArrayDeque<>(users));
        }
    }

    private void run(ArrayDeque<Way> queue) {
        Set<Way> queued = Collections.newSetFromMap(new IdentityHashMap<>());
        queued.addAll(queue);
        while (!queue.isEmpty()) {
            if (timedOut) return;
            Way way = queue.poll();
            queued.remove(way);
            if ((++evaluations & 4095) == 0 && System.currentTimeMillis() > deadline) {
                timedOut = true;
                return;
            }
            if (fixed.contains(way.output)) continue;
            Node n = evaluate(way);
            if (n == null) continue;
            Node cur = best.get(way.output);
            if (cur == null || provisional.remove(way.output) || n.cost < cur.cost - 1e-6) {
                best.put(way.output, n);
                List<Way> users = usedBy.get(way.output);
                if (users != null) for (Way u : users) if (queued.add(u)) queue.add(u);
            }
        }
    }

    /** Node for making way.output this way from the current best children, or null if a slot has no usable source. */
    private Node evaluate(Way way) {
        Map<Item, Double> steps = new IdentityHashMap<>();
        Map<Item, Double> raw = new IdentityHashMap<>();
        Map<ResourceLocation, Double> stations = new HashMap<>();
        Map<Item, Double> tools = new IdentityHashMap<>();
        steps.put(way.output, way.time);
        if (way.station != null) stations.put(way.station, stationPrice(way.station));
        for (Item t : way.tools) tools.put(t, toolPrice(t));
        int depth = 0;
        for (Slot slot : way.slots) {
            Node bestChild = null;
            for (Item it : slot.options()) {
                Node c = best.get(it);
                if (c == null || c.steps.containsKey(way.output)) continue;
                if (bestChild == null || c.cost < bestChild.cost) bestChild = c;
            }
            if (bestChild == null) return null;
            double f = slot.qty() / way.outCount;
            for (var e : bestChild.steps.entrySet()) steps.putIfAbsent(e.getKey(), e.getValue());
            for (var e : bestChild.raw.entrySet()) raw.merge(e.getKey(), e.getValue() * f, Double::sum);
            for (var e : bestChild.stations.entrySet()) stations.putIfAbsent(e.getKey(), e.getValue());
            for (var e : bestChild.tools.entrySet()) tools.putIfAbsent(e.getKey(), e.getValue());
            depth = Math.max(depth, bestChild.depth);
        }
        if (depth + 1 > cfg.maxDepth) return null;
        return node(steps, raw, stations, tools, depth + 1, way.id);
    }

    /**
     * Should this item count as gathered? Plain item ids in rawItems always do. Tag matches do unless the item is in
     * neverRaw, or one of its recipes is made from a different raw-tagged item (smoked eggplant from eggplant).
     */
    private boolean isRaw(Item item) {
        if (ItemMatcher.any(neverRaw, item)) return false;
        boolean tagged = false;
        for (ItemMatcher m : rawItems) {
            if (!m.matches(item)) continue;
            if (!m.toString().startsWith("#")) return true;
            tagged = true;
        }
        if (!tagged) return false;
        for (Way way : producedBy.getOrDefault(item, List.of())) {
            if (way.station != null && way.station.equals(SERVING)) continue;
            for (Slot s : way.slots) {
                for (Item o : s.options()) {
                    if (o != item && !ItemMatcher.any(neverRaw, o) && ItemMatcher.any(rawItems, o)) return false;
                }
            }
        }
        return true;
    }
}
