package net.solrhubarb.client;

import net.solrhubarb.CuisineConfig;
import net.solrhubarb.food.FoodValues;
import net.solrhubarb.food.Meal;
import net.solrhubarb.network.HistoryPayload;
import net.solrhubarb.network.ValuesPayload;
import net.minecraft.world.item.Item;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** What the server told this client. */
public final class ClientData {
    private static volatile List<Meal> history = Collections.emptyList();

    public static List<Meal> historyOrEmpty() {
        return history;
    }

    public static void receiveValues(ValuesPayload p) {
        Map<Item, Float> values = new IdentityHashMap<>();
        for (int i = 0; i < p.items().size(); i++) values.put(p.items().get(i), p.values().get(i));
        Set<Item> excluded = Collections.newSetFromMap(new IdentityHashMap<>());
        excluded.addAll(p.excluded());
        FoodValues.Settings settings;
        try {
            settings = CuisineConfig.GSON.fromJson(p.settingsJson(), FoodValues.Settings.class);
        } catch (Exception e) {
            settings = FoodValues.Settings.fromConfig();
        }
        FoodValues.client = new FoodValues.ClientView(values, excluded, settings);
        net.solrhubarb.SolRhubarb.LOGGER.info("Received complexity for {} foods from the server", values.size());
    }

    public static void receiveHistory(HistoryPayload p) {
        java.util.ArrayList<Meal> list = new java.util.ArrayList<>(p.eaten().size());
        for (int i = 0; i < p.eaten().size(); i++) list.add(new Meal(p.eaten().get(i), p.onion().get(i)));
        history = List.copyOf(list);
    }

    public static void reset() {
        history = Collections.emptyList();
        FoodValues.client = FoodValues.ClientView.EMPTY;
    }

    private ClientData() {}
}
