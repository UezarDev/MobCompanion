package uezar.mobcompanion.network;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.Identifier;
import uezar.mobcompanion.entity.MobCompanionEntity;

/**
 * Server -> Client packet to send companion inventory snapshot (string keys + counts).
 */
public record CompanionInventoryPacket(int entityId, String[] itemKeys, int[] counts) implements CustomPayload {
    public static final Id<CompanionInventoryPacket> ID = new Id<>(Identifier.of("mobcompanion", "companion_inventory"));
    public static final PacketCodec<PacketByteBuf, CompanionInventoryPacket> CODEC = PacketCodec.of(CompanionInventoryPacket::write, CompanionInventoryPacket::new);

    public CompanionInventoryPacket(PacketByteBuf buf) {
        this(buf.readVarInt(), readKeys(buf), readCounts(buf));
    }

    private static String[] readKeys(PacketByteBuf buf) {
        String[] keys = new String[9 * 4];
        for (int i = 0; i < keys.length; i++) keys[i] = buf.readString();
        return keys;
    }

    private static int[] readCounts(PacketByteBuf buf) {
        int[] counts = new int[9 * 4];
        for (int i = 0; i < counts.length; i++) counts[i] = buf.readVarInt();
        return counts;
    }

    public void write(PacketByteBuf buf) {
        buf.writeVarInt(entityId);
        for (String k : itemKeys) buf.writeString(k == null ? "" : k);
        for (int c : counts) buf.writeVarInt(c);
    }

    @Override
    public Id<? extends CustomPayload> getId() { return ID; }

    public static void sendToClient(MobCompanionEntity entity) {
        String[] keys = new String[9 * 4];
        int[] counts = new int[9 * 4];
        int logs = 0;
        try { logs = entity.getOakLogCount(); } catch (Throwable t) { }
        int idx = 0;
        while (logs > 0 && idx < keys.length) {
            keys[idx] = "item.minecraft.oak_log";
            counts[idx] = 1;
            logs -= 1;
            idx++;
        }
        for (int i = idx; i < keys.length; i++) { keys[i] = ""; counts[i] = 0; }
        var payload = new CompanionInventoryPacket(entity.getId(), keys, counts);
        entity.getWorld().getPlayers().stream()
            .filter(p -> p instanceof ServerPlayerEntity)
            .map(p -> (ServerPlayerEntity) p)
            .forEach(p -> ServerPlayNetworking.send(p, payload));
    }
}
