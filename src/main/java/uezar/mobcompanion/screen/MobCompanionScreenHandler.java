package uezar.mobcompanion.screen;

import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.inventory.Inventory;
import net.minecraft.item.ItemStack;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.inventory.SimpleInventory;
import net.minecraft.screen.slot.Slot;
import uezar.mobcompanion.util.ModLogger;

public class MobCompanionScreenHandler extends ScreenHandler {
    private final Inventory inventory;

    // Client-side constructor used by ScreenHandlerType factory (no inventory available client-side).
    public MobCompanionScreenHandler(int syncId, PlayerInventory playerInventory) {
        this(syncId, playerInventory, new SimpleInventory(9 * 4));
    }

    public MobCompanionScreenHandler(int syncId, PlayerInventory playerInventory, Inventory inventory) {
        // Use the generic 9x4 type. Be defensive: validate the passed inventory and ensure it has the expected size.
        super(net.minecraft.screen.ScreenHandlerType.GENERIC_9X4, syncId);
        int expectedSize = 9 * 4;
        if (inventory == null || inventory.size() < expectedSize) {
            // Create a local inventory to avoid NPEs or index issues.
            SimpleInventory safe = new SimpleInventory(expectedSize);
            if (inventory != null) {
                int copy = Math.min(inventory.size(), expectedSize);
                for (int i = 0; i < copy; i++) {
                    safe.setStack(i, inventory.getStack(i));
                }
            }
            this.inventory = safe;
        } else {
            this.inventory = inventory;
        }
        // Log a warning if the incoming inventory size did not match expected size on the server.
        try {
            if (!playerInventory.player.getWorld().isClient && inventory != null && inventory.size() != expectedSize) {
                ModLogger.debug("[MobCompanion] Warning: opened inventory size (" + inventory.size() + ") != expected (" + expectedSize + ") - using safe local inventory for GUI.");
            }
        } catch (Throwable t) {
            // ignore logging failures
        }
        try {
            this.inventory.onOpen(playerInventory.player);
        } catch (Exception e) {
            // Defensive: ensure GUI creation does not crash due to inventory-side issues.
            // suppressed to avoid console noise
        }

        // Companion inventory: 9 x 4
    int cols = 9;
    int rows = 4;
        int startX = 8;
    int startY = 18;

        // Companion slots (use the validated this.inventory to ensure we always create 36 slots)
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                int index = c + r * cols;
                this.addSlot(new Slot(this.inventory, index, startX + c * 18, startY + r * 18));
            }
        }

        // Player inventory (3 rows)
        int playerStartY = startY + rows * 18 + 14;
        for (int row = 0; row < 3; ++row) {
            for (int col = 0; col < 9; ++col) {
                this.addSlot(new Slot(playerInventory, col + row * 9 + 9, 8 + col * 18, playerStartY + row * 18));
            }
        }

        // Hotbar
        int hotbarY = playerStartY + 58;
        for (int i = 0; i < 9; ++i) {
            this.addSlot(new Slot(playerInventory, i, 8 + i * 18, hotbarY));
        }
    }

    @Override
    public boolean canUse(PlayerEntity player) {
        return this.inventory.canPlayerUse(player);
    }

    @Override
    public ItemStack quickMove(PlayerEntity player, int index) {
        ItemStack stack = ItemStack.EMPTY;
        Slot slot = this.slots.get(index);
        if (slot != null && slot.hasStack()) {
            ItemStack original = slot.getStack();
            stack = original.copy();
            int companionSize = 9 * 4;
            int totalSlots = this.slots.size();
            if (index < Math.min(companionSize, totalSlots)) {
                // From companion to player
                if (!this.insertItem(original, companionSize, totalSlots, true)) {
                    return ItemStack.EMPTY;
                }
            } else {
                // From player to companion
                if (!this.insertItem(original, 0, Math.min(companionSize, totalSlots), false)) {
                    return ItemStack.EMPTY;
                }
            }

            if (original.isEmpty()) {
                slot.setStack(ItemStack.EMPTY);
            } else {
                slot.markDirty();
            }
        }

        return stack;
    }

    @Override
    public void onClosed(PlayerEntity player) {
        super.onClosed(player);
        this.inventory.onClose(player);
    }
}
