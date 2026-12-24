package net.solrhubarb;

import com.mojang.logging.LogUtils;
import net.solrhubarb.data.AppliedBenefits;
import net.solrhubarb.data.FoodHistory;
import net.solrhubarb.data.LegacyOnionHistory;
import net.solrhubarb.item.FoodBookItem;
import net.solrhubarb.item.FoodContainerItem;
import net.solrhubarb.item.FoodContainerMenu;
import net.solrhubarb.item.UpgradeContainerRecipe;
import net.solrhubarb.network.Network;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.extensions.IMenuTypeExtension;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;
import net.neoforged.neoforge.registries.RegisterEvent;
import org.slf4j.Logger;

import java.util.function.Supplier;

@Mod(SolRhubarb.MODID)
public final class SolRhubarb {
    public static final String MODID = "solrhubarb";
    public static final Logger LOGGER = LogUtils.getLogger();

    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(MODID);
    public static final Supplier<Item> FOOD_BOOK = ITEMS.register("food_book", FoodBookItem::new);
    public static final Supplier<Item> LUNCHBAG = ITEMS.register("lunchbag", () -> new FoodContainerItem(5));
    public static final Supplier<Item> LUNCHBOX = ITEMS.register("lunchbox", () -> new FoodContainerItem(9));
    public static final Supplier<Item> GOLDEN_LUNCHBOX = ITEMS.register("golden_lunchbox", () -> new FoodContainerItem(14));

    public static final DeferredRegister<MenuType<?>> MENUS = DeferredRegister.create(Registries.MENU, MODID);
    public static final Supplier<MenuType<FoodContainerMenu>> FOOD_CONTAINER_MENU = MENUS.register("food_container",
            () -> IMenuTypeExtension.create(FoodContainerMenu::fromNetwork));

    public static final DeferredRegister<RecipeSerializer<?>> SERIALIZERS = DeferredRegister.create(Registries.RECIPE_SERIALIZER, MODID);
    public static final Supplier<RecipeSerializer<UpgradeContainerRecipe>> UPGRADE_CONTAINER = SERIALIZERS.register("upgrade_food_container",
            UpgradeContainerRecipe.Serializer::new);
    public static final Supplier<RecipeSerializer<net.solrhubarb.item.ShapedUpgradeRecipe>> SHAPED_UPGRADE_CONTAINER = SERIALIZERS.register("shaped_upgrade_food_container",
            net.solrhubarb.item.ShapedUpgradeRecipe.Serializer::new);

    public static final DeferredRegister<AttachmentType<?>> ATTACHMENTS = DeferredRegister.create(NeoForgeRegistries.Keys.ATTACHMENT_TYPES, MODID);
    public static final Supplier<AttachmentType<FoodHistory>> HISTORY = ATTACHMENTS.register("history",
            () -> AttachmentType.serializable(FoodHistory::new).build());
    public static final Supplier<AttachmentType<AppliedBenefits>> APPLIED = ATTACHMENTS.register("applied_benefits",
            () -> AttachmentType.serializable(AppliedBenefits::new).build());

    /** Registered under Onion's namespace (only when Onion is absent) so saved food lists can be carried over. */
    public static final DeferredRegister<AttachmentType<?>> LEGACY = DeferredRegister.create(NeoForgeRegistries.Keys.ATTACHMENT_TYPES, "solonion");
    public static Supplier<AttachmentType<LegacyOnionHistory>> LEGACY_HISTORY;
    /** Read once at startup from common.json; changing it needs a restart. */
    public static boolean SERVER_ONLY = true;

    public SolRhubarb(IEventBus modBus) {
        CuisineConfig.load();
        SERVER_ONLY = CuisineConfig.get().serverOnly;
        if (!SERVER_ONLY) {
            // items, menu and recipe type exist on both sides, so clients must have the mod
            ITEMS.register(modBus);
            MENUS.register(modBus);
            SERIALIZERS.register(modBus);
            modBus.addListener(SolRhubarb::creativeTab);
        }
        ATTACHMENTS.register(modBus);
        if (!ModList.get().isLoaded("solonion")) {
            LEGACY_HISTORY = LEGACY.register("foodlist", () -> AttachmentType.serializable(LegacyOnionHistory::new).build());
            LEGACY.register(modBus);
            if (!SERVER_ONLY) modBus.addListener(SolRhubarb::aliases);
        }
        modBus.addListener(Network::register);
        NeoForge.EVENT_BUS.register(CuisineEvents.class);
        NeoForge.EVENT_BUS.addListener(CuisineCommand::register);
        if (FMLEnvironment.dist.isClient()) net.solrhubarb.client.CuisineClient.init(modBus);
        LOGGER.info("Spice of Life Rhubarb: {}", SERVER_ONLY ? "server-only mode (no items, players don't need the mod)" : "full mode (clients need the mod)");
    }

    /** Onion's items load as ours, contents included (both keep food in the vanilla container component). */
    private static void aliases(RegisterEvent event) {
        if (!event.getRegistryKey().equals(Registries.ITEM)) return;
        for (String name : new String[]{"food_book", "lunchbag", "lunchbox", "golden_lunchbox"}) {
            BuiltInRegistries.ITEM.addAlias(ResourceLocation.fromNamespaceAndPath("solonion", name), id(name));
        }
    }

    private static void creativeTab(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey() == CreativeModeTabs.FOOD_AND_DRINKS) {
            event.accept(FOOD_BOOK.get());
            event.accept(LUNCHBAG.get());
            event.accept(LUNCHBOX.get());
            event.accept(GOLDEN_LUNCHBOX.get());
        }
    }

    /** A lunch bag with food in it: the one container Alex's Mobs seagulls may steal. */
    public static boolean isStealableBag(net.minecraft.world.item.ItemStack stack) {
        if (SERVER_ONLY || stack.getItem() != LUNCHBAG.get()) return false;
        return stack.getOrDefault(net.minecraft.core.component.DataComponents.CONTAINER,
                net.minecraft.world.item.component.ItemContainerContents.EMPTY).nonEmptyStream().findAny().isPresent();
    }

    public static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(MODID, path);
    }
}
