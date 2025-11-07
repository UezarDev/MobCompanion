package uezar.mobcompanion.util;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Simple cross-thread cache for the latest POV frame captured per entity.
 * In single-player environments the integrated server can read this after the
 * client capture step so the ONNX policy sees something close to its training data.
 */
public final class PovCache {
    private static final Map<UUID, byte[]> CACHE = new ConcurrentHashMap<>();

    private PovCache() {}

    public static void store(UUID entityId, byte[] pov) {
        if (entityId == null || pov == null || pov.length == 0) return;
        CACHE.put(entityId, pov);
    }

    public static byte[] get(UUID entityId) {
        if (entityId == null) return null;
        return CACHE.get(entityId);
    }

    public static void clear(UUID entityId) {
        if (entityId == null) return;
        CACHE.remove(entityId);
    }
}
