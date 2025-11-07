import sys
import numpy as np
from collections import Counter

def controls_to_label(ctrl):
    ctrl = list(ctrl) + [0] * (9 - len(ctrl))
    fwd, back, left, right, jump, sneak, sprint, use, attack = ctrl[:9]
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
        return "look_forward"
    return "look_forward"


def main():
    # allow passing a dataset path as the first argument; fall back to a
    # reasonable default if none provided (keeps backwards compatibility)
    dataset_path = sys.argv[1] if len(sys.argv) > 1 else "dataset_20251105_221325.npz"
    data = np.load(dataset_path, allow_pickle=True)
    labels = []
    if "mob_actions" in data.files:
        labels.extend(str(x) for x in data["mob_actions"])
    if "player_controls" in data.files:
        labels.extend(controls_to_label(ctrl) for ctrl in data["player_controls"])

    counts = Counter(labels)
    total = sum(counts.values())
    print(f"Total action samples: {total}")
    for action, count in counts.most_common():
        pct = count / total * 100 if total else 0
        print(f"{action:20s} {count:6d} ({pct:5.1f}%)")


if __name__ == "__main__":
    main()
