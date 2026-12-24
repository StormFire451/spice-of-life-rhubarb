package net.solrhubarb.client;

import com.mojang.blaze3d.platform.InputConstants;
import net.solrhubarb.SolRhubarb;
import net.solrhubarb.food.Diet;
import net.solrhubarb.food.FoodValues;
import net.solrhubarb.item.FoodContainerItem;
import net.minecraft.ChatFormatting;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.ItemTooltipEvent;

import java.util.List;
import java.util.Locale;

public final class CuisineClient {
    public static KeyMapping OPEN_BOOK;

    public static void init(IEventBus modBus) {
        ClientConfig.load();
        modBus.addListener(CuisineClient::keys);
        modBus.addListener(CuisineClient::screens);
        NeoForge.EVENT_BUS.addListener(CuisineClient::tick);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOW, CuisineClient::tooltip);
        NeoForge.EVENT_BUS.addListener(CuisineClient::inventoryButton);
        NeoForge.EVENT_BUS.addListener(CuisineClient::logout);
    }

    private static void keys(RegisterKeyMappingsEvent e) {
        OPEN_BOOK = new KeyMapping("key.solrhubarb.open_food_book", InputConstants.UNKNOWN.getValue(), "key.solrhubarb.category");
        e.register(OPEN_BOOK);
    }

    private static void screens(RegisterMenuScreensEvent e) {
        if (!SolRhubarb.SERVER_ONLY) e.register(SolRhubarb.FOOD_CONTAINER_MENU.get(), FoodContainerScreen::new);
    }

    private static void tick(ClientTickEvent.Post e) {
        if (OPEN_BOOK == null) return;
        while (OPEN_BOOK.consumeClick()) {
            if (Minecraft.getInstance().player != null && Minecraft.getInstance().screen == null) openBook();
        }
    }

    private static void logout(ClientPlayerNetworkEvent.LoggingOut e) {
        ClientData.reset();
    }

    public static void openBook() {
        Minecraft.getInstance().setScreen(new FoodBookScreen());
    }

    public static String fmt(double d) {
        int dec = FoodValues.settings(true).decimals();
        return String.format(Locale.ROOT, "%." + dec + "f", d);
    }

    private static void tooltip(ItemTooltipEvent e) {
        ClientConfig cc = ClientConfig.get();
        Player player = e.getEntity();
        if (player == null) return;
        ItemStack stack = e.getItemStack();
        if (!cc.showTooltip && !(stack.getItem() instanceof FoodContainerItem)) return;
        List<Component> tip = e.getToolTip();
        if (stack.getItem() instanceof FoodContainerItem bag) {
            ItemStack best = bag.bestFood(player, stack, true);
            if (best.isEmpty()) {
                tip.add(Component.translatable("gui.solrhubarb.tooltip.next_none").withStyle(ChatFormatting.DARK_GRAY));
                return;
            }
            Item food = best.getItem();
            double gain = FoodValues.isFood(true, food) && FoodValues.allowed(true, food) ? Diet.simulate(ClientData.historyOrEmpty(), food, true) : 0;
            ChatFormatting color = gain > 0.0005 ? ChatFormatting.GREEN : gain < -0.0005 ? ChatFormatting.RED : ChatFormatting.GRAY;
            tip.add(Component.translatable("gui.solrhubarb.tooltip.next_gain", best.getHoverName().copy().withStyle(ChatFormatting.WHITE),
                    Component.literal((gain >= 0 ? "+" : "") + fmt(gain)).withStyle(color)).withStyle(ChatFormatting.GRAY));
            return;
        }
        Item item = stack.getItem();
        if (!FoodValues.isFood(true, item)) return;
        if (!FoodValues.allowed(true, item)) {
            if (cc.showExcludedNote) tip.add(Component.translatable("gui.solrhubarb.tooltip.excluded").withStyle(ChatFormatting.DARK_GRAY));
            return;
        }
        List<net.solrhubarb.food.Meal> history = ClientData.historyOrEmpty();
        MutableComponent line = Component.translatable("gui.solrhubarb.tooltip.complexity").append(": " + fmt(FoodValues.value(true, item)))
                .withStyle(ChatFormatting.GRAY);
        if (cc.showChangeInTooltip) {
            double change = Diet.simulate(history, item, true);
            ChatFormatting color = change > 0.0005 ? ChatFormatting.GREEN : change < -0.0005 ? ChatFormatting.RED : ChatFormatting.GRAY;
            line.append(" (").append(Component.literal((change >= 0 ? "+" : "") + fmt(change)).withStyle(color)).append(")");
        }
        tip.add(line);
        if (cc.showLastEaten) {
            int last = Diet.lastEaten(history, item);
            if (last >= 0) {
                tip.add(Component.translatable(last == 0 ? "gui.solrhubarb.tooltip.last_eaten_now"
                        : last == 1 ? "gui.solrhubarb.tooltip.last_eaten_singular" : "gui.solrhubarb.tooltip.last_eaten", last)
                        .withStyle(ChatFormatting.DARK_GRAY));
            }
        }
    }

    private static void inventoryButton(ScreenEvent.Init.Post e) {
        ClientConfig cc = ClientConfig.get();
        if (!cc.showInventoryButton || !(e.getScreen() instanceof InventoryScreen s)) return;
        Button b = Button.builder(Component.translatable("gui.solrhubarb.inventory.button"), btn -> openBook())
                .bounds(s.getGuiLeft() + cc.inventoryButtonX, s.getGuiTop() + cc.inventoryButtonY, cc.inventoryButtonWidth, cc.inventoryButtonHeight)
                .tooltip(Tooltip.create(Component.translatable("gui.solrhubarb.inventory.tooltip",
                        fmt(Diet.diversity(ClientData.historyOrEmpty(), true)))))
                .build();
        e.addListener(b);
    }

    private CuisineClient() {}
}
