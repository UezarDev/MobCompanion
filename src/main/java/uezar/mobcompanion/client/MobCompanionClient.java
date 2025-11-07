package uezar.mobcompanion.client;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry;
import uezar.mobcompanion.MobCompanion;
import uezar.mobcompanion.network.PovRequestPacket;
import uezar.mobcompanion.util.DataServer;
import uezar.mobcompanion.util.PovCapture;
import uezar.mobcompanion.util.PovCache;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.HandledScreens;
import net.minecraft.screen.ScreenHandlerType;

import java.util.HashMap;
import java.util.Map;
import uezar.mobcompanion.util.ModLogger;

public class MobCompanionClient implements ClientModInitializer {
    private static final Map<Integer, String> LAST_LOGGED_ACTION = new HashMap<>();

    @Override
    public void onInitializeClient() {
        // Register renderer
        EntityRendererRegistry.register(MobCompanion.MOB_COMPANION, MobCompanionEntityRenderer::new);

        boolean started = DataServer.ensureStarted();
        if (started) {
            ModLogger.debug("[MobCompanion] WebSocket server started on ws://localhost:8765");
        }

        PlayerInputRecorder.register();

        // CORRECT: Register packet receiver with proper handler
        ClientPlayNetworking.registerGlobalReceiver(
            PovRequestPacket.ID,
            (PovRequestPacket payload, ClientPlayNetworking.Context context) -> {
                MinecraftClient client = context.client();
                client.execute(() -> {
                    String previous = LAST_LOGGED_ACTION.get(payload.entityId());
                    boolean shouldLog = previous == null || !previous.equals(payload.action());
                        if (shouldLog) {
                            LAST_LOGGED_ACTION.put(payload.entityId(), payload.action());
                            ModLogger.debug("[RECV] Action: " + payload.action() + " | Entity: " + payload.entityId());
                        }
                    var world = client.world;
                    if (world == null) return;

                    var entity = world.getEntityById(payload.entityId());
                        if (entity instanceof uezar.mobcompanion.entity.MobCompanionEntity mob) {
                        byte[] pov = PovCapture.captureFromEntity(mob);
                        if (pov != null) {
                            PovCache.store(mob.getUuid(), pov);
                            if (DataServer.getInstance() != null) {
                                // payload.inventoryJson() contains a JSON string mapping item ids to counts
                                DataServer.getInstance().sendFrame(
                                    mob.getUuid(),
                                    mob.getDisplayName().getString(),
                                    pov,
                                    mob.getPos(),
                                    payload.action(),
                                    payload.blockInFront(),
                                    payload.inventoryJson()
                                );
                                if (shouldLog) {
                                    ModLogger.debug("[SENT] POV to Python: " + pov.length + " bytes");
                                }
                            }
                        }
                    }
                });
            }
        );

        // Register client HandledScreen for the generic 9x4 handler so our MobCompanionScreen shows when the server opens it.
        try {
            HandledScreens.register(ScreenHandlerType.GENERIC_9X4, MobCompanionScreen::new);
        } catch (IllegalStateException e) {
            // Some environments or other mods may register GENERIC_9X4 already; skip if duplicate.
            ModLogger.debug("[MobCompanion] Skipping HandledScreen registration for GENERIC_9X4: " + e.getMessage());
        }
    }
}