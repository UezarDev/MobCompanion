package uezar.mobcompanion.util;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.fabricmc.api.EnvType;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.math.Vec3d;
import org.java_websocket.WebSocket;
import org.java_websocket.handshake.ClientHandshake;
import org.java_websocket.server.WebSocketServer;

import java.net.InetSocketAddress;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;

public class DataServer extends WebSocketServer {
    private static final int PORT = 8765;
    private static DataServer instance;

    private WebSocket connection;
    private boolean missingConnectionLogged;
    private int playerFrameCount;

    public static synchronized boolean ensureStarted() {
        if (instance != null) {
            ModLogger.debug("[DataServer] Already running");
            return false;
        }
        instance = new DataServer();
        return true;
    }

    public static DataServer getInstance() { return instance; }

    private DataServer() {
        super(new InetSocketAddress(PORT));
        ModLogger.debug("[DataServer] Initializing on port " + PORT);
        try {
            super.start();
            ModLogger.debug("[DataServer] Running on ws://localhost:" + PORT);
        } catch (Exception e) {
            // suppressed to avoid console noise
        }
    }

    @Override
    public void onOpen(WebSocket conn, ClientHandshake handshake) {
        this.connection = conn;
        this.missingConnectionLogged = false;
        this.playerFrameCount = 0;
        ModLogger.debug("[DataServer] Python client connected");
    }

    @Override
    public void onClose(WebSocket conn, int code, String reason, boolean remote) {
        this.connection = null;
        this.missingConnectionLogged = false;
        this.playerFrameCount = 0;
        ModLogger.debug("[DataServer] Connection closed: " + code + " (" + reason + ")");
    }

    @Override
    public void onMessage(WebSocket conn, String message) {
        try {
            var parsed = com.google.gson.JsonParser.parseString(message);
            if (!parsed.isJsonObject()) {
                return;
            }
            JsonObject obj = parsed.getAsJsonObject();
            if (!obj.has("cmd")) {
                return;
            }
            String cmd = obj.get("cmd").getAsString();
            if ("reload".equalsIgnoreCase(cmd)) {
                handleReloadCommand(conn, obj);
            } else if ("ping".equalsIgnoreCase(cmd)) {
                JsonObject pong = new JsonObject();
                pong.addProperty("event", "pong");
                conn.send(pong.toString());
            }
        } catch (Exception e) {
            ModLogger.debug("[DataServer] Failed to handle incoming message: " + e.getMessage());
        }
    }

    @Override
    public void onError(WebSocket conn, Exception ex) {
        // suppressed to avoid console noise
    }

    @Override
    public void onStart() {
        ModLogger.debug("[DataServer] Server thread active");
    }

    public void sendFrame(UUID entityUuid, String entityName, byte[] pov, Vec3d pos,
                          String action, String blockInFront, String inventoryJson) {
        if (connection == null || !connection.isOpen()) {
            if (!missingConnectionLogged) {
                ModLogger.debug("[DataServer] No active Python connection; skipping frame send");
                missingConnectionLogged = true;
            }
            return;
        }

        missingConnectionLogged = false;

        JsonObject json = new JsonObject();
        json.addProperty("frame_type", "mob");
        if (entityUuid != null) {
            json.addProperty("entity_uuid", entityUuid.toString());
        }
        if (entityName != null && !entityName.isEmpty()) {
            json.addProperty("entity_name", entityName);
        }
        json.addProperty("pov", Base64.getEncoder().encodeToString(pov));
        json.addProperty("x", pos.x);
        json.addProperty("y", pos.y);
        json.addProperty("z", pos.z);
        json.addProperty("action", action);
        json.addProperty("block_in_front", blockInFront);
        // attach inventory_counts if provided as a JSON string
        if (inventoryJson != null && !inventoryJson.isEmpty()) {
            try {
                var parsed = com.google.gson.JsonParser.parseString(inventoryJson).getAsJsonObject();
                json.add("inventory_counts", parsed);
            } catch (Exception e) {
                // fallback: include raw inventory string
                json.addProperty("inventory_counts_raw", inventoryJson);
            }
        }

        connection.send(json.toString());
    }

    public void sendPlayerFrame(int frameIndex, byte[] pov, int[] controls, float[] look, double[] pos,
                                Map<String, Integer> inventoryCounts, boolean expert) {
        if (connection == null || !connection.isOpen()) {
            if (!missingConnectionLogged) {
                ModLogger.debug("[DataServer] No active Python connection; skipping frame send");
                missingConnectionLogged = true;
            }
            return;
        }

        missingConnectionLogged = false;

        JsonObject json = new JsonObject();
        json.addProperty("frame_type", "player");
        json.addProperty("frame_index", frameIndex);
        json.addProperty("expert", expert);

        if (pov != null) {
            json.addProperty("pov", Base64.getEncoder().encodeToString(pov));
        }

        if (controls != null) {
            JsonArray controlsJson = new JsonArray();
            for (int control : controls) {
                controlsJson.add(control);
            }
            json.add("controls", controlsJson);
        }

        if (look != null && look.length >= 2) {
            JsonArray lookJson = new JsonArray();
            lookJson.add(look[0]);
            lookJson.add(look[1]);
            json.add("look", lookJson);
        }

        if (pos != null && pos.length >= 3) {
            json.addProperty("x", pos[0]);
            json.addProperty("y", pos[1]);
            json.addProperty("z", pos[2]);
        }

        if (inventoryCounts != null && !inventoryCounts.isEmpty()) {
            JsonObject invJson = new JsonObject();
            for (Map.Entry<String, Integer> entry : inventoryCounts.entrySet()) {
                invJson.addProperty(entry.getKey(), entry.getValue());
            }
            json.add("inventory_counts", invJson);
        }

        connection.send(json.toString());
        playerFrameCount++;
    }

    private void handleReloadCommand(WebSocket conn, JsonObject obj) {
        FabricLoader loader = FabricLoader.getInstance();
        if (loader.getEnvironmentType() != EnvType.CLIENT) {
            JsonObject resp = new JsonObject();
            resp.addProperty("event", "reload_result");
            resp.addProperty("ok", false);
            resp.addProperty("msg", "Reload is only supported on the client environment.");
            conn.send(resp.toString());
            return;
        }

        String policyArg = obj.has("policy") ? obj.get("policy").getAsString() : "config/mobcompanion/policy.onnx";
        String visionArg = obj.has("vision") ? obj.get("vision").getAsString() : "config/mobcompanion/vision.onnx";

        PathResolver resolver = new PathResolver(loader.getGameDir());
        java.nio.file.Path policyPath = resolver.resolve(policyArg);
        java.nio.file.Path visionPath = visionArg != null ? resolver.resolve(visionArg) : null;

        MinecraftClient client = MinecraftClient.getInstance();
        if (client == null) {
            JsonObject resp = new JsonObject();
            resp.addProperty("event", "reload_result");
            resp.addProperty("ok", false);
            resp.addProperty("msg", "Minecraft client unavailable for reload.");
            conn.send(resp.toString());
            return;
        }

        client.execute(() -> {
            var server = client.getServer();
            if (server == null) {
                JsonObject resp = new JsonObject();
                resp.addProperty("event", "reload_result");
                resp.addProperty("ok", false);
                resp.addProperty("msg", "Integrated server not running; cannot reload models.");
                conn.send(resp.toString());
                return;
            }

            server.execute(() -> {
                var agent = uezar.mobcompanion.entity.MobCompanionEntity.ensureAgentInstance();
                if (agent == null) {
                    JsonObject resp = new JsonObject();
                    resp.addProperty("event", "reload_result");
                    resp.addProperty("ok", false);
                    resp.addProperty("msg", "RLAgent not initialized; spawn a companion first.");
                    conn.send(resp.toString());
                    return;
                }

                boolean policyOk = policyPath != null && agent.reloadPolicy(policyPath);
                boolean visionOk = visionPath == null || agent.reloadVision(visionPath);

                JsonObject resp = new JsonObject();
                resp.addProperty("event", "reload_result");
                resp.addProperty("ok", policyOk && visionOk);
                resp.addProperty("policy", policyOk ? policyPath.toString() : "failed");
                resp.addProperty("vision", visionOk ? (visionPath != null ? visionPath.toString() : "skipped") : "failed");
                resp.addProperty("msg", (policyOk && visionOk) ? "Models reloaded" : "Model reload encountered issues");
                conn.send(resp.toString());
            });
        });
    }

    private static final class PathResolver {
        private final java.nio.file.Path base;

        private PathResolver(java.nio.file.Path base) {
            this.base = base;
        }

        private java.nio.file.Path resolve(String arg) {
            if (arg == null || arg.isEmpty()) {
                return null;
            }
            java.nio.file.Path candidate = java.nio.file.Path.of(arg);
            if (!candidate.isAbsolute()) {
                candidate = base.resolve(arg);
            }
            return candidate.normalize();
        }
    }

    public boolean hasActiveConnection() {
        return connection != null && connection.isOpen();
    }

    public int getPlayerFrameCount() {
        return playerFrameCount;
    }
}