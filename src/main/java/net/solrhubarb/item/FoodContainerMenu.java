package net.solrhubarb.item;

import net.solrhubarb.SolRhubarb;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/** Chest-style menu over a food container's contents. Rows of 9, last row centred. */
public class FoodContainerMenu extends AbstractContainerMenu {
    public final int size;
    public final int rows;
    private final InteractionHand hand;
    private final Player player;
    private final SimpleContainer container;
    private final int lockedSlot;

    public static FoodContainerMenu fromNetwork(int id, Inventory inv, RegistryFriendlyByteBuf buf) {
        int size = buf.readVarInt();
        InteractionHand hand = buf.readEnum(InteractionHand.class);
        return new FoodContainerMenu(id, inv, size, hand);
    }

    public FoodContainerMenu(int id, Inventory inv, int size, InteractionHand hand) {
        super(SolRhubarb.FOOD_CONTAINER_MENU.get(), id);
        this.size = size;
        this.rows = (size + 8) / 9;
        this.hand = hand;
        this.player = inv.player;
        this.container = new SimpleContainer(size) {
            @Override
            public void setChanged() {
                super.setChanged();
                save();
            }
        };
        var items = FoodContainerItem.contents(bag(), size);
        for (int i = 0; i < size; i++) container.setItem(i, items.get(i));

        for (int i = 0; i < size; i++) {
            int row = i / 9;
            int inRow = row == rows - 1 ? size - row * 9 : 9;
            int col = i % 9;
            int x = 8 + (9 - inRow) * 9 + col * 18;
            addSlot(new Slot(container, i, x, 18 + row * 18) {
                @Override
                public boolean mayPlace(ItemStack stack) {
                    return FoodContainerItem.isFood(player, stack);
                }
            });
        }
        int invY = 18 + rows * 18 + 13;
        lockedSlot = hand == InteractionHand.MAIN_HAND ? inv.selected : -1;
        for (int r = 0; r < 3; r++)
            for (int c = 0; c < 9; c++)
                addSlot(new Slot(inv, c + r * 9 + 9, 8 + c * 18, invY + r * 18));
        for (int c = 0; c < 9; c++) {
            final int index = c;
            addSlot(new Slot(inv, c, 8 + c * 18, invY + 58) {
                @Override
                public boolean mayPickup(Player p) {
                    return index != lockedSlot && super.mayPickup(p);
                }
            });
        }
    }

    private ItemStack bag() {
        return player.getItemInHand(hand);
    }

    private void save() {
        ItemStack bag = bag();
        if (!(bag.getItem() instanceof FoodContainerItem)) return;
        java.util.List<ItemStack> list = new java.util.ArrayList<>(size);
        for (int i = 0; i < size; i++) list.add(container.getItem(i).copy());
        FoodContainerItem.setContents(bag, list);
    }

    @Override
    public void clicked(int slotId, int button, ClickType type, Player p) {
        // don't let the open bag be swapped away with the number keys
        if (type == ClickType.SWAP && button == lockedSlot) return;
        super.clicked(slotId, button, type, p);
    }

    @Override
    public ItemStack quickMoveStack(Player p, int index) {
        Slot slot = slots.get(index);
        if (!slot.hasItem()) return ItemStack.EMPTY;
        ItemStack stack = slot.getItem();
        ItemStack copy = stack.copy();
        if (index < size) {
            if (!moveItemStackTo(stack, size, slots.size(), true)) return ItemStack.EMPTY;
        } else {
            if (!FoodContainerItem.isFood(p, stack) || !moveItemStackTo(stack, 0, size, false)) return ItemStack.EMPTY;
        }
        if (stack.isEmpty()) slot.setByPlayer(ItemStack.EMPTY);
        else slot.setChanged();
        return copy;
    }

    @Override
    public boolean stillValid(Player p) {
        return bag().getItem() instanceof FoodContainerItem;
    }

    @Override
    public void removed(Player p) {
        super.removed(p);
        save();
    }
}
