# collect_data.py
import base64
import json
from datetime import datetime
import subprocess
import sys
import shutil
from pathlib import Path
from typing import Dict, List, Optional, Tuple

try:
    import websocket
except ImportError as exc:
    raise ImportError("Missing dependency 'websocket-client'. Install the training requirements listed in the README.") from exc

try:
    import numpy as np
except ImportError as exc:
    raise ImportError("Missing dependency 'numpy'. Install the training requirements listed in the README.") from exc

try:
    import cv2
except ImportError as exc:
    raise ImportError("Missing dependency 'opencv-python'. Install the training requirements listed in the README.") from exc

try:
    import rewards
except ImportError:
    rewards = None

ws = websocket.WebSocket()
ws.connect("ws://localhost:8765")
print("Recording... (Ctrl+C to stop)")

mob_frames: List[np.ndarray] = []
mob_actions: List[str] = []
mob_blocks: List[str] = []
mob_positions: List[Tuple[float, float, float]] = []
mob_inventories: List[Dict[str, int]] = []
mob_entity_ids: List[str] = []
mob_entity_names: List[str] = []

per_entity: Dict[str, Dict[str, List]] = {}

player_frames = []
player_controls = []
player_look = []
player_positions = []
player_inventories = []

try:
    while True:
        msg_raw = ws.recv()
        msg = json.loads(msg_raw)

        if "event" in msg:
            print(f"Control event: {msg['event']} | {msg.get('msg', '')}")
            continue

        pov_b64 = msg.get("pov")
        if pov_b64 is None:
            # Skip messages without POV payload (e.g., control messages without 'event')
            continue

        img_bytes = base64.b64decode(pov_b64)
        img = np.frombuffer(img_bytes, dtype=np.uint8).reshape(64, 64, 3)
        img = cv2.cvtColor(img, cv2.COLOR_RGB2BGR)

        frame_type = msg.get("frame_type", "mob")
        if frame_type == "player":
            player_frames.append(img)
            player_controls.append(msg.get("controls", []))
            player_look.append(msg.get("look", []))
            player_positions.append((msg.get("x", 0.0), msg.get("y", 0.0), msg.get("z", 0.0)))
            player_inventories.append(msg.get("inventory_counts", {}))
            print(f"Player frame {len(player_frames)} recorded")
        else:
            entity_uuid = msg.get("entity_uuid", "unknown")
            entity_name = msg.get("entity_name", "mob")
            mob_frames.append(img)
            mob_actions.append(msg.get("action", "noop"))
            mob_blocks.append(msg.get("block_in_front", "air"))
            mob_positions.append((msg.get("x", 0.0), msg.get("y", 0.0), msg.get("z", 0.0)))
            mob_entity_ids.append(entity_uuid)
            mob_entity_names.append(entity_name)
            # prefer a rich inventory_counts map when available, fall back to inventory_logs
            inv_counts = msg.get("inventory_counts")
            if inv_counts is None:
                inv_counts = {"item.minecraft.oak_log": int(msg.get("inventory_logs", 0))}
            mob_inventories.append(inv_counts)
            bucket = per_entity.setdefault(entity_uuid, {
                "name": entity_name,
                "frames": [],
                "actions": [],
                "blocks": [],
                "positions": [],
                "inventories": [],
            })
            bucket["frames"].append(img)
            bucket["actions"].append(mob_actions[-1])
            bucket["blocks"].append(mob_blocks[-1])
            bucket["positions"].append(mob_positions[-1])
            bucket["inventories"].append(inv_counts)
            print(
                f"Mob frame {len(mob_frames)} | {msg.get('action', 'noop')} | "
                f"Block: {mob_blocks[-1]} | Pos: {mob_positions[-1]} | Logs: {mob_inventories[-1]}"
            )

except KeyboardInterrupt:
    pass
finally:
    ws.close()

timestamp = datetime.now().strftime("%Y%m%d_%H%M%S")
np.savez(
    f"dataset_{timestamp}.npz",
    mob_frames=np.array(mob_frames),
    mob_actions=np.array(mob_actions),
    mob_blocks=np.array(mob_blocks),
    mob_positions=np.array(mob_positions),
    mob_inventories=np.array(mob_inventories, dtype=object),
    mob_entity_ids=np.array(mob_entity_ids, dtype=object),
    mob_entity_names=np.array(mob_entity_names, dtype=object),
    player_frames=np.array(player_frames),
    player_controls=np.array(player_controls, dtype=object),
    player_look=np.array(player_look, dtype=object),
    player_positions=np.array(player_positions),
    player_inventories=np.array(player_inventories, dtype=object),
)

total_frames = len(mob_frames) + len(player_frames)
saved_name = f"dataset_{timestamp}.npz"
print(f"Saved {total_frames} frames (mob={len(mob_frames)}, player={len(player_frames)}) → {saved_name}")

entity_datasets = []
for entity_uuid, data in per_entity.items():
    if not data["frames"]:
        continue
    entity_path = Path(f"dataset_entity_{entity_uuid}_{timestamp}.npz")
    np.savez(
        entity_path,
        mob_frames=np.array(data["frames"]),
        mob_actions=np.array(data["actions"]),
        mob_blocks=np.array(data["blocks"]),
        mob_positions=np.array(data["positions"]),
        mob_inventories=np.array(data["inventories"], dtype=object),
        entity_uuid=entity_uuid,
        entity_name=data.get("name", "mob"),
    )
    entity_datasets.append((entity_uuid, data, entity_path))
    print(f"Saved per-entity dataset for {entity_uuid} ({len(data['frames'])} frames) → {entity_path.name}")


def _normalize_inventory(inv):
    if isinstance(inv, dict):
        return {str(k): int(v) for k, v in inv.items()}
    try:
        value = int(inv)
    except Exception:
        value = 0
    return {"item.minecraft.oak_log": value}


def _score_inventories(inventories: List[Dict[str, int]]) -> float:
    if len(inventories) < 2:
        return 0.0
    total = 0.0
    for prev, cur in zip(inventories[:-1], inventories[1:]):
        prev_norm = _normalize_inventory(prev)
        cur_norm = _normalize_inventory(cur)
        if rewards is not None:
            try:
                total += float(rewards.compute_inventory_reward(prev_norm, cur_norm))
            except Exception as exc:  # defensive: fall back if reward helper fails
                print(f"Reward helper failed: {exc}")
                prev_oak = prev_norm.get("item.minecraft.oak_log", 0)
                cur_oak = cur_norm.get("item.minecraft.oak_log", 0)
                total += 1.0 if cur_oak > prev_oak else 0.0
        else:
            prev_oak = prev_norm.get("item.minecraft.oak_log", 0)
            cur_oak = cur_norm.get("item.minecraft.oak_log", 0)
            total += 1.0 if cur_oak > prev_oak else 0.0
    return total


best_dataset_path: Optional[Path] = None
best_dataset_score = float("-inf")
best_entity_uuid: Optional[str] = None
for entity_uuid, data, entity_path in entity_datasets:
    score = _score_inventories(data["inventories"])
    print(f"Entity {entity_uuid} reward score: {score:.3f}")
    if score > best_dataset_score:
        best_dataset_score = score
        best_dataset_path = entity_path
        best_entity_uuid = entity_uuid

if best_dataset_path is None:
    print("No per-entity dataset had inventory progress; falling back to combined dataset.")
    best_dataset_path = Path(saved_name)
    best_entity_uuid = "combined"
else:
    print(f"Selected best dataset: {best_dataset_path} (entity={best_entity_uuid}, score={best_dataset_score:.3f})")

# Post-save: run inspector and kick off quick training runs using this dataset.
# Copy the dataset to the static name the training scripts expect, then invoke
# the inspector and training scripts. Errors are tolerated and printed.
try:
    saved_path = Path(saved_name)
    if not saved_path.exists():
        raise FileNotFoundError(f"Saved dataset not found: {saved_name}")

    print(f"Inspecting dataset: {saved_path}")
    try:
        subprocess.run([sys.executable, "./scripts/inspect_dataset.py", str(saved_path)], check=True)
    except subprocess.CalledProcessError as exc:
        print(f"Inspector failed with exit code {exc.returncode}")

    static_dst = Path("dataset_20251106_002440.npz")
    try:
        shutil.copy(best_dataset_path, static_dst)
        print(f"Copied {best_dataset_path} -> {static_dst} for training scripts")
    except Exception as exc:
        print(f"Failed to copy dataset to static name: {exc}")

    # Run YOLO training with a small quick profile
    try:
        print("Running YOLO training (fast, short)...")
        subprocess.run([
            sys.executable,
            "./train_yolo.py",
            "--profile",
            "fast",
            "--epochs",
            "10",
            "--dataset",
            str(best_dataset_path),
        ], check=True)
    except subprocess.CalledProcessError as exc:
        print(f"train_yolo.py failed with exit code {exc.returncode}")

    # Run PPO training with reduced timesteps for a quick run
    try:
        print("Running PPO training (fast, short)...")
        subprocess.run([
            sys.executable,
            "./train_ppo.py",
            "--profile",
            "fast",
            "--timesteps",
            "20000",
            "--dataset",
            str(best_dataset_path),
        ], check=True)
    except subprocess.CalledProcessError as exc:
        print(f"train_ppo.py failed with exit code {exc.returncode}")

    def request_reload(policy="config/mobcompanion/policy.onnx", vision="config/mobcompanion/vision.onnx") -> None:
        try:
            conn = websocket.create_connection("ws://localhost:8765", timeout=5)
            payload = {"cmd": "reload", "policy": policy, "vision": vision}
            conn.send(json.dumps(payload))
            conn.settimeout(5)
            while True:
                response_raw = conn.recv()
                response = json.loads(response_raw)
                if response.get("event") == "reload_result":
                    print(f"Reload result: ok={response.get('ok')} policy={response.get('policy')} vision={response.get('vision')} msg={response.get('msg', '')}")
                    break
            conn.close()
        except Exception as exc:
            print(f"Failed to request model reload: {exc}")

    request_reload()

except Exception as exc:
    print(f"Post-save steps failed: {exc}")