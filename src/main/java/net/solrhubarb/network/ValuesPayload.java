package net.solrhubarb.network;

import net.solrhubarb.SolRhubarb;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;

import java.util.List;

/** Server → client: every food's complexity, excluded foods, and the settings (as JSON) the tooltip/book need. */
public record ValuesPayload(List<Item> items, List<Float> values, List<Item> excluded, String settingsJson) implements CustomPacketPayload {
    public static final Type<ValuesPayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(SolRhubarb.MODID, "values"));
    private static final StreamCodec<RegistryFriendlyByteBuf, Item> ITEM = ByteBufCodecs.registry(Registries.ITEM);
    public static final StreamCodec<RegistryFriendlyByteBuf, ValuesPayload> CODEC = StreamCodec.composite(
            ITEM.apply(ByteBufCodecs.list()), ValuesPayload::items,
            ByteBufCodecs.FLOAT.apply(ByteBufCodecs.list()), ValuesPayload::values,
            ITEM.apply(ByteBufCodecs.list()), ValuesPayload::excluded,
            ByteBufCodecs.stringUtf8(1 << 20), ValuesPayload::settingsJson,
            ValuesPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
