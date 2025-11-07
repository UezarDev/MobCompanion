# train_yolo.py
import argparse
import os
import shutil
from pathlib import Path

try:
    import numpy as np
except ImportError as exc:
    raise ImportError("Missing dependency 'numpy'. Install the training requirements listed in the README.") from exc

try:
    import cv2
except ImportError as exc:
    raise ImportError("Missing dependency 'opencv-python'. Install the training requirements listed in the README.") from exc

try:
    import torch
except ImportError as exc:
    raise ImportError("Missing dependency 'torch'. Install the training requirements listed in the README.") from exc

try:
    import ultralytics
except ImportError as exc:
    raise ImportError("Missing dependency 'ultralytics'. Install the training requirements listed in the README.") from exc


def ensure_onnxruntime(device: str) -> None:
    try:
        import onnxruntime  # noqa: F401
    except ImportError as exc:
        suggestion = "onnxruntime-gpu" if device == "cuda" else "onnxruntime"
        raise ImportError(
            f"Missing dependency 'onnxruntime'. Install it with `python -m pip install {suggestion}`."
        ) from exc


def main():
    parser = argparse.ArgumentParser(description="Train the YOLO tree detector.")
    parser.add_argument(
        "--workers",
        type=int,
        default=0,
        help="Number of dataloader worker processes to use (0 keeps everything in-process).",
    )
    parser.add_argument(
        "--profile",
        choices=["default", "fast"],
        default="default",
        help="Preset profile. 'fast' increases workers/batch to use more memory for speed.",
    )
    parser.add_argument(
        "--epochs",
        type=int,
        default=50,
        help="Number of training epochs.",
    )
    parser.add_argument(
        "--batch",
        type=int,
        default=16,
        help="Batch size for training.",
    )
    parser.add_argument(
        "--dataset",
        type=str,
        default=None,
        help="Explicit dataset path (.npz). If omitted, the latest dataset_*.npz is used.",
    )
    args = parser.parse_args()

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
                raise FileNotFoundError(f"Dataset not found: {dataset_path}. Run collect_data.py first.")

    data = np.load(dataset_path, allow_pickle=True)

    if "mob_frames" in data.files and len(data["mob_frames"]) > 0:
        frames = data["mob_frames"]
        blocks = data.get("mob_blocks", np.array(["air"] * len(frames)))
    elif "player_frames" in data.files and len(data["player_frames"]) > 0:
        frames = data["player_frames"]
        # Without block labels we fallback to "air" so YOLO treats them as negatives unless oak detected later.
        blocks = np.array(["air"] * len(frames))
    else:
        raise ValueError("Dataset does not contain mob_frames or player_frames.")

    os.makedirs("yolo/images/train", exist_ok=True)
    os.makedirs("yolo/labels/train", exist_ok=True)

    model = ultralytics.YOLO("yolov8n.pt")  # type: ignore[attr-defined]  # nano model

    device = "cuda" if torch.cuda.is_available() else "cpu"
    print(f"Training YOLO on device: {device}")
    ensure_onnxruntime(device)

    for i, (img, block) in enumerate(zip(frames, blocks)):
        img_path = f"yolo/images/train/{i}.jpg"
        cv2.imwrite(img_path, cv2.cvtColor(img, cv2.COLOR_RGB2BGR))

        label_path = f"yolo/labels/train/{i}.txt"
        if "oak_log" in block or "oak_leaves" in block:
            with open(label_path, "w") as f:
                f.write("0 0.5 0.5 0.8 0.8\n")  # class 0 = tree, center 80%
        else:
            open(label_path, "w").close()

    with open("dataset.yaml", "w") as f:
        f.write(
            """
path: .
train: yolo/images/train
val: yolo/images/train
nc: 1
names: ['tree']
"""
        )

    effective_workers = args.workers
    effective_batch = args.batch
    if args.profile == "fast":
        effective_workers = max(effective_workers, 6)
        effective_batch = max(effective_batch, 64)

    model.train(
        data="dataset.yaml",
        epochs=args.epochs,
        imgsz=64,
        batch=effective_batch,
        name="tree_detector",
        device=device,
        workers=max(0, effective_workers),
    )

    export_path = Path(model.export(format="onnx", opset=12))
    print(f"YOLO trained → {export_path}")

    target_dir = Path("run/config/mobcompanion")
    target_dir.mkdir(parents=True, exist_ok=True)
    vision_target = target_dir / "vision.onnx"
    if export_path.is_file():
        shutil.copy(export_path, vision_target)
        print(f"Copied vision.onnx to {vision_target}")
    else:
        print("Warning: Expected ONNX export not found; vision model not copied.")


if __name__ == "__main__":
    main()