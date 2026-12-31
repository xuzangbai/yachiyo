<h1 align="center">
  <img src="src/main/resources/assets/yachiyoc/textures/logo/home_title.png" width="340" alt="YachiyoC">
</h1>

<p align="center">
  Minecraft Java 版 1.21.11 · Fabric · Java 21+ · <a href="LICENSE">GPL-3.0-only</a>
</p>

**YachiyoC** 是我们为 Minecraft 生存服做的客户端模组，里面有实用的挂机工具，也有些纯粹为了好玩的小功能。

铺满一张 128 × 128 的地图画需要 16,384 块地毯。走位、换色、补货都可以交给客户端。至于让路过的羊从眼睛里放闪电，那就看你的心情了。

## 服务器挂机与建造

| 功能 | 能帮你做什么 |
| --- | --- |
| [地图画工具](docs/map-art.md) | 按队列逐张铺地毯，从标记箱补货。备好制图台、铁砧和材料后，还能锁定地图、命名并放进成品箱。 |
| [投影打印](docs/schematic-printer.md) | 按 Litematica 投影放置方块，自动从背包补充材料。打开聊天框或背包时也能继续打印。 |
| 自动填充 | 把第一个箱子摆成样板，按相同的格位和数量补齐附近的箱子，还能复查并纠正错放的物品。 |
| 自动找鞘翅 | 根据世界种子查找末地船，或用 Xaero 路径点规划航线。沿途收集鞘翅和龙头，按清单取走战利品。 |
| 自动进食 | 血量或饱食度降到设定值时，按你设置的优先级选择食物。 |

你可以在 **HUD 编辑器**里自由摆放组件，随时查看地图画进度、每秒放置的方块数和附近的掉落物。

<p align="center">
  <img src="docs/hud.png" width="680" alt="游戏实拍，右侧 HUD 列出了掉落的草方块、附近的史莱姆和各自的距离">
  <br>
  <sub>掉落物与实体列表 · 这次离你最近的是一块草方块</sub>
</p>

## 给生存加点乐子

- **激光眼**可以给自己或其他生物加上闪电、螺旋、星爆等光效。打开 3D 编辑器，拖动光束就能对准眼睛。
- **手部视图**里能给手腕绑个气球。跑起来它会跟着晃，撞墙会挤扁，还能一拳打爆。
- **名字标签**会显示血量、距离和延迟。识别到神龟效果时，玩家头顶还会随机出现一枚神龟徽章。

<p align="center">
  <img src="src/main/resources/assets/yachiyoc/textures/images/turtles/pig_turtle.png" width="68" alt="小猪神龟徽章">
  &nbsp;&nbsp;&nbsp;
  <img src="src/main/resources/assets/yachiyoc/textures/images/turtles/ufo_turtle.png" width="68" alt="飞碟神龟徽章">
</p>

<details>
<summary>挂机回来，远处怎么多了一双白眼睛？</summary>

在地上站着不动，附近可能会出现只有你看得见的 HIM。试着跟他对视一下。

在聊天框输入 `--him spawn` 可以手动触发，输入 `--him off` 可以关闭这个彩蛋。

</details>

## 开始使用

1. 安装 Fabric Loader 0.18.0 或更高版本，把 YachiyoC 和对应游戏版本的 Fabric API 放进 `mods` 文件夹。
2. 按需安装额外模组。**投影打印**需要 Litematica 和 MaLiLib，**自动找鞘翅**需要 Baritone 1.21.11。
3. 进入世界后，默认按 <kbd>↑</kbd> 或在聊天框输入 `--clickgui` 打开面板。在「妙妙工具」里找到地图画和投影打印，在「渲染」里试试激光眼。

联机时请遵守所在服务器的挂机和自动化规则。
