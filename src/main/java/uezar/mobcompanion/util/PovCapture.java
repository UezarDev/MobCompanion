package uezar.mobcompanion.util;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.Framebuffer;
import net.minecraft.client.gl.SimpleFramebuffer;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.entity.Entity;

public class PovCapture {
    private static Framebuffer fbo;
    private static final int WIDTH = 64;
    private static final int HEIGHT = 64;

    public static byte[] captureFromEntity(Entity entity) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.world == null || mc.worldRenderer == null || mc.getFramebuffer() == null) return null;

    // Create or resize FBO using a simple off-screen framebuffer sized for the capture
        if (fbo == null || fbo.textureWidth != WIDTH || fbo.textureHeight != HEIGHT) {
            if (fbo != null) {
                fbo.delete();
            }
            fbo = new SimpleFramebuffer(WIDTH, HEIGHT, true, false);
        } else {
            fbo.resize(WIDTH, HEIGHT, false);
        }

        fbo.clear(false);
        fbo.beginWrite(true);

        // Save camera state
        Entity oldCamera = mc.gameRenderer.getCamera().getFocusedEntity();
        float oldPitch = mc.cameraEntity.getPitch();
        float oldYaw = mc.cameraEntity.getYaw();

        // Set camera to entity
        mc.gameRenderer.getCamera().update(mc.world, entity, true, false, mc.getRenderTickCounter().getTickDelta(true));

        // Render world to FBO (use the current API which accepts only a RenderTickCounter)
        mc.gameRenderer.renderWorld(mc.getRenderTickCounter());

        // Restore camera
        mc.gameRenderer.getCamera().update(mc.world, oldCamera, true, false, mc.getRenderTickCounter().getTickDelta(true));
        mc.cameraEntity.setPitch(oldPitch);
        mc.cameraEntity.setYaw(oldYaw);

        fbo.endWrite();

        byte[] pixels = new byte[WIDTH * HEIGHT * 3];
        fbo.beginRead();
        try (NativeImage img = new NativeImage(fbo.textureWidth, fbo.textureHeight, false)) {
            RenderSystem.bindTexture(fbo.getColorAttachment());
            img.loadFromTextureImage(0, false);
            img.mirrorVertically();
            int idx = 0;
            for (int y = 0; y < HEIGHT; y++) {
                for (int x = 0; x < WIDTH; x++) {
                    int color = img.getColor(x, y);
                    pixels[idx++] = (byte) ((color >> 16) & 0xFF);
                    pixels[idx++] = (byte) ((color >> 8) & 0xFF);
                    pixels[idx++] = (byte) (color & 0xFF);
                }
            }
        }
        fbo.endRead();
        mc.getFramebuffer().beginWrite(true);

        return pixels;
    }
}