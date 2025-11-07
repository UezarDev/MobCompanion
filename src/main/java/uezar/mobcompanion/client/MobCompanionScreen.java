package uezar.mobcompanion.client;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;

public class MobCompanionScreen extends HandledScreen<ScreenHandler> {
    public MobCompanionScreen(ScreenHandler handler, PlayerInventory inventory, Text title) {
        super(handler, inventory, title);
        this.backgroundWidth = 176;
        // 4 rows of 18px each + player inventory and padding -> increase height to accommodate the extra row
        this.backgroundHeight = 184;
    }

    @Override
    protected void init() {
        super.init();
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
    this.renderBackground(context, mouseX, mouseY, delta);
        super.render(context, mouseX, mouseY, delta);
        this.drawMouseoverTooltip(context, mouseX, mouseY);

        // No debug overlays by default; keep render path minimal for multiplayer.
    }

    @Override
    protected void drawBackground(DrawContext context, float delta, int mouseX, int mouseY) {
        // Prefer a mod-supplied 9x4 texture (assets/mobcompanion/textures/gui/container/generic_9x4.png),
        // fall back to vanilla's generic_9x4, and finally to generic_9x3 if neither 9x4 is available.
        final Identifier MOD_BG = Identifier.of("mobcompanion", "textures/gui/container/generic_9x4.png");

        int x = (this.width - this.backgroundWidth) / 2;
        int y = (this.height - this.backgroundHeight) / 2;

        try {
            var client = net.minecraft.client.MinecraftClient.getInstance();
            // Only use the mod-provided 9x4 texture. If it's missing, skip drawing the background.
            if (client.getResourceManager().getResource(MOD_BG).isPresent()) {
                context.drawTexture(MOD_BG, x, y, 0, 0, this.backgroundWidth, this.backgroundHeight);
            }
        } catch (Exception e) {
            // Avoid crashes if resources or client aren't available; simply skip drawing the background.
        }
    }
}
