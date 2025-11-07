"""
Simple inventory-based reward helper used by train_ppo.py.
Exports:
- REWARD_MAP: mapping item id -> float reward
- compute_inventory_reward(prev_inv, cur_inv): returns a scalar reward (clamped)

Expected input shapes: prev_inv and cur_inv are dict-like mapping item ids to integer counts.
"""
from typing import Mapping

REWARD_MAP = {
    "item.minecraft.oak_log": 0.10,
    # other common wood types — give same utility as oak
    "item.minecraft.spruce_log": 0.10,
    "item.minecraft.birch_log": 0.10,
    "item.minecraft.jungle_log": 0.10,
    "item.minecraft.acacia_log": 0.10,
    "item.minecraft.dark_oak_log": 0.10,
    "item.minecraft.stone": 0.10,
    "item.minecraft.coal": 0.30,
    "item.minecraft.iron_ingot": 1.00,
    "item.minecraft.gold_ingot": 2.00,
    "item.minecraft.diamond": 5.00,
}

# Small positive reward for collecting saplings (encourages sustainable wood gathering)
SAPLING_REWARDS = {
    "item.minecraft.oak_sapling": 0.05,
    "item.minecraft.spruce_sapling": 0.05,
    "item.minecraft.birch_sapling": 0.05,
    "item.minecraft.jungle_sapling": 0.05,
    "item.minecraft.acacia_sapling": 0.05,
    "item.minecraft.dark_oak_sapling": 0.05,
}

# clamp bounds to avoid extremely large updates
_MIN_REWARD = -10.0
_MAX_REWARD = 10.0


def compute_inventory_reward(prev_inv: Mapping[str, int], cur_inv: Mapping[str, int]) -> float:
    """Compute reward as weighted sum of inventory deltas (cur - prev) according to REWARD_MAP.

    prev_inv and cur_inv may be any mapping-like objects (or None). Missing items default to 0.
    Returns a float clamped to [_MIN_REWARD, _MAX_REWARD].
    """
    if prev_inv is None:
        prev_inv = {}
    if cur_inv is None:
        cur_inv = {}

    total = 0.0
    for item_id, weight in REWARD_MAP.items():
        p = int(prev_inv.get(item_id, 0)) if isinstance(prev_inv, Mapping) else int(prev_inv or 0)
        c = int(cur_inv.get(item_id, 0)) if isinstance(cur_inv, Mapping) else int(cur_inv or 0)
        delta = c - p
        if delta != 0:
            total += delta * float(weight)

    # add sapling rewards as well (smaller weights)
    for item_id, weight in SAPLING_REWARDS.items():
        p = int(prev_inv.get(item_id, 0)) if isinstance(prev_inv, Mapping) else 0
        c = int(cur_inv.get(item_id, 0)) if isinstance(cur_inv, Mapping) else 0
        delta = c - p
        if delta != 0:
            total += delta * float(weight)

    # clamp to safe range
    if total > _MAX_REWARD:
        total = _MAX_REWARD
    if total < _MIN_REWARD:
        total = _MIN_REWARD
    return float(total)
