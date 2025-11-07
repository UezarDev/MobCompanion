package uezar.mobcompanion;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry;
// screen handler registry is via ScreenHandlerType.register in this MC/Fabric version
import net.minecraft.entity.EntityType;
import net.minecraft.entity.EntityType.EntityFactory;
import net.minecraft.entity.SpawnGroup;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.util.Identifier;
import uezar.mobcompanion.entity.MobCompanionEntity;
import uezar.mobcompanion.network.PovRequestPacket;

public class MobCompanion implements ModInitializer {
    
    // Screen handler type registration is currently handled client-side when the
    // client screen is available; server uses SimpleNamedScreenHandlerFactory to open the handler.
    public static final EntityType<MobCompanionEntity> MOB_COMPANION = Registry.register(
        Registries.ENTITY_TYPE,
        Identifier.of("mobcompanion", "mob_companion"),
        EntityType.Builder.create((EntityFactory<MobCompanionEntity>) MobCompanionEntity::new, SpawnGroup.CREATURE)
            .dimensions(0.6f, 1.8f)
            .build()
    );

    @Override
    public void onInitialize() {
        // Screen handler registration skipped here to avoid API/visibility mismatches.
        // The entity opens the handler directly with SimpleNamedScreenHandlerFactory.
        FabricDefaultAttributeRegistry.register(MOB_COMPANION, MobCompanionEntity.createMobAttributes());
        // Register S2C packet
        PayloadTypeRegistry.playS2C().register(PovRequestPacket.ID, PovRequestPacket.CODEC);
    }
    public static void sendPovRequest(MobCompanionEntity entity, String action, String blockInFront) {
        if (entity.getWorld().isClient) return;
        PovRequestPacket.sendToClient(entity, action, blockInFront);
    }
}