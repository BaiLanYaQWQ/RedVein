# RedVein · 红脉

**仓库所有者与主要维护者**　[BaiLanYaQWQ](https://github.com/BaiLanYaQWQ) · [上游致谢](#致谢)

**让红石成为世界的脉络。**

RedVein 是我给自己的 **RSC 生电服** 维护的 Minecraft **26.3** 服务端核心，原名 [RSC-Leaves](https://github.com/BaiLanYaQWQ/RSC-Leaves)。Red 来自红石，Vein 指叶脉。这个名字也留住了项目与 Leaves 的渊源。

[下载 RedVein 26.3 R1](https://github.com/BaiLanYaQWQ/RedVein/releases/tag/v26.3-r1) · [安装与升级](rsc/server/部署说明.md) · [规则索引](rsc/notes/Carpet规则索引.md) · [测试工具](rsc/README.md) · [反馈问题](https://github.com/BaiLanYaQWQ/RedVein/issues)

基于 [Leaves 26.3](https://github.com/HyacinthHaru/Leaves/tree/dev/26.3) 和 Paper 26.3 #248，集成来自 [Lophine 26.3](https://github.com/LophineLabs/Lophine/tree/066b3d2e7b519005a7b04331ad2cfde545412202) 的 Carpet 兼容层。保留 Leaves 的插件接口、权限节点、`/bot`、`/leaves` 和已有存档格式，运行时无需安装 Lophine。

## 安装

1. 准备 **Java 25**。从[发布页](https://github.com/BaiLanYaQWQ/RedVein/releases/latest)下载 `redvein-26.3.jar`、`start.sh` 和 `SHA256SUMS.txt`，放进同一个空目录。
2. 在 Linux 上进入该目录，执行下面两行。首次启动会下载官方原版服务端。
   ```bash
   sha256sum -c SHA256SUMS.txt
   MEMORY=4G bash start.sh
   ```
3. 阅读 [Minecraft EULA](https://aka.ms/MinecraftEULA)，同意后在 `eula.txt` 设置 `eula=true`，再运行启动脚本。Windows 可用 `java -Xms4G -Xmx4G -jar redvein-26.3.jar nogui`。
4. 在控制台运行 `version`。本次发行包显示 `RedVein 26.3-DEV-main@b2a3c87`，其中 `DEV` 表示没有使用 Leaves 官方构建编号。

## 从 RSC-Leaves 升级

**先停服并备份世界、核心、插件和配置，再用副本试跑。** 换用新的 Jar 和启动脚本，保留原配置目录和 `carpet/general.yml`。

| 首次启动时的文件 | RedVein 的处理 |
| --- | --- |
| 仅有 `leaves.yml` 或 `Leaves.yml` | 自动改名为 `redvein.yml`，后续读写新文件。不要提前复制示例文件 |
| 已存在 `redvein.yml` | 使用它，保留旧文件，不合并或覆盖 |
| 有两份不同的旧文件且没有新文件 | 停止启动，避免选错。可用 `--redvein-settings Leaves.yml` 指定其中一份 |
| 全新目录 | 生成 `redvein.yml` 和 `carpet/general.yml` |

原版默认的 `server-mod-name: Leaves` 在升级时更新为 `RedVein`。自定义名字保留。`/redvein` 和 `/leaves` 共用权限，`/redvein update` 指向本项目发布页。原 Leaves 自动下载设置不会用上游核心替换 RedVein。

## 26.3 R1 的生电功能

本版在临时世界完成 15 组验收，服务端共启动 50 次。JUnit 通过 10,745 项，跳过 24 项。客户端测试使用本机回环连接，覆盖数据包和世界变化，未接入正式服。

| 本服关心的功能 | 已验证的结果 |
| --- | --- |
| Carpet 配置 | 494 项均从回环客户端改值、同步并还原，487 项独立存储，7 项沿用 Leaves 配置。默认隐藏 12 项 Org 规则，`/carpet list implemented` 显示 482 项 |
| 刷线机 | 单独开启 `/carpet setDefault stringDupeReintroduced true` 即可。双含水活板门结构面向北或西，剪左侧线，等钩子复位后放水。[装置和测试条件](rsc/server/部署说明.md#双线刷线机) |
| [Servux 与投影粘贴](rsc/server/部署说明.md#servux-与投影粘贴) | 新配置开启结构、实体、HUD 和粘贴，种子共享默认关。测过 MaLiLib、Litematica、MiniHUD 发布包编解码，跨区块粘贴、渲染层筛选、取消与容器数据 |
| [GCA 背包](rsc/server/部署说明.md#gca-假人背包) | `/player DemoBot spawn` 后实测第 7 格持续攻击或挖掘，第 9 格使用。按钮和末影箱标题按查看者语言显示 |
| [更新抑制](rsc/server/部署说明.md#更新抑制与切门) | 实测普通拆框、TIS 模拟和 AMS 金块抑制器切门。动力铁轨和红石线触发的告警支持六种语言 |
| 假人和脚本 | 测过重登 TAB、旁观与生存切换、连续挖掘、插件取消、影子交还、Scarpet 跨世界和关闭后的重启。`/bot` 与 `/player` 分开管理 |
| 上线前检查 | 在副本运行 `/version`、`/redvein config misc.server-mod-name` 和 `/carpet list implemented`，确认当前版本、配置文件和规则数。详细步骤见[验证清单](rsc/notes/carpet-验证清单.md) |

玩家直接运行 `/carpet <规则名> <值>` 默认临时生效。确认机器工作正常后，在聊天中点击「永久更改」，也可用 `/carpet setDefault <规则名> <值>`。菜单点选直接保存。

[部署说明](rsc/server/部署说明.md) · [规则索引](rsc/notes/Carpet规则索引.md) · [本版逐项改值记录](rsc/logs/redvein-26.3-rules.tsv) · [本版验收](rsc/logs/redvein-26.3-checks.log) · [分发包 SHA-256](rsc/logs/redvein-26.3-sha256.txt) · [交接文档](rsc/交接文档.md)

## 用 Servux 粘贴投影

新服可直接使用。旧服先按[升级说明](rsc/server/部署说明.md#servux-与投影粘贴)检查 `redvein.yml` 里已有的 `settings.protocol.servux`，尤其是旧值 `hud-metadata-protocol-share-seed: true`。我给本服新配置保留了种子隐私。

新实例可使用[这份最小配置](rsc/client/config/litematica.json)，只放到客户端的 `config/` 目录。已有配置时保留原文件，在 Litematica 26.3 的 Generic 内打开 `entityDataSync` 和 `pasteUsingServux`，关闭 `pasteToMcFunctionFiles`，重新进服。玩家需处于创造模式且有 `leaves.protocol.litematics` 权限（默认 OP）。只粘贴当前渲染层时还要选 `pasteLayerBehavior = rendered_only`。

## 启用 Carpet

Leaves 默认开启[生电模式](rsc/server/部署说明.md#leaves-生电模式)。TNT 复制、末地门刷沙、无头活塞、破基岩和绊线钩复制沿用 Leaves 现有行为。

停服后，在生成的 `redvein.yml` 里修改已有配置项。默认关闭，其他配置原样保留。

```yaml
settings:
  protocol:
    leaves-carpet-support: true
    leaves-carpet-full-scarpet: true
```

在本服的测试副本里，我按以下顺序验收。

1. 先检查主世界的 `scripts/`，只保留可信脚本。开启完整 Scarpet 后，脚本可以修改世界和执行命令，`scriptsAutoload` 默认开启。`block`、`top` 等查询可能加载区块，写大范围扫描前先用 `loaded` 检查。要沿用旧版受限模式，把 `leaves-carpet-full-scarpet` 设为 `false` 再启动。
2. 重启后用管理员账号运行 `/carpet list implemented`、`/player list` 和 `/script run 6*7`，核对脚本结果为 `42`。用装有 Carpet 的客户端重新登录，核对规则值。
3. 一般规则保存在 `carpet/general.yml`，共用的 7 项以 `redvein.yml` 为准。通过 Carpet 客户端的 `clientCommand` 临时改值时，要跨重启保留就用 `/carpet setDefault <规则名> <值>`。

只有 4 级管理员本人或本机控制台能通过命令修改 `carpetCommandPermissionLevel`。修改正式服权限前，先在副本里用普通玩家和管理员账号各测一次。

## 本服常用设置

| 我需要的功能 | 配置或命令 |
| --- | --- |
| 中文菜单 | `/carpet setDefault language zh_cn`，也可将 `zh_cn` 换成 `auto` 跟随客户端 |
| Carpet 假人 | `/player DemoBot spawn` → `/player DemoBot attack interval 12` → `/player DemoBot stop` → `/player DemoBot kill` |
| GCA 假人背包 | 用 `/carpet setDefault openFakePlayerInventory true` 开启空手右击，周围玩家可以操作生存假人的物品。`/carpet setDefault openPlayerInventory fake_player` 还会开放潜行右击的末影箱页 |
| 六语提示 | `/carpet setDefault language auto`。更新抑制需要聊天告警时用 `/carpet setDefault amsUpdateSuppressionCrashFix true` |
| 定时重登 | `/carpet fakePlayerSpawnMemoryLeakFix true` 后执行 `/playerManager schedule relogin DemoBot 200`。用 `stop` 代替 `200` 可取消，名称以 `/player list` 为准 |
| 重启自动上线 | `/carpet setDefault fakePlayerResident true`，需要恢复动作时再用 `/carpet setDefault fakePlayerReloadAction true` |
| 隐藏的 Org 功能 | 在 `config/carpetorgaddition/carpet-org-addition.json` 中将 `enableHiddenFunction` 设为 `true`，重启后可见全部 494 项规则。此开关也开放基岩等动作，本服默认关闭 |
| 关闭 Paper 启动检查 | 新配置默认关闭。旧服在 `config/paper-global.yml` 将 `update-checker.enabled` 设为 `false` 后重启。`/version` 显示本地版本和 RedVein 发布页 |

`ctrlQCraftingFix` 和 `testRule` 可以保存和同步。26.3 在两种设置下都已支持 Ctrl+Q 批量合成，`testRule` 是上游测试项。规则总数不含 `removed` 占位。

本服保留 Leaves 的两项限制。`fakePlayerReloadAction=false` 时，常驻假人重启后不会重放攻击等动作。`/spawn rates` 每类最多 1000 轮。详细配置、存档路径和旧版脚本限制见[部署说明](rsc/server/部署说明.md)。

## 备份与回滚

1. 停服备份核心、全部世界、配置和插件数据，记录当前 Git 提交号。
2. 在副本中试跑，核对曾经修改过的规则。升级后，原来只保存数值的条目可能开始影响机器和刷怪。
3. 确认正常后再换正式服。需要回退时同时恢复该次备份的核心和数据。旧版下载及源码保留在 [RSC-Leaves 的 carpet-494](https://github.com/BaiLanYaQWQ/RSC-Leaves/releases/tag/carpet-494)。使用旧核心时恢复与之配套的 `leaves.yml`，以免生成默认值。

仓库只保存源码、补丁、示例和[测试工具](rsc/README.md)。正式服存档、账号数据和私有配置留在服务器上。测试插件会放置方块、生成实体，只在隔离环境运行。

## 从源码构建

用 **JDK 25**，在仓库根目录执行。首次构建需要联网。切换版本后重新应用补丁，改动保存在 Git 跟踪的源码和补丁中。

```bash
./gradlew applyAllPatches
./gradlew :leaves-server:createLeavesclipJar
```

以下示例在全新目录里试跑，避免覆盖正在使用的核心。

```bash
mkdir ../rsc-test && (
  cp leaves-server/build/libs/redvein-leavesclip-26.3-R0.1-SNAPSHOT.jar ../rsc-test/redvein-26.3.jar
  cp rsc/server/start.sh ../rsc-test/
  cd ../rsc-test
  MEMORY=4G bash start.sh
)
```

首次启动会下载原版服务端。阅读并接受 [Minecraft EULA](https://aka.ms/MinecraftEULA) 后，按提示编辑测试目录的 `eula.txt`，在该目录重新执行 `MEMORY=4G bash start.sh`。

## 许可

本项目保留[上游许可说明](LICENSE.md)和各源文件中的版权声明。

## 致谢

感谢 [PaperMC](https://github.com/PaperMC/Paper) 提供服务端与插件 API，也感谢 [Fabric Carpet](https://github.com/gnembon/fabric-carpet) 为生电玩家带来规则系统、假人和 Scarpet。

### Leaves

感谢 [LeavesMC](https://github.com/LeavesMC/Leaves) 团队和所有参与 Leaves 开发的贡献者。RedVein 从 [HyacinthHaru 维护的 Leaves 26.3 分支](https://github.com/HyacinthHaru/Leaves/tree/61984ac3ec4d5b7c625faa05457e66caafbccf52) 起步，沿用了它的生电机制、假人系统和协议支持。

<details>
<summary>查看 RedVein 继承的 Leaves 贡献者名单（按名称排序）</summary>

[Bluemangoo](https://github.com/Bluemangoo) · [Dreeam-qwq](https://github.com/Dreeam-qwq) · [Fortern](https://github.com/Fortern) · [GuangChen2333](https://github.com/GuangChen2333) · [HaHaWTH](https://github.com/HaHaWTH) · [huanli233](https://github.com/huanli233)

[HyacinthHaru](https://github.com/HyacinthHaru) · [KujouMolean](https://github.com/KujouMolean) · [lhx28](https://github.com/lhx28) · [LittleChest](https://github.com/LittleChest) · [Lumine1909](https://github.com/Lumine1909) · [MC-XiaoHei](https://github.com/MC-XiaoHei)

[qyl27](https://github.com/qyl27) · [Request Timeout](https://github.com/BaiLanYaQWQ/RedVein/commit/73fd5b86f4a52e530723b9caa3bc62f1db01c997) · [s-yh-china](https://github.com/s-yh-china) · [skvoooznyak](https://github.com/skvoooznyak) · [Suisuroru](https://github.com/Suisuroru) · [woshishabii](https://github.com/woshishabii)

[Wzp-2008](https://github.com/Wzp-2008) · [xiao-k233](https://github.com/xiao-k233) · [XIAYM-gh](https://github.com/XIAYM-gh) · [YANANEER](https://github.com/YANANEER) · [YuanYuanOwO](https://github.com/YuanYuanOwO) · [z0z0r4](https://github.com/z0z0r4)

[查看 Leaves 26.3 的原始提交记录](https://github.com/BaiLanYaQWQ/RedVein/commits/61984ac3ec4d5b7c625faa05457e66caafbccf52/)

</details>

### 特别感谢 Lophine

特别感谢 [LophineLabs](https://github.com/LophineLabs/Lophine) 团队和所有为 Lophine 贡献代码的开发者。RedVein 的 Carpet 兼容层移植自 [Lophine 26.3](https://github.com/LophineLabs/Lophine/tree/066b3d2e7b519005a7b04331ad2cfde545412202)。从规则同步、假人操作到 Scarpet 脚本运行，我都以 Lophine 的实现为对照。谢谢你们把这些工作开源，让我的 RSC 生电服能在保留 Leaves 使用习惯的同时用上 Carpet。
