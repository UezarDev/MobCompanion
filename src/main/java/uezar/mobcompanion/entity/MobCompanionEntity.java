package uezar.mobcompanion.entity;

import net.minecraft.block.BlockState;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.inventory.SimpleInventory;
import net.minecraft.inventory.Inventories;
import net.minecraft.util.collection.DefaultedList;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtList;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Direction;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.screen.SimpleNamedScreenHandlerFactory;
import uezar.mobcompanion.MobCompanion;
import uezar.mobcompanion.ai.RLAgent;
import uezar.mobcompanion.util.PovCapture;
import uezar.mobcompanion.util.PovCache;
import uezar.mobcompanion.util.ModLogger;

/**
 * Mob companion entity with a small persistent inventory and AI hook.
 */
public class MobCompanionEntity extends MobEntity {
    private static final byte[] EMPTY_POV = new byte[3 * 64 * 64];
    private static RLAgent agent;
    private String lastLoggedAction;

    // Companion inventory (9 x 4 slots)
    private final SimpleInventory inventory = new SimpleInventory(9 * 4);

    public MobCompanionEntity(EntityType<? extends MobEntity> type, World world) {
        super(type, world);
        this.experiencePoints = 10;

        if (!world.isClient && agent == null) {
            try {
                agent = new RLAgent();
                ModLogger.debug("[RLAgent] LOADED ON SERVER");
            } catch (Exception e) {
                // suppressed to avoid console noise
            }
        }
    }

    public static RLAgent getAgentInstance() {
        return agent;
    }

    public static RLAgent ensureAgentInstance() {
        if (agent == null) {
            try {
                agent = new RLAgent();
                ModLogger.debug("[RLAgent] Initialized via ensureAgentInstance()");
            } catch (Exception e) {
                ModLogger.debug("[RLAgent] Failed to initialize agent: " + e.getMessage());
            }
        }
        return agent;
    }

    @Override
    public void onRemoved() {
        super.onRemoved();
        PovCache.clear(this.getUuid());
    }

    @Override
    public void tick() {
        super.tick();

        // SERVER: Run AI every 4 ticks
        if (!this.getWorld().isClient && this.age % 4 == 0) {
            runAI();
        }

        // CLIENT: Capture POV for debugging
        if (this.getWorld().isClient && this.age % 20 == 0) {
            PovCapture.captureFromEntity(this);
        }
    }

    private void runAI() {
        if (agent == null) return;

        try {
            byte[] pov = PovCache.get(this.getUuid());
            ModLogger.debug("[MobCompanionEntity.runAI] pov cached? " + (pov != null ? ("len=" + pov.length) : "null"));
            if (pov == null || pov.length == 0) {
                pov = EMPTY_POV;
            }
            float[] result = agent.inferAction(pov, this);
            if (result == null || result.length == 0) {
                lookForward();
                return;
            }

            int actionId = (int) result[0];
            boolean hasTree = result.length > 1 && result[1] > 0.5f;

            applyAction(actionId, hasTree);
        } catch (Exception e) {
            // suppressed to avoid console noise
        }
    }

    private void applyAction(int actionId, boolean hasTree) {
        // reset sneak state for non-sneak actions
        if (actionId != 11) {
            this.setSneaking(false);
        }

        switch (actionId) {
            case 0 -> lookForward();
            case 1 -> moveInDirection(this.getHorizontalFacing(), 0.3); // forward
            case 2 -> punchOakLog();
            case 3 -> moveInDirection(this.getHorizontalFacing().getOpposite(), 0.2); // back
            case 4 -> moveInDirection(this.getHorizontalFacing().rotateYCounterclockwise(), 0.2); // left
            case 5 -> moveInDirection(this.getHorizontalFacing().rotateYClockwise(), 0.2); // right
            case 6 -> moveInDirection(this.getHorizontalFacing().rotateYCounterclockwise(), 0.25); // forward-left
            case 7 -> moveInDirection(this.getHorizontalFacing().rotateYClockwise(), 0.25); // forward-right
            case 8 -> performJump();
            case 12 -> sprintJump();
            case 9 -> lookUp();
            case 10 -> lookDown();
            case 11 -> sneak();
            default -> lookForward();
        }
    }

    private void moveInDirection(Direction dir, double speed) {
        double vx = dir.getOffsetX() * speed;
        double vz = dir.getOffsetZ() * speed;
        this.setVelocity(vx, this.getVelocity().y, vz);
    this.velocityDirty = true;
    sendPovRequest("move_" + dir.asString());
    }

    private void performJump() {
        if (this.isOnGround()) {
            this.setSprinting(false);
            this.setVelocity(this.getVelocity().x, 0.42, this.getVelocity().z);
            this.velocityDirty = true;
            sendPovRequest("jump");
        } else {
            sendPovRequest("jump_failed");
        }
    }

    private void sprintJump() {
        if (!this.isOnGround()) {
            sendPovRequest("sprint_jump_failed");
            return;
        }

        this.setSprinting(true);
        Direction facing = this.getHorizontalFacing();
        double horizontalSpeed = 0.5; // faster than standard forward move to mimic sprint jump momentum
        this.setVelocity(facing.getOffsetX() * horizontalSpeed, 0.42, facing.getOffsetZ() * horizontalSpeed);
        this.velocityDirty = true;
        sendPovRequest("sprint_jump");
    }

    private void lookUp() {
        this.getLookControl().lookAt(this.getX() + this.getHorizontalFacing().getOffsetX() * 3,
                                    this.getEyeY() + 1.0, this.getZ() + this.getHorizontalFacing().getOffsetZ() * 3);
        sendPovRequest("look_up");
    }

    private void lookDown() {
        this.getLookControl().lookAt(this.getX() + this.getHorizontalFacing().getOffsetX() * 3,
                                    this.getEyeY() - 0.8, this.getZ() + this.getHorizontalFacing().getOffsetZ() * 3);
        sendPovRequest("look_down");
    }

    private void sneak() {
        this.setSneaking(true);
        sendPovRequest("sneak");
    }

    private void lookForward() {
        this.getLookControl().lookAt(this.getX() + 3, this.getEyeY(), this.getZ() + 3);
        sendPovRequest("look_forward");
    }

    private void punchOakLog() {
        BlockHitResult hit = (BlockHitResult) this.raycast(4.0, 1.0f, false);
        if (hit.getType() == HitResult.Type.BLOCK) {
            BlockPos pos = hit.getBlockPos();
            BlockState target = this.getWorld().getBlockState(pos);
            if (target.isIn(BlockTags.LOGS) || target.isIn(BlockTags.LEAVES)) {
                this.swingHand(Hand.MAIN_HAND);
                this.getWorld().breakBlock(pos, true, this);
                // Collect one oak log into the companion inventory (first empty slot)
                ItemStack stack = new ItemStack(Items.OAK_LOG);
                boolean placed = false;
                for (int i = 0; i < inventory.size(); i++) {
                    ItemStack s = inventory.getStack(i);
                    if (s.isEmpty()) {
                        inventory.setStack(i, stack);
                        placed = true;
                        break;
                    }
                }
                if (!placed) {
                    this.dropStack(stack);
                }
            }
        }
        sendPovRequest("punch_log");
    }

    public int getOakLogCount() {
        int count = 0;
        for (int i = 0; i < inventory.size(); i++) {
            ItemStack s = inventory.getStack(i);
            if (!s.isEmpty() && s.getItem() == Items.OAK_LOG) count += s.getCount();
        }
        return count;
    }

    /**
     * Return a small JSON string mapping canonical item ids to counts in the companion inventory.
     * Keys follow the training/server convention (e.g. "item.minecraft.oak_log").
     */
    public String getInventoryCountsJson() {
        int oak = 0, stone = 0, coal = 0, iron = 0, gold = 0, diamond = 0;
        for (int i = 0; i < inventory.size(); i++) {
            ItemStack s = inventory.getStack(i);
            if (s.isEmpty()) continue;
            if (s.getItem() == Items.OAK_LOG) oak += s.getCount();
            else if (s.getItem() == Items.STONE) stone += s.getCount();
            else if (s.getItem() == Items.COAL) coal += s.getCount();
            else if (s.getItem() == Items.IRON_INGOT) iron += s.getCount();
            else if (s.getItem() == Items.GOLD_INGOT) gold += s.getCount();
            else if (s.getItem() == Items.DIAMOND) diamond += s.getCount();
        }
        // Build a tiny JSON object string
        return String.format(
            "{\"item.minecraft.oak_log\":%d,\"item.minecraft.stone\":%d,\"item.minecraft.coal\":%d,\"item.minecraft.iron_ingot\":%d,\"item.minecraft.gold_ingot\":%d,\"item.minecraft.diamond\":%d}",
            oak, stone, coal, iron, gold, diamond
        );
    }

    public ItemStack getInventorySlot(int idx) {
        if (idx < 0 || idx >= inventory.size()) return ItemStack.EMPTY;
        return inventory.getStack(idx);
    }

    @Override
    public void writeCustomDataToNbt(NbtCompound nbt) {
        super.writeCustomDataToNbt(nbt);
        // Persist only the oak log count (simple, robust serialization)
        nbt.putInt("OakLogCount", getOakLogCount());
    }

    public BlockState getObservedBlock() {
        HitResult result = this.raycast(4.0, 0.0f, false);
        if (result.getType() == HitResult.Type.BLOCK) {
            BlockPos pos = ((BlockHitResult) result).getBlockPos();
            return this.getWorld().getBlockState(pos);
        }
        return this.getWorld().getBlockState(this.getBlockPos().offset(this.getHorizontalFacing()));
    }

    @Override
    public void readCustomDataFromNbt(NbtCompound nbt) {
        super.readCustomDataFromNbt(nbt);
        if (nbt.contains("OakLogCount")) {
            int c = nbt.getInt("OakLogCount");
            // distribute oak logs across slots (64 per slot)
            int remaining = c;
            for (int i = 0; i < inventory.size(); i++) {
                if (remaining <= 0) break;
                int add = Math.min(remaining, 64);
                inventory.setStack(i, new ItemStack(Items.OAK_LOG, add));
                remaining -= add;
            }
        }
    }

    public BlockPos getCompanionPosition() {
        return this.getBlockPos();
    }

    @Override
    protected ActionResult interactMob(PlayerEntity player, Hand hand) {
        if (!player.getWorld().isClient && player instanceof ServerPlayerEntity serverPlayer) {
            serverPlayer.openHandledScreen(new SimpleNamedScreenHandlerFactory((syncId, playerInv, p) ->
                new uezar.mobcompanion.screen.MobCompanionScreenHandler(syncId, playerInv, this.inventory), Text.of("Mob Companion")
            ));
        }
        return ActionResult.success(this.getWorld().isClient);
    }
    
    private void sendPovRequest(String action) {
        if (this.getWorld().isClient) return;
        BlockState front = getObservedBlock();
        String blockKey = front.getBlock().getTranslationKey();
        if (lastLoggedAction == null || !lastLoggedAction.equals(action)) {
            ModLogger.debug("[SEND] " + action + " | " + blockKey);
            lastLoggedAction = action;
        }
        MobCompanion.sendPovRequest(this, action, blockKey);
    }
}