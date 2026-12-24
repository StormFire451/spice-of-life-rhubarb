package net.solrhubarb.network;

import net.solrhubarb.CuisineConfig;
import net.solrhubarb.SolRhubarb;
import net.solrhubarb.food.FoodValue;
import net.solrhubarb.food.FoodValues;
import net.solrhubarb.food.Meal;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class Network {
    public static void register(RegisterPayloadHandlersEvent e) {
        // optional: players without the mod can join (server-only mode); we only send to clients that have it
        PayloadRegistrar r = e.registrar("1").optional();
        r.playToClient(ValuesPayload.TYPE, ValuesPayload.CODEC, (p, ctx) -> ctx.enqueueWork(() -> ClientReceiver.values(p)));
        r.playToClient(HistoryPayload.TYPE, HistoryPayload.CODEC, (p, ctx) -> ctx.enqueueWork(() -> ClientReceiver.history(p)));
    }

    public static ValuesPayload valuesPayload() {
        Map<Item, FoodValue> values = FoodValues.server();
        List<Item> items = new ArrayList<>(values.size());
        List<Float> floats = new ArrayList<>(values.size());
        for (var e : values.entrySet()) {
            items.add(e.getKey());
            floats.add(e.getValue().value());
        }
        String json = CuisineConfig.GSON.toJson(FoodValues.Settings.fromConfig());
        return new ValuesPayload(items, floats, new ArrayList<>(FoodValues.serverExcluded()), json);
    }

    public static void sendValues(ServerPlayer player) {
        if (player.connection != null && player.connection.hasChannel(ValuesPayload.TYPE)) PacketDistributor.sendToPlayer(player, valuesPayload());
    }

    public static void sendValuesToAll(MinecraftServer server) {
        ValuesPayload p = null;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (player.connection == null || !player.connection.hasChannel(ValuesPayload.TYPE)) continue;
            if (p == null) p = valuesPayload();
            PacketDistributor.sendToPlayer(player, p);
        }
    }

    public static void sendHistory(ServerPlayer player, List<Meal> eaten) {
        if (player.connection == null || !player.connection.hasChannel(HistoryPayload.TYPE)) return;
        List<Item> items = new ArrayList<>(eaten.size());
        List<Float> onion = new ArrayList<>(eaten.size());
        for (Meal m : eaten) {
            items.add(m.item());
            onion.add(m.onionValue());
        }
        PacketDistributor.sendToPlayer(player, new HistoryPayload(items, onion));
    }

    /** Keeps client classes out of the dedicated server. */
    static final class ClientReceiver {
        static void values(ValuesPayload p) {
            if (FMLEnvironment.dist.isClient()) net.solrhubarb.client.ClientData.receiveValues(p);
        }

        static void history(HistoryPayload p) {
            if (FMLEnvironment.dist.isClient()) net.solrhubarb.client.ClientData.receiveHistory(p);
        }
    }

    private Network() {
        SolRhubarb.LOGGER.debug("unused");
    }
}
