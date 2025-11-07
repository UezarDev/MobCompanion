package uezar.mobcompanion.client;

import java.util.LinkedHashMap;
import java.util.Map;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.item.ItemStack;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;
import uezar.mobcompanion.util.DataServer;
import uezar.mobcompanion.util.ModLogger;
import uezar.mobcompanion.util.PovCapture;

/**
 * Records local player inputs and POV frames for expert dataset collection.
 */
public final class PlayerInputRecorder {
    private static final KeyBinding TOGGLE_RECORDING = KeyBindingHelper.registerKeyBinding(
        new KeyBinding(
            "key.mobcompanion.toggle_recording",
            InputUtil.Type.KEYSYM,
            GLFW.GLFW_KEY_UNKNOWN,
            "category.mobcompanion"
        )
    );

    private static boolean recording;
    private static int frameIndex;
    private static boolean activeMessageShown;
    private static int waitingMessageCooldown;

    private PlayerInputRecorder() {}

    public static void register() {
        ClientTickEvents.END_CLIENT_TICK.register(PlayerInputRecorder::onClientTick);
    }

    private static void onClientTick(MinecraftClient client) {
        while (TOGGLE_RECORDING.wasPressed()) {
            recording = !recording;
            frameIndex = 0;
            ModLogger.debug("player recording " + (recording ? "enabled" : "disabled"));
            activeMessageShown = false;
            waitingMessageCooldown = 0;
            if (recording) {
                sendStatus(client, "message.mobcompanion.recording.enabled");
            } else {
                sendStatus(client, "message.mobcompanion.recording.disabled");
            }
        }

        if (!recording) {
            return;
        }

        if (client == null || client.player == null || client.world == null) {
            return;
        }

        DataServer server = DataServer.getInstance();
        if (server == null) {
            return;
        }

        if (!server.hasActiveConnection()) {
            if (waitingMessageCooldown <= 0) {
                sendStatus(client, "message.mobcompanion.recording.waiting");
                waitingMessageCooldown = 40; // roughly every 2 seconds
            } else {
                waitingMessageCooldown--;
            }
            return;
        }
        waitingMessageCooldown = 0;

        byte[] pov = PovCapture.captureFromEntity(client.player);
        if (pov == null) {
            return;
        }

        int[] controls = sampleControls(client);
        float[] look = new float[]{client.player.getYaw(), client.player.getPitch()};
        double[] pos = new double[]{client.player.getX(), client.player.getY(), client.player.getZ()};
        Map<String, Integer> inventoryCounts = sampleInventory(client);

        server.sendPlayerFrame(frameIndex++, pov, controls, look, pos, inventoryCounts, true);

        if (!activeMessageShown) {
            sendStatus(client, "message.mobcompanion.recording.active");
            activeMessageShown = true;
        }
    }

    private static int[] sampleControls(MinecraftClient client) {
        var options = client.options;
        // For mouse buttons (use / attack) prefer a resilient check that
        // captures very short clicks. `wasPressed()` returns true if the
        // binding was pressed since last poll, while `isPressed()` is the
        // current held state. Check both to avoid missing brief clicks.
        boolean usePressed = options.useKey.isPressed() || options.useKey.wasPressed();
        boolean attackPressed = options.attackKey.isPressed() || options.attackKey.wasPressed();
        return new int[]{
            options.forwardKey.isPressed() ? 1 : 0,
            options.backKey.isPressed() ? 1 : 0,
            options.leftKey.isPressed() ? 1 : 0,
            options.rightKey.isPressed() ? 1 : 0,
            options.jumpKey.isPressed() ? 1 : 0,
            options.sneakKey.isPressed() ? 1 : 0,
            options.sprintKey.isPressed() ? 1 : 0,
            usePressed ? 1 : 0,
            attackPressed ? 1 : 0
        };
    }

    private static Map<String, Integer> sampleInventory(MinecraftClient client) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        var inventory = client.player.getInventory();
        for (int i = 0; i < inventory.size(); i++) {
            ItemStack stack = inventory.getStack(i);
            if (stack.isEmpty()) {
                continue;
            }
            String key = stack.getItem().getTranslationKey();
            counts.merge(key, stack.getCount(), Integer::sum);
        }
        return counts;
    }

    private static void sendStatus(MinecraftClient client, String translationKey) {
        if (client != null && client.player != null) {
            client.player.sendMessage(Text.translatable(translationKey), true);
        }
    }
}
