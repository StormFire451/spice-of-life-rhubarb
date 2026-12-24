package net.solrhubarb;

import net.solrhubarb.food.ComplexityCalculator;
import net.solrhubarb.food.FoodValue;
import net.solrhubarb.food.FoodValues;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/** Writes every food's complexity and its parts to a CSV (open in Excel / Sheets to tune the config). */
public final class FoodDump {
    public static Path write(Path file) {
        List<Map.Entry<Item, FoodValue>> rows = new ArrayList<>(FoodValues.server().entrySet());
        rows.sort((a, b) -> Float.compare(b.getValue().value(), a.getValue().value()));
        StringBuilder sb = new StringBuilder();
        sb.append("item,complexity,total_score,scaled_before_bonus,flat_bonus,multiplier,effort,nutrition_part,saturation_part,effects_part,")
                .append("steps,depth,ingredients,minutes,stations,tools,gathered,recipe,obtained,bonuses,override,excluded\n");
        for (var e : rows) {
            FoodValue v = e.getValue();
            ComplexityCalculator.Raw r = v.parts();
            sb.append(BuiltInRegistries.ITEM.getKey(e.getKey())).append(',')
                    .append(f(v.value())).append(',').append(f(v.raw())).append(',').append(f(v.base())).append(',')
                    .append(f(v.flatBonus())).append(',').append(f(v.multiplier())).append(',')
                    .append(f(r.process)).append(',').append(f(r.nutrition)).append(',').append(f(r.saturation)).append(',').append(f(r.effects)).append(',')
                    .append(r.steps()).append(',').append(r.depth()).append(',').append(r.ingredients()).append(',').append(f(r.minutes())).append(',')
                    .append(q(r.stations().entrySet().stream().map(x -> x.getKey() + "=" + f1(x.getValue())).sorted().collect(Collectors.joining(" ")))).append(',')
                    .append(q(r.tools().entrySet().stream().map(x -> BuiltInRegistries.ITEM.getKey(x.getKey()) + "=" + f1(x.getValue())).sorted().collect(Collectors.joining(" ")))).append(',')
                    .append(q(r.rawItems().entrySet().stream().map(x -> BuiltInRegistries.ITEM.getKey(x.getKey()) + "=" + f1(x.getValue())).sorted().collect(Collectors.joining(" ")))).append(',')
                    .append(r.recipe() == null ? "" : r.recipe()).append(',')
                    .append(q(r.obtained)).append(',')
                    .append(q(String.join("; ", v.bonusNotes()))).append(',')
                    .append(v.override() == null ? "" : q(v.override())).append(',')
                    .append(FoodValues.serverExcluded().contains(e.getKey())).append('\n');
        }
        try {
            Files.createDirectories(file.toAbsolutePath().getParent());
            Files.writeString(file, sb.toString(), StandardCharsets.UTF_8);
            SolRhubarb.LOGGER.info("Wrote {} foods to {}", rows.size(), file.toAbsolutePath());
        } catch (Exception ex) {
            SolRhubarb.LOGGER.error("Could not write {}", file, ex);
        }
        return file;
    }

    private static String f(double d) {
        return String.format(Locale.ROOT, "%.3f", d);
    }

    private static String f1(double d) {
        return String.format(Locale.ROOT, "%.1f", d);
    }

    private static String q(String s) {
        return "\"" + s.replace("\"", "\"\"") + "\"";
    }

    private FoodDump() {}
}
