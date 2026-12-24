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

/** Server → client: the player's eaten list, newest first; onion = carried-over Onion value or NaN. */
public record HistoryPayload(List<Item> eaten, List<Float> onion) implements CustomPacketPayload {
    public static final Type<HistoryPayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(SolRhubarb.MODID, "history"));
    public static final StreamCodec<RegistryFriendlyByteBuf, HistoryPayload> CODEC = StreamCodec.composite(
            ByteBufCodecs.registry(Registries.ITEM).apply(ByteBufCodecs.list()), HistoryPayload::eaten,
            ByteBufCodecs.FLOAT.apply(ByteBufCodecs.list()), HistoryPayload::onion,
            HistoryPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
