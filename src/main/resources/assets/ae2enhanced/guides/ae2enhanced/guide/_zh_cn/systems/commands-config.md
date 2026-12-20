---
navigation:
  title: 命令与配置
  parent: systems.md
  position: 30
  icon: minecraft:command_block
---

# 命令与配置

## /ae2e 命令

主命令 `/ae2enhanced`, 别名 `/ae2e`, 权限等级 2:

- `/ae2e channels <enable|disable|status>`: 开关 AE2 频道检查.
- 频道寻路没有命令; 在模组配置中设置 `ChannelPathing.skipRecalcWhenChannelsDisabled`.
- `/ae2e specialcrafting <enable|disable|status>`：切换全整数合成规划器（IM）或查看状态。
- `/ae2e recoverhd list` / `/ae2e recoverhd <uuid>`: 列出超维度存储 UUID / 获取绑定该 UUID 的控制器.
- `/ae2e migratefluids`: 把 AE2E 流体假物品迁移为 ae2fc 格式 (已弃用,仅用于旧存档迁移).
- `/ae2e pd <list|info|delete|tp|enter|mode|floor>`: [个人维度](systems/personal-dimension.md)管理.
- `/ae2e help`: 显示帮助.
- `/ae2e dumprecipes [all|blackhole|ritual|chamber]`：管理员将当前黑洞合成、奇点仪式和奇点处理仓配方 ID 分组写入服务端日志。不指定类别时列出全部。脚本中的 ID 需要保留引号，例如 `BlackHole.removeRecipe("stable_spacetime_manifold");`。处理仓派生的 `blackhole:` 条目应修改原黑洞配方。

## 按键绑定

以下均为默认情况下绑定的按键:

- **F**: 把 JEI 悬停物品的名称填入终端搜索框.
- **Shift+E**: 打开全能终端.
- **H**: 切换高级磁引卡模式.
- **N / Shift+N / Ctrl+N / C**: 先进 ME 工具的模式 / 精准采集 / 掉落模式 / 配置 GUI.
- **G** (游戏内): ME 放置工具径向菜单.
- **G** (GUI 中悬停物品): 按住打开对应指南页.

## 配置 (ae2enhanced.cfg)

- `Server.BlackHole`: `damageMode` (ALL / NON_CREATIVE / NONE).
- 布局: `Compatibility` / `Server` / `Client`; 旧扁平配置会在启动时重建并保留 `.bak` 备份.
- `Server.Crafting`: 仅保留 `specialCrafting`.
- `Server.WirelessChannel`: `crossDimension`, `maxRange`, `transmitterPower` 512, `extraUpgradeSlots` 2, `reconnectIntervalTicks` 100.
- `Server.Storage`: `flushIntervalSeconds` 5, `monitorFullScanIntervalTicks` 200.
- `Server.Collector` / `Server.Recycler`: 范围, 功耗与目标上限.
- `Server.CentralInterface`: 虚拟批量的超时, 冷却与能耗.
- `Server.Energy` / `Server.Mana` / `Server.Starlight`: 访问节点传输上限与创造 RF 增益.
- `Server.OmniTool`: 瞬移距离, 攻击伤害, 穿墙与方块黑名单.
- `Server.SmartPattern`: `maxRecipes` 256, `blacklist`.
- `Server.PersonalDimension`: `presetPath`, `floorY` 64, `entryY` 65.
- `Client.DisplayWall` / `Client.Terminal`: render distance and repo columns.
- `Server.EMCInterface`: `enabled`, `idlePower` 5.
- `Client.Guide`: `enabled`, `theme` (vscode-dark / github-light / dracula / nord).
