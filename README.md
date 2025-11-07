# Mob Companion

Mob Companion is a Fabric mod that experiments with reinforcement learning and vision-based behavior to drive a custom companion mob inside Minecraft. The mod captures 64x64 point-of-view frames, streams them out over WebSockets, and supports downstream Python tooling for dataset collection, PPO policy training, and YOLO object detection.

## Prerequisites

- Java 17 (or the version required by your Fabric Loom setup)
- Gradle (use the provided `gradlew` scripts)
- Minecraft client assets downloaded by Fabric Loom
- Python 3.10+ (for the support scripts)

Install the Python dependencies once:

```pwsh
python -m pip install websocket-client numpy opencv-python ultralytics stable-baselines3 gym gymnasium shimmy torch onnx onnxruntime
```

### Optional GPU Acceleration

To train YOLO or PPO on an NVIDIA GPU, install CUDA-enabled packages first:

```pwsh
python -m pip install --upgrade --force-reinstall torch torchvision torchaudio --index-url https://download.pytorch.org/whl/cu124
python -m pip install onnxruntime-gpu
```

After installation, verify CUDA is available with `python -c "import torch; print(torch.cuda.is_available())"`. The training scripts automatically pick `cuda` when available and fall back to CPU otherwise.

## Getting Started

1. Clone the repository and open it in VS Code (or your preferred IDE).
2. Generate sources and ensure game assets are available:
   ```pwsh
   ./gradlew genSources
   ```
3. Launch the development client:
   ```pwsh
   ./gradlew runClient
   ```

## In-Game Usage

- Spawn the `mobcompanion:mob_companion` entity (via summon command or spawn egg) to start capturing POV frames and driving the reinforcement-learning behavior.
- The client automatically spins up a WebSocket server on `ws://localhost:8765` when the mod initializes; Python tooling connects here to receive frames and metadata.

## Data Collection Workflow

1. With the dev client running, execute the collector script:
   ```pwsh
   python collect_data.py
   ```
2. Frames and action metadata stream to `dataset_YYYYMMDD_HHMMSS.npz` files.

## Training Scripts

- **PPO Policy**: `train_ppo.py` loads a dataset, detects trees with a YOLO model (`vision.onnx`), and trains a 3-action PPO agent.
  ```pwsh
  python train_ppo.py
  ```
  On completion the script saves `ppo_tree_agent.zip`, exports `policy.onnx`, and copies it to `run/config/mobcompanion/policy.onnx` so the mod can load it. If CUDA is available, the script will train on GPU automatically (install the CUDA-enabled PyTorch wheel beforehand).
- **Tree Detector**: `train_yolo.py` builds a YOLO dataset from collected frames, trains a lightweight detector, and exports `vision.onnx` for inference.
  ```pwsh
  python train_yolo.py
  ```
  The exported detector is copied to `run/config/mobcompanion/vision.onnx` for in-game use.

Both scripts expect the Python dependencies to be installed ahead of time—run the installation command in the prerequisites section before training. Ensure the dataset files referenced inside each script exist before running them.

## Building the Mod

- Compile Java sources:
  ```pwsh
  ./gradlew compileJava
  ```
- Build the distributable JAR:
  ```pwsh
  ./gradlew build
  ```
  The resulting artifacts appear under `build/libs/`.

## Troubleshooting

- If the client cannot connect to the WebSocket server, confirm the mod was initialized on the client side and no other process is bound to port `8765`.
- When Python scripts install dependencies, you may need to restart the shell afterward so PATH updates take effect.
- For gradle or mapping issues, run `./gradlew --refresh-dependencies` and retry the build.

## License

This project is licensed under the terms specified in `LICENSE`.
