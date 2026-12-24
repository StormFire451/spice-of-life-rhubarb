package net.solrhubarb.item;

import net.solrhubarb.CuisineEvents;
import net.solrhubarb.food.Diet;
import net.solrhubarb.food.FoodValues;
import net.minecraft.ChatFormatting;
import net.minecraft.core.NonNullList;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.UseAnim;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;

import java.util.List;

/**
 * Lunchbag / lunchbox / golden lunchbox. Holds food; using it eats whichever stored food
 * raises your diversity the most. Sneak + use opens it. Using it on a chest pulls food in.
 */
public class FoodContainerItem extends Item {
    public final int slots;

    public FoodContainerItem(int slots) {
        super(new Properties().stacksTo(1).component(DataComponents.CONTAINER, ItemContainerContents.EMPTY));
        this.slots = slots;
    }

    // ------------------------------------------------------------------ contents

    public static NonNullList<ItemStack> contents(ItemStack bag, int size) {
        NonNullList<ItemStack> list = NonNullList.withSize(size, ItemStack.EMPTY);
        ItemContainerContents c = bag.getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY);
        c.copyInto(list);
        return list;
    }

    public static void setContents(ItemStack bag, List<ItemStack> items) {
        bag.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(items));
    }

    public static boolean isFood(Player player, ItemStack stack) {
        return !stack.isEmpty() && !(stack.getItem() instanceof FoodContainerItem) && stack.getFoodProperties(player) != null;
    }

    /** Slot of the stored food that raises diversity the most, or -1. */
    public static int bestSlot(Player player, List<ItemStack> items) {
        return bestSlot(player, items, false);
    }

    /** @param ignoreHunger also consider foods the player can't eat right now (for the tooltip preview). */
    public static int bestSlot(Player player, List<ItemStack> items, boolean ignoreHunger) {
        boolean client = player.level().isClientSide;
        List<net.solrhubarb.food.Meal> eaten = client ? net.solrhubarb.client.ClientData.historyOrEmpty() : CuisineEvents.history(player).list();
        int best = -1;
        double bestGain = -Double.MAX_VALUE;
        for (int i = 0; i < items.size(); i++) {
            ItemStack s = items.get(i);
            if (!isFood(player, s)) continue;
            FoodProperties fp = s.getFoodProperties(player);
            if (!ignoreHunger && !player.canEat(fp.canAlwaysEat()) && !player.isCreative()) continue;
            double gain = FoodValues.isFood(client, s.getItem()) ? Diet.simulate(eaten, s.getItem(), client) : 0;
            if (gain > bestGain) {
                bestGain = gain;
                best = i;
            }
        }
        return best;
    }

    public ItemStack bestFood(Player player, ItemStack bag) {
        return bestFood(player, bag, false);
    }

    public ItemStack bestFood(Player player, ItemStack bag, boolean ignoreHunger) {
        NonNullList<ItemStack> items = contents(bag, slots);
        int i = bestSlot(player, items, ignoreHunger);
        return i < 0 ? ItemStack.EMPTY : items.get(i);
    }

    // ------------------------------------------------------------------ use

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack bag = player.getItemInHand(hand);
        if (player.isSecondaryUseActive()) {
            if (!level.isClientSide && player instanceof ServerPlayer sp) {
                sp.openMenu(new SimpleMenuProvider((id, inv, p) -> new FoodContainerMenu(id, inv, slots, hand), bag.getHoverName()),
                        buf -> {
                            buf.writeVarInt(slots);
                            buf.writeEnum(hand);
                        });
            }
            return InteractionResultHolder.sidedSuccess(bag, level.isClientSide);
        }
        if (bestFood(player, bag).isEmpty()) return InteractionResultHolder.fail(bag);
        player.startUsingItem(hand);
        return InteractionResultHolder.consume(bag);
    }

    @Override
    public int getUseDuration(ItemStack bag, LivingEntity entity) {
        if (entity instanceof Player p) {
            ItemStack food = bestFood(p, bag);
            if (!food.isEmpty()) return food.getUseDuration(entity);
        }
        return 32;
    }

    @Override
    public UseAnim getUseAnimation(ItemStack bag) {
        return UseAnim.EAT;
    }

    @Override
    public ItemStack finishUsingItem(ItemStack bag, Level level, LivingEntity entity) {
        if (level.isClientSide || !(entity instanceof ServerPlayer player)) return bag;
        NonNullList<ItemStack> items = contents(bag, slots);
        int slot = bestSlot(player, items);
        if (slot < 0) return bag;
        ItemStack stored = items.get(slot);
        ItemStack one = stored.copyWithCount(1);
        Item food = one.getItem();
        ItemStack leftover = one.finishUsingItem(level, player);
        if (!player.getAbilities().instabuild) stored.shrink(1);
        setContents(bag, items);
        if (FoodValues.isFood(false, food)) CuisineEvents.eat(player, food);
        if (!leftover.isEmpty() && leftover.getItem() != food && !player.getInventory().add(leftover)) player.drop(leftover, false);
        return bag;
    }

    /** Pull food out of a chest (or any block inventory) into the bag. */
    @Override
    public InteractionResult useOn(UseOnContext ctx) {
        Player player = ctx.getPlayer();
        if (player == null || player.isSecondaryUseActive()) return InteractionResult.PASS;
        IItemHandler handler = ctx.getLevel().getCapability(Capabilities.ItemHandler.BLOCK, ctx.getClickedPos(), ctx.getClickedFace());
        if (handler == null) return InteractionResult.PASS;
        if (ctx.getLevel().isClientSide) return InteractionResult.SUCCESS;
        ItemStack bag = ctx.getItemInHand();
        NonNullList<ItemStack> items = contents(bag, slots);
        int moved = 0;
        for (int i = 0; i < handler.getSlots(); i++) {
            ItemStack in = handler.getStackInSlot(i);
            if (!isFood(player, in)) continue;
            int room = roomFor(items, in);
            if (room <= 0) continue;
            ItemStack taken = handler.extractItem(i, room, false);
            moved += taken.getCount();
            insert(items, taken);
        }
        setContents(bag, items);
        if (moved > 0) player.playNotifySound(SoundEvents.BUNDLE_INSERT, net.minecraft.sounds.SoundSource.PLAYERS, 0.8f, 1f);
        return InteractionResult.SUCCESS;
    }

    private static int roomFor(List<ItemStack> items, ItemStack in) {
        int room = 0;
        for (ItemStack s : items) {
            if (s.isEmpty()) room += in.getMaxStackSize();
            else if (ItemStack.isSameItemSameComponents(s, in)) room += s.getMaxStackSize() - s.getCount();
        }
        return Math.min(room, in.getCount());
    }

    private static void insert(List<ItemStack> items, ItemStack in) {
        for (ItemStack s : items) {
            if (in.isEmpty()) return;
            if (!s.isEmpty() && ItemStack.isSameItemSameComponents(s, in)) {
                int n = Math.min(in.getCount(), s.getMaxStackSize() - s.getCount());
                s.grow(n);
                in.shrink(n);
            }
        }
        for (int i = 0; i < items.size() && !in.isEmpty(); i++) {
            if (items.get(i).isEmpty()) {
                items.set(i, in.copy());
                in.setCount(0);
            }
        }
    }

    @Override
    public void appendHoverText(ItemStack bag, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        NonNullList<ItemStack> items = contents(bag, slots);
        long filled = items.stream().filter(s -> !s.isEmpty()).count();
        tooltip.add(Component.translatable("item.solrhubarb.container.slots", filled, slots).withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("item.solrhubarb.container.open",
                Component.keybind("key.sneak"), Component.keybind("key.use")).withStyle(ChatFormatting.DARK_GRAY));
    }
}
