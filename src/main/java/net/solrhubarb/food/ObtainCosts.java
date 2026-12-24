package net.solrhubarb.food;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.tags.BiomeTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.attributes.DefaultAttributes;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.MobSpawnSettings;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.levelgen.feature.ConfiguredFeature;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import net.minecraft.world.level.storage.loot.LootTable;
import net.solrhubarb.CuisineConfig;
import net.solrhubarb.ItemMatcher;
import net.solrhubarb.SolRhubarb;

import java.io.Reader;
import java.util.*;

/**
 * How hard each item is to get without a recipe, read from the game itself:
 * block drops (farmed crops and trees vs. mined blocks, by required tool tier), mob drops (by the mob's health and
 * whether it's passive, hostile or a boss), fishing, chest loot and other gameplay loot, extra drops added by
 * global loot modifiers, and the dimension the block or mob is found in (from world generation and mob spawns).
 */
public final class ObtainCosts {
    public record Source(String kind, String from, double cost) {
        public String describe() {
            return kind + (from.isEmpty() ? "" : " " + from) + " " + ComplexityCalculator.fmt(cost);
        }
    }

    private final MinecraftServer server;
    private final CuisineConfig.Obtain c;
    private final RegistryOps<JsonElement> ops;
    private final Map<Item, Source> cheapest = new IdentityHashMap<>();
    /** Everything a block drops (by block item). Lets a food come "from" a block that was itself made (feasts, plates). */
    public final Map<Block, List<Item>> blockDrops = new IdentityHashMap<>();
    private final Map<Block, Double> blockDim = new IdentityHashMap<>();
    private final Map<EntityType<?>, Double> entityDim = new IdentityHashMap<>();
    private final List<Map.Entry<ItemMatcher, Double>> overrides = new ArrayList<>();
    private int tables, modifiers;

    public ObtainCosts(MinecraftServer server, CuisineConfig.Obtain c) {
        this.server = server;
        this.c = c;
        this.ops = RegistryOps.create(JsonOps.INSTANCE, server.registryAccess());
        for (var e : c.overrides.entrySet()) overrides.add(Map.entry(ItemMatcher.of(e.getKey()), e.getValue()));
    }

    /** Cost to get an item with no recipe; unknown sources cost obtain.unknown. */
    public double cost(Item item) {
        for (var o : overrides) if (o.getKey().matches(item)) return o.getValue();
        Source s = cheapest.get(item);
        return s == null ? c.unknown : s.cost;
    }

    public String describe(Item item) {
        for (var o : overrides) if (o.getKey().matches(item)) return "override " + o.getKey() + " " + ComplexityCalculator.fmt(o.getValue());
        Source s = cheapest.get(item);
        return s == null ? "unknown source " + ComplexityCalculator.fmt(c.unknown) : s.describe();
    }

    /** True if the cheapest source is gathering in the world (not chest loot or an unknown source). */
    /** Items nothing else explains but that a common tag calls a crop or fruit: picked by hand from a plant (grapes, hops). */
    private void farmedByTag(java.util.function.Predicate<Item> made) {
        for (String t : c.farmedTags) {
            ResourceLocation tl = ResourceLocation.tryParse(t.startsWith("#") ? t.substring(1) : t);
            if (tl == null) continue;
            for (var h : BuiltInRegistries.ITEM.getTagOrEmpty(TagKey.create(Registries.ITEM, tl))) {
                Item it = h.value();
                if (!cheapest.containsKey(it) && !made.test(it)) offer(it, new Source("farmed", "#" + tl, c.farmed));
            }
        }
    }

    public boolean isGathered(Item item) {
        Source s = cheapest.get(item);
        if (s == null) return false;
        return switch (s.kind) {
            case "farmed", "mined", "mob", "hostile mob", "boss" -> true;
            default -> false;
        };
    }

    public int known() {
        return cheapest.size();
    }

    /** made: items that some recipe produces. Blocks placed from a made item are never a gathering source. */
    public void compute(java.util.function.Predicate<Item> made) {
        long start = System.currentTimeMillis();
        try {
            dimensions();
        } catch (Throwable t) {
            SolRhubarb.LOGGER.warn("Obtain costs: could not read world generation ({})", t.toString());
        }
        Set<Block> madeBlocks = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Item it : BuiltInRegistries.ITEM) {
            if (it instanceof net.minecraft.world.item.BlockItem bi && made.test(it) && !isGrown(bi.getBlock()) && !blockDim.containsKey(bi.getBlock()))
                madeBlocks.add(bi.getBlock());
        }
        Map<ResourceKey<LootTable>, Block> blockTables = new HashMap<>();
        for (Block b : BuiltInRegistries.BLOCK) {
            try {
                blockTables.putIfAbsent(b.getLootTable(), b);
            } catch (Throwable ignored) {
            }
        }
        Map<ResourceKey<LootTable>, EntityType<?>> entityTables = new HashMap<>();
        for (EntityType<?> t : BuiltInRegistries.ENTITY_TYPE) {
            try {
                entityTables.putIfAbsent(t.getDefaultLootTable(), t);
            } catch (Throwable ignored) {
            }
        }
        var holder = server.reloadableRegistries();
        Map<ResourceLocation, List<Drop>> memo = new HashMap<>();
        for (ResourceLocation id : holder.getKeys(Registries.LOOT_TABLE)) {
            ResourceKey<LootTable> key = ResourceKey.create(Registries.LOOT_TABLE, id);
            List<Drop> drops = drops(id, memo, 0);
            if (drops.isEmpty()) continue;
            tables++;
            Block block = blockTables.get(key);
            EntityType<?> entity = entityTables.get(key);
            if (entity == null && id.getPath().startsWith("entities/")) entity = entityByPath(id);
            if (block != null) {
                for (Drop d : drops) {
                    blockDrops.computeIfAbsent(block, k -> new ArrayList<>()).add(d.item);
                    if (!madeBlocks.contains(block)) offer(d.item, blockSource(block, d.chance));
                }
            } else if (entity != null) {
                for (Drop d : drops) offer(d.item, entitySource(entity, d.chance));
            } else {
                Source base = tableSource(id);
                for (Drop d : drops) offer(d.item, new Source(base.kind, base.from, base.cost * rare(d.chance)));
            }
        }
        try {
            lootModifiers(entityTables, blockTables);
        } catch (Throwable t) {
            SolRhubarb.LOGGER.warn("Obtain costs: could not read loot modifiers ({})", t.toString());
        }
        farmedByTag(made);
        SolRhubarb.LOGGER.info("Obtain costs: {} items from {} loot tables and {} loot modifiers in {} ms",
                cheapest.size(), tables, modifiers, System.currentTimeMillis() - start);
    }

    // ------------------------------------------------------------------ sources

    private void offer(Item item, Source s) {
        if (item == null || item == Items.AIR || s == null) return;
        Source cur = cheapest.get(item);
        if (cur == null || s.cost < cur.cost) cheapest.put(item, s);
    }

    private Source blockSource(Block b, double chance) {
        String id = BuiltInRegistries.BLOCK.getKey(b).toString();
        double dim = blockDim.getOrDefault(b, 1.0);
        if (isGrown(b)) return new Source("farmed", id + dimName(dim), c.farmed * dim);
        double tier = 1;
        var state = b.defaultBlockState();
        for (var e : c.toolTierMultiplier.entrySet()) {
            ResourceLocation rl = ResourceLocation.tryParse(e.getKey().startsWith("#") ? e.getKey().substring(1) : e.getKey());
            if (rl != null && state.is(TagKey.create(Registries.BLOCK, rl))) tier = Math.max(tier, e.getValue());
        }
        double base = blockDim.containsKey(b) ? c.mined : c.wild;
        // ore drops are rolled every time the block is mined; rare block drops (flint from gravel) cost a little more
        return new Source("mined", id + dimName(dim), base * tier * dim * Math.sqrt(rare(chance)));
    }

    private static boolean isGrown(Block b) {
        return b instanceof CropBlock || b instanceof StemBlock || b instanceof AttachedStemBlock || b instanceof SweetBerryBushBlock
                || b instanceof CocoaBlock || b instanceof NetherWartBlock || b instanceof CaveVinesBlock || b instanceof CaveVinesPlantBlock
                || b instanceof SugarCaneBlock || b instanceof CactusBlock || b instanceof BambooStalkBlock || b instanceof KelpBlock
                || b instanceof KelpPlantBlock || b instanceof ChorusPlantBlock || b instanceof ChorusFlowerBlock || b instanceof LeavesBlock
                || b instanceof SaplingBlock || b instanceof BonemealableBlock || b instanceof BushBlock || b instanceof MushroomBlock
                || b instanceof HugeMushroomBlock || b instanceof VineBlock || b instanceof GrowingPlantBlock;
    }

    private Source entitySource(EntityType<?> type, double chance) {
        String id = BuiltInRegistries.ENTITY_TYPE.getKey(type).toString();
        double health = 20;
        try {
            if (DefaultAttributes.hasSupplier(type)) {
                @SuppressWarnings("unchecked")
                var sup = DefaultAttributes.getSupplier((EntityType<? extends net.minecraft.world.entity.LivingEntity>) type);
                health = sup.getBaseValue(Attributes.MAX_HEALTH);
            }
        } catch (Throwable ignored) {
        }
        double dim = entityDim.getOrDefault(type, 1.0);
        boolean boss = health >= c.bossHealth || type.is(TagKey.create(Registries.ENTITY_TYPE, ResourceLocation.parse("c:bosses")));
        String kind;
        double base;
        if (boss) {
            kind = "boss";
            base = c.boss;
        } else if (type.getCategory() == MobCategory.MONSTER) {
            kind = "hostile mob";
            base = c.hostileMob + c.hostilePerHealth * health;
        } else {
            kind = "mob";
            base = c.passiveMob;
        }
        return new Source(kind, id + dimName(dim), base * dim * rare(chance));
    }

    private Source tableSource(ResourceLocation id) {
        String p = id.getPath();
        if (p.contains("fishing")) return new Source("fishing", id.toString(), c.fishing);
        if (p.startsWith("chests/") || p.contains("/chests/") || p.startsWith("archaeology/") || p.contains("spawner") || p.contains("dispenser"))
            return new Source("chest loot", id.toString(), c.chestLoot);
        if (p.startsWith("gameplay/")) return new Source("gameplay", id.toString(), c.gameplay * (p.contains("piglin") ? c.nether : 1));
        return new Source("loot", id.toString(), c.chestLoot);
    }

    /** Rare drops cost more, gently: x(1 + rareDropWeight x log2(1 / chance)). */
    private double rare(double chance) {
        chance = Math.max(1e-4, Math.min(1, chance));
        return 1 + c.rareDropWeight * (Math.log(1 / chance) / Math.log(2));
    }

    private String dimName(double mult) {
        if (mult == 1) return "";
        if (mult == c.nether) return " (Nether)";
        if (mult == c.end) return " (End)";
        return " (other dimension)";
    }

    private static EntityType<?> entityByPath(ResourceLocation table) {
        // entities/sheep/white -> sheep
        String[] parts = table.getPath().split("/");
        if (parts.length < 2) return null;
        ResourceLocation rl = ResourceLocation.fromNamespaceAndPath(table.getNamespace(), parts[1]);
        return BuiltInRegistries.ENTITY_TYPE.containsKey(rl) ? BuiltInRegistries.ENTITY_TYPE.get(rl) : null;
    }

    // ------------------------------------------------------------------ loot table reading

    private record Drop(Item item, double chance) {}

    private List<Drop> drops(ResourceLocation id, Map<ResourceLocation, List<Drop>> memo, int depth) {
        List<Drop> cached = memo.get(id);
        if (cached != null) return cached;
        memo.put(id, List.of());
        if (depth > 6) return List.of();
        List<Drop> out = new ArrayList<>();
        try {
            LootTable table = server.reloadableRegistries().getLootTable(ResourceKey.create(Registries.LOOT_TABLE, id));
            JsonElement json = LootTable.DIRECT_CODEC.encodeStart(ops, table).result().orElse(null);
            if (json != null && json.isJsonObject()) {
                for (JsonElement pool : JsonScan.arr(json.getAsJsonObject(), "pools")) {
                    if (!pool.isJsonObject()) continue;
                    JsonObject po = pool.getAsJsonObject();
                    double poolChance = chance(po);
                    var entries = JsonScan.arr(po, "entries");
                    double total = 0;
                    for (JsonElement en : entries) if (en.isJsonObject()) total += JsonScan.num(en.getAsJsonObject(), "weight", 1);
                    for (JsonElement en : entries) {
                        if (!en.isJsonObject()) continue;
                        JsonObject eo = en.getAsJsonObject();
                        double share = total > 0 ? JsonScan.num(eo, "weight", 1) / total : 1;
                        entry(eo, poolChance * share, out, memo, depth);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        memo.put(id, out);
        return out;
    }

    private void entry(JsonObject eo, double chance, List<Drop> out, Map<ResourceLocation, List<Drop>> memo, int depth) {
        chance *= chance(eo);
        String type = JsonScan.str(eo, "type");
        if (type == null) type = "minecraft:item";
        String name = JsonScan.str(eo, "name");
        switch (type) {
            case "minecraft:item" -> {
                if (name == null) return;
                ResourceLocation rl = ResourceLocation.tryParse(name);
                if (rl != null && BuiltInRegistries.ITEM.containsKey(rl)) out.add(new Drop(BuiltInRegistries.ITEM.get(rl), chance));
            }
            case "minecraft:tag" -> {
                if (name == null) return;
                ResourceLocation rl = ResourceLocation.tryParse(name);
                if (rl == null) return;
                List<Item> items = new ArrayList<>();
                for (var h : BuiltInRegistries.ITEM.getTagOrEmpty(TagKey.create(Registries.ITEM, rl))) items.add(h.value());
                for (Item i : items) out.add(new Drop(i, chance / Math.max(1, items.size())));
            }
            case "minecraft:loot_table" -> {
                JsonElement v = eo.get("value");
                if (v != null && v.isJsonPrimitive()) {
                    ResourceLocation rl = ResourceLocation.tryParse(v.getAsString());
                    if (rl != null) for (Drop d : drops(rl, memo, depth + 1)) out.add(new Drop(d.item, d.chance * chance));
                }
            }
            default -> {
                // alternatives / group / sequence and modded composites
                for (JsonElement ch : JsonScan.arr(eo, "children")) if (ch.isJsonObject()) entry(ch.getAsJsonObject(), chance, out, memo, depth);
            }
        }
    }

    /** Product of random_chance style conditions on a pool or entry. */
    private static double chance(JsonObject o) {
        double p = 1;
        for (JsonElement cond : JsonScan.arr(o, "conditions")) {
            if (!cond.isJsonObject()) continue;
            JsonObject co = cond.getAsJsonObject();
            String t = JsonScan.str(co, "condition");
            if (t == null) continue;
            if (t.contains("random_chance")) {
                JsonElement ch = co.get("chance");
                double v = 1;
                if (ch != null && ch.isJsonPrimitive()) v = ch.getAsDouble();
                else if (ch != null && ch.isJsonObject()) v = JsonScan.num(ch.getAsJsonObject(), "value", JsonScan.num(ch.getAsJsonObject(), "base", 1));
                if (co.has("unenchanted_chance")) v = JsonScan.num(co, "unenchanted_chance", v);
                p *= Math.max(0, Math.min(1, v));
            } else if (t.contains("table_bonus")) {
                var arr = JsonScan.arr(co, "chances");
                if (!arr.isEmpty()) p *= arr.get(0).getAsDouble();
            }
        }
        return p;
    }

    // ------------------------------------------------------------------ global loot modifiers

    private void lootModifiers(Map<ResourceKey<LootTable>, EntityType<?>> entityTables, Map<ResourceKey<LootTable>, Block> blockTables) throws Exception {
        var rm = server.getResourceManager();
        Set<ResourceLocation> active = new HashSet<>();
        for (var res : rm.getResourceStack(ResourceLocation.fromNamespaceAndPath("neoforge", "loot_modifiers/global_loot_modifiers.json"))) {
            try (Reader r = res.openAsReader()) {
                JsonObject o = JsonParser.parseReader(r).getAsJsonObject();
                if (o.has("replace") && o.get("replace").getAsBoolean()) active.clear();
                for (JsonElement e : JsonScan.arr(o, "entries")) {
                    ResourceLocation rl = ResourceLocation.tryParse(e.getAsString());
                    if (rl != null) active.add(rl);
                }
            }
        }
        for (var en : rm.listResources("loot_modifiers", rl -> rl.getPath().endsWith(".json")).entrySet()) {
            ResourceLocation file = en.getKey();
            String path = file.getPath().substring("loot_modifiers/".length(), file.getPath().length() - 5);
            ResourceLocation id = ResourceLocation.fromNamespaceAndPath(file.getNamespace(), path);
            if (!active.contains(id)) continue;
            JsonObject o;
            try (Reader r = en.getValue().openAsReader()) {
                o = JsonParser.parseReader(r).getAsJsonObject();
            } catch (Exception ex) {
                continue;
            }
            modifiers++;
            List<String> tablesHit = new ArrayList<>();
            List<EntityType<?>> entities = new ArrayList<>();
            collectTargets(o.get("conditions"), tablesHit, entities);
            List<Item> added = new ArrayList<>();
            collectAdded(o, added, 0);
            if (added.isEmpty()) continue;
            double chance = 1;
            if (o.has("chance")) chance = JsonScan.num(o, "chance", 1);
            for (String t : tablesHit) {
                ResourceKey<LootTable> key = ResourceKey.create(Registries.LOOT_TABLE, ResourceLocation.parse(t));
                EntityType<?> et = entityTables.get(key);
                if (et == null) et = entityByPath(key.location());
                Block b = blockTables.get(key);
                for (Item i : added) {
                    if (et != null) offer(i, entitySource(et, chance));
                    else if (b != null) offer(i, blockSource(b, chance));
                    else {
                        Source base = tableSource(key.location());
                        offer(i, new Source(base.kind, base.from, base.cost * rare(chance)));
                    }
                }
            }
            for (EntityType<?> et : entities) for (Item i : added) offer(i, entitySource(et, chance));
        }
    }

    private void collectTargets(JsonElement e, List<String> tables, List<EntityType<?>> entities) {
        if (e == null) return;
        if (e.isJsonArray()) {
            for (JsonElement x : e.getAsJsonArray()) collectTargets(x, tables, entities);
        } else if (e.isJsonObject()) {
            for (var en : e.getAsJsonObject().entrySet()) {
                JsonElement v = en.getValue();
                String k = en.getKey();
                if (v.isJsonPrimitive() && v.getAsJsonPrimitive().isString()) {
                    String s = v.getAsString();
                    if (k.equals("loot_table_id") || k.equals("loot_table")) tables.add(s);
                    else if (k.equals("type") || k.equals("entity_type") || k.equals("entity")) {
                        ResourceLocation rl = ResourceLocation.tryParse(s);
                        // "type" also names condition types; only real entity ids (or entity tags) count
                        if (s.startsWith("#")) {
                            ResourceLocation tl = ResourceLocation.tryParse(s.substring(1));
                            if (tl != null) for (var h : BuiltInRegistries.ENTITY_TYPE.getTagOrEmpty(TagKey.create(Registries.ENTITY_TYPE, tl))) entities.add(h.value());
                        } else if (rl != null && BuiltInRegistries.ENTITY_TYPE.containsKey(rl) && !rl.toString().equals("minecraft:item")) {
                            entities.add(BuiltInRegistries.ENTITY_TYPE.get(rl));
                        }
                    }
                } else {
                    collectTargets(v, tables, entities);
                }
            }
        }
    }

    private static final Set<String> ADD_KEYS = Set.of("item", "addition", "result", "results", "drop", "drops", "replacement", "add", "id",
            "items", "bonus_item", "bonusitem", "output", "loot", "stack");

    private void collectAdded(JsonElement e, List<Item> out, int depth) {
        if (e == null || depth > 6) return;
        if (e.isJsonArray()) {
            for (JsonElement x : e.getAsJsonArray()) collectAdded(x, out, depth + 1);
        } else if (e.isJsonObject()) {
            for (var en : e.getAsJsonObject().entrySet()) {
                String k = en.getKey().toLowerCase(Locale.ROOT);
                if (k.equals("conditions") || k.equals("type")) continue;
                JsonElement v = en.getValue();
                if (ADD_KEYS.contains(k) && v.isJsonPrimitive()) {
                    ResourceLocation rl = ResourceLocation.tryParse(v.getAsString());
                    if (rl != null && BuiltInRegistries.ITEM.containsKey(rl) && BuiltInRegistries.ITEM.get(rl) != Items.AIR)
                        out.add(BuiltInRegistries.ITEM.get(rl));
                } else {
                    collectAdded(v, out, depth + 1);
                }
            }
        }
    }

    // ------------------------------------------------------------------ dimensions

    /** Cheapest dimension multiplier per block (from world generation) and per mob (from natural spawns). */
    private void dimensions() {
        Registry<Biome> biomes = server.registryAccess().registryOrThrow(Registries.BIOME);
        Registry<PlacedFeature> placed = server.registryAccess().registryOrThrow(Registries.PLACED_FEATURE);
        Registry<ConfiguredFeature<?, ?>> configured = server.registryAccess().registryOrThrow(Registries.CONFIGURED_FEATURE);
        Map<Object, Set<Block>> featureBlocks = new IdentityHashMap<>();
        for (var entry : biomes.holders().toList()) {
            double mult = entry.is(BiomeTags.IS_NETHER) ? c.nether : entry.is(BiomeTags.IS_END) ? c.end
                    : entry.is(BiomeTags.IS_OVERWORLD) ? 1.0 : c.otherDimension;
            Biome biome = entry.value();
            for (MobCategory cat : MobCategory.values()) {
                for (MobSpawnSettings.SpawnerData sd : biome.getMobSettings().getMobs(cat).unwrap()) {
                    entityDim.merge(sd.type, mult, Math::min);
                }
            }
            for (var set : biome.getGenerationSettings().features()) {
                for (Holder<PlacedFeature> pf : set) {
                    for (Block b : blocksOf(pf.value(), featureBlocks, placed, configured, 0)) blockDim.merge(b, mult, Math::min);
                }
            }
        }
    }

    private Set<Block> blocksOf(Object feature, Map<Object, Set<Block>> memo, Registry<PlacedFeature> placed,
                                Registry<ConfiguredFeature<?, ?>> configured, int depth) {
        Set<Block> cached = memo.get(feature);
        if (cached != null) return cached;
        Set<Block> out = new HashSet<>();
        memo.put(feature, out);
        if (depth > 4) return out;
        JsonElement json = null;
        try {
            if (feature instanceof PlacedFeature pf) json = PlacedFeature.DIRECT_CODEC.encodeStart(ops, pf).result().orElse(null);
            else if (feature instanceof ConfiguredFeature<?, ?> cf) json = ConfiguredFeature.DIRECT_CODEC.encodeStart(ops, cf).result().orElse(null);
        } catch (Throwable ignored) {
        }
        List<String> refs = new ArrayList<>();
        scanBlocks(json, out, refs, 0);
        for (String r : refs) {
            ResourceLocation rl = ResourceLocation.tryParse(r);
            if (rl == null) continue;
            Object next = placed.containsKey(rl) ? placed.get(rl) : configured.containsKey(rl) ? configured.get(rl) : null;
            if (next != null && next != feature) out.addAll(blocksOf(next, memo, placed, configured, depth + 1));
        }
        return out;
    }

    private static void scanBlocks(JsonElement e, Set<Block> out, List<String> refs, int depth) {
        if (e == null || depth > 30) return;
        if (e.isJsonArray()) {
            for (JsonElement x : e.getAsJsonArray()) scanBlocks(x, out, refs, depth + 1);
        } else if (e.isJsonObject()) {
            for (var en : e.getAsJsonObject().entrySet()) {
                JsonElement v = en.getValue();
                if (v.isJsonPrimitive() && v.getAsJsonPrimitive().isString()) {
                    String s = v.getAsString();
                    if (en.getKey().equals("Name")) {
                        ResourceLocation rl = ResourceLocation.tryParse(s);
                        if (rl != null && BuiltInRegistries.BLOCK.containsKey(rl)) out.add(BuiltInRegistries.BLOCK.get(rl));
                    } else if (en.getKey().equals("feature") || en.getKey().equals("placed_feature")) {
                        refs.add(s);
                    }
                } else {
                    scanBlocks(v, out, refs, depth + 1);
                }
            }
        } else if (e.isJsonPrimitive() && e.getAsJsonPrimitive().isString() && e.getAsString().indexOf(':') > 0) {
            // lists of feature references
            refs.add(e.getAsString());
        }
    }
}
