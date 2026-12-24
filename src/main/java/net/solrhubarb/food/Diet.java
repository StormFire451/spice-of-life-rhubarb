package net.solrhubarb.food;

import net.minecraft.world.item.Item;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * Diversity maths, same as Spice of Life Onion: each distinct food counts once (its best entry),
 * and with decay on, an entry's value shrinks linearly with how far back it is: value x (1 - index / (trackCount + 1)).
 * Meals carried over from Onion count at their Onion value; new meals at the new complexity.
 */
public final class Diet {
    /** @param newestFirst eaten meals, index 0 = most recent */
    public static double diversity(List<Meal> newestFirst, boolean clientSide) {
        FoodValues.Settings s = FoodValues.settings(clientSide);
        Map<Item, Double> best = new IdentityHashMap<>();
        for (int i = 0; i < newestFirst.size(); i++) {
            Meal m = newestFirst.get(i);
            best.merge(m.item(), contribution(m, i, s, clientSide), Math::max);
        }
        double total = 0;
        for (double d : best.values()) total += d;
        return total;
    }

    public static double contribution(Meal meal, int index, FoodValues.Settings s, boolean clientSide) {
        double v = meal.fromOnion() ? meal.onionValue() : FoodValues.contribution(clientSide, meal.item());
        return s.decay() ? v * (1.0 - index / (s.trackCount() + 1.0)) : v;
    }

    /** Per-entry contributions; entries beaten by a better entry of the same food are 0. */
    public static double[] individual(List<Meal> newestFirst, boolean clientSide) {
        FoodValues.Settings s = FoodValues.settings(clientSide);
        double[] out = new double[newestFirst.size()];
        Map<Item, Integer> bestIndex = new IdentityHashMap<>();
        for (int i = 0; i < newestFirst.size(); i++) {
            Meal m = newestFirst.get(i);
            double d = contribution(m, i, s, clientSide);
            Integer prev = bestIndex.get(m.item());
            if (prev == null || d > out[prev]) {
                if (prev != null) out[prev] = 0;
                out[i] = d;
                bestIndex.put(m.item(), i);
            }
        }
        return out;
    }

    /** Change in diversity if this food were eaten now. */
    public static double simulate(List<Meal> newestFirst, Item food, boolean clientSide) {
        FoodValues.Settings s = FoodValues.settings(clientSide);
        if (!FoodValues.allowed(clientSide, food) && !s.excludedTakeSlot()) return 0;
        List<Meal> next = new ArrayList<>(newestFirst.size() + 1);
        next.add(Meal.of(food));
        next.addAll(newestFirst);
        while (next.size() > s.trackCount()) next.remove(next.size() - 1);
        return diversity(next, clientSide) - diversity(newestFirst, clientSide);
    }

    public static int lastEaten(List<Meal> newestFirst, Item item) {
        for (int i = 0; i < newestFirst.size(); i++) if (newestFirst.get(i).item() == item) return i;
        return -1;
    }

    private Diet() {}
}
