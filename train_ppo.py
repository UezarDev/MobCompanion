# train_ppo.py
import argparse
from pathlib import Path
import shutil

try:
    import numpy as np
except ImportError as exc:
    raise ImportError("Missing dependency 'numpy'. Install the training requirements listed in the README.") from exc

try:
    import torch
except ImportError as exc:
    raise ImportError("Missing dependency 'torch'. Install the training requirements listed in the README.") from exc

try:
    from stable_baselines3 import PPO
    from stable_baselines3.common.vec_env import DummyVecEnv
except ImportError as exc:
    raise ImportError(
        "Missing dependency 'stable-baselines3'. Install the training requirements listed in the README."
    ) from exc

try:
    import ultralytics
except ImportError as exc:
    raise ImportError("Missing dependency 'ultralytics'. Install the training requirements listed in the README.") from exc

try:
    import rewards
except ImportError:
    # rewards.py will be created in the project root by the training helper. If missing, fall back to a small local map.
    rewards = None

try:
    import gymnasium as gym
    from gymnasium import Env as GymEnvBase
    from gymnasium import spaces as gym_spaces
    USING_GYMNASIUM = True
except ImportError:
    try:
        import gym  # type: ignore
        from gym import Env as GymEnvBase  # type: ignore
        from gym import spaces as gym_spaces  # type: ignore
    except ImportError as exc:
        raise ImportError(
            "Missing dependency 'gymnasium'. Install the training requirements listed in the README."
        ) from exc
    else:
        USING_GYMNASIUM = False
        try:
            import shimmy  # noqa: F401
        except ImportError as exc:
            raise ImportError("Missing dependency 'shimmy'. Install the training requirements listed in the README.") from exc
        print("[train_ppo] Gymnasium unavailable; falling back to gym (expect legacy warnings).")
else:
    try:
        import shimmy  # noqa: F401
    except ImportError as exc:
        raise ImportError("Missing dependency 'shimmy'. Install the training requirements listed in the README.") from exc
    USING_GYMNASIUM = True

def main():
    parser = argparse.ArgumentParser(description="Train the PPO policy for Mob Companion.")
    parser.add_argument(
        "--n-steps",
        type=int,
        default=512,
        help="Number of rollout steps per environment (higher uses more memory).",
    )
    parser.add_argument(
        "--batch-size",
        type=int,
        default=128,
        help="Minibatch size for PPO updates (higher uses more memory).",
    )
    parser.add_argument(
        "--profile",
        choices=["default", "fast"],
        default="default",
        help="Preset profile. 'fast' increases n_steps/batch_size to use more memory for speed.",
    )
    parser.add_argument(
        "--timesteps",
        type=int,
        default=50_000,
        help="Total training timesteps (smaller default to keep runs quick).",
    )
    parser.add_argument(
        "--envs",
        type=int,
        default=4,
        help="Number of parallel envs (DummyVecEnv). Use 1 on low-memory systems.",
    )
    parser.add_argument(
        "--dataset",
        type=str,
        default=None,
        help="Explicit dataset path (.npz). If omitted, the latest dataset_*.npz is used.",
    )
    args = parser.parse_args()

    # Apply profile presets (profile values are minimums; explicit flags override)
    if args.profile == "fast":
        args.n_steps = max(args.n_steps, 2048)
        args.batch_size = max(args.batch_size, 512)

    if args.batch_size > args.n_steps:
        raise ValueError("batch_size cannot exceed n_steps; reduce batch size or raise n_steps.")

    using_gymnasium = USING_GYMNASIUM

    device = "cuda" if torch.cuda.is_available() else "cpu"
    print(f"Training PPO on device: {device}")

    # Prefer the most-recent dataset file named dataset_*.npz. Fall back to the
    # previously hard-coded filename if none are found.
    from glob import glob

    if args.dataset:
        dataset_path = Path(args.dataset)
        if not dataset_path.exists():
            raise FileNotFoundError(f"Specified dataset not found: {dataset_path}")
        print(f"Using provided dataset: {dataset_path}")
    else:
        candidates = sorted(glob("dataset_*.npz"), key=lambda p: Path(p).stat().st_mtime, reverse=True)
        if candidates:
            dataset_path = Path(candidates[0])
            print(f"Using latest dataset: {dataset_path}")
        else:
            dataset_path = Path("dataset_20251106_002440.npz")
            if not dataset_path.exists():
                raise FileNotFoundError(
                    f"Dataset not found: {dataset_path}. Run collect_data.py to capture data before training."
                )

    data = np.load(dataset_path, allow_pickle=True)

    def _prepare_from_mob():
        frames_local = data["mob_frames"].astype(np.float32) / 255.0
        actions_local = data.get("mob_actions", np.array(["look_forward"] * len(frames_local)))
        blocks_local = data.get("mob_blocks", np.array(["air"] * len(frames_local)))
        positions_local = data.get(
            "mob_positions", np.zeros((len(frames_local), 3), dtype=np.float32)
        ).astype(np.float32)
        raw_inv = data.get("mob_inventories", np.zeros((len(frames_local),), dtype=np.int32))
        inventories_local = []
        # normalize mob inventories into a list of dicts mapping item ids -> counts
        for iv in raw_inv:
            if isinstance(iv, dict):
                inventories_local.append(dict(iv))
            else:
                inventories_local.append({"item.minecraft.oak_log": int(iv)})
        return frames_local, actions_local, blocks_local, positions_local, inventories_local

    def _controls_to_label(controls):
        ctrl = list(controls) + [0] * (9 - len(controls))
        fwd, back, left, right, jump, sneak, sprint, use, attack = ctrl
        if attack:
            return "punch_log"
        if sprint and jump and fwd:
            return "sprint_jump"
        if jump:
            return "jump"
        if fwd and left:
            return "move_forward_left"
        if fwd and right:
            return "move_forward_right"
        if fwd:
            return "move_forward"
        if back:
            return "move_back"
        if left:
            return "move_left"
        if right:
            return "move_right"
        if sneak:
            return "sneak"
        if use:
            return "look_forward"  # placeholder for interaction
        return "look_forward"

    def _prepare_from_player():
        frames_local = data["player_frames"].astype(np.float32) / 255.0
        controls_local = data.get("player_controls", np.zeros((len(frames_local), 9), dtype=np.int32))
        actions_local = np.array([_controls_to_label(ctrl) for ctrl in controls_local])
        positions_local = np.array(data.get("player_positions", np.zeros((len(frames_local), 3))), dtype=np.float32)
        inventories_local = []
        if "player_inventories" in data.files:
            for inv in data["player_inventories"]:
                oak = 0
                if isinstance(inv, dict):
                    oak = int(inv.get("item.minecraft.oak_log", 0))
                # store as dict for consistency with mob inventories
                inventories_local.append({"item.minecraft.oak_log": oak})
        else:
            inventories_local = [0] * len(frames_local)
        inventories_arr = np.array(inventories_local, dtype=object)
        blocks_local = np.array(["air"] * len(frames_local))
        return frames_local, actions_local, blocks_local, positions_local, inventories_arr

    if "mob_frames" in data.files and len(data["mob_frames"]) > 0:
        frames, actions, blocks, positions, inventories = _prepare_from_mob()
    elif "player_frames" in data.files and len(data["player_frames"]) > 0:
        frames, actions, blocks, positions, inventories = _prepare_from_player()
    else:
        raise ValueError("Dataset must contain mob_frames or player_frames for PPO training.")

    frames_cf = np.transpose(frames, (0, 3, 1, 2))

    action_map = {
        "look_forward": 0,
        "move_forward": 1,
        "punch_log": 2
    }
    action_map.update({
        "move_back": 3,
        "move_left": 4,
        "move_right": 5,
        "move_forward_left": 6,
        "move_forward_right": 7,
        "jump": 8,
        "look_up": 9,
        "look_down": 10,
        "sneak": 11,
        "sprint_jump": 12,
    })
    y = np.array([action_map.get(a, 0) for a in actions], dtype=np.int64)

    vision = ultralytics.YOLO("run/config/mobcompanion/vision.onnx")  # type: ignore[attr-defined]

    def has_tree(frame):
        results = vision(frame, imgsz=64, verbose=False)
        return len(results[0].boxes) > 0

    class TreeEnv(GymEnvBase):  # type: ignore[misc]
        def __init__(self):
            super().__init__()
            self.frames_cf = frames_cf
            self.frames_hwc = frames
            self.blocks = blocks
            self.y = y
            self.idx = 0
            # inventories is a sequence of dicts mapping item ids to counts
            num_actions = int(np.max(self.y)) + 1
            self.action_space = gym_spaces.Discrete(num_actions)
            # Use a Dict observation with 'images' and 'coords' so policies can consume both.
            self.observation_space = gym_spaces.Dict({  # type: ignore[arg-type]
                "images": gym_spaces.Box(0.0, 1.0, (3, 64, 64), dtype=np.float32),
                "coords": gym_spaces.Box(-np.inf, np.inf, (3,), dtype=np.float32),
            })
            # expose positions to the env instance
            self.positions = positions
            # expose inventories (dict per sample)
            self.inventories = inventories
            # expose inventories (oak log counts) to the env instance
            self.inventories = inventories

        def reset(self, *, seed=None, options=None):
            if using_gymnasium and seed is not None:
                super().reset(seed=seed)
            self.idx = np.random.randint(len(self.frames_cf))
            img = self.frames_cf[self.idx]
            pos = self.positions[self.idx] if hasattr(self, 'positions') else positions[self.idx]
            obs = {"images": img, "coords": (pos.astype(np.float32) / 1000.0)}
            info = {"block": self.blocks[self.idx]}
            if using_gymnasium:
                return obs, info
            return obs

        def step(self, action):
            frame_cf = self.frames_cf[self.idx]
            frame_hwc = self.frames_hwc[self.idx]
            block = self.blocks[self.idx]
            true_action = self.y[self.idx]
            pos = self.positions[self.idx] if hasattr(self, 'positions') else positions[self.idx]
            tree_visible = has_tree(frame_hwc)

            # Reward agent for inventory delta between this sample and the next sample.
            # inventories holds dicts mapping item ids -> counts.
            prev_inv = self.inventories[self.idx] if hasattr(self, 'inventories') else {}
            next_idx = min(self.idx + 1, len(self.frames_cf) - 1)
            next_inv = self.inventories[next_idx] if hasattr(self, 'inventories') else {}
            # compute reward using rewards.compute_inventory_reward(prev, next)
            if rewards is not None:
                reward = float(rewards.compute_inventory_reward(prev_inv, next_inv))
            else:
                # fallback: reward +1 if oak count increased, else -1
                prev_oak = int(prev_inv.get("item.minecraft.oak_log", 0)) if isinstance(prev_inv, dict) else int(prev_inv)
                next_oak = int(next_inv.get("item.minecraft.oak_log", 0)) if isinstance(next_inv, dict) else int(next_inv)
                reward = 1.0 if next_oak > prev_oak else -1.0

            terminated = True
            truncated = False
            obs = {"images": frame_cf, "coords": (pos.astype(np.float32) / 1000.0)}
            # report oak count in the 'next' inventory (post-action sample)
            try:
                oak_in_inventory = int(next_inv.get("item.minecraft.oak_log", 0)) if isinstance(next_inv, dict) else int(next_inv)
            except Exception:
                oak_in_inventory = 0
            info = {"block": block, "tree_visible": tree_visible, "true_action": int(true_action), "oak_in_inventory": int(oak_in_inventory)}
            if using_gymnasium:
                return obs, reward, terminated, truncated, info
            return obs, reward, terminated, info

    # Create a small vectorized set of dataset-driven envs for efficient sampling.
    n_envs = max(1, min(args.envs, 8))
    env = DummyVecEnv([lambda: TreeEnv() for _ in range(n_envs)])
    policy_kwargs = dict(normalize_images=False)
    # Reduce rollout length so the SB3 buffer stays under Windows paging limits
    model = PPO(
        "MultiInputPolicy",
        env,
        verbose=1,
        learning_rate=3e-4,
        policy_kwargs=policy_kwargs,
        device=device,
        n_steps=args.n_steps,
        batch_size=args.batch_size,
    )
    model.learn(total_timesteps=args.timesteps)
    model.save("ppo_tree_agent")
    print("PPO trained → ppo_tree_agent")

    # Export policy to ONNX: wrap the policy forward pass that produces action logits.
    # Stable-Baselines3 policies don't provide a direct export_to_onnx helper, so
    # create a tiny torch.nn.Module wrapper exposing obs -> action_logits.
    class PolicyOnnxWrapper(torch.nn.Module):
        def __init__(self, policy):
            super().__init__()
            self.policy = policy

        def forward(self, images, coords):
            # images: [B, C, H, W], coords: [B, 3]
            # Build a dict matching MultiInputPolicy expected format
            obs = {"images": images, "coords": coords}
            features = self.policy.extract_features(obs)
            latent_pi, _ = self.policy.mlp_extractor(features)
            logits = self.policy.action_net(latent_pi)
            return logits

    # Prepare policy and sample input
    model.policy.eval()
    model.policy.to("cpu")

    sample_obs = env.observation_space.sample()
    # sample_obs is a dict with images and coords
    sample_images = sample_obs["images"].astype(np.float32)
    if sample_images.ndim == 3:
        sample_images = sample_images[None, ...]
    sample_tensor = torch.from_numpy(sample_images).float()
    sample_coords = np.array(sample_obs["coords"]).astype(np.float32)
    if sample_coords.ndim == 1:
        sample_coords = sample_coords[None, ...]
    sample_coords_tensor = torch.from_numpy(sample_coords).float()

    wrapper = PolicyOnnxWrapper(model.policy)
    wrapper.to("cpu")

    # Ensure ONNX exporter dependencies are available (torch >=2.2 requires onnxscript)
    try:
        import onnx  # noqa: F401
    except ImportError as exc:
        raise ImportError("Missing dependency 'onnx'. Install the training requirements listed in the README.") from exc

    try:
        import onnxscript  # noqa: F401
    except ImportError as exc:
        raise ImportError(
            "Missing dependency 'onnxscript'. Install the training requirements listed in the README."
        ) from exc

    # Ultralytics vision model expects NCHW tensors in [0,1] with key 'images'.
    # Export policy with matching input name so Java RLAgent can reuse the same key.
    input_name = "images"
    output_name = "action_logits"

    policy_onnx_path = Path("policy.onnx")
    if policy_onnx_path.exists():
        policy_onnx_path.unlink()
    extra_data_path = policy_onnx_path.with_suffix(".onnx.data")
    if extra_data_path.exists():
        extra_data_path.unlink()
    torch.onnx.export(
        wrapper,
        (sample_tensor, sample_coords_tensor),
        policy_onnx_path.as_posix(),
        input_names=["images", "coords"],
        output_names=[output_name],
        opset_version=18,
        dynamic_axes={"images": {0: "batch"}, output_name: {0: "batch"}},
        dynamo=False,
    )
    print(f"Exported policy ONNX → {policy_onnx_path}")

    target_dir = Path("run/config/mobcompanion")
    target_dir.mkdir(parents=True, exist_ok=True)
    target_path = target_dir / policy_onnx_path.name
    if target_path.exists():
        target_path.unlink()
    shutil.copy(policy_onnx_path, target_path)
    target_extra = target_path.with_suffix(".onnx.data")
    if target_extra.exists():
        target_extra.unlink()
    print(f"Copied policy.onnx to {target_dir}")


if __name__ == "__main__":
    main()