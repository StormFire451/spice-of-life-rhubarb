package net.solrhubarb;

import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;

import java.util.ArrayList;
import java.util.List;

/**
 * One config pattern for items:
 * <ul>
 *   <li>{@code minecraft:apple} – one item</li>
 *   <li>{@code #c:foods/fruit} – an item tag</li>
 *   <li>{@code farmersdelight:*} – every item of a mod</li>
 *   <li>{@code *} – everything</li>
 * </ul>
 */
public final class ItemMatcher {
    private final String raw;
    private final ResourceLocation id;
    private final TagKey<Item> tag;
    private final String namespace;
    private final boolean all;

    private ItemMatcher(String raw) {
        this.raw = raw;
        String s = raw.trim();
        ResourceLocation id = null;
        TagKey<Item> tag = null;
        String ns = null;
        boolean all = false;
        if (s.equals("*")) {
            all = true;
        } else if (s.startsWith("#")) {
            ResourceLocation rl = ResourceLocation.tryParse(s.substring(1));
            if (rl != null) tag = TagKey.create(Registries.ITEM, rl);
        } else if (s.endsWith(":*")) {
            ns = s.substring(0, s.length() - 2);
        } else {
            id = ResourceLocation.tryParse(s);
        }
        this.id = id;
        this.tag = tag;
        this.namespace = ns;
        this.all = all;
    }

    public static ItemMatcher of(String pattern) {
        return new ItemMatcher(pattern == null ? "" : pattern);
    }

    public static List<ItemMatcher> list(List<String> patterns) {
        List<ItemMatcher> out = new ArrayList<>();
        if (patterns != null) for (String p : patterns) out.add(of(p));
        return out;
    }

    public static boolean any(List<ItemMatcher> matchers, Item item) {
        for (ItemMatcher m : matchers) if (m.matches(item)) return true;
        return false;
    }

    @SuppressWarnings("deprecation")
    public boolean matches(Item item) {
        if (all) return true;
        if (id != null) return id.equals(BuiltInRegistries.ITEM.getKey(item));
        if (namespace != null) return namespace.equals(BuiltInRegistries.ITEM.getKey(item).getNamespace());
        if (tag != null) {
            Holder<Item> h = item.builtInRegistryHolder();
            return h.is(tag);
        }
        return false;
    }

    @Override
    public String toString() {
        return raw;
    }
}
