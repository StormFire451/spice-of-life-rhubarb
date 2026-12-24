package net.solrhubarb.client;

import net.solrhubarb.CuisineConfig;
import net.solrhubarb.benefit.Benefits;
import net.solrhubarb.food.Diet;
import net.solrhubarb.food.FoodValues;
import net.solrhubarb.item.FoodContainerItem;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/** Food book: overview with rewards, the eaten list, and the best foods you are carrying. */
public class FoodBookScreen extends Screen {
    private static final int W = 260, H = 196;
    private static final int PAPER = 0xFFF3E7C9, EDGE = 0xFF6B4A2B, INK = 0xFF3B2A1A, FAINT = 0xFF8A7558, GOOD = 0xFF2E7D32, BAD = 0xFFB3261E;

    private enum Tab { OVERVIEW, EATEN, CARRYING }

    private Tab tab = Tab.OVERVIEW;
    private int scroll;
    private int left, top;

    public FoodBookScreen() {
        super(Component.translatable("item.solrhubarb.food_book"));
    }

    @Override
    protected void init() {
        left = (width - W) / 2;
        top = (height - H) / 2;
        int bw = 80;
        addRenderableWidget(Button.builder(Component.translatable("gui.solrhubarb.book.overview"), b -> setTab(Tab.OVERVIEW))
                .bounds(left + 6, top + H + 4, bw, 18).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.solrhubarb.book.eaten"), b -> setTab(Tab.EATEN))
                .bounds(left + 6 + bw + 4, top + H + 4, bw, 18).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.solrhubarb.book.carrying"), b -> setTab(Tab.CARRYING))
                .bounds(left + 6 + (bw + 4) * 2, top + H + 4, bw, 18).build());
    }

    private void setTab(Tab t) {
        tab = t;
        scroll = 0;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        scroll = Math.max(0, scroll - (int) Math.signum(sy));
        return true;
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if (CuisineClient.OPEN_BOOK != null && CuisineClient.OPEN_BOOK.matches(key, scan)) {
            onClose();
            return true;
        }
        return super.keyPressed(key, scan, mods);
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float pt) {
        super.render(g, mx, my, pt);
        g.fill(left - 2, top - 2, left + W + 2, top + H + 2, EDGE);
        g.fill(left, top, left + W, top + H, PAPER);
        g.drawString(font, title, left + 8, top + 7, INK, false);
        switch (tab) {
            case OVERVIEW -> overview(g, mx, my);
            case EATEN -> eaten(g, mx, my);
            case CARRYING -> carrying(g, mx, my);
        }
    }

    // ------------------------------------------------------------------ overview

    private void overview(GuiGraphics g, int mx, int my) {
        List<net.solrhubarb.food.Meal> history = ClientData.historyOrEmpty();
        FoodValues.Settings s = FoodValues.settings(true);
        double diversity = Diet.diversity(history, true);
        int y = top + 22;
        g.drawString(font, Component.translatable("gui.solrhubarb.book.diversity"), left + 8, y, FAINT, false);
        g.drawString(font, CuisineClient.fmt(diversity), left + W - 8 - font.width(CuisineClient.fmt(diversity)), y, INK, false);
        y += 11;
        long distinct = history.stream().map(net.solrhubarb.food.Meal::item).distinct().count();
        String meals = Component.translatable("gui.solrhubarb.book.meals", history.size(), s.trackCount(), distinct).getString();
        g.drawString(font, meals, left + 8, y, FAINT, false);
        y += 11;
        if (history.size() < s.minFoods()) {
            g.drawString(font, Component.translatable("gui.solrhubarb.book.min_warning", s.minFoods() - history.size()), left + 8, y, BAD, false);
            y += 11;
        }
        g.fill(left + 8, y + 1, left + W - 8, y + 2, FAINT);
        y += 6;

        List<Line> lines = new ArrayList<>();
        ClientConfig cc = ClientConfig.get();
        boolean ok = history.size() >= s.minFoods();
        List<CuisineConfig.BenefitEntry> activeB = new ArrayList<>(), inactiveB = new ArrayList<>();
        for (CuisineConfig.BenefitEntry b : s.benefits()) (ok && diversity >= b.threshold ? activeB : inactiveB).add(b);
        List<CuisineConfig.BenefitEntry> activeD = new ArrayList<>(), inactiveD = new ArrayList<>();
        for (CuisineConfig.BenefitEntry b : s.detriments()) (ok && diversity < b.threshold ? activeD : inactiveD).add(b);

        if (!activeB.isEmpty()) {
            lines.add(new Line(Component.translatable("gui.solrhubarb.book.active_benefits"), INK, null));
            for (var b : activeB) lines.add(new Line(describe(b), GOOD, b));
        }
        if (!activeD.isEmpty()) {
            lines.add(new Line(Component.translatable("gui.solrhubarb.book.active_detriments"), INK, null));
            for (var b : activeD) lines.add(new Line(describe(b), BAD, b));
        }
        if (cc.showInactiveBenefits && !inactiveB.isEmpty()) {
            lines.add(new Line(Component.translatable("gui.solrhubarb.book.next_benefits"), INK, null));
            for (var b : inactiveB) lines.add(new Line(describe(b), FAINT, b));
        }
        if (cc.showInactiveDetriments && !inactiveD.isEmpty()) {
            lines.add(new Line(Component.translatable("gui.solrhubarb.book.inactive_detriments"), INK, null));
            for (var b : inactiveD) lines.add(new Line(describe(b), FAINT, b));
        }
        if (lines.isEmpty()) lines.add(new Line(Component.translatable("gui.solrhubarb.book.no_rewards"), FAINT, null));

        int rowsFit = (top + H - 8 - y) / 10;
        scroll = Math.min(scroll, Math.max(0, lines.size() - rowsFit));
        for (int i = scroll; i < lines.size() && i < scroll + rowsFit; i++) {
            Line l = lines.get(i);
            int x = l.entry == null ? left + 8 : left + 14;
            g.drawString(font, l.text, x, y, l.color, false);
            if (l.entry != null) {
                String t = Component.translatable("gui.solrhubarb.book.at", CuisineClient.fmt(l.entry.threshold)).getString();
                g.drawString(font, t, left + W - 8 - font.width(t), y, FAINT, false);
            }
            y += 10;
        }
        scrollHint(g, lines.size() > rowsFit);
    }

    private record Line(Component text, int color, CuisineConfig.BenefitEntry entry) {}

    private static Component describe(CuisineConfig.BenefitEntry b) {
        ResourceLocation id = ResourceLocation.tryParse(b.id == null ? "" : b.id);
        if (id == null) return Component.literal(String.valueOf(b.id));
        if ("effect".equalsIgnoreCase(b.type)) {
            var effect = BuiltInRegistries.MOB_EFFECT.get(id);
            MutableComponent name = effect == null ? Component.literal(id.toString()) : effect.getDisplayName().copy();
            int level = (int) b.value + 1;
            if (level > 1) name.append(" ").append(Component.translatable("enchantment.level." + level));
            return name;
        }
        Attribute att = BuiltInRegistries.ATTRIBUTE.get(id);
        Component name = att == null ? Component.literal(id.toString()) : Component.translatable(att.getDescriptionId());
        AttributeModifier.Operation op = Benefits.parseOp(b.operation);
        String amount;
        if (op == AttributeModifier.Operation.ADD_VALUE) {
            boolean hearts = id.getPath().endsWith("max_health");
            amount = (b.value >= 0 ? "+" : "") + trim(hearts ? b.value / 2 : b.value) + (hearts ? " \u2764" : "");
        } else {
            amount = (b.value >= 0 ? "+" : "") + trim(b.value * 100) + "%";
        }
        return Component.literal(amount + " ").append(name);
    }

    private static String trim(double d) {
        return d == Math.floor(d) ? String.valueOf((long) d) : String.format(java.util.Locale.ROOT, "%.2f", d);
    }

    // ------------------------------------------------------------------ eaten

    private void eaten(GuiGraphics g, int mx, int my) {
        List<net.solrhubarb.food.Meal> history = ClientData.historyOrEmpty();
        double[] parts = Diet.individual(history, true);
        g.drawString(font, Component.translatable("gui.solrhubarb.book.eaten_hint"), left + 8, top + 20, FAINT, false);
        int cols = 13, cell = 19;
        int x0 = left + (W - cols * cell) / 2, y0 = top + 32;
        int rowsFit = (H - 40) / cell;
        int totalRows = (history.size() + cols - 1) / cols;
        scroll = Math.min(scroll, Math.max(0, totalRows - rowsFit));
        ItemStack hover = null;
        int hoverIndex = -1;
        for (int r = 0; r < rowsFit; r++) {
            for (int c = 0; c < cols; c++) {
                int i = (scroll + r) * cols + c;
                if (i >= history.size()) break;
                int x = x0 + c * cell, y = y0 + r * cell;
                boolean counts = parts[i] > 0;
                g.fill(x, y, x + 18, y + 18, counts ? 0x40FFFFFF : 0x30000000);
                ItemStack st = new ItemStack(history.get(i).item());
                g.renderItem(st, x + 1, y + 1);
                if (!counts) g.fill(x, y, x + 18, y + 18, 0x80F3E7C9);
                if (mx >= x && mx < x + 18 && my >= y && my < y + 18) {
                    hover = st;
                    hoverIndex = i;
                }
            }
        }
        if (history.isEmpty()) g.drawString(font, Component.translatable("gui.solrhubarb.book.nothing_eaten"), left + 8, y0, FAINT, false);
        scrollHint(g, totalRows > rowsFit);
        if (hover != null) {
            List<Component> tip = new ArrayList<>();
            tip.add(hover.getHoverName());
            tip.add(Component.translatable("gui.solrhubarb.book.meals_ago", hoverIndex).withStyle(ChatFormatting.GRAY));
            tip.add(Component.translatable("gui.solrhubarb.book.counts", CuisineClient.fmt(parts[hoverIndex]),
                    CuisineClient.fmt(FoodValues.value(true, hover.getItem()))).withStyle(parts[hoverIndex] > 0 ? ChatFormatting.GREEN : ChatFormatting.DARK_GRAY));
            g.renderComponentTooltip(font, tip, mx, my);
        }
    }

    // ------------------------------------------------------------------ carrying

    private void carrying(GuiGraphics g, int mx, int my) {
        Player player = Minecraft.getInstance().player;
        if (player == null) return;
        List<net.solrhubarb.food.Meal> history = ClientData.historyOrEmpty();
        Map<Item, ItemStack> foods = new IdentityHashMap<>();
        for (ItemStack s : player.getInventory().items) collect(player, s, foods);
        for (ItemStack s : player.getInventory().offhand) collect(player, s, foods);
        List<Map.Entry<Item, Double>> rows = new ArrayList<>();
        for (Item item : foods.keySet()) rows.add(Map.entry(item, Diet.simulate(history, item, true)));
        rows.sort((a, b) -> Double.compare(b.getValue(), a.getValue()));
        g.drawString(font, Component.translatable("gui.solrhubarb.book.carrying_hint"), left + 8, top + 20, FAINT, false);
        int y = top + 32, rowH = 18;
        int rowsFit = (top + H - 6 - y) / rowH;
        scroll = Math.min(scroll, Math.max(0, rows.size() - rowsFit));
        for (int i = scroll; i < rows.size() && i < scroll + rowsFit; i++) {
            var e = rows.get(i);
            ItemStack st = foods.get(e.getKey());
            g.renderItem(st, left + 8, y);
            String name = font.plainSubstrByWidth(st.getHoverName().getString(), W - 110);
            g.drawString(font, name, left + 28, y + 5, INK, false);
            String v = CuisineClient.fmt(FoodValues.value(true, e.getKey()));
            String gain = (e.getValue() >= 0 ? "+" : "") + CuisineClient.fmt(e.getValue());
            g.drawString(font, v, left + W - 70 - font.width(v), y + 5, FAINT, false);
            g.drawString(font, gain, left + W - 8 - font.width(gain), y + 5, e.getValue() > 0.0005 ? GOOD : FAINT, false);
            y += rowH;
        }
        if (rows.isEmpty()) g.drawString(font, Component.translatable("gui.solrhubarb.book.no_food_carried"), left + 8, y, FAINT, false);
        scrollHint(g, rows.size() > rowsFit);
    }

    private static void collect(Player player, ItemStack s, Map<Item, ItemStack> out) {
        if (s.getItem() instanceof FoodContainerItem bag) {
            for (ItemStack in : FoodContainerItem.contents(s, bag.slots)) collect(player, in, out);
        } else if (!s.isEmpty() && FoodValues.isFood(true, s.getItem()) && FoodValues.allowed(true, s.getItem())) {
            out.putIfAbsent(s.getItem(), s);
        }
    }

    private void scrollHint(GuiGraphics g, boolean more) {
        if (more) g.drawString(font, "\u2195", left + W - 12, top + 7, FAINT, false);
    }
}
