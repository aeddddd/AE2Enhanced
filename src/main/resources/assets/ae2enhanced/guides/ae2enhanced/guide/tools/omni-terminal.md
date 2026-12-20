---
navigation:
  title: Omni Wireless Terminal II
  parent: tools.md
  position: 10
  icon: omni_wireless_terminal_ii
item_ids: [omni_wireless_terminal_ii, omni_upgrade_card]
---

# Omni Wireless Terminal II

Link the <ItemLink id="omni_wireless_terminal_ii" /> **Omni Wireless Terminal II** in an ME Security Terminal and keep it charged. You can also wear it in a Baubles slot.

## Panels and layout

- The five areas are the main list, workspace, player inventory, left toolbar and right attachments. The main panel and inventory stay in place.
- Use the left toolbar to switch between stored items and pattern management. In Terminal Settings, adjust the row count for each list, add columns or show and hide attachments.
- Switch the workspace to Direct Crafting, Pattern Crafting or Pattern Processing, or hide it.
- Drag the top edge of a right-hand attachment to move it independently. The Network Tool panel requires an AE2 Network Tool in your inventory. Dragging the settings panel by its title moves it for this session only.
- The server validates the layout and saves it on the terminal item. Each terminal has its own local backup.

## Crafting and encoding

- Extract items from the network and use the 3x3 crafting grid.
- The Interface Terminal uses AE2's native provider list, pattern synchronization and slot actions rather than a parallel protocol.
- Encode crafting and processing patterns, with JEI/HEI recipe transfer support.
- In the direct crafting grid, JEI transfer fills as many slots as possible, using ME stock before your inventory. Among available ME alternatives it prefers the displayed ingredient. Pattern encoding keeps the displayed stack. With NAE2 installed, Ctrl-click uses its crafting request.
- Search and repository pages are synchronized with the server; separate clients have independent sessions.

## Legacy terminals

The legacy terminal item has been removed. Existing terminals in old saves are converted to Terminal II automatically on load; the network binding, storage ID, charge, upgrades and layout NBT are preserved.

## Upgrades and search

The terminal retains upgrade slots and View Cell filtering. Press **Shift+E** to open it. The search box can synchronize with JEI/HEI; hover an ingredient and press **F** to copy its display name.
