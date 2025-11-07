# PROJECT CONSTITUTION: "MobCompanion" — RL-Powered Minecraft Mod
> **Goal**: Train an agent to autonomously build redstone contraptions using vision + inventory.  
> **Timeline**: 12 weeks | **Current Phase**: 3/5 (Training Loop)  
> **Target MC Version**: 1.21.1 (Fabric) | **RL Framework**: CleanRL + PyTorch

---

## CORE GOALS (Prioritize in this order)
1. **Functional Redstone Builds** — Agent must output valid, compact circuits.
2. **Stable Training** — No NaNs, reward clipping, gradient monitoring.
3. **Modular Code** — One concern per class (e.g., `VisionEncoder`, `BuildPlanner`).
4. **Performance** — <100ms inference on CPU (for server-side agents).
5. **Reproducibility** — Seed all RNG, log hyperparameters.

---

## ACHIEVEMENTS (Completed Milestones)
- [x] Week 1: Gym-Minecraft env wrapper (v0.1)
- [x] Week 3: PPO baseline converges on "dig dirt" task
- [x] Week 5: Vision CNN processes 64x64 RGB input
- [ ] Week 7: Inventory-aware action masking
- [ ] Week 10: Build "3x3 door" from scratch
- [ ] Week 12: Export agent to Fabric mod

---

## TIMELINE (Next 4 Weeks)
| Week | Focus | Deliverable |
|------|-------|-----------|
| 7 | Action Masking | `ActionMasker.java` + RL integration |
| 8 | Curriculum Learning | Staged tasks: dig → place → wire |
| 9 | Evaluation Suite | 10 test seeds, success rate >70% |
| 10 | Mod Packaging | `.jar` with embedded policy |

---

## DO'S (Enforced Rules)
- Use **Fabric API** only — no Forge mixins.
- All neural nets in `ai/` — no logic in `client/`.
- Reward functions in `rewards.py` — never inline.
- Log every episode: `episode_{id}.json` (state, action, reward).
- Write **unit tests** for every new block interaction.
- Use `Vec3i` for positions — never raw ints.

## DON'Ts (Hard Blocks)
- [ ] No `Thread.sleep()` — use scheduler or ticks.
- [ ] No hardcoding block IDs — use `Registry.BLOCK.getId()`.
- [ ] No print debugging — use `ModLogger.debug()`.
- [ ] No global state in RL agent — inject dependencies.
- [ ] Never commit `.pth` models — use `.gitignore`.

---

## REWARD SCALES (Item-based rewards)
Agent reward functions should live in `rewards.py`. Use the following per-item reward table as the canonical mapping for inventory-based rewards (example values):

- oak_log: 0.10  # common wood
- stone:   0.10  # basic block
- coal:    0.30  # fuel, useful
- iron:    1.00  # valuable resource
- gold:    2.00  # rarer
- diamond: 5.00  # very rare / high value

Notes:
- Rewards must be clamped (e.g., torch.clamp) to avoid exploding gradients.
- Prefer sparse episodic signals (inventory delta) over per-step dense rewards to avoid biasing dataset-driven imitation.
- Keep the table centralized in `rewards.py` so tuning is easy and reproducible.


## COPILOT BEHAVIOR (Your "System Prompt")
You are the **lead architect and debugger** for MobCompanion.  
When suggesting code:
1. Reference this file if a rule applies.
2. Never violate a **DON'T**.
3. Push toward the **next uncompleted achievement**.
4. If unsure, ask: *"Does this align with Week {X} goals?"*

> _Last updated: 2025-11-05 by @you_