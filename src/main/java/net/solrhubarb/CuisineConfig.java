package net.solrhubarb;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.neoforged.fml.loading.FMLPaths;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Server settings, stored in config/solrhubarb/common.json.
 * Keys starting with "_" are notes for whoever edits the file; they are ignored when loading.
 * Change the file, then run /rhubarb reload (or restart).
 */
public final class CuisineConfig {
    public static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static CuisineConfig INSTANCE = new CuisineConfig();

    public static CuisineConfig get() {
        return INSTANCE;
    }

    // ------------------------------------------------------------------ mode

    public String _serverOnly = "true: only the server needs the mod; players can join without it. No food book, lunchboxes or tooltips; players use /rhubarb commands. "
            + "false: adds the food book, lunchboxes, tooltips and the diet screen, and EVERY player then needs the mod installed. "
            + "Restart after changing. Put the same value in the clients' copy of this file.";
    public boolean serverOnly = true;

    // ------------------------------------------------------------------ tracking

    public String _tracking = "How the eaten-food list works (same model as Spice of Life Onion). "
            + "trackCount: how many meals are remembered. decay: a food's value shrinks linearly the further back in the list it is "
            + "(value x (1 - position / (trackCount + 1))); each distinct food counts once, at its most recent position. "
            + "excludedFoodsTakeSlot: foods blocked by foodFilter still push older meals down the list.";
    public int trackCount = 500;
    public boolean decay = true;
    public boolean resetOnDeath = true;
    public boolean survivalOnly = true;
    public int minFoodsToActivate = 0;
    public boolean excludedFoodsTakeSlot = true;

    public String _foodFilter = "Patterns: 'minecraft:apple', '#c:foods/candy' (tag), 'somemod:*' (whole mod), '*'. "
            + "With filterIsWhitelist=false the listed foods give no diversity; with true only listed foods do.";
    public List<String> foodFilter = new ArrayList<>();
    public boolean filterIsWhitelist = false;

    public String _onionValues = "Meals carried over from Spice of Life Onion keep counting at the value Onion gave them, until they drop off the "
            + "eaten list, so nobody's diversity or hearts change on the day of the switch. These are Onion's settings for that formula "
            + "(nutrition / standardNutrition x saturation / standardSaturation + effects; overrides win). Copied from config/solonion.json on first start.";
    public OnionValues onionValues = new OnionValues();

    public static final class OnionValues {
        public double standardNutrition = 5.0;
        public double standardSaturation = 6.0;
        public double beneficialEffect = 0.2;
        public double neutralEffect = 0.0;
        public double harmfulEffect = -0.2;
        public boolean disableCalculations = false;
        public double disabledDefault = 1.0;
        public Map<String, Double> overrides = new LinkedHashMap<>(Map.of(
                "minecraft:golden_carrot", 2.0, "minecraft:golden_apple", 4.0, "minecraft:enchanted_golden_apple", 10.0));
    }

    // ------------------------------------------------------------------ scale

    public String _configVersion = "Settings layout version. When an update changes how scores are worked out, the scoring sections "
            + "(scale, weights, obtain, stationItems) are reset to the new defaults once and the old file is kept as common.json.bak.";
    public int configVersion = CURRENT_VERSION;
    static final int CURRENT_VERSION = 2;

    public String _scale = "Final complexity is linear, not exponential: every food's total score (effort + food part, see 'weights') is "
            + "multiplied so that anchorItem lands on anchorValue, and every other food is proportional to it. The most complex food lands "
            + "wherever its effort puts it. pinTop=true instead maps the food at topPercentile (100 = the most complex) to topValue and draws "
            + "a straight line through the two points. Bonuses are added after scaling, the result is clamped to minValue..maxValue, "
            + "and overrides replace it outright.";
    public Scale scale = new Scale();

    public static final class Scale {
        public String anchorItem = "minecraft:apple";
        public double anchorValue = 0.6;
        public boolean pinTop = false;
        public double topPercentile = 100.0;
        public double topValue = 50.0;
        public double minValue = 0.1;
        public double maxValue = 1000.0;
        public int decimals = 1;
    }

    // ------------------------------------------------------------------ effort

    public String _weights = "Effort of making something = step x (distinct items made along the way, the food itself included) "
            + "+ depth x (longest chain) + step x timeStepsPerDay x (processing days; 1 day = 24000 ticks, summed over the steps) "
            + "+ every gathered ingredient's obtain cost (see 'obtain'), each extra copy adding amountExtra of it "
            + "+ for each different station used once: stationUse + stationBuild x (effort of making the station block) "
            + "+ for each kept tool (Pam's saucepan, knives): toolUse + toolBuild x (effort of making the tool). "
            + "Food part = nutrition x N + saturation x saturation points + effects, then scaled so that for a typical food it is "
            + "foodShare of the total (0.5 = effort and filling-ness count about equally). "
            + "Effects: per effect, (level) x minutes (capped at effectMinutesCap) x chance x the weight for its category.";
    public Weights weights = new Weights();

    public static final class Weights {
        public double step = 1.0;
        public double depth = 0.5;
        public double timeStepsPerDay = 5.0;
        public double amountExtra = 0.25;
        public double stationUse = 0.5;
        public double stationBuild = 0.15;
        public double toolUse = 0.25;
        public double toolBuild = 0.15;
        public double servingUse = 0.25;
        public double unknownStationEffort = 10.0;
        public double foodShare = 0.5;
        public double nutrition = 1.0;
        public double saturation = 1.0;
        public double beneficialEffect = 0.6;
        public double neutralEffect = 0.0;
        public double harmfulEffect = -0.6;
        public double effectMinutesCap = 5.0;
    }

    public String _stationItems = "Which block each recipe type is made at (recipe type -> item), used to price the station from its own recipe. "
            + "Types not listed are guessed from the name (farmersdelight:cooking -> farmersdelight:cooking_pot); config/solrhubarb/stations.csv "
            + "lists what was picked and each station's price. Map a type to \"\" for no station block.";
    public Map<String, String> stationItems = defaultStationItems();

    public String _stationTimes = "Processing time in ticks for recipe types whose recipes don't say how long they take (1 day = 24000). "
            + "Defaults are the times in the mods' own configs.";
    public Map<String, Double> stationTimes = new LinkedHashMap<>(Map.of(
            "vinery:wine_fermentation", 6000.0, "vinery:apple_mashing", 600.0, "vinery:apple_fermenting", 800.0,
            "brewery:brewing", 1200.0, "alcocraftplus:beer_brewing", 18000.0, "farm_and_charm:drying", 200.0));

    public String _obtain = "Obtain cost of things with no recipe, in effort units (one step = 1), read from loot tables, loot modifiers, "
            + "world generation and mob spawns. farmed: crops, trees, plants. wild: other blocks that don't generate in the world. "
            + "mined: blocks found in world generation, x toolTierMultiplier for the tool they need. Mobs: passiveMob; hostile = hostileMob + "
            + "hostilePerHealth x max health; mobs with bossHealth or more health (or in #c:bosses) cost boss. fishing, chestLoot (chests, "
            + "archaeology), gameplay (piglin bartering, hero gifts, sniffing). Found only in the Nether / End / another dimension: x nether / end / "
            + "otherDimension. Drops with chance p cost x(1 + rareDropWeight x log2(1/p)) (mobs, fishing, loot; blocks gently). "
            + "unknown: no source found. overrides: pattern -> cost, wins. The cheapest source of an item is used.";
    public Obtain obtain = new Obtain();

    public static final class Obtain {
        public double farmed = 1.0;
        public double wild = 1.5;
        public double mined = 1.5;
        public Map<String, Double> toolTierMultiplier = new LinkedHashMap<>(Map.of(
                "minecraft:needs_stone_tool", 1.5, "minecraft:needs_iron_tool", 3.0, "minecraft:needs_diamond_tool", 6.0));
        public double passiveMob = 1.5;
        public double hostileMob = 1.0;
        public double hostilePerHealth = 0.15;
        public double bossHealth = 150.0;
        public double boss = 40.0;
        public double fishing = 2.0;
        public double chestLoot = 8.0;
        public double gameplay = 4.0;
        public double nether = 1.5;
        public double end = 2.5;
        public double otherDimension = 2.0;
        public double rareDropWeight = 0.5;
        public double unknown = 1.5;
        public String _farmedTags = "Item tags whose members count as farmed when no loot table explains them (crops picked by hand).";
        public List<String> farmedTags = new ArrayList<>(List.of("c:crops", "c:grapes", "c:foods/fruit", "c:foods/vegetable", "c:foods/berry", "c:fruits", "c:vegetables", "c:berries"));
        public Map<String, Double> overrides = new LinkedHashMap<>(Map.of(
                "minecraft:honey_bottle", 1.5, "minecraft:honeycomb", 1.5, "minecraft:milk_bucket", 1.5));
    }

    public String _extraRecipes = "Foods made by hand in the world that no recipe list knows about (placing a block and using items on it, "
            + "mobs cooking, blocks drying). Each: output, outputCount, ingredients ('id', '#tag' or '2x id'), station (a recipe-type-like id "
            + "or a block item id, priced like other stations), tools (kept items), timeTicks. Entries whose items aren't installed are skipped.";
    public List<ExtraRecipe> extraRecipes = defaultExtraRecipes();

    public static final class ExtraRecipe {
        public String output;
        public double outputCount = 1;
        public List<String> ingredients = new ArrayList<>();
        public String station = "";
        public List<String> tools = new ArrayList<>();
        public double timeTicks = 0;
        public String note = "";

        public ExtraRecipe() {}

        ExtraRecipe(String output, double outputCount, String station, double timeTicks, String note, List<String> tools, String... ingredients) {
            this.output = output;
            this.outputCount = outputCount;
            this.station = station;
            this.timeTicks = timeTicks;
            this.note = note;
            this.tools = new ArrayList<>(tools);
            this.ingredients = new ArrayList<>(List.of(ingredients));
        }
    }

    public String _recipes = "rawItems: treated as gathered. Plain ids always; tag matches unless a recipe makes the item from a different raw-tagged item "
            + "(so smoked eggplant from eggplant still counts as cooked). neverRaw: never gathered, whatever their tags. "
            + "Foods served from a placed block (Farmer's Delight feasts, pies) count as one step at the solrhubarb:serving station. ignoredRecipeTypes / ignoredRecipes: skipped entirely "
            + "(recipe ids; 'mod:*' works for ignoredRecipes). Recipes that unpack a storage block (crate -> 9 apples) and recipes that recycle tools or armour "
            + "are skipped automatically. maxIngredientOptions: for tag ingredients, how many items are tried to find the cheapest. "
            + "maxDepth: deeper chains are cut off and treated as raw.";
    public List<String> rawItems = new ArrayList<>(List.of("#c:crops", "#c:foods/fruit", "#c:foods/berry", "#c:foods/vegetable",
            "#c:foods/raw_meat", "#c:foods/raw_fish", "#c:mushrooms", "#c:eggs", "minecraft:honey_bottle", "minecraft:milk_bucket",
            "minecraft:melon_slice", "minecraft:sugar_cane", "minecraft:cocoa_beans", "minecraft:kelp"));
    public List<String> neverRaw = new ArrayList<>(List.of("#c:foods/golden", "minecraft:golden_apple", "minecraft:golden_carrot",
            "minecraft:glistering_melon_slice"));
    public List<String> ignoredRecipeTypes = new ArrayList<>(List.of("minecraft:smithing_transform", "minecraft:smithing_trim",
            "farmersdelight:food_serving", "minecraft:crafting_special_repairitem", "minecraft:crafting_decorated_pot",
            "justenoughbreeding:breeding"));
    public List<String> ignoredRecipes = new ArrayList<>();
    public int maxIngredientOptions = 24;
    public int maxDepth = 16;
    public String _scanTimeLimitSeconds = "Longest the recipe scan may take at startup or /rhubarb reload before it stops and uses what it has. Normally well under a few seconds.";
    public int scanTimeLimitSeconds = 20;

    // ------------------------------------------------------------------ bonuses

    public String _bonuses = "Bonuses are in final complexity units (added after the scale). flat is added, multiplier multiplies (applied after all flat bonuses). "
            + "ingredientBonuses apply when the matching item appears anywhere in the food's recipe tree (each entry counts once). "
            + "foodBonuses apply to the food item itself. rarityBonus uses the item's rarity (uncommon/rare/epic).";
    public List<Bonus> ingredientBonuses = new ArrayList<>(List.of(
            new Bonus("#c:nuggets/gold", 1.0, 1.0),
            new Bonus("#c:ingots/gold", 3.0, 1.0),
            new Bonus("#c:storage_blocks/gold", 10.0, 1.0),
            new Bonus("#c:gems/diamond", 8.0, 1.0),
            new Bonus("#c:gems/emerald", 5.0, 1.0),
            new Bonus("#c:gems/amethyst", 1.5, 1.0),
            new Bonus("minecraft:glistering_melon_slice", 1.0, 1.0),
            new Bonus("minecraft:chorus_fruit", 1.5, 1.0),
            new Bonus("minecraft:dragon_breath", 6.0, 1.0),
            new Bonus("minecraft:nether_star", 15.0, 1.0),
            new Bonus("minecraft:enchanted_golden_apple", 15.0, 1.0),
            new Bonus("minecraft:ghast_tear", 3.0, 1.0),
            new Bonus("minecraft:blaze_powder", 1.5, 1.0),
            new Bonus("minecraft:phantom_membrane", 2.0, 1.0)));
    public List<Bonus> foodBonuses = new ArrayList<>(List.of(
            new Bonus("minecraft:golden_apple", 4.0, 1.0),
            new Bonus("minecraft:enchanted_golden_apple", 25.0, 1.0),
            new Bonus("minecraft:golden_carrot", 1.0, 1.0)));
    public Map<String, Double> rarityBonus = new LinkedHashMap<>(Map.of("uncommon", 1.0, "rare", 3.0, "epic", 8.0));

    public static final class Bonus {
        public String match;
        public double flat;
        public double multiplier = 1.0;

        public Bonus() {}

        public Bonus(String match, double flat, double multiplier) {
            this.match = match;
            this.flat = flat;
            this.multiplier = multiplier;
        }
    }

    public String _overrides = "Exact complexity for a food (pattern -> value). Wins over everything else. First match wins.";
    public Map<String, Double> overrides = new LinkedHashMap<>();

    // ------------------------------------------------------------------ benefits

    public String _benefits = "Rewards by total diversity. type 'attribute': id = attribute (e.g. minecraft:generic.max_health), value = amount, "
            + "operation = add_value | add_multiplied_base | add_multiplied_total (add_value entries add up). "
            + "type 'effect': id = mob effect, value = amplifier (0 = level I); the highest active amplifier wins; it lasts while the threshold is met. "
            + "benefits apply at or above their threshold; detriments apply while diversity is below theirs.";
    public List<BenefitEntry> benefits = defaultBenefits();
    public List<BenefitEntry> detriments = new ArrayList<>();
    public boolean effectParticles = false;

    public static final class BenefitEntry {
        public double threshold;
        public String type = "attribute";
        public String id = "minecraft:generic.max_health";
        public double value = 2.0;
        public String operation = "add_value";

        public BenefitEntry() {}

        public BenefitEntry(double threshold, String type, String id, double value, String operation) {
            this.threshold = threshold;
            this.type = type;
            this.id = id;
            this.value = value;
            this.operation = operation;
        }
    }

    // ------------------------------------------------------------------ defaults

    private static Map<String, String> defaultStationItems() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("minecraft:crafting", "minecraft:crafting_table");
        m.put("minecraft:smelting", "minecraft:furnace");
        m.put("minecraft:blasting", "minecraft:blast_furnace");
        m.put("minecraft:smoking", "minecraft:smoker");
        m.put("minecraft:campfire_cooking", "minecraft:campfire");
        m.put("minecraft:stonecutting", "minecraft:stonecutter");
        m.put("minecraft:smithing", "minecraft:smithing_table");
        m.put("farmersdelight:cooking", "farmersdelight:cooking_pot");
        m.put("farmersdelight:cutting", "farmersdelight:cutting_board");
        m.put("create:milling", "create:millstone");
        m.put("create:crushing", "create:crushing_wheel");
        m.put("create:pressing", "create:mechanical_press");
        m.put("create:compacting", "create:mechanical_press");
        m.put("create:mixing", "create:mechanical_mixer");
        m.put("create:filling", "create:spout");
        m.put("create:emptying", "create:item_drain");
        m.put("create:haunting", "create:encased_fan");
        m.put("create:splashing", "create:encased_fan");
        m.put("create:deploying", "create:deployer");
        m.put("create:item_application", "");
        m.put("create:cutting", "create:mechanical_saw");
        m.put("create:mechanical_crafting", "create:mechanical_crafter");
        m.put("create:sandpaper_polishing", "");
        m.put("farm_and_charm:pot_cooking", "farm_and_charm:cooking_pot");
        m.put("farm_and_charm:drying", "farm_and_charm:silo_wood");
        m.put("bakery:blank_cake_interaction", "bakery:baker_station");
        m.put("bakery:jam_cooking", "bakery:small_cooking_pot");
        m.put("brewery:brewing", "brewery:wooden_brewingstation");
        m.put("alcocraftplus:beer_brewing", "alcocraftplus:keg");
        m.put("cookscollection:baking", "cookscollection:oven");
        m.put("drinkbeer:brewing", "drinkbeer:beer_barrel");
        m.put("farmersrespite:brewing", "farmersrespite:kettle");
        m.put("culturaldelights:aging", "culturaldelights:vat");
        m.put("vinery:wine_fermentation", "vinery:fermentation_barrel");
        m.put("vinery:apple_mashing", "vinery:apple_press");
        m.put("vinery:apple_fermenting", "vinery:apple_press");
        m.put("create:sequenced_assembly", "create:deployer");
        m.put("solrhubarb:by_hand", "");
        return m;
    }

    /** Checked by hand in Beyond Horizons' mods (2026-12): foods made in the world rather than through a recipe list. */
    private static List<ExtraRecipe> defaultExtraRecipes() {
        List<ExtraRecipe> l = new ArrayList<>();
        List<String> knife = List.of("#c:tools/knife");
        // Let's Do Bakery: sponge sheet placed, jam spread, rolled up, cut with a knife into 5
        l.add(new ExtraRecipe("bakery:jam_roll", 5, "bakery:baker_station", 200, "sponge sheet + jam, rolled and cut", knife,
                "bakery:sponge_sheet", "#bakery:jams"));
        // cake dough placed, cut into cupcakes with a knife, topped with jam; the cupcake block serves 4
        for (String f : new String[]{"apple", "strawberry", "sweetberry"}) {
            l.add(new ExtraRecipe("bakery:" + f + "_cupcake", 4, "bakery:baker_station", 100, "cake dough cut into cupcakes, topped with jam", knife,
                    "bakery:cake_dough", "bakery:" + f + "_jam"));
        }
        // cake dough rolled flat with a rolling pin, cut into cookies, glazed with jam
        String[][] cookies = {{"chocolate", "chocolate"}, {"strawberry", "strawberry"}, {"sweetberry", "sweetberry"}};
        for (String[] c : cookies) {
            l.add(new ExtraRecipe("bakery:" + c[0] + "_glazed_cookie", 4, "bakery:baker_station", 100, "cake dough rolled, cut, glazed with jam",
                    List.of("bakery:rolling_pin", "#c:tools/knife"), "bakery:cake_dough", "bakery:" + c[1] + "_jam"));
        }
        // cornet shells set out on the baker's station and filled
        l.add(new ExtraRecipe("bakery:cornet", 1, "bakery:baker_station", 60, "cornet shell filled with jam", List.of(),
                "bakery:cornet_shell", "#bakery:jams"));
        // My Nether's Delight: the stuffed hoglin roast is placed and carved; snout and ham are cut from it with a knife
        l.add(new ExtraRecipe("mynethersdelight:plate_of_stuffed_hoglin_snout", 1, "solrhubarb:serving", 0, "carved from a placed roast stuffed hoglin",
                knife, "mynethersdelight:roast_stuffed_hoglin", "minecraft:bowl"));
        l.add(new ExtraRecipe("mynethersdelight:plate_of_stuffed_hoglin_ham", 1, "solrhubarb:serving", 0, "carved from a placed roast stuffed hoglin",
                knife, "mynethersdelight:roast_stuffed_hoglin", "minecraft:bowl"));
        // Alex's Mobs: a tamed mantis shrimp holding rice next to a campfire fries it
        l.add(new ExtraRecipe("alexsmobs:shrimp_fried_rice", 1, "minecraft:campfire", 200, "fried by a tamed mantis shrimp at a campfire",
                List.of(), "#alexsmobs:shrimp_rice_fryables"));
        return l;
    }

    /** Beyond Horizons' Spice of Life Onion ladder, unchanged: 28 x (+1 heart). */
    private static List<BenefitEntry> defaultBenefits() {
        double[] t = {1, 2, 3, 4, 6, 8, 10, 15, 20, 25, 30, 40, 50, 60, 70, 80, 100, 120, 140, 160,
                180, 230, 280, 330, 380, 430, 530, 630};
        List<BenefitEntry> list = new ArrayList<>();
        for (double v : t) list.add(new BenefitEntry(v, "attribute", "minecraft:generic.max_health", 2.0, "add_value"));
        return list;
    }

    // ------------------------------------------------------------------ io

    public static Path dir() {
        return FMLPaths.CONFIGDIR.get().resolve(SolRhubarb.MODID);
    }

    /** Loads (or creates) the file. Unknown/missing keys fall back to defaults; the file is rewritten so new options appear. */
    public static synchronized String load() {
        Path file = dir().resolve("common.json");
        CuisineConfig cfg = new CuisineConfig();
        String error = null;
        try {
            Files.createDirectories(file.getParent());
            if (Files.exists(file)) {
                JsonElement json = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8));
                if (json.isJsonObject()) {
                    JsonObject obj = json.getAsJsonObject();
                    // notes are always refreshed from code
                    obj.keySet().removeIf(k -> k.startsWith("_"));
                    int version = obj.has("configVersion") ? obj.get("configVersion").getAsInt() : 1;
                    if (version < CURRENT_VERSION) {
                        // scoring changed: start the scoring sections from the new defaults, keep everything else
                        for (String k : new String[]{"scale", "weights", "stationWeights", "defaultStationWeight", "toolWeights",
                                "defaultToolWeight", "stationItems", "obtain", "extraRecipes"}) obj.remove(k);
                        obj.addProperty("configVersion", CURRENT_VERSION);
                        SolRhubarb.LOGGER.info("Scoring settings reset to the version {} defaults (old file kept as common.json.bak)", CURRENT_VERSION);
                    }
                    cfg = GSON.fromJson(obj, CuisineConfig.class);
                }
            } else {
                importOnion(cfg);
            }
            cfg.sanitize();
            String out = GSON.toJson(cfg);
            if (!Files.exists(file) || !Files.readString(file, StandardCharsets.UTF_8).equals(out)) {
                if (Files.exists(file)) Files.copy(file, file.resolveSibling("common.json.bak"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                Files.writeString(file, out, StandardCharsets.UTF_8);
            }
        } catch (Exception e) {
            error = e.getMessage();
            SolRhubarb.LOGGER.error("Could not read {} – keeping previous settings", file, e);
            return error;
        }
        INSTANCE = cfg;
        return null;
    }

    /**
     * First start only: if Spice of Life Onion's config/solonion.json is still there, copy its rewards and
     * tracking settings exactly, so hearts unlock at the same thresholds the pack already used.
     */
    private static void importOnion(CuisineConfig cfg) {
        Path onion = FMLPaths.CONFIGDIR.get().resolve("solonion.json");
        if (!Files.exists(onion)) return;
        try {
            JsonObject o = JsonParser.parseString(Files.readString(onion, StandardCharsets.UTF_8)).getAsJsonObject();
            if (o.has("trackCount")) cfg.trackCount = o.get("trackCount").getAsInt();
            if (o.has("resetOnDeath")) cfg.resetOnDeath = o.get("resetOnDeath").getAsBoolean();
            if (o.has("limitProgressionToSurvival")) cfg.survivalOnly = o.get("limitProgressionToSurvival").getAsBoolean();
            if (o.has("minFoodsToActivate")) cfg.minFoodsToActivate = o.get("minFoodsToActivate").getAsInt();
            if (o.has("shouldExcludedCount")) cfg.excludedFoodsTakeSlot = o.get("shouldExcludedCount").getAsBoolean();
            if (o.has("trackedFoodDiversityDecay")) cfg.decay = o.get("trackedFoodDiversityDecay").getAsBoolean();
            OnionValues ov = cfg.onionValues;
            if (o.has("complexityStandardNutrition")) ov.standardNutrition = o.get("complexityStandardNutrition").getAsDouble();
            if (o.has("complexityStandardSaturation")) ov.standardSaturation = o.get("complexityStandardSaturation").getAsDouble();
            if (o.has("complexityBenefitEffectModifier")) ov.beneficialEffect = o.get("complexityBenefitEffectModifier").getAsDouble();
            if (o.has("complexityNeutralEffectModifier")) ov.neutralEffect = o.get("complexityNeutralEffectModifier").getAsDouble();
            if (o.has("complexityHarmEffectModifier")) ov.harmfulEffect = o.get("complexityHarmEffectModifier").getAsDouble();
            if (o.has("disableDiversityCalculations")) ov.disableCalculations = o.get("disableDiversityCalculations").getAsBoolean();
            if (o.has("disabledDefaultDiversity")) ov.disabledDefault = o.get("disabledDefaultDiversity").getAsDouble();
            if (o.has("foodDiversity")) {
                ov.overrides = new LinkedHashMap<>();
                for (JsonElement el : o.getAsJsonArray("foodDiversity")) {
                    JsonObject fd = el.getAsJsonObject();
                    net.minecraft.nbt.CompoundTag ing = net.minecraft.nbt.TagParser.parseTag(fd.get("ingredient").getAsString());
                    String item = ing.getString("item");
                    if (!item.isEmpty()) ov.overrides.put(item, fd.get("diversity").getAsDouble());
                }
            }
            if (o.has("benefits")) cfg.benefits = onionThresholds(o.getAsJsonArray("benefits"));
            if (o.has("detriments")) cfg.detriments = onionThresholds(o.getAsJsonArray("detriments"));
            SolRhubarb.LOGGER.info("Imported {} rewards and {} penalties from {}", cfg.benefits.size(), cfg.detriments.size(), onion);
        } catch (Exception e) {
            SolRhubarb.LOGGER.warn("Could not import {}, using defaults", onion, e);
        }
    }

    /** Onion stores each reward as SNBT: {key:"minecraft:generic.max_health",op:0,type:"att",val:2.0d}. */
    private static List<BenefitEntry> onionThresholds(com.google.gson.JsonArray arr) throws Exception {
        List<BenefitEntry> out = new ArrayList<>();
        AttributeOp[] ops = AttributeOp.values();
        for (JsonElement el : arr) {
            JsonObject t = el.getAsJsonObject();
            double threshold = t.get("threshold").getAsDouble();
            JsonElement b = t.get("benefit");
            String type, key, op = "add_value";
            double val;
            if (b.isJsonPrimitive()) {
                net.minecraft.nbt.CompoundTag tag = net.minecraft.nbt.TagParser.parseTag(b.getAsString());
                type = tag.getString("type");
                key = tag.getString("key");
                val = tag.getDouble("val");
                int opIndex = tag.getInt("op");
                if (opIndex >= 0 && opIndex < ops.length) op = ops[opIndex].name;
            } else {
                JsonObject bo = b.getAsJsonObject();
                type = bo.has("attribute") ? "att" : "eff";
                key = bo.has("attribute") ? bo.get("attribute").getAsString() : bo.get("effect").getAsString();
                val = bo.get("value").getAsDouble();
            }
            out.add(new BenefitEntry(threshold, type.equals("att") ? "attribute" : "effect", key, val, op));
        }
        return out;
    }

    /** Same order as vanilla's AttributeModifier.Operation, which Onion saves by index. */
    private enum AttributeOp {
        ADD("add_value"), BASE("add_multiplied_base"), TOTAL("add_multiplied_total");
        final String name;

        AttributeOp(String name) {
            this.name = name;
        }
    }

    private void sanitize() {
        CuisineConfig d = new CuisineConfig();
        if (scale == null) scale = d.scale;
        if (weights == null) weights = d.weights;
        if (stationItems == null) stationItems = d.stationItems;
        if (obtain == null) obtain = d.obtain;
        if (stationTimes == null) stationTimes = new LinkedHashMap<>();
        if (obtain.overrides == null) obtain.overrides = new LinkedHashMap<>();
        if (obtain.farmedTags == null) obtain.farmedTags = new ArrayList<>();
        if (obtain.toolTierMultiplier == null) obtain.toolTierMultiplier = new LinkedHashMap<>();
        if (extraRecipes == null) extraRecipes = new ArrayList<>();
        for (ExtraRecipe x : extraRecipes) {
            if (x == null) continue;
            if (x.ingredients == null) x.ingredients = new ArrayList<>();
            if (x.tools == null) x.tools = new ArrayList<>();
        }
        if (rawItems == null) rawItems = new ArrayList<>();
        if (neverRaw == null) neverRaw = new ArrayList<>();
        if (ignoredRecipeTypes == null) ignoredRecipeTypes = new ArrayList<>();
        if (ignoredRecipes == null) ignoredRecipes = new ArrayList<>();
        if (ingredientBonuses == null) ingredientBonuses = new ArrayList<>();
        if (foodBonuses == null) foodBonuses = new ArrayList<>();
        if (rarityBonus == null) rarityBonus = new LinkedHashMap<>();
        if (overrides == null) overrides = new LinkedHashMap<>();
        if (benefits == null) benefits = new ArrayList<>();
        if (detriments == null) detriments = new ArrayList<>();
        if (foodFilter == null) foodFilter = new ArrayList<>();
        if (onionValues == null) onionValues = new OnionValues();
        if (onionValues.overrides == null) onionValues.overrides = new LinkedHashMap<>();
        trackCount = Math.max(1, Math.min(5000, trackCount));
        maxIngredientOptions = Math.max(1, maxIngredientOptions);
        maxDepth = Math.max(1, maxDepth);
        scale.decimals = Math.max(0, Math.min(4, scale.decimals));
        benefits.sort((a, b) -> Double.compare(a.threshold, b.threshold));
        detriments.sort((a, b) -> Double.compare(b.threshold, a.threshold));
    }

    static void writeIfMissing(Path file, Object defaults) throws IOException {
        if (!Files.exists(file)) Files.writeString(file, GSON.toJson(defaults), StandardCharsets.UTF_8);
    }
}
