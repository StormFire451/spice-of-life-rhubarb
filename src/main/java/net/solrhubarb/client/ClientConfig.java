package net.solrhubarb.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.solrhubarb.CuisineConfig;
import net.solrhubarb.SolRhubarb;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** config/solrhubarb/client.json – display only. */
public final class ClientConfig {
    private static ClientConfig INSTANCE = new ClientConfig();

    public static ClientConfig get() {
        return INSTANCE;
    }

    public boolean showTooltip = true;
    public boolean showChangeInTooltip = true;
    public boolean showLastEaten = true;
    public boolean showExcludedNote = true;
    public boolean showInactiveBenefits = true;
    public boolean showInactiveDetriments = true;
    public boolean showInventoryButton = false;
    public int inventoryButtonX = 130;
    public int inventoryButtonY = 62;
    public int inventoryButtonWidth = 24;
    public int inventoryButtonHeight = 16;

    public static void load() {
        Path file = CuisineConfig.dir().resolve("client.json");
        ClientConfig cfg = new ClientConfig();
        try {
            Files.createDirectories(file.getParent());
            if (Files.exists(file)) {
                JsonObject obj = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
                cfg = CuisineConfig.GSON.fromJson(obj, ClientConfig.class);
            }
            String out = CuisineConfig.GSON.toJson(cfg);
            if (!Files.exists(file) || !Files.readString(file, StandardCharsets.UTF_8).equals(out))
                Files.writeString(file, out, StandardCharsets.UTF_8);
        } catch (Exception e) {
            SolRhubarb.LOGGER.error("Could not read {}", file, e);
        }
        INSTANCE = cfg;
    }
}
