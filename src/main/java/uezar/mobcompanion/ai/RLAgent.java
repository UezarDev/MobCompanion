package uezar.mobcompanion.ai;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import net.minecraft.block.BlockState;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.util.math.BlockPos;
import uezar.mobcompanion.util.ModLogger;
import net.fabricmc.loader.api.FabricLoader;
import uezar.mobcompanion.entity.MobCompanionEntity;

import java.io.IOException;
import java.io.InputStream;
import java.nio.FloatBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Collections;
import java.util.Map;
import java.util.HashMap;
import java.util.UUID;

public class RLAgent {
    private final OrtEnvironment env;
    private final java.util.concurrent.atomic.AtomicReference<OrtSession> visionSession = new java.util.concurrent.atomic.AtomicReference<>();
    private final java.util.concurrent.atomic.AtomicReference<OrtSession> policySession = new java.util.concurrent.atomic.AtomicReference<>();
    // Track last known positions per entity (as strings) so we only log when it changes.
    private final Map<UUID, String> lastPositions = new HashMap<>();
    private final Map<UUID, Integer> lastActions = new HashMap<>();

    public RLAgent() {
        OrtEnvironment tmpEnv = null;
        try {
            tmpEnv = OrtEnvironment.getEnvironment();
        } catch (Exception e) {
            // suppressed to avoid console noise
        }

        env = tmpEnv;
        if (env == null) {
            ModLogger.debug("[RLAgent] Failed to initialize OrtEnvironment; agent will use fallback actions.");
            return;
        }

        boolean visionLoaded = false;
        boolean policyLoaded = false;
        Path visionPath = resolveExternalModel("config/mobcompanion/vision.onnx");
        if (visionPath == null) {
            visionPath = extractResource("/vision.onnx");
        }
        if (visionPath != null) {
            visionLoaded = reloadVisionInternal(visionPath);
        }

        Path policyPath = resolveExternalModel("config/mobcompanion/policy.onnx");
        if (policyPath == null) {
            policyPath = extractResource("/policy.onnx");
        }
        if (policyPath != null) {
            policyLoaded = reloadPolicyInternal(policyPath);
        }

        if (visionLoaded && policyLoaded) {
            ModLogger.debug("[RLAgent] Loaded ONNX models");
        } else {
            ModLogger.debug("[RLAgent] One or more models missing; agent will fall back when required.");
        }
    }

    private Path extractResource(String resource) {
        try (InputStream in = getClass().getResourceAsStream(resource)) {
            if (in == null) {
                ModLogger.debug("[RLAgent] Model not found in resources: " + resource);
                return null;
            }
            Path temp = Files.createTempFile("onnx_", ".onnx");
            Files.copy(in, temp, StandardCopyOption.REPLACE_EXISTING);
            temp.toFile().deleteOnExit();
            return temp;
        } catch (IOException ioe) {
            // suppressed to avoid console noise
            return null;
        }
    }

    private Path resolveExternalModel(String relativePath) {
        Path gameDir = FabricLoader.getInstance().getGameDir();
        Path candidate = gameDir.resolve(relativePath);
        if (Files.exists(candidate)) {
            ModLogger.debug("[RLAgent] Using external model: " + candidate);
            return candidate;
        }
        ModLogger.debug("[RLAgent] External model missing: " + candidate);
        return null;
    }

    public float[] inferAction(byte[] povImage, MobCompanionEntity entity) {
        // Log entity coordinates so the agent (and developer) has a sense of space.
        try {
            if (entity != null) {
                BlockPos pos = entity.getCompanionPosition();
                UUID id = entity.getUuid();
                String posStr = pos.getX() + "," + pos.getY() + "," + pos.getZ();
                String previous = lastPositions.get(id);
                if (previous == null || !previous.equals(posStr)) {
                    ModLogger.debug("inferAction: entity pos x=" + pos.getX() + " y=" + pos.getY() + " z=" + pos.getZ());
                    lastPositions.put(id, posStr);
                }
            }
        } catch (Exception e) {
            // Don't allow logging issues to break inference
            ModLogger.debug("inferAction: failed to read position: " + e.getMessage());
        }

        if (env == null) {
            ModLogger.debug("[RLAgent] OrtEnvironment unavailable -> fallbackAction");
            return fallbackAction(entity);
        }

        OrtSession policy = policySession.get();
        if (policy == null) {
            ModLogger.debug("[RLAgent] models not loaded -> fallbackAction");
            return fallbackAction(entity);
        }

        boolean usedDummyPov = false;
        if (povImage == null || povImage.length == 0) {
            ModLogger.debug("[RLAgent] povImage missing, using zeroed dummy image for inference");
            povImage = new byte[3 * 64 * 64];
            usedDummyPov = true;
        }

        // Convert RGB byte[12288] → float[1,3,64,64]
        float[] input = new float[1 * 3 * 64 * 64];
        int limit = Math.min(povImage.length, input.length);
        for (int i = 0; i < limit; i++) {
            input[i] = (povImage[i] & 0xFF) / 255.0f;
        }

        // YOLO: Detect tree
        boolean hasTree = false;
        OrtSession vision = visionSession.get();
        if (vision != null) {
            try {
                hasTree = runVision(input, vision);
            } catch (OrtException e) {
                // suppressed to avoid console noise
            }
        }

        // PPO: Get action
        int actionId = 0;
        try {
            actionId = runPolicy(input, entity, policy);
        } catch (OrtException e) {
            // suppressed to avoid console noise
            return fallbackAction(entity);
        }
        if (usedDummyPov) {
            ModLogger.debug("[RLAgent] policy run completed using dummy POV; action=" + actionId);
        }
        if (entity != null) {
            UUID id = entity.getUuid();
            Integer previous = lastActions.get(id);
            if (previous == null || previous != actionId) {
                ModLogger.debug("[RLAgent] action=" + describeAction(actionId) + " (" + actionId + ") tree=" + hasTree);
                lastActions.put(id, actionId);
            }
        }

        return new float[]{actionId, hasTree ? 1.0f : 0.0f};
    }

    private float[] fallbackAction(MobCompanionEntity entity) {
        BlockState observed = entity.getObservedBlock();
        boolean sawLog = observed.isIn(BlockTags.LOGS);
        boolean sawLeaves = observed.isIn(BlockTags.LEAVES);
        int action;
        if (sawLog) {
            action = 2; // punch
        } else if (sawLeaves) {
            action = 1; // move forward
        } else {
            action = 0; // look
        }
        return new float[]{action, (sawLog || sawLeaves) ? 1.0f : 0.0f};
    }

    private boolean runVision(float[] input, OrtSession session) throws OrtException {
        long[] shape = {1, 3, 64, 64};
        OnnxTensor tensor = OnnxTensor.createTensor(env, FloatBuffer.wrap(input), shape);

        try (OrtSession.Result result = session.run(Collections.singletonMap("images", tensor))) {
            float[][][] boxes = (float[][][]) result.get(0).getValue();
            return boxes != null && boxes.length > 0 && boxes[0].length > 0;
        }
    }

    private int runPolicy(float[] input, MobCompanionEntity entity, OrtSession session) throws OrtException {
    long[] shape = {1, 3, 64, 64};
    OnnxTensor imgTensor = OnnxTensor.createTensor(env, FloatBuffer.wrap(input), shape);

    // Build input map. If the exported ONNX accepts a 'coords' input, include normalized coords.
    java.util.Map<String, OnnxTensor> feeds = new java.util.HashMap<>();
    feeds.put("images", imgTensor);

    try {
        java.util.Map<String, ai.onnxruntime.NodeInfo> inputs = session.getInputInfo();
        if (inputs.containsKey("coords") && entity != null) {
            // Normalize coordinates to a reasonable scale so models can learn from them later.
            BlockPos pos = entity.getCompanionPosition();
            float nx = pos.getX() / 1000.0f;
            float ny = pos.getY() / 1000.0f;
            float nz = pos.getZ() / 1000.0f;
            float[] coords = new float[]{nx, ny, nz};
            long[] coordShape = {1, 3};
            OnnxTensor coordTensor = OnnxTensor.createTensor(env, FloatBuffer.wrap(coords), coordShape);
            feeds.put("coords", coordTensor);
        }
    } catch (OrtException oe) {
        // If introspection fails, proceed with images only. Suppressed to avoid console noise.
    }

        try (ai.onnxruntime.OrtSession.Result result = session.run(feeds)) {
            float[][] logits = (float[][]) result.get(0).getValue();
            try {
                StringBuilder sb = new StringBuilder();
                sb.append("[RLAgent.runPolicy] logits=[");
                for (int i = 0; i < Math.min(8, logits[0].length); i++) {
                    if (i > 0) sb.append(", ");
                    sb.append(String.format("%.4f", logits[0][i]));
                }
                if (logits[0].length > 8) sb.append(", ...");
                sb.append("]");
                ModLogger.debug(sb.toString());
            } catch (Exception ignored) {}
            int best = 0;
            float max = logits[0][0];
            for (int i = 1; i < logits[0].length; i++) {
                if (logits[0][i] > max) {
                    max = logits[0][i];
                    best = i;
                }
            }
            return best; // action id
        }
    }

    public void close() throws OrtException {
        OrtSession vision = visionSession.getAndSet(null);
        OrtSession policy = policySession.getAndSet(null);
        if (vision != null) vision.close();
        if (policy != null) policy.close();
        if (env != null) env.close();
    }

    public boolean reloadPolicy(Path modelPath) {
        if (env == null) {
            ModLogger.debug("[RLAgent] Cannot reload policy; OrtEnvironment missing");
            return false;
        }
        if (modelPath == null || !Files.exists(modelPath)) {
            ModLogger.debug("[RLAgent] Policy path missing: " + modelPath);
            return false;
        }
        return reloadPolicyInternal(modelPath);
    }

    public boolean reloadVision(Path modelPath) {
        if (env == null) {
            ModLogger.debug("[RLAgent] Cannot reload vision; OrtEnvironment missing");
            return false;
        }
        if (modelPath == null || !Files.exists(modelPath)) {
            ModLogger.debug("[RLAgent] Vision path missing: " + modelPath);
            return false;
        }
        return reloadVisionInternal(modelPath);
    }

    private boolean reloadPolicyInternal(Path modelPath) {
        try {
            OrtSession session = createSession(modelPath);
            OrtSession previous = policySession.getAndSet(session);
            if (previous != null) {
                try {
                    previous.close();
                } catch (Exception ignored) {}
            }
            ModLogger.debug("[RLAgent] Policy reloaded from " + modelPath.toAbsolutePath());
            return true;
        } catch (Exception ex) {
            ModLogger.debug("[RLAgent] Failed to reload policy: " + ex.getMessage());
            return false;
        }
    }

    private boolean reloadVisionInternal(Path modelPath) {
        try {
            OrtSession session = createSession(modelPath);
            OrtSession previous = visionSession.getAndSet(session);
            if (previous != null) {
                try {
                    previous.close();
                } catch (Exception ignored) {}
            }
            ModLogger.debug("[RLAgent] Vision reloaded from " + modelPath.toAbsolutePath());
            return true;
        } catch (Exception ex) {
            ModLogger.debug("[RLAgent] Failed to reload vision: " + ex.getMessage());
            return false;
        }
    }

    private OrtSession createSession(Path modelPath) throws OrtException {
        try (OrtSession.SessionOptions options = new OrtSession.SessionOptions()) {
            options.setIntraOpNumThreads(1);
            options.setInterOpNumThreads(1);
            return env.createSession(modelPath.toString(), options);
        }
    }

    private static String describeAction(int actionId) {
        return switch (actionId) {
            case 0 -> "look";
            case 1 -> "move_forward";
            case 2 -> "punch";
            case 3 -> "move_back";
            case 4 -> "strafe_left";
            case 5 -> "strafe_right";
            case 6 -> "forward_left";
            case 7 -> "forward_right";
            case 8 -> "jump";
            case 9 -> "look_up";
            case 10 -> "look_down";
            case 11 -> "sneak";
            case 12 -> "sprint_jump";
            default -> "unknown";
        };
    }
}