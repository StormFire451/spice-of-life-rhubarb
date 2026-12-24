package net.solrhubarb.client;

import net.solrhubarb.item.FoodContainerMenu;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;

/** Uses the vanilla chest background; slot spots the container doesn't have are greyed out. */
public class FoodContainerScreen extends AbstractContainerScreen<FoodContainerMenu> {
    private static final ResourceLocation CHEST = ResourceLocation.withDefaultNamespace("textures/gui/container/generic_54.png");

    public FoodContainerScreen(FoodContainerMenu menu, Inventory inv, Component title) {
        super(menu, inv, title);
        imageHeight = 114 + menu.rows * 18;
        inventoryLabelY = imageHeight - 94;
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float pt) {
        super.render(g, mx, my, pt);
        renderTooltip(g, mx, my);
    }

    @Override
    protected void renderBg(GuiGraphics g, float pt, int mx, int my) {
        int x = leftPos, y = topPos;
        int rows = menu.rows;
        g.blit(CHEST, x, y, 0, 0, imageWidth, rows * 18 + 17);
        g.blit(CHEST, x, y + rows * 18 + 17, 0, 126, imageWidth, 96);
        // cover the grid, then draw only the slots that exist
        g.fill(x + 7, y + 17, x + 7 + 162, y + 17 + rows * 18, 0xFFC6C6C6);
        for (int i = 0; i < menu.size; i++) {
            Slot s = menu.slots.get(i);
            g.blit(CHEST, x + s.x - 1, y + s.y - 1, 7, 17, 18, 18);
        }
    }
}
