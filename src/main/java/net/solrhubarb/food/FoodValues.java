package net.solrhubarb.food;

import net.solrhubarb.CuisineConfig;
import net.solrhubarb.ItemMatcher;
import net.minecraft.world.item.Item;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Current complexity table. The server computes it; clients receive a copy (value only)
 * together with the settings the tooltip and food book need.
 */
public final class FoodValues {
    private static volatile Map<Item, FoodValue> server = Collections.emptyMap();
    private static volatile Set<Item> serverExcluded = Collections.emptySet();

    /** What the client knows; filled from the sync packet. */
    public static volatile ClientView client = ClientView.EMPTY;

    public static void setServer(Map<Item, FoodValue> values) {
        server = values;
        CuisineConfig cfg = CuisineConfig.get();
        List<ItemMatcher> filter = ItemMatcher.list(cfg.foodFilter);
        Set<Item> excluded = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Item item : values.keySet()) {
            boolean listed = ItemMatcher.any(filter, item);
            if (cfg.filterIsWhitelist != listed) excluded.add(item);
        }
        serverExcluded = excluded;
    }

    public static Map<Item, FoodValue> server() {
        return server;
    }

    public static Set<Item> serverExcluded() {
        return serverExcluded;
    }

    public static boolean isFood(boolean clientSide, Item item) {
        return clientSide ? client.values.containsKey(item) : server.containsKey(item);
    }

    /** Complexity of a food (0 if not a food). Excluded foods still report their complexity here. */
    public static double value(boolean clientSide, Item item) {
        if (clientSide) {
            Float f = client.values.get(item);
            return f == null ? 0 : f;
        }
        FoodValue v = server.get(item);
        return v == null ? 0 : v.value();
    }

    public static boolean allowed(boolean clientSide, Item item) {
        return !(clientSide ? client.excluded : serverExcluded).contains(item);
    }

    /** Diversity contribution used by the eaten-food list. */
    public static double contribution(boolean clientSide, Item item) {
        return allowed(clientSide, item) ? value(clientSide, item) : 0;
    }

    public static Settings settings(boolean clientSide) {
        return clientSide ? client.settings : Settings.fromConfig();
    }

    /** Settings shared with the client. */
    public record Settings(int trackCount, boolean decay, int minFoods, boolean excludedTakeSlot, int decimals,
                           List<CuisineConfig.BenefitEntry> benefits, List<CuisineConfig.BenefitEntry> detriments) {
        public static Settings fromConfig() {
            CuisineConfig c = CuisineConfig.get();
            return new Settings(c.trackCount, c.decay, c.minFoodsToActivate, c.excludedFoodsTakeSlot, c.scale.decimals, c.benefits, c.detriments);
        }
    }

    public record ClientView(Map<Item, Float> values, Set<Item> excluded, Settings settings) {
        public static final ClientView EMPTY = new ClientView(Collections.emptyMap(), Collections.emptySet(), Settings.fromConfig());
    }

    private FoodValues() {}
}
