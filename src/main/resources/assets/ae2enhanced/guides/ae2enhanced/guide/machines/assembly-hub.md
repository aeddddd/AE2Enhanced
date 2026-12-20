---
navigation:
  title: Assembly Hub
  parent: machines.md
  position: 10
  icon: assembly_controller
item_ids: [assembly_controller, assembly_me_interface, assembly_casing, assembly_inner_wall, assembly_stabilizer, upgrade_card]
---

# Assembly Hub

The <ItemLink id="assembly_controller" /> **Assembly Controller** is the core of a massively parallel autocrafting multiblock. Each pattern slot runs its jobs independently, so hundreds of crafting jobs can execute at the same time.

## Structure

The complete structure contains 344 blocks:

- 1 Assembly Controller
- 3 <ItemLink id="assembly_me_interface" /> Assembly ME Interface (network access points)
- 180 <ItemLink id="assembly_casing" /> Assembly Casing
- 128 <ItemLink id="assembly_inner_wall" /> Assembly Inner Wall
- 32 <ItemLink id="assembly_stabilizer" /> Assembly Stabilizer

The controller GUI can fill in missing structure blocks automatically: free in creative mode, or consuming blocks from your inventory in survival.

## Pattern Slots

- The hub starts with 510 pattern slots. Each **Dimensional Fold Module** adds 256 slots.
- With 10 modules, the capacity indicator shows ∞. A safety limit of 100,000 slots applies. The hub accepts crafting patterns only.
- Up to 4096 pending outputs are buffered.

## Upgrade Cards

The controller has 6 upgrade slots; slot index matches the card type. <ItemLink id="upgrade_card" /> Upgrade cards:

- **Temporal Fold Module** (parallel, max 5): batch crafting parallel cap. 0 cards = 64, each card multiplies by 32. Capped at 67,108,864; with 5 cards the tooltip shows infinity.
- **Spacetime Dilation Module** (speed, max 5): batch crafting cooldown starts at 20 ticks and halves per card, down to 1 tick.
- **Energy Optimization Module** (efficiency): tooltip states it reduces hub energy usage.
- **Dimensional Fold Module** (capacity): see pattern slots above.
- **Auto-Upload Module** (max 1): crafting patterns encoded in the [Omni Terminal](tools/omni-terminal.md) are automatically uploaded to the nearest assembled hub. Processing patterns are not uploaded.
- **Extension Module (Reserved)**: no function yet.

Custom parallel/speed upgrade cards can be registered via CraftTweaker (see [Black Hole Crafting](systems/black-hole.md)).

## Black Hole Overflow

The hub collects items in the central 3×3×3 area. Every five ticks it checks living entities in the 5×5×5 event horizon. The server's `Server.BlackHole.damageMode` controls damage: `NONE` disables it and `NON_CREATIVE` protects creative players. The buffer accepts up to five item types.
