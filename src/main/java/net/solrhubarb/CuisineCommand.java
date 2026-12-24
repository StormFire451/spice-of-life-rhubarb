package net.solrhubarb;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.solrhubarb.food.ComplexityCalculator;
import net.solrhubarb.food.Diet;
import net.solrhubarb.food.FoodValue;
import net.solrhubarb.food.FoodValues;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.item.ItemArgument;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

import java.nio.file.Path;
import java.util.Locale;
import java.util.stream.Collectors;

/**
 * /rhubarb diversity [player]   – your (or someone's) diversity, hearts and the next reward
 * /rhubarb eaten [page]         – the foods that count toward your diversity, best first
 * /rhubarb explain [item]       – how an item's complexity was worked out (held item if none)
 * /rhubarb clear [player]       – empty the eaten list
 * /rhubarb sync                 – re-send data to yourself
 * /rhubarb reload               – re-read config/solrhubarb/common.json and recompute (op)
 * /rhubarb dump                 – write config/solrhubarb/values.csv (op)
 */
public final class CuisineCommand {
    static void register(RegisterCommandsEvent event) {
        CommandDispatcher<CommandSourceStack> d = event.getDispatcher();
        var build = event.getBuildContext();
        d.register(Commands.literal("rhubarb")
                .then(Commands.literal("diversity")
                        .executes(ctx -> diversity(ctx.getSource(), ctx.getSource().getPlayerOrException()))
                        .then(Commands.argument("player", EntityArgument.player()).requires(s -> s.hasPermission(2))
                                .executes(ctx -> diversity(ctx.getSource(), EntityArgument.getPlayer(ctx, "player")))))
                .then(Commands.literal("eaten")
                        .executes(ctx -> eaten(ctx.getSource(), ctx.getSource().getPlayerOrException(), 1))
                        .then(Commands.argument("page", com.mojang.brigadier.arguments.IntegerArgumentType.integer(1))
                                .executes(ctx -> eaten(ctx.getSource(), ctx.getSource().getPlayerOrException(),
                                        com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(ctx, "page")))))
                .then(Commands.literal("explain")
                        .executes(ctx -> explain(ctx.getSource(), ctx.getSource().getPlayerOrException().getMainHandItem().getItem()))
                        .then(Commands.argument("item", ItemArgument.item(build))
                                .executes(ctx -> explain(ctx.getSource(), ItemArgument.getItem(ctx, "item").getItem()))))
                .then(Commands.literal("clear")
                        .executes(ctx -> clear(ctx.getSource(), ctx.getSource().getPlayerOrException()))
                        .then(Commands.argument("player", EntityArgument.player()).requires(s -> s.hasPermission(2))
                                .executes(ctx -> clear(ctx.getSource(), EntityArgument.getPlayer(ctx, "player")))))
                .then(Commands.literal("sync").executes(CuisineCommand::sync))
                .then(Commands.literal("reload").requires(s -> s.hasPermission(2)).executes(CuisineCommand::reload))
                .then(Commands.literal("dump").requires(s -> s.hasPermission(2)).executes(CuisineCommand::dump)));
    }

    private static int diversity(CommandSourceStack src, ServerPlayer player) {
        var h = CuisineEvents.history(player);
        CuisineConfig cfg = CuisineConfig.get();
        double d = h.diversity();
        ok(src, String.format(Locale.ROOT, "%s: food diversity %.2f", player.getGameProfile().getName(), d), ChatFormatting.GOLD);
        ok(src, String.format(Locale.ROOT, "%d of %d meals remembered, %d different foods", h.list().size(), cfg.trackCount,
                h.list().stream().map(net.solrhubarb.food.Meal::item).distinct().count()), ChatFormatting.GRAY);
        int onion = h.onionMeals();
        if (onion > 0) ok(src, onion + " of them are from before the switch and still count at their old value", ChatFormatting.DARK_GRAY);
        if (h.list().size() < cfg.minFoodsToActivate) {
            ok(src, "Eat " + (cfg.minFoodsToActivate - h.list().size()) + " more meals to unlock rewards", ChatFormatting.RED);
            return (int) d;
        }
        int active = 0;
        net.solrhubarb.CuisineConfig.BenefitEntry next = null;
        for (var b : cfg.benefits) {
            if (d >= b.threshold) active++;
            else if (next == null) next = b;
        }
        ok(src, "Rewards active: " + active + " of " + cfg.benefits.size(), ChatFormatting.GREEN);
        if (next != null) ok(src, String.format(Locale.ROOT, "Next reward at %.2f (%.2f to go): %s", next.threshold, next.threshold - d, describe(next)),
                ChatFormatting.GRAY);
        for (var b : cfg.detriments) if (d < b.threshold)
            ok(src, String.format(Locale.ROOT, "Penalty until %.2f: %s", b.threshold, describe(b)), ChatFormatting.RED);
        return (int) d;
    }

    private static String describe(CuisineConfig.BenefitEntry b) {
        if ("effect".equalsIgnoreCase(b.type)) return b.id + " " + ((int) b.value + 1);
        if (b.id != null && b.id.endsWith("max_health") && net.solrhubarb.benefit.Benefits.parseOp(b.operation)
                == net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.ADD_VALUE) {
            double hearts = b.value / 2;
            return (hearts >= 0 ? "+" : "") + (hearts == Math.floor(hearts) ? String.valueOf((long) hearts) : String.valueOf(hearts))
                    + (Math.abs(hearts) == 1 ? " heart" : " hearts");
        }
        return b.id + " " + (b.value >= 0 ? "+" : "") + b.value + " (" + b.operation + ")";
    }

    private static int eaten(CommandSourceStack src, ServerPlayer player, int page) {
        var list = CuisineEvents.history(player).list();
        double[] parts = Diet.individual(list, false);
        java.util.List<Integer> idx = new java.util.ArrayList<>();
        for (int i = 0; i < parts.length; i++) if (parts[i] > 0) idx.add(i);
        idx.sort((a, b) -> Double.compare(parts[b], parts[a]));
        if (idx.isEmpty()) {
            ok(src, "Nothing you've eaten counts toward diversity yet.", ChatFormatting.GRAY);
            return 0;
        }
        int per = 10, pages = (idx.size() + per - 1) / per;
        page = Math.min(page, pages);
        ok(src, String.format(Locale.ROOT, "Foods that count (%d), page %d of %d:", idx.size(), page, pages), ChatFormatting.GOLD);
        for (int k = (page - 1) * per; k < Math.min(idx.size(), page * per); k++) {
            int i = idx.get(k);
            var m = list.get(i);
            Component name = new net.minecraft.world.item.ItemStack(m.item()).getHoverName();
            String tail = String.format(Locale.ROOT, ": %.2f (%s, %s)", parts[i],
                    i == 0 ? "last meal" : i + " meals ago",
                    m.fromOnion() ? "old value" : String.format(Locale.ROOT, "complexity %.1f", FoodValues.value(false, m.item())));
            src.sendSuccess(() -> Component.literal(" ").append(name).append(tail).withStyle(ChatFormatting.GRAY), false);
        }
        if (page < pages) ok(src, "/rhubarb eaten " + (page + 1) + " for more", ChatFormatting.DARK_GRAY);
        return idx.size();
    }

    private static int explain(CommandSourceStack src, Item item) {
        FoodValue v = FoodValues.server().get(item);
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(item);
        if (v == null) {
            src.sendFailure(Component.literal(id + " is not a food."));
            return 0;
        }
        ComplexityCalculator.Raw r = v.parts();
        ok(src, String.format(Locale.ROOT, "%s: complexity %.2f%s", id, v.value(),
                FoodValues.serverExcluded().contains(item) ? " (excluded from diversity)" : ""), ChatFormatting.GOLD);
        if (v.override() != null) ok(src, "Set by override " + v.override(), ChatFormatting.YELLOW);
        ok(src, String.format(Locale.ROOT, "Score %.2f = effort %.2f + nutrition %.2f + saturation %.2f + effects %.2f",
                v.raw(), r.process, r.nutrition, r.saturation, r.effects), ChatFormatting.GRAY);
        ok(src, String.format(Locale.ROOT, "Effort: %d items made, chain of %d, %d gathered ingredients, %.1f min processing", r.steps(), r.depth(), r.ingredients(), r.minutes()), ChatFormatting.GRAY);
        if (!r.obtained.isEmpty()) ok(src, "Gathered: " + r.obtained, ChatFormatting.GRAY);
        if (!r.rawItems().isEmpty())
            ok(src, "Ingredients: " + r.rawItems().entrySet().stream().map(e -> BuiltInRegistries.ITEM.getKey(e.getKey()).getPath()
                    + (e.getValue() > 1.05 ? " x" + String.format(Locale.ROOT, "%.1f", e.getValue()) : "")).sorted().limit(20)
                    .collect(Collectors.joining(", ")), ChatFormatting.GRAY);
        if (!r.stations().isEmpty())
            ok(src, "Stations: " + r.stations().entrySet().stream().map(e -> e.getKey() + " " + String.format(Locale.ROOT, "%.1f", e.getValue()))
                    .sorted().collect(Collectors.joining(", ")), ChatFormatting.GRAY);
        if (!r.tools().isEmpty())
            ok(src, "Tools: " + r.tools().entrySet().stream().map(e -> BuiltInRegistries.ITEM.getKey(e.getKey()) + " " + String.format(Locale.ROOT, "%.1f", e.getValue())).sorted()
                    .collect(Collectors.joining(", ")), ChatFormatting.GRAY);
        if (r.recipe() != null) ok(src, "Easiest recipe: " + r.recipe(), ChatFormatting.GRAY);
        ok(src, String.format(Locale.ROOT, "On the scale: %.2f, bonuses +%.2f x%.2f", v.base(), v.flatBonus(), v.multiplier()), ChatFormatting.GRAY);
        for (String n : v.bonusNotes()) ok(src, "  bonus: " + n, ChatFormatting.DARK_GREEN);
        if (src.getEntity() instanceof ServerPlayer p) {
            double change = Diet.simulate(CuisineEvents.history(p).list(), item, false);
            ok(src, String.format(Locale.ROOT, "Eating it now: %+.2f diversity", change), change > 0 ? ChatFormatting.GREEN : ChatFormatting.GRAY);
        }
        return 1;
    }

    private static int clear(CommandSourceStack src, ServerPlayer player) {
        CuisineEvents.history(player).clear();
        CuisineEvents.refresh(player);
        ok(src, "Food list cleared for " + player.getGameProfile().getName(), ChatFormatting.GREEN);
        return 1;
    }

    private static int sync(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer p = ctx.getSource().getPlayerOrException();
        net.solrhubarb.network.Network.sendValues(p);
        CuisineEvents.refresh(p);
        ok(ctx.getSource(), "Food data synced.", ChatFormatting.GREEN);
        return 1;
    }

    private static int reload(CommandContext<CommandSourceStack> ctx) {
        String err = CuisineConfig.load();
        if (err != null) {
            ctx.getSource().sendFailure(Component.literal("Config error, kept old settings: " + err));
            return 0;
        }
        int n = CuisineEvents.recompute(ctx.getSource().getServer());
        ok(ctx.getSource(), "Reloaded: " + n + " foods.", ChatFormatting.GREEN);
        return n;
    }

    private static int dump(CommandContext<CommandSourceStack> ctx) {
        Path file = FoodDump.write(CuisineConfig.dir().resolve("values.csv"));
        ok(ctx.getSource(), "Wrote " + FoodValues.server().size() + " foods to " + file, ChatFormatting.GREEN);
        return 1;
    }

    private static void ok(CommandSourceStack src, String text, ChatFormatting color) {
        src.sendSuccess(() -> Component.literal(text).withStyle(color), false);
    }

    private CuisineCommand() {}
}
