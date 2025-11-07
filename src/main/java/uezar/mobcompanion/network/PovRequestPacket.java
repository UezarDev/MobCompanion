package uezar.mobcompanion.network;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.Identifier;
import uezar.mobcompanion.entity.MobCompanionEntity;

public record PovRequestPacket(int entityId, String action, String blockInFront, String inventoryJson) implements CustomPayload {
    public static final Id<PovRequestPacket> ID = new Id<>(Identifier.of("mobcompanion", "pov_request"));
    public static final PacketCodec<PacketByteBuf, PovRequestPacket> CODEC = PacketCodec.of(PovRequestPacket::write, PovRequestPacket::new);

    public PovRequestPacket(PacketByteBuf buf) {
        this(buf.readVarInt(), buf.readString(), buf.readString(), buf.readString());
    }

    public void write(PacketByteBuf buf) {
        buf.writeVarInt(entityId);
        buf.writeString(action);
        buf.writeString(blockInFront);
        buf.writeString(inventoryJson);
    }

    @Override
    public Id<? extends CustomPayload> getId() { return ID; }

    public static void sendToClient(MobCompanionEntity entity, String action, String block) {
        String invJson = "{}";
        try {
            invJson = entity.getInventoryCountsJson();
        } catch (Throwable t) {
            // ignore
        }
        var payload = new PovRequestPacket(entity.getId(), action, block, invJson);
        entity.getWorld().getPlayers().stream()
            .filter(p -> p instanceof ServerPlayerEntity)
            .map(p -> (ServerPlayerEntity) p)
            .forEach(p -> ServerPlayNetworking.send(p, payload));
    }
}