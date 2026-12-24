package net.solrhubarb;

import net.solrhubarb.benefit.Benefits;
import net.solrhubarb.data.AppliedBenefits;
import net.solrhubarb.data.FoodHistory;
import net.solrhubarb.data.LegacyOnionHistory;
import net.solrhubarb.food.ComplexityCalculator;
import net.solrhubarb.food.FoodValues;
import net.solrhubarb.item.FoodContainerItem;
import net.solrhubarb.network.Network;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.OnDatapackSyncEvent;
import net.neoforged.neoforge.event.entity.living.LivingEntityUseItemEvent;
import net.neoforged.neoforge.event.entity.living.MobEffectEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;

public final class CuisineEvents {

    public static FoodHistory history(Player player) {
        return player.getData(SolRhubarb.HISTORY);
    }

    public static AppliedBenefits applied(Player player) {
        return player.getData(SolRhubarb.APPLIED);
    }

    public static boolean active(Player player) {
        return !CuisineConfig.get().survivalOnly || (!player.isCreative() && !player.isSpectator());
    }

    // ------------------------------------------------------------------ values

    /** Recomputes every food's complexity and tells every client. */
    public static int recompute(MinecraftServer server) {
        ComplexityCalculator calc = new ComplexityCalculator(server);
        FoodValues.setServer(calc.computeAll());
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            FoodHistory h = history(p);
            h.trim(CuisineConfig.get().trackCount);
            h.invalidate();
            refresh(p);
        }
        Network.sendValuesToAll(server);
        return FoodValues.server().size();
    }

    /** A seagull that grabbed a lunch bag keeps it until killed, then always drops it (and never despawns meanwhile). */
    @SubscribeEvent
    public static void seagullTookBag(net.neoforged.neoforge.event.entity.living.LivingEquipmentChangeEvent e) {
        if (e.getSlot() != net.minecraft.world.entity.EquipmentSlot.MAINHAND || e.getEntity().level().isClientSide) return;
        if (!(e.getEntity() instanceof net.minecraft.world.entity.Mob mob) || !SolRhubarb.isStealableBag(e.getTo())) return;
        if (!"alexsmobs:seagull".equals(BuiltInRegistries.ENTITY_TYPE.getKey(mob.getType()).toString())) return;
        mob.setDropChance(net.minecraft.world.entity.EquipmentSlot.MAINHAND, 2.0f);
        mob.setPersistenceRequired();
    }

    @SubscribeEvent
    public static void onServerStarted(ServerStartedEvent event) {
        recompute(event.getServer());
        if (Boolean.getBoolean("solrhubarb.selftest")) {
            FoodDump.write(event.getServer().getServerDirectory().resolve("solrhubarb-dump.csv"));
            migrationSelfTest(event.getServer());
            if (!SolRhubarb.SERVER_ONLY) lunchSelfTest(event.getServer());
            SolRhubarb.LOGGER.info("Self-test done, stopping server");
            event.getServer().halt(false);
        }
    }

    /** Dev check: upgrade recipes keep the food inside, and the seagull patch is applied when Alex's Mobs is present. */
    private static void lunchSelfTest(MinecraftServer server) {
        var provider = server.registryAccess();
        ItemStack bag = new ItemStack(SolRhubarb.LUNCHBAG.get());
        FoodContainerItem.setContents(bag, java.util.List.of(new ItemStack(Items.BREAD, 3), new ItemStack(Items.APPLE)));
        ItemStack gold = new ItemStack(Items.GOLD_INGOT);
        java.util.List<ItemStack> grid = java.util.List.of(ItemStack.EMPTY, gold, ItemStack.EMPTY, gold, bag, gold, gold, gold, gold);
        var input = net.minecraft.world.item.crafting.CraftingInput.of(3, 3, grid);
        var match = server.getRecipeManager().getRecipeFor(net.minecraft.world.item.crafting.RecipeType.CRAFTING, input, server.overworld());
        ItemStack box = match.map(r -> r.value().assemble(input, provider)).orElse(ItemStack.EMPTY);
        long kept = box.getOrDefault(net.minecraft.core.component.DataComponents.CONTAINER,
                net.minecraft.world.item.component.ItemContainerContents.EMPTY).nonEmptyStream().count();
        SolRhubarb.LOGGER.info("Self-test lunch: bag+gold -> {} keeping {} stacks (expect lunchbox, 2): {}", box.getItem(), kept,
                box.is(SolRhubarb.LUNCHBOX.get()) && kept == 2 ? "OK" : "FAIL");
        java.util.List<ItemStack> grid2 = new java.util.ArrayList<>(grid);
        grid2.set(4, box);
        var input2 = net.minecraft.world.item.crafting.CraftingInput.of(3, 3, grid2);
        ItemStack golden = server.getRecipeManager().getRecipeFor(net.minecraft.world.item.crafting.RecipeType.CRAFTING, input2, server.overworld())
                .map(r -> r.value().assemble(input2, provider)).orElse(ItemStack.EMPTY);
        SolRhubarb.LOGGER.info("Self-test lunch: box+gold -> {}: {}", golden.getItem(), golden.is(SolRhubarb.GOLDEN_LUNCHBOX.get()) ? "OK" : "FAIL");
        java.util.List<ItemStack> paper = new java.util.ArrayList<>(java.util.Collections.nCopies(9, new ItemStack(Items.PAPER)));
        paper.set(0, ItemStack.EMPTY); paper.set(2, ItemStack.EMPTY); paper.set(4, ItemStack.EMPTY);
        var input3 = net.minecraft.world.item.crafting.CraftingInput.of(3, 3, paper);
        ItemStack madeBag = server.getRecipeManager().getRecipeFor(net.minecraft.world.item.crafting.RecipeType.CRAFTING, input3, server.overworld())
                .map(r -> r.value().assemble(input3, provider)).orElse(ItemStack.EMPTY);
        SolRhubarb.LOGGER.info("Self-test lunch: 6 paper -> {}: {}", madeBag.getItem(), madeBag.is(SolRhubarb.LUNCHBAG.get()) ? "OK" : "FAIL");
        SolRhubarb.LOGGER.info("Self-test lunch: stealable full bag={} empty bag={} full box={} (expect true false false)",
                SolRhubarb.isStealableBag(bag), SolRhubarb.isStealableBag(new ItemStack(SolRhubarb.LUNCHBAG.get())), SolRhubarb.isStealableBag(box));
        try {
            Class<?> ai = Class.forName("com.github.alexthe666.alexsmobs.entity.ai.SeagullAIStealFromPlayers");
            boolean patched = java.util.Arrays.stream(ai.getDeclaredMethods()).anyMatch(m -> m.getName().contains("lunchBagIsFood"));
            SolRhubarb.LOGGER.info("Self-test lunch: seagull patch {}", patched ? "OK" : "FAIL");
        } catch (ClassNotFoundException e) {
            SolRhubarb.LOGGER.info("Self-test lunch: Alex's Mobs not present, seagull patch skipped");
        }
    }

    /** Dev check: an Onion-format saved list (newest first) must give Onion's own total after migrating. */
    private static void migrationSelfTest(MinecraftServer server) {
        var provider = server.registryAccess();
        net.minecraft.nbt.ListTag onionSave = new net.minecraft.nbt.ListTag();
        for (Item it : new Item[]{Items.BREAD, Items.APPLE, Items.BREAD, Items.COOKED_BEEF, Items.GOLDEN_APPLE})
            onionSave.add(new ItemStack(it).save(provider));
        LegacyOnionHistory legacy = new LegacyOnionHistory();
        legacy.deserializeNBT(provider, onionSave);
        java.util.List<net.solrhubarb.food.Meal> meals = new java.util.ArrayList<>();
        for (Item it : legacy.items) meals.add(new net.solrhubarb.food.Meal(it, net.solrhubarb.food.OnionFormula.value(it)));
        FoodHistory h = new FoodHistory();
        h.setAll(meals, CuisineConfig.get().trackCount);
        // round trip through our own save format
        FoodHistory loaded = new FoodHistory();
        loaded.deserializeNBT(provider, h.serializeNBT(provider));
        SolRhubarb.LOGGER.info("MIGRATION TEST: onion values {} -> diversity {} (expected 8.680319 with trackCount 500)",
                loaded.list().stream().map(m -> String.format(java.util.Locale.ROOT, "%s=%.4f", BuiltInRegistries.ITEM.getKey(m.item()).getPath(), m.onionValue())).toList(),
                String.format(java.util.Locale.ROOT, "%.6f", loaded.diversity()));
        loaded.add(Items.BREAD, CuisineConfig.get().trackCount);
        SolRhubarb.LOGGER.info("MIGRATION TEST: after eating bread with the new values -> diversity {} (bread now {})",
                String.format(java.util.Locale.ROOT, "%.6f", loaded.diversity()), FoodValues.value(false, Items.BREAD));
    }

    /** After /reload: recipes and tags may have changed. With a player: that player is joining. */
    @SubscribeEvent
    public static void onDatapackSync(OnDatapackSyncEvent event) {
        if (event.getPlayer() == null) {
            recompute(event.getPlayerList().getServer());
        } else {
            Network.sendValues(event.getPlayer());
        }
    }

    // ------------------------------------------------------------------ player lifecycle

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        Benefits.removeLegacyOnion(player);
        migrateOnion(player);
        Network.sendValues(player);
        refresh(player);
    }

    private static void migrateOnion(ServerPlayer player) {
        if (SolRhubarb.LEGACY_HISTORY == null || !player.hasData(SolRhubarb.LEGACY_HISTORY)) return;
        LegacyOnionHistory legacy = player.getData(SolRhubarb.LEGACY_HISTORY);
        FoodHistory h = history(player);
        if (h.list().isEmpty() && !legacy.items.isEmpty()) {
            java.util.List<net.solrhubarb.food.Meal> meals = new java.util.ArrayList<>();
            for (Item it : legacy.items) meals.add(new net.solrhubarb.food.Meal(it, net.solrhubarb.food.OnionFormula.value(it)));
            h.setAll(meals, CuisineConfig.get().trackCount);
            SolRhubarb.LOGGER.info("Moved {} eaten foods from Spice of Life Onion for {}", legacy.items.size(), player.getGameProfile().getName());
        }
        player.removeData(SolRhubarb.LEGACY_HISTORY);
    }

    @SubscribeEvent
    public static void onClone(PlayerEvent.Clone event) {
        Player old = event.getOriginal();
        Player now = event.getEntity();
        if (!event.isWasDeath() || !CuisineConfig.get().resetOnDeath) {
            history(now).setAll(history(old).list(), CuisineConfig.get().trackCount);
        }
        if (!event.isWasDeath()) {
            AppliedBenefits a = applied(now);
            a.attributes.addAll(applied(old).attributes);
            a.effects.putAll(applied(old).effects);
        }
    }

    @SubscribeEvent
    public static void onRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) refresh(player);
    }

    @SubscribeEvent
    public static void onDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) refresh(player);
    }

    /** Our effects stay while their threshold is met: milk and similar cures don't remove them. */
    @SubscribeEvent
    public static void onEffectRemove(MobEffectEvent.Remove event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || event.getEffect() == null) return;
        AppliedBenefits a = applied(player);
        if (a.removing) return;
        ResourceLocation id = BuiltInRegistries.MOB_EFFECT.getKey(event.getEffect().value());
        if (id != null && a.effects.containsKey(id) && player.isAlive()) event.setCanceled(true);
    }

    // ------------------------------------------------------------------ eating

    @SubscribeEvent
    public static void onFinishUsing(LivingEntityUseItemEvent.Finish event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        ItemStack used = event.getItem();
        if (used.getItem() instanceof FoodContainerItem) return; // the container records the real food itself
        if (!FoodValues.isFood(false, used.getItem())) return;
        eat(player, used.getItem());
    }

    /** Eating a placed cake (one slice). With Farmer's Delight it counts as its cake slice item, like Onion. */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        if (event.isCanceled() || event.getLevel().isClientSide || event.getHand() != InteractionHand.MAIN_HAND) return;
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        if (!event.getLevel().getBlockState(event.getPos()).is(Blocks.CAKE) || !player.canEat(false)) return;
        Item slice = BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath("farmersdelight", "cake_slice"));
        eat(player, slice != Items.AIR && FoodValues.isFood(false, slice) ? slice : Items.CAKE);
    }

    public static void eat(ServerPlayer player, Item food) {
        if (!active(player)) return;
        CuisineConfig cfg = CuisineConfig.get();
        if (!FoodValues.allowed(false, food) && !cfg.excludedFoodsTakeSlot) return;
        history(player).add(food, cfg.trackCount);
        refresh(player);
    }

    /** Re-applies rewards and re-sends the eaten list. */
    public static void refresh(ServerPlayer player) {
        FoodHistory h = history(player);
        if (active(player)) Benefits.update(player, h, applied(player));
        Network.sendHistory(player, h.list());
    }

    private CuisineEvents() {}
}
