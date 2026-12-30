# RedVein Carpet 验证清单

## RedVein 26.3 R1

本版继承 RSC-Leaves 的移植进度。运行代码 `b2a3c87`，主配置 `redvein.yml`。首次启动会改名迁移单份 `leaves.yml` 或 `Leaves.yml`。下方保留历史版本名、配置路径及当时的测试数据。

[本版验收](../logs/redvein-26.3-checks.log) · [494 项配置复测](../logs/redvein-26.3-rules.tsv) · [迁移步骤](../server/部署说明.md#从-rsc-leaves-升级) · [复测命令](../交接文档.md#复测整包)

## GCA、更新抑制与 Servux（2026-12-30）

核心 `3747f8b`，测试工具 `fec2a13`。本轮使用同批 Leavesclip 和 Bundler。独立检出重新应用全部补丁，三棵生成树的 Git tree 值一致。重新执行 JUnit 通过 10,739 项、跳过 24 项、失败和错误均为 0。两份核心的公开接口和方法指令相同。编译时间、分支、部分调试元数据和 `CubicSpline` 一处私有合成方法的返回类型不同，两份构建的曲线编解码与 771 个采样结果一致。

在 `carpet-494` 的 11 组验收基础上重跑并增加以下 3 组，`--mode all` 合计 14 组。使用随机回环端口、白名单与独立存档。附加 `--servux-mods` 时，再用发布版客户端模组的编解码器验证服务端回包。未在正式服加载插件或修改真实存档，未启动带图形界面的客户端。

[复测命令](../交接文档.md#复测整包) · [本轮摘要](../logs/carpet-gca-checks.log) · [494 项配置记录](../logs/carpet-gca-rules.tsv) · [两个包的校验值](../logs/carpet-gca-sha256.txt)

### 假人背包

- `--mode gca` 只开 Carpet，通过 `/player GcaProbe spawn` 创建。双客户端同时查看，保持界面开启依次切换六种语言并测试固定语言覆盖。解码物品模型、名称、颜色、悬浮说明、标记和选中状态。
- 第 6 格的间隔攻击击杀低生命值铁傀儡。第 7 格单次与连续破坏方块，再停止并确认替换方块保留。第 9 格单次和连续使用改变音符盒音高。另测快捷栏、命令实时状态、末影箱页、潜行、离地跳跃和退出。
- `full` 和 `hidden` 通过测试插件检查第 12、24 刻的攻击、容器转移、装备回调、整理、插件取消、失效窗口、移除和 54 格末影箱。`/bot` 和 `/player` 两套开关与存档继续分别检查。

### 切门与告警

仅在 `--mode suppression` 的空白副本中搭建。创造玩家拆除已点燃传送门侧框 `11 163 9`，核对 X=12 至 13、Y=162 至 164、Z=9 共六个传送门方块。两名玩家分别收包。

| 装置 | 预期和实测结果 |
| --- | --- |
| 普通框架 | 拆框后六格全部消失 |
| TIS `updateSuppressionSimulator StackOverflowError` | 青金石矿上放已充能动力铁轨，触发受控模拟。拆框后六格保留。移除装置并给邻居更新，六格消失 |
| AMS `customBlockUpdateSuppressor minecraft:gold_block` | 关闭 TIS，在 `10 163 9` 放金块，用同一玩家动作拆框。六格保留，移除并更新后正常熄灭 |

测试使用受控模拟和实际 AMS 规则，未让服务器真实递归耗尽线程栈。分别用动力铁轨和红石线触发，核对原因、方块、悬停标识、坐标、维度、触发者与六语。另测强制中文、`silence` 和仅防崩溃时不广播。第二次启动以插件注入包装异常，确认世界刻和网络包各发一次事件、看门狗状态清理、普通错误仍走原路径、后续刻继续工作。

### Servux 与投影

- `--mode servux` 在 Carpet 关闭时检查新生成的 `leaves.yml` 与样例一致。再启动验证五个显式关闭的开关均保留。换新平坦世界、显式开启种子共享，核对 v3 和 v2 客户端读到真实平原村庄的 106 个部件。
- 实测 TPS 和刷怪上限订阅、取消、出生点、实体和方块实体、批量回包、分片上传。创造 OP 可以粘贴，生存 OP 和无权限的创造玩家均不能写入。撤销权限、主动取消、切生存或退出后不再写下一个区块。校验未知方块、错误长度和断开的请求不会覆盖已有容器。
- `a1e60a8` 对 `rendered_only` 的复现中，X=15 单层选区意外覆盖了 X=16 装有 7 个金锭的木桶。`3747f8b` 对同一请求只安排一个区块，木桶方向和物品保持不变。另测负高度、范围两端、仅上方或下方、旋转跨区块、实体、空选区、缺少坐标和无效轴。
- 第四次启动使用 `--servux-mods`。MaLiLib 0.30.4、Litematica 0.29.3、MiniHUD 0.41.4 的 Fabric 26.3 发布包在独立进程编码请求、解码响应。实际检查跨区块原木朝向和木桶的 7 个金锭。再用 MaLiLib 单层选区排除相邻木桶，确认朝向仍为东，内部 13 颗钻石不变。结构数据、种子隐藏、TPS、刷怪上限、中文任务名、进度与完成回包均能解码。

### Litematica 客户端配置和实际投影数据

本轮另用新世界和独立进程运行 Minecraft 26.3 客户端类、Fabric Loader 0.19.5、Fabric API 0.170.0+26.3 与上述三个模组。测试提供临时游戏目录、中文语言管理器和无图形的客户端对象。用 `Configs.loadFromFile` 与 `saveToFile` 读写[最小客户端配置](../client/config/litematica.json)。已核对 `entityDataSync.enabled=true`、`pasteUsingServux=true`、`pasteToMcFunctionFiles=false`。

`EntityDataManager.receiveServuxMetadata` 收到本次核心的回包后返回 `true`，`hasServuxServer()` 从 `false` 变为 `true`。测试通过模组的 `LitematicaSchematic`、`SchematicPlacement.createTemporary` 和 `toData(true)` 生成带方块状态、物品及图层的投影，经回环客户端送入服务端。实测整幅和仅 X=15 两次粘贴，核对容器、进度和 14 份回复。未连接玩家客户端，未模拟鼠标或加载渲染器。此项为补充联调，`--servux-mods` 常规复测只需三个发布包。原始往返数据和本机测试代码在私有验收备份中。

## `carpet-494` 整包验收（2026-12-30）

[发行核心 `60321df`](https://github.com/BaiLanYaQWQ/RSC-Leaves/commit/60321dfb639256a5097540d2d2c4f2c7a7deb1ea) 和[测试工具 `1b6ded7`](https://github.com/BaiLanYaQWQ/RSC-Leaves/commit/1b6ded74145c5361af72ec194f02a10ecc15de4c)。[复测步骤](../交接文档.md#复测整包) · [验收摘要](../logs/carpet-494-checks.log) · [校验值](../logs/carpet-494-sha256.txt) · [上游差异](RSC-Carpet.md#功能边界)

在工作树和独立检出各构建一次。两次补丁应用均通过，生成的三棵源码树一致。各次 JUnit 都通过 10,739 项，跳过 24 项，无失败和错误。11 组 `--mode all` 验收使用独立检出的同批 Leavesclip 和 Bundler，临时世界只监听回环地址。未连接正式服。

对照 [Lophine `ver/26.3` 的 `066b3d2`](https://github.com/LophineLabs/Lophine/tree/066b3d2e7b519005a7b04331ad2cfde545412202)，核对 495 条声明的路径、类型、默认值与重启标记、533 组上游协议标识、370 组 Leaves 兼容标识、482 条有序元数据、11 个脚本和库、8 份插件 API、AMS/TIS 语言包和 Org 动作文本。`removed` 是只读占位，不参与 494 项改值和同步。

| 模式 | 通过的主要检查 |
| --- | --- |
| `full` | 冷启动、命名空间和插件 API、权限、菜单、六种语言的永久更改按钮、普通与已授权玩家的规则收包、完整 Scarpet 和两份配置的立即停服恢复。普通客户端收 521 + 358 组标识 |
| `legacy` | 受限 Scarpet 的表达式、脚本权限、方块、实体和记分板。放置橡木后等待本批异步照明更新完成，确认木头处天空光为 0、上方为 15 |
| `hidden` | 开启 12 项隐藏功能，收 533 + 370 组标识。测试 Org 种植和破基岩、菜单、路径日志。小麦分别取消受损、取消破坏、允许破坏，检查三次方块状态和事件计数 |
| `owner` | 服主、受托人、观察者和普通玩家的权限与越权保护，冷重启后检查规则 |
| `bots` | 命令别名、选择器、Org 存档、重登 TAB、新旧旁观者收包、计分板队伍、取消重建与取消移除、附身、真人影子交还与存档冲突 |
| `rules` | 3 次启动，逐项检查 494 个有效值与 487 + 7 个存储路径，共 1,000 次客户端指令。验证临时依赖、别名、脚本冷启动和还原。新潜影盒 27 → 54 → 27，已扩容且高槽有物品的盒子回退后仍保留 54 格。矿车旧 → 新 → 旧 |
| `clock` | 空服暂停、唤醒与新超时时间、实体与区块空闲工作、当刻任务 |
| `gameplay` | 实际世界行为、原生事件与数据包、菜单和假人、命令权限、服务列表、传送门、感测体卸载与重载、AMS 消息、真人二次确认停服 |
| `string` | 两处开关各自启用及全关，比较四种朝向的双线装置，判断剪线、放水后能否持续产线，见下文 |
| `storage` | 单独启动 17 次，核对旧假人数据、离线背包、邮件、物品影子、投掷恢复和玩家存档备份回退。冲突样本需按预期隔离并恢复 |
| `clip` | 对比清单、依赖和还原的核心。真实 `start.sh` 空目录初启、仅开协议重启、直接从 Leavesclip 启动。`/script run 6*7` 得到 42，假人创建和移除成功，普通玩家收包正常 |

[494 项逐项改值与还原记录](../logs/carpet-494-rules.tsv)提供配置文件、完整路径、初始值、测试值、还原值和客户端规则管理器。它由本次 `rules` 回环客户端的命令记录、三次启动的初始快照断言及最后一次关服的两个配置文件交叉核对。表中数值采用测试服的序列化形式，语言和权限等可能与配置声明字面值不同。最后一列按规则名定位引用它的 [Java 测试](testplugin/src/leavestest)和[协议客户端](testplugin)，可查到具体断言。仅引用规则名不代表覆盖了所有玩法。

### 如何理解测试范围

- 配置、协议和文件读写覆盖全部 494 项，其中 3 项功能已由原版 26.3 提供，1 项为上游测试占位。实服行为按上述场景验证，未逐项搭建 494 套实物装置。`rules` 只把两个重启项和 `scriptsAutoload` 留到第二次启动，其余规则当场恢复，第三次启动再核对全部默认值。
- `full` 包含[容器回归](testplugin/src/leavestest/CompatCounterBarrelTest.java)。单箱和双箱 27/54 格，木桶检查锁、开箱取消、比较器和漏斗。末影箱按同一玩家数据验证 27 → 54 → 54 → 54 → 27 及第 54 格物品。扩容和降级方法见[部署说明](../server/部署说明.md#箱子木桶和潜影盒)。
- 单独从全新配置读取 [Leaves 生电模式](../server/部署说明.md#leaves-生电模式)。协议关闭时，默认五项运行值均为 `true`，单独将生电模式关掉并重启后五项运行值均为 `false`。两次 Paper 文件都为 `false`。另测爆炸是否把移动活塞的底座加入破坏列表，以及方向错位的活塞回缩能否移除基岩。未修改默认值。
- 额外用同一构建实测落沙擦过末地门。默认、临时开启 `sandDupingFix`、恢复默认三轮，每轮发出一颗落沙，两端实际落成的方块合计为 2、1、2。测的是跨维度落沙过程，未搭整套活塞装置。活塞移动 TNT 时，检查移动中的 TNT 方块和引燃实体数量。关闭 `tntDupingFix` 时有 1 个引燃实体，开启时为 0。
- 钩子复制测试在 Bukkit 红石事件中模拟断电瞬间移除发射端钩子。默认组掉落一个并在原位恢复，关闭该运行值的对照组原位保持为空。普通活板门电路没有复现钩子复制。此项与下面真正放水的双线刷线机分开测试。
- 首轮存档复测中，测试插件在同步保存耗时较长的同一刻请求关服。Paper 关服时从本刻开始计算的 1 秒阈值触发。改为下一刻请求关服后重新验收，保留看门狗和全部日志错误检查。
- 测试客户端使用本地白名单和离线身份，未验证外部认证、图形客户端渲染或正式服的第三方插件组合。外部服务超时若有发生，单列在验收摘要中。

### 刷线机复测判据

双含水活板门装置，面对活板门剪左侧线。测试分别在第 20 刻剪线、第 40 刻放水、第 60 和 95 刻统计掉落。场景依次为两开关均关、仅开 Leaves、仅开 AMS。北与西朝向持续产线，南与东只出现启动掉落。后两组在放水 55 刻后得到同一组数量，按北、南、西、东顺序为 `22 / 4 / 22 / 4`。数字只适用于该装置与时长。全关时不应持续产线。

本次自动回归见[刷线机探针](testplugin/src/leavestest/CompatStringFarmTest.java)。服主此前在世界副本中验证了修复。需要手动复测时参看[具体装置和操作](../server/部署说明.md#双线刷线机)与[当时的分项摘要](../logs/carpet-audit-029600d-checks.log)。

## `carpet-492` 整包验收（2026-12-29）

使用 JDK 25、Paper 26.3 #248、Leaves `61984ac` 和移植提交 `6dba9a9`。对照 Lophine `ver/26.3` 的 `7225891`。从独立检出目录构建，按[复测说明](RSC-Carpet.md#验证方法)分别校验两个包。验收使用本机回环客户端、测试白名单和独立世界。记录见[验收摘要](../logs/carpet-492-checks.log)和[SHA-256](../logs/carpet-492-sha256.txt)。

| 检查 | 验收结果 |
| --- | --- |
| 补丁与构建 | 两个工作目录生成的 API、服务端、Minecraft 源码和资源树一致，无拒绝补丁。JUnit 通过 10,739 项，跳过 24 项，失败和错误均为 0 |
| 配置与接口 | 495 条声明中有 494 项有效配置和 1 项删除标记。初次生成的 487 个独立默认值与样例一致。另有 7 项共享设置。保留 `leaves-carpet-support` 默认关闭，Paper 新配置关闭启动版本检查 |
| 协议 | 默认模式核对 879 组标识，开启 Org 隐藏功能后核对 903 组。另测不同语言、权限、客户端临时改值、持久化、停用和重新握手 |
| Scarpet | 完整模式实测 8 个内置应用、异步任务、跨维度、交互、爆炸、伤害、插件取消、停服回写与读回。原有受限模式另测五组脚本 |
| 假人 | 旁观者检查定时重登的 UUID、TAB、实体和队伍。复验普通移除、插件否决、间隙取消、改周期、失权清理、同名替代、背包、附身与影子交接 |
| 存档 | 17 次独立启动覆盖 `/bot`、邮件、离线背包、物品影子、投掷恢复与备份隔离。另测写入失败、跨文件系统移动、下界卸载中止及重启恢复 |
| 实际分发包 | 还原的服务端与 Bundler 清单哈希一致。使用 `start.sh` 单独验证默认启动及只修改协议开关后重启，检查握手、`6*7`、假人和正常停服 |

本轮验证以真实网络数据包和服务端状态为准，没有录制图形客户端，也没有逐项跑完所有规则在不同世界和插件组合下的行为。已知差异和默认隐藏项见[移植记录](RSC-Carpet.md)及[规则索引](Carpet规则索引.md)。

## 历史基线 `carpet-156`（Phase 1–4）

2026-12-29，Leaves 26.3（61984ac），对照 Lophine be99dfe。使用 Java 25、独立测试世界和回环客户端。当时 `/carpet list implemented` 列出 156 项（20 页），含 7 项 Leaves 共享行为。另有 338 项仅存储同步和 1 个只读占位。`/carpet list` 保留 495 个定义。历史批次的数字仅指当时的版本。

测试前查询 `/carpet <规则>` 并记下原值。测试后用 `/carpet <规则> <原值>` 恢复。`removeDefault` 会改为声明默认值。高上限和公开命令仅在隔离测试服试用。

## 早期验证（156 项，2026-12-29）

使用 JDK 25 执行 `./build.sh patches`、`./build.sh`，重编 `notes/testplugin/LeavesSelfTest.jar`。复制三份独立超平坦世界，使用本机回环地址、不同端口。除下方四阶段测试开关和 `-Dusetest.attack=true` 外，加上 `-Dcarpet.testPaperStartup=true` 启用版本检查断言。日志前缀为 `logs/carpet-156-`，汇总见[核对记录](../logs/carpet-156-checks.log)。

| 用例 | 核对结果 |
|---|---|
| Paper `0202` | `clean` 从没有 `paper-global.yml` 的状态启动，`first`、`final` 保留现有关闭配置。三次都验证运行时开关为 `false`，没有 JVM 跳过参数。无测试插件的 `resume` 也没有 Paper 版本查询异常 |
| `PhaseThreeScriptTest` | 两种优化模式下检查六邻居、矩形与菱形的坐标顺序、默认值、非对称范围、退化为垂线、按需读取、反向角点、扫描计数、跳出、继续、异常与嵌套变量恢复。拒绝跨维度、无位置、越界和未加载目标 |
| `PhaseFourTradeTest` | 真实交易菜单、两种无限交易同时开启、虚空交易与 Paper 取消或禁计数、插件商人、绿宝石块豁免、新手刷新、职业等级上限和无职业自定义交易 |
| `PhaseFourMobRulesTest` | 蝙蝠生成、苦力怕目标及事件取消、高压苦力怕连续头颅与掉落限制、领头僵尸生成及转换、凋灵主副头和 `moreBlueSkulls` 组合 |
| `PhaseFourBlockBehaviorTest` | 四类珊瑚已排定的死亡刻、两类营火含水放置、堆肥输入及事件改量或取消、玩家与牛的摔伤和龙蛋左右键 |
| `PhaseFourExplosionEffectsTest` | 实际爆炸对实体、方块、掉落物的影响，触水 TNT 与 Leaves 旧设置四种组合，风弹来源与木活板门，物品两种免疫模式、其他伤害及地面低速移动 |

`notes/testplugin/batch2wire.py` 在临时工作区连接同一份 `first` 副本，账号和目录组织沿用此前的回环方法。

- `CarpetTester scriptworld` 验证五个遍历函数及远处区块未被加载，回归 `script`、`scriptenvironment`、`scriptentities`、`scriptscores`。`CarpetGuest scriptguest` 在 `commandScriptACE 0` 下仍不能执行或管理脚本。
- 两种权限的 `protocol` 验证最近 36 个键的全量同步、新枚举和布尔值的增量切换与拒绝非法值。`menu` 对照索引逐页核对 20 页。`languages` 验证六种固定语言、自动模式、双客户端及三条新增规则的标题和详情。
- `UpdateTester effects` 在安排珊瑚死亡刻后热开保护，等待超过最长延迟，关掉后用邻居更新触发死亡。用两种爆炸伤害和普通伤害分别检查掉落物。另回归 `playerhelp`、`updates`、`pistons`、`redstone`、`containers`。
- 19 个新键均改为非默认值，移出插件后重启核对当前值、默认值和保存值。恢复后逐字节比较 `leaves.yml` 和 `carpet/general.yml`。三份副本都核对了 Jar、运行时类和六种译文。仅在本地离线模式测试，未使用图形客户端或在线认证。

首次无插件重启时，Mojang 的 `discovery.minecraftservices.com` 服务发现遇到一次读取超时，影响当次认证公钥查询。该次 19 项配置核对和停服正常，本机保留 `logs/carpet-156-resume-services-timeout-server.log`。随后在 `persist`、`resume` 两次无插件启动中重新保存和读取 19 项，未再出现该异常。所有启动均未触发 Paper 版本查询报错。手动 `/version` 及在线认证不在本轮验证范围内。

## 137 项版验证（2026-12-29）

使用 JDK 25 运行 `./build.sh patches` 和 `./build.sh`，重编 `notes/testplugin/LeavesSelfTest.jar`。从原有超平坦世界和配置复制临时测试目录，绑定 `127.0.0.1` 独立端口。按下节的五个 JVM 开关执行四阶段测试，`third-server.log`、`clean-server.log`、`final-server.log` 三份世界副本均通过，并正常停服。

| 用例 | 核对结果 |
|---|---|
| `PhaseThreeEnvironmentTest` | 两种优化模式下均对照服务端时钟、天气计时、四种高度图和区块状态。验证生物群系名称、10 个属性、方块标签和异常。按原版生物群系缩放算法找到取样点落在未加载邻区块的坐标，查询失败且未载入邻区块。拒绝写入 |
| `PhaseFourDimensionTest` | 主世界和下界、创造和生存、非玩家、两种开关组合与水桶事件取消。普通床双半、占用、残缺与插件要求爆炸，稻草床、空重生锚、已充能重生锚及正常设置重生点 |
| `PhaseFourExperienceTest` | 默认、扩展、缩小、关闭及 0.001 格脚底追踪，目标和拾取取消。三类炉具取出与拆除，插件加回经验。背包和副手修补、取整、取消与改量 |
| `PhaseFourProjectileTest` | 玩家和牛的潜影贝飞弹伤害与漂浮、插件取消。珍珠实际传送、伤害、末影螨生成位置、和平与禁刷怪。封闭与开放水域钓鱼 |
| `PhaseFourContainerTest` | 四类容器遮挡与模式组合、容器锁、取消打开和破坏、创造破坏非空染色潜影盒、漏斗输入与输出、羊毛无限速计数、碰撞拾取、两种投放目标和插件取消 |

使用 `notes/testplugin/batch2wire.py` 的回环模式从临时工作区执行，目录组织和账号同下节。服务端完成 `[USE] 结论` 后再接入回环客户端。

- `CarpetTester scriptenvironment` 验证天气只读、区块状态、高度、生物群系和方块标签。`script`、`scriptworld`、`scriptentities`、`scriptscores` 回归原有脚本。`CarpetGuest scriptguest` 在 `commandScriptACE 0` 时仍不能执行和管理脚本。
- `CarpetTester protocol` 与 `CarpetGuest protocol` 验证 17 个新键全量同步、布尔值、枚举和小数增量更新及权限。越界小数、非有限数和错误枚举被拒绝。`menu` 对照索引检查全部 18 页。`languages` 验证六种固定语言、自动模式、双客户端和三条新增规则的译文。
- `UpdateTester containers` 用实际游戏刻验证禁吸期间漏斗保留上方物品、继续输出、恢复吸入后重新传输，投掷器向木桶转移仍扣除物品。`updates`、`pistons`、`redstone` 和 `CarpetTester playerhelp` 一并通过。
- `resume-server.log` 记录无插件重启。17 项设为非默认值，`xpTrackingDistance` 为 19.75、`forceOpenContainer` 为 `any`，其余为 `true`。逐项确认当前值和保存值，再恢复原值。`carpet/general.yml`、`leaves.yml` 与原件逐字节相同。

日志前缀为 `logs/carpet-137-`。`first-server.log` 和 `second-server.log` 保留末影珍珠测试的失败现场。26.3 忽略了对空气的碰撞，改成命中石头后通过。概率用例按命中时 32 次粒子采样之后的随机序列校准。普通玩家连发命令触发刷屏保护后，改慢测试端发送速度，服务端限制不变。Paper 在线版本检查出现超时或未知版本警告，本地功能检查正常。未使用图形客户端、在线认证或人工服。见本机 `logs/carpet-137-checks.log` 和 `logs/carpet-137-sha256.txt`。

## 120 项版验证（2026-12-28）

使用 JDK 25 运行 `./build.sh patches`、`./build.sh`，重编 `notes/testplugin/LeavesSelfTest.jar`。将已配置的超平坦世界复制到临时工作区，绑定 `127.0.0.1` 的独立端口，沿用原测试白名单。每次从原测试世界重新复制。三次四阶段自测使用以下启动参数。

```text
-Dcarpet.phase1.test=true -Dcarpet.phase2.test=true -Dcarpet.phase3.test=true -Dcarpet.phase4.test=true -Dusetest.attack=true
```

| 用例 | 结果 |
|---|---|
| `PhaseThreeScoreboardTest` | 优化开关两种模式均通过。读实体和字符串成绩、显示槽、队伍属性、Boss 栏和不存在的记录。无成绩时返回 `null`，未产生零分项。写入、删除和单参数创建均被拒绝 |
| `PhaseFourRedstoneTest` | 四档延迟及短脉冲、普通与深层红石矿石、比较器、侦测器已有脉冲、下方形状更新和 Leaves 开关组合通过 |
| `PhaseFourTntControlTest` | 引信和威力边界、存档值、红石放置及邻居更新、直接点火、连锁短引信、零引信、事件取消与爆炸半径改写通过。旧版合并与爆炸测试一并通过 |
| `PhaseFourVoidTest` | Paper 世界偏移、伤害和总开关，负偏移取整、极端距离、阈值相等、伤害事件取消、零伤害、掉落物移除、按游戏模式免疫通过 |
| `PhaseFourFoodTest` | 饥饿和饱和度边界、普通与附魔金苹果、普通与蜡烛蛋糕的两开关组合、取消进食和破坏、禁止掉落、创造与生存回收通过 |
| `PhaseFourCooldownTest` | 原计时保留、创造与生存、物品和物品组事件、插件取消和改时、地面发射、正常鞘翅与代理飞行通过 |
| `PhaseFourMobTimingTest` | 成年新增冷却、旧冷却和幼年状态，猪灵收取金锭后的记忆时长，海龟蛋支撑、生长阶段及两种事件取消通过 |

临时工作区包含 `.verify/` 和指向本工程的 `source`、`notes`、`lophine-src`。在进食测试结束后运行 `python3 notes/testplugin/batch2wire.py <端口> <账号> <模式>`。以下两项是本轮新增的回环测试，其余模式复用下节流程。

- `CarpetTester scriptscores` 创建临时计分项、队伍和 Boss 栏，用真实回环玩家读取 42 分、成员、查看者及进度。验证改分和删除被拒绝，最后移除三项。`CarpetGuest scriptguest` 增查 `scoreboard()` 和 `bossbar()` 权限。
- `UpdateTester redstone` 用铜灯记录侦测器短脉冲，分别验证关闭和恢复检测。设威力为 0、引信为 300 游戏刻，验证红石禁点燃和恢复点燃。读取活动 TNT 实体的威力和剩余引信，再清理实体、方块并恢复四项规则。首次客户端把数值和 SNBT 的 `s` 后缀当成连续文本，改为分别断言两个文本组件后通过。
- 回归覆盖原有方块和实体查询、脚本坐标形参、应用和库、普通玩家权限、Carpet 双向协议、假人命令提示、方块更新和活塞推拉。`menu` 对照索引逐页检查 15 页和新增规则说明，`languages` 对照六套字典、自动语言和双客户端同步。
- 20 条新增行为均改成非默认值。正常停服后移出测试插件，重启逐项核对当前值和保存值。模式列表 `creative,spectator`、引信 127、威力 1.75、伤害 2.5、偏移 -32 和交易 27 均被保留。无效模式、负引信、超限威力、溢出伤害、零偏移和负交易时间被拒绝。恢复默认后 `carpet/general.yml`、`leaves.yml` 与原件逐字节相同。

日志前缀为 `logs/carpet-120-`。`first-server.log`、`clean-server.log`、`final-server.log` 为三次自测，`resume-server.log` 为无测试插件的重启。首轮 Paper 在线版本检查收到 GitHub HTTP 403，未影响本地测试。`checks.log` 汇总核对项，`sha256.txt` 记录交付包摘要。本轮未在图形客户端、在线认证环境或人工服验证。

## 100 项版验证（2026-12-28）

使用 JDK 25 执行 `./build.sh patches`、`./build.sh` 和 `python3 notes/testplugin/check_languages.py`。按下节的 JVM 参数启动独立测试副本，复用已配置的超平坦世界，仅绑定回环地址。使用本批重新编译的 `LeavesSelfTest.jar`。没有改动原 `.verify/` 和 `run/`，未使用图形客户端或在线认证。

| 用例 | 已核对的行为 |
|---|---|
| `PhaseThreeEntityTest` | 开关优化各测一轮，控制台无实体时 `p` 为 `null`。按 ID、UUID 和空间区域查询，检查同名形参遮蔽、实时移动、失效、跨维度、越界、装备槽、展示框与掉落物。远处区块保持未加载 |
| `PhaseThreeInventoryTest` | 物品组件、标签、合成剩余物、54 格双箱两侧顺序、负索引和越界。原物品数量从 3 改为 6 后，旧 NBT 快照仍为 3，拒绝写入。任一侧有待生成战利品时两侧均不读，表和种子未变 |
| `PhaseFourPlantTest` | 竹子、仙人掌、紫颂花、甘蔗、海带、缠怨藤、垂泪藤、洞穴藤蔓。逐项、总开关、原有 Leaves 零刻开关叠加、失去支撑、年龄和插件取消 |
| `PhaseFourEndermanTest` | 核对注视事件的跳过、取消与强制放行，禁拾取优先、南瓜与雕刻南瓜的区别、生物破坏规则、随机传送和定向传送 |
| `PhaseFourResourceTest` | 蠹虫、沙砾各生成一次，精准采集、方块掉落关闭、取消蠹虫生成、单独取消沙砾。冷热生物群系分别检查水结冰的两个重载，开关可逆 |
| 重启与恢复 | 在隔离副本开启全部 13 条新增行为并正常停服。重启后逐条查询，均返回 `true (Default: false, Saved: true)`。全部调回 `false` 后核对 `carpet/general.yml` 和 `leaves.yml` |

回环测试从含 `.verify/` 的临时工作区执行 `python3 notes/testplugin/batch2wire.py <端口> <账号> <模式>`。先等 `[USE]` 进食结论，再按顺序运行。

1. 英语模式用 `CarpetTester` 执行 `script`、`scriptworld`、`scriptentities`。复测原始 `triple(x)` 库、命令补全、区块读取、执行玩家、主副手和普通背包、装备、末影箱。仅加载上游 `sctest.sc` 并调用 `__config()`，不覆盖绘图。
2. `CarpetTester` 和 `CarpetGuest` 分别执行 `protocol`。另以 `CarpetTester` 执行 `playerhelp`，`UpdateTester` 执行 `updates`、`pistons`，核对仙人掌旋转和黏性活塞推拉后木桶内的 17 个钻石。
3. 将 `commandScriptACE` 临时调为 `0`，以 `CarpetGuest` 执行 `scriptguest`。能列应用，不能查询实体或库存、运行脚本或管理应用。恢复 `ops`。
4. 在 `zh_cn` 下以 `CarpetTester` 执行 `menu` 和 `languages`。逐页与规则索引比较，检查新增说明、六种固定语言、自动语言、双客户端和增量同步。恢复 `en_us`。

本批日志均以 `logs/carpet-100-` 开头。

- `patches.log` 和 `build.log` 对应重打补丁与最终构建，`dictionaries.log` 记录六种语言。`sha256.txt` 记录两个构建产物的摘要。
- `first-server.log` 和 `second-server.log` 分别暴露两个测试准备问题。盔甲架的初始偏航角是随机值，现显式设为 0。玩家视线使用头部偏航角，测试改用 `setYHeadRot`。`third-server.log` 是修正后的首次完整通过。
- `resume-server.log` 记录最终包的重启、13 条规则读回和回环操作。手工召唤展示框时省略 `block_pos` 触发一次原版位置报错，物品 NBT 查询仍返回 `minecraft:diamond`。已改用带位置和方向的构造函数，在自动测试里验证展示框。
- `shared-column-server.log` 记录竹子用例偶发未触发生长事件。原测试会在同一目标格交替放置向下生长的藤蔓支撑方块和竹子新芽。为排除异步光照影响，竹子改用独立位置，每次检查亮度，保留原有事件计数与方块状态断言。
- `clean1-server.log`、`clean2-server.log`、`final-server.log` 对应修正后连续三次从原始测试世界副本启动。每轮均通过四阶段自测、攻击同时进食、正常停服和两份配置文件逐字节比对。`checks.log` 汇总补丁、规则索引、语言包、回环用例、核心和配置核对结果。

## 上一版验证（87 项，2026-12-27）

用 `./build.sh` 打包。复制已配置好的 `.verify/` 到临时工作区，在副本内使用新核心和重编的 `LeavesSelfTest.jar`。独立超平坦服仅监听 127.0.0.1。使用 `-Dcarpet.phase1.test=true -Dcarpet.phase2.test=true -Dcarpet.phase3.test=true -Dcarpet.phase4.test=true -Dusetest.attack=true`。等进食测试结束后再连接。回环脚本从含 `.verify/` 的工作区执行，`.verify/world/scripts` 必须对应本次隔离服。未在人工服、真实图形客户端或在线认证环境验证。

| 检查 | 结果 |
|---|---|
| 旧核心复现 | `CarpetTester script` 在 `/script load_app wire_math` 失败，`triple(x)` 的形参读成玩家坐标 `-7.5`。控制台为 `0`，切换优化仍失败。见 `logs/carpet-scarpet-before-*.log` |
| 坐标绑定 | 原样保留 `wire_lib.scl` 的 `triple(x) -> x*3;`。开启、关闭优化都能加载，`up 14` 返回 43。自测另验证 x/y/z 遮蔽、局部赋值、小数、命令间隔离、拒绝常量形参 |
| 只读方块 | `PhaseThreeScriptTest` 在 (7,246,7) 临时放橡木原木、换成石头后，旧快照仍为原木，重新查询为石头。验证状态表、缺失属性、光照、负坐标、越界输入、未加载区块、拒绝 NBT 和写入，最后恢复现场。库函数从下界调用时返回 `the_nether`，跨维度的旧快照不能查询现场光照 |
| 权限与脚本 | `commandScriptACE 0` 下普通玩家能列应用，不能执行脚本或管理应用。覆盖执行上限、语法错误恢复、私有函数、库导入、重载失败回滚、卸载。上游 `sctest.sc` 仅加载并调用 `__config()`，没有测试绘图 |
| 其他批次 | `PhaseTwoExplosionTest`、`PhaseTwoPlayerSpawnTest`、`PhaseFourEnvironmentTest` 两次通过。回环验证假人名称前后缀、生成模式、权限隔离、双向协议、六语菜单、更新与仙人掌、黏性活塞推拉木桶后仍有 17 个钻石 |
| 重启 | 先加载[部署示例](../server/部署说明.md)并累加至 12，设置 `scriptsOptimization false`，按下文准备常驻 PhaseBot 后正常停服。重启追加 `-Dcarpet.test.resume=true`。假人动作恢复，优化开关当前值、保存值均为 false。应用列表为空，手动重载后 `global_n` 为 0。恢复临时设置后，隔离副本的两份 YAML 与开始前逐字节一致 |

回环命令为 `python3 notes/testplugin/batch2wire.py <端口> <测试账号> <模式>`。英语环境中，OP `CarpetTester` 分别运行 `script` 和 `scriptworld`，普通玩家 `CarpetGuest` 运行 `scriptguest`。脚本测试要求无已加载的应用、端口不为 25565，并保留 Lophine 参考目录。另用 `python3 notes/testplugin/check_languages.py` 核对词典。

证据在 `logs/carpet-scarpet-*`。新版两次启动见 `world-server.log` 和 `resume-server.log`，脚本回环见同前缀的 `script-CarpetTester.log`、`scriptworld-CarpetTester.log`、`scriptguest-CarpetGuest.log` 及两份 `resume-script*.log`。构建产物摘要见 `logs/carpet-scarpet-sha256.txt`。

## 人工反馈修正：语言菜单与客户端语言（0258，历史）

- `python3 notes/testplugin/check_languages.py` 检查六份词典的重复键、界面和占位符，核对每种语言的 73 个已接入规则名称和说明；英文说明允许使用同语言上游元数据。没有人工逐句复核所有扩展翻译。菜单和命令字不会依赖外部语言下载。
- 在 `.verify` 的离线回环超平坦服中，初始 `language zh_cn`、`commandPlayer ops`、已开启 Carpet 协议。临时授予 `CarpetTester`、`UpdateTester` OP。`python3 notes/testplugin/batch2wire.py <隔离服端口> CarpetTester languages` 检查六种固定语言、实际生效标记、Tab、分页、规则详情和悬停、`/player` 提示/错误、未知规则和非法语言不落盘、缺词回退、`removeDefault`、保存与恢复。`auto` 发送客户端设置包模拟 `zh_tw`、`de_de`、`fr_ca`，随后按法语关键词搜索。`languagewire` 子过程在另一个连接上校验葡语全量握手、西语/繁中/英语增量、更改全服模式和本地化 `clientCommand` 回执，确认首个连接仍按法语显示。
- 语言回环结束时恢复 `zh_cn`。旧 `menu` 用 `zh_cn`；`playerhelp`、`owner`、`other` 和 `admin` 断言英文回执，运行前用控制台切 `en_us`，结束后恢复原值并撤销临时权限。见 `logs/carpet-i18n-{dictionaries,languages-CarpetTester,menu-CarpetTester,final}.log` 及同前缀权限、协议、更新与活塞测试。未运行真实图形客户端和线上认证。
- 另存为 `auto` 后正常停服并再次启动 `.verify`，控制台显示英文且当前、已保存值仍为 `auto`。第二次连接重测协议；只将配置文件里的 `auto` 改为 `fr_fr`，执行 `/leaves reload` 能收到 `RELOAD language auto -> fr_fr` 且查询详情为法语。最后用命令恢复 `zh_cn`，核对 `general.yml`、`leaves.yml` 与启动前逐字节相同。详见 `logs/carpet-i18n-restart.log` 和 `logs/carpet-i18n-restart-wire.log`。

## 人工反馈修正：`/player` 补全与仙人掌六向旋转

- `CarpetTester playerhelp`：使用默认 `commandPlayer ops`、OP 账号、没有 Carpet 假人时，通过实际补全包检查 `/player ` 包含 `Alex`、`list`、`Steve`，`/player St` 只提示 `Steve`，`/player Steve ` 包含 `spawn` 等动作。执行 `/player` 和空 `/player list` 均有可点击的创建示例，不自动创建。创建后列表只统计真实存在的 Carpet 假人。普通玩家权限回环额外核对了补全不向其他玩家显示自己创建的假人，也不列出 Leaves 假人。
- `PhaseTwoRotationTest`：观察者、普通/黏性活塞、发射器、投掷器和末地烛连续右击一圈，潜行右击六面分别取反。验证两类事件否决和容器实例不变，漏斗只在合法五向中轮换。`UpdateTester updates` 在独立服发送真实使用和潜行包，核对观察者 `北→东→南→西→上→下→北`，潜行再点转南，仙人掌仍在手中。
- 首轮回环的活塞清场确认曾因测试假人 `UseBot001` 在采样结束后仍持续攻击、击杀测试客户端而超时。已让自测插件结束采样后取消这两项动作，复测完整流程。证据见 `logs/carpet-player-cactus-fix-{final,playerhelp-CarpetTester,updates-UpdateTester,pistons-UpdateTester}.log` 和同前缀权限/协议日志。测试服仅回环离线，Minecraft Services 公钥请求失败不属于行为断言；未验证线上认证。

## Phase 2 第一批：假人和世界交互

| 补丁或实现 | 规则 | 复测步骤与预期 | 服务端结果 |
|---|---|---|---|
| `CarpetBotSupplies` | `fakePlayerAutoFish` | 主手渔竿，关闭规则时不自动抛竿，开启后抛竿。模拟鱼咬钩后收竿，再次抛竿 | 通过。实际创建和回收鱼钩，未长测自然鱼获率 |
| `CarpetBotSupplies` | `fakePlayerAutoReplenishmentFormShulkerBox` | 关闭普通补货，仅开此规则。主手 5 个石头，先从散装补 3 个，再从盒内 64 个补至整组，不动异名物品 | 通过。核对堆叠盒只拆一个、剩余 8 个、无空位时不拆，以及工具换新后旧工具回盒 |
| 0238 | `xpNoCooldown` | 设拾取冷却 2，合并球每份 3 经验共 3 份。关闭时未拾取，开启时 9 经验到账、球消失且冷却为 0 | 通过。保留 Paper 拾取及经验修补流程 |
| 0239 | `renewableBlackstone` | 熔岩侧面或上方放蓝冰。下方蓝冰不触发；水、灵魂土玄武岩优先 | 通过开关、相邻方向、配方优先及 `BlockFormEvent` 取消检查 |
| Leaves 共享 | `renewableDeepslate` | 主世界 Y=-10 流动熔岩遇水。关闭得到圆石，开启得到深板岩圆石 | 通过。下流入水沿用 Leaves 现有分支，未单独做流体长测 |
| 0240 + Leaves 共享 | `renewableSponges` | 守卫者雷击转化为远古守卫者，插件收到 `LIGHTNING` 生成原因 | 通过开关与取消生成后保留原体检查，仍会受正常雷击伤害 |
| 0241 | `lightningKillsDropsFix` | 掉落物年龄 8 刻、9 刻分别雷击，仅开启且年龄不大于 8 的受保护 | 通过四组直接雷击对照；不是永久防火 |
| 0242 | `desertShrubs` | 沙漠二阶段树苗，无水时枯萎；水平 4 格边界有水时不枯萎 | 通过开关、边界及 `BlockGrowEvent` 取消检查。发现未加载邻域时不强制加载 |

### `/player` 动作与隔离

- 管理员执行 `/player P2Bot spawn at 4 -60 4 facing 90 0`（超平坦测试世界坐标）。依次测 `look east`、`turn right`、`turn 30 40`、`look at 4 -60 8`；`move forward` + `move left` 可组合，`move right` 仅替换横轴，`move` 清除移动。测 `sprint` 和 `sneak` 互斥、跳跃、骑上矿车与下车。
- `swapHands after 2` 第 3 刻交换一次；`swapHands interval 3` 第 3、6 刻各交换一次。`attack once` 空挥不会重试，瞄准黏液块时转挖掘。`drop offhand` 丢 1 个，`dropStack 0` 仅清空指定槽。测试插件拒绝新动作时旧动作保持。
- `hotbar 4` 后主手映射到索引 3；背包切回 1 时恢复。间隔攻击、持续左键和右键状态与命令联动，Shift 全停。`fakePlayerResident true` 下，开启 `fakePlayerReloadAction` 后重启检查攻击按钮、向左移动和潜行；关掉后重启仅恢复假人。
- 回环验证：`commandPlayer true` 下创建者可以控制，另一名普通玩家看不见也不能操作。指定坐标生成仅限管理权限；OP 也不能用 `/player` 删除 Leaves 假人。**背包开放是独立开关，不是命令所有权校验**。启用后请人工复测空手打开、点击和物品同步。
- 旧配置故意将两条新共享项设为 `true`，原 `leaves.yml` 设为 `false`。首次启动备份与输入逐字节一致，迁移后保留 Leaves 真实值。用 `/carpet` 打开后 `/leaves reload` 仍开启；用 `/leaves config modify.renewable-sponges false` 和 `modify.renewable-deepslate false` 反向修改，Carpet 读取值一致。

## Phase 2 第二批：刷怪、雷击、爆炸、伤害与锁链

下表八条在最终核心的独立服启动、重启时均通过。另将七项布尔值全部改为 `true`，`chainStone` 改为 `stick_to_all`，重载及重启后逐条查询，再恢复原值并核对两个配置文件。

| 补丁 | 规则 | 服务端验证内容 |
|---|---|---|
| 0243 | `huskSpawningInTemples` | 沙漠神殿整个结构包围盒（含部件间隙）改为 1 只尸壳。室内豁免直视天空，但仍需地面；不影响其他实体、刷怪笼和结构外位置 |
| 0244 | `shulkerSpawningInEndCities` | 末地城部件内候选表为每组 4 只潜影贝，部件间隙和外侧沿用原表 |
| 0245 | `piglinsSpawningInBastions` | 堡垒遗迹部件内猪灵蛮兵 1–2、猪灵 2–4、疣猪兽 1–2，权重 5:10:2。开启后蛮兵要求地面。另测原版沼泽小屋表不变 |
| 0246 | `summonNaturalLightning` | 调用召唤命令的实体创建入口，检查和平、关闭生物生成、避雷针、取消雷击、取消马生成，以及提高 Paper 概率后产生成年陷阱马。测试后立即清理、恢复难度与配置 |
| 0247 | `xpFromExplosions` | 无主爆炸破坏幽匿块时从 0 变为 1 经验；玩家 TNT 原有 1 经验不能重复发放。核对掉落物、爆炸取消、经验球取消、方块掉落游戏规则及 `explosionNoBlockDamage` |
| 0248 | `disableDamageImmunity` | 同刻连续两次等额普通伤害，关闭时第二次无效，开启后全额结算。取消伤害和无敌仍有效；开启时不采用 Leaves 窒息冷却预筛选 |
| 0249 | `persistentParrots` | 普通下落保留肩上鹦鹉，潜行、伤害取消或生成被拒时不丢肩上数据。非潜行有效伤害 15 必定分别尝试释放双肩。Paper 原有移动设置仍有效 |
| 0250 | `chainStone` | 检查活塞实际推块列表：`false` 不粘，`true` 验证轴线、末地烛和支撑面，`stick_to_all` 放宽轴线两端邻块限制。仍受 `pushLimit` 约束；黏液块与蜂蜜块互斥保留 |

## Phase 2 第三批：方块更新、旋转和实体优化

| 补丁 | 规则 | 已通过的服务端检查 |
|---|---|---|
| 0251 | `fillUpdates` | `/execute run setblock`、`/fill`、`/clone ... replace move`、结构方块载入红石块并检查相邻灯；栅栏形状、显式 `strict`、普通世界写入不泄漏。两种 `destroy` 模式破坏木桶，3 个钻石全部掉落，上方火把按开关更新 |
| 0252 | `interactionUpdates` | 两个更新开关取相反值。正常玩家包验证放置事件取消及回滚、放置红石块、创造破坏、水桶放水及流体计划刻。生存模式开始/停止挖掘后单独推进挖掘计时，`tick()` 完成破坏，核对火把和木桶中 3 个钻石；嵌套与异常退出不残留抑制状态 |
| 0253 | `flippinCactus` | 主手翻转原木、台阶、楼梯、铁轨、活塞、漏斗与侦测器，检查观察方没有收到形状更新。测试副手反向放置、`placementRotationFix`、剪刀扳手、潜行、建造权限、冷却、事件否决和事件内替换目标 |
| 0254 | `rotatorBlock` | 发射器各轴、漏斗、伸出的活塞、供电与被阻挡的活塞；投掷器不受影响。检查仙人掌不扣、发射前和发射事件否决、交替替换物品不会无限递归，以及双扇门、双箱和活塞头保护。床和移动活塞按代码排除，未单独做运行时断言 |
| 0255 | `mergeTNT` | 比较已 tick 与未 tick 实体，核对位置、引信、来源、数据、落地、三合一、容量 128 和非法计数。关闭规则后做二进制 NBT 往返并按原次数爆炸。检查一次整组引爆否决、逐次爆炸取消、威力修改、游戏规则、Paper 高度及每刻上限 |
| 0256 | `lagFreeSpawning` | 和平超平坦世界的真实自然生成入口，观察同轮失败重试的实体 ID、开关往返、不同类型/世界隔离、已公开实体不复用、预事件中止和生成取消后的重建。比对空气、石块、台阶、栅栏、宽碰撞箱及船，检查排除距离和成功限额 |

- `logs/carpet-phase2-batch3-final.log`、`logs/carpet-phase2-batch3-final-resume.log` 为最终两次启动。六条新规则全部切到非默认值后重启，逐条核对当前值和保存值；`PhaseBot` 的攻击、左移、潜行和按钮均恢复。两次旧版进食测试均为 `64→63`。已移除临时假人、OP 和白名单项；隔离服两份配置与本批开始前逐字节一致。
- 回环脚本 `python3 notes/testplugin/batch2wire.py <隔离服端口> UpdateTester updates` 仅用于同一空白超平坦服、默认规则和专用临时 OP 账号。要求第九个快捷栏槽为空、`(8,139,8)` / `(8,140,8)` / `(9,140,8)` 为空气。实际发送使用方块和挖掘包，验证关更新时灯灭、开更新时亮，主手仙人掌将原木翻到 X 轴且不消耗。脚本恢复测试方块、模式、手持槽物品和两条规则；测试后撤销 OP。证据 `logs/carpet-phase2-batch3-updates-UpdateTester.log`，另有同前缀菜单、协议和三种假人权限日志。
- 这些测试不等同于真实图形客户端的视觉验收、所有插件组合、线上鉴权、长时间刷怪产率或大规模 TNT 压测。测试服使用离线回环，外部版本信息不可用。

## Phase 2 第四批：0257 `movableBlockEntities`

默认 `false`。启用后按原生推拉反应、世界边界和 `pushLimit` 判定，砂轮例外。未开放命令方块、基岩、末影箱、附魔台、传送门、刷怪笼、试炼刷怪笼、宝库、幽匿感测体和移动中的活塞。潜影盒沿用原版弹出。已打开的容器不推移，关界面后需重新给信号。不要在移动未结束时换回旧版服务端。

| 验证位置 | 已通过的服务端检查 |
|---|---|
| `PhaseTwoPistonTest` | 开关对照、黏性拉回、两只木桶与普通方块混合、推动上限 3/4、槽位、名称、PDC、燃烧时间和熔炼进度。伸出/回缩事件否决，插件改库存、替换同类或异类源、占用目标、关规则，及 `BlockBreakBlockEvent` 二次替换。改基岩硬度不允许推动基岩。 |
| `PhaseTwoPistonReloadTest` | 14 组漏斗场景：朝向、冷却、两组物品和自定义组件，半程 NBT 二进制往返、移动中关规则、反复 `finalTick()`、普通破坏和覆盖只掉一份内容、严格替换不掉落，包含 Leaves 旧移除分支。 |
| `PhaseTwoChestTest` | 普通双箱和陷阱双箱，轴向/侧向、两种落地顺序、另一半受阻、错配和缺半、每半计入上限、旁边石块不跟随，玩家打开和关闭菜单、Paper 活塞复制选项两种状态。存档有载荷，客户端更新标签没有库存。 |
| `UpdateTester pistons` | 空白超平坦隔离服、专用临时 OP、默认规则、`(6..9,155,8)` 为空且无附近掉落物。脚本实际放红石块触发黏性活塞：关规则不伸出，开规则推出、断电拉回，槽 8 保留 17 个钻石，检查无掉落并还原场地。 |

**真实停服存读**：在独立服已常加载的出生区块，`/carpet movableBlockEntities true`，`/tick freeze`。在 `(7,215,8)` 放朝东活塞、`(8,215,8)` 放木桶，`container.13` 放入 23 个钻石，`(6,215,8)` 放红石块。分两次运行 `/tick step 1t`。用 `/data get block 9 215 8` 检查 `progress: 0.5f`、`carriedTileEntityCM.Items`，执行 `/save-all flush` 并正常停服。重启、`/tick unfreeze` 后检查活塞头、目标木桶、唯一物品槽和附近掉落物：槽 13 恰好 23 个钻石，无掉落，规则当前及保存值均为 `true`。日志标记 `B4-HALFWAY-CARGO`、`B4-RESTART-CARGO-OK`、`B4-SPACE-RESTORED`。

**证据**：`logs/carpet-phase2-batch4-{patches,build,final,final-resume}.log`、`logs/carpet-phase2-batch4-pistons-UpdateTester.log`、同前缀菜单、协议、假人权限、更新旋转回环和 `sha256.txt`。两次启动均通过前三批回归和进食测试；常驻 `PhaseBot` 的移动、潜行、攻击及按钮恢复。撤销临时 OP 和白名单、移除假人，独立服两份规则配置逐字节还原。未在人工服运行测试；未验证在线鉴权、所有插件组合、跨区块卸载竞态或异常断电。

### Phase 2 复现与证据

- **仅在可丢弃的独立超平坦世界运行**，出生点 `(0,-60,0)`，和平难度、开测时无真人在线、白名单、回环监听、无人自动暂停关闭。`notes/testplugin/LeavesSelfTest.jar` 配合 `-Dcarpet.phase1.test=true -Dcarpet.phase2.test=true -Dusetest.attack=true`。测试会操作方块、生物、临时群系与规则；不放进 `run`。`PhaseTwoSpawnTest` 用内存区块和合成结构起点调用真实的刷怪表、边界及生成判定，不能代替天然遗迹刷怪周期和农场产量实测。
- 重启对照：开启常驻与动作恢复，关闭假人背包，创建 `PhaseBot` 并下发 `attack interval 12`、`move left`、`sneak`，正常停服，重启附加 `-Dcarpet.test.resume=true`。清掉 `PhaseBot`，关闭动作恢复，以 `IdleBot` 重做后仅附加 `-Dcarpet.test.idle=true`。完成后移除测试假人，恢复常驻配置。
- 回环脚本 `notes/testplugin/batch2wire.py` 用法见下文。`menu` 比对完整规则索引、每页与悬停文案；`protocol` 从握手包核对 24 个 `fakePlayer*` 名称，对 `fakePlayerAutoFish` 进行两种通道的受权/拒绝测试；暂开 `commandPlayer true` 后依次用 `CarpetGuest owner`、`CarpetOther other`、`CarpetTester admin` 验证归属。测试结束撤销白名单和 OP，恢复原值。回环握手含 494 项有效规则和 PCA，不代表每个客户端模组都会显示全部规则。
- 证据：`logs/carpet-phase2-*`、`logs/carpet-phase2-batch2-*`。第一批首次进食测试出现 `64→63→64`，重复开服后旧食物被拾取，末次采样误判；现已禁止这只测试假人捡物，重启复测为 `64→63`。第一批恢复日志中 Paper 版本查询超时；第二批中 Minecraft Services 公钥和服务发现请求出现超时及握手失败。测试服仅监听本机，回环验证为离线模式，不包含在线认证。

## Phase 1 第二批：命令、列表和游戏行为

| 补丁 | 规则 | 复测步骤与预期 | 服务端结果 |
|---|---|---|---|
| 0224 | `commandProfile` | 普通玩家默认可执行 `/profile`（100 tick）、`/profile health 20`、`/profile entities 20`。范围 20–24000；同时只接受一个窗口。设 `ops` 后普通玩家不可用 | 通过。检查完整 tick 窗口、三个世界的分段耗时、实体及漏斗计数/耗时、并发拒绝和普通玩家权限 |
| 0225 | `simpleInGameCalculator` | 开启后在普通聊天输入 `=1+2*3` 得 7、`=sqrt(81)+0.25` 得 9.25、`=2^3^2` 得 512；除零、非有限结果只回错误。关闭后走普通聊天 | 通过。回环客户端收到系统消息，正常聊天仍有效 |
| 0226 + Paper 0201 | `allowListingFakePlayers` | 创建一名 Carpet 和两名 Leaves 假人，等状态缓存刷新后查询多人游戏列表。开启只统计 Carpet 假人；`pingPlayerListLimit 0` 隐藏抽样名但保留人数；关闭时假人不计入 | 通过。开关、抽样限制、重启恢复的 `PhaseBot` 都由网络状态包核对 |
| 0227 | `setBedrockHardness` | `-1` 使用默认，`3.5` 改服务端硬度，`-2` 被拒，石头不变 | 通过服务端硬度检查。原版客户端能否完成挖掘受客户端预测影响，未移植 AMS 硬度同步 |
| 0228 | `pickaxeMinedBedrock` | 开启后钻石镐对基岩使用石头的挖掘速度，铲子不变，关闭恢复；不单独解除不可破坏硬度 | 通过工具速度检查 |
| 0229 | `hardcodeTNTangle` | `-1` 随机、`0` 朝负 Z、`1.5707963267948966` 朝负 X；按上游校验为弧度 `[0, 2π)`，`7` 拒绝 | 通过初始速度向量检查，修正旧中文提示中的角度单位 |
| 0230 | `tntPrimerMomentumRemoved` | 开启时水平速度为 0，优先于固定角度；竖直速度维持原版，关闭恢复 | 通过三种角度下的双向检查 |
| 0231 | `moreBlueSkulls` | 凋灵主头瞄准发射蓝色凋灵之首概率从 0.1% 改为 10% | 通过。给测试凋灵单独设置相同的中间概率随机数，在发射事件检查两次弹种并取消生成 |
| 0232 | `thickFungusGrowth` | 骨粉催生的下界菌类：`false` 单柄，`random` 有 6% 为粗柄，`all` 全为粗柄。自然生成保留原判定 | 通过。用两组种子在实际世界放置菌类，检查基部相邻菌柄；另测重载与重启保留值 |
| 0233 | `disableBlazeFire` | 开启时生物发射的小火球不在方块上点火，关闭恢复。不禁止实体着火 | 通过小火球命中检查 |
| 0234 | `disableGhastFire` | 在不可燃地面上单独比较大型火球爆炸点火开关 | 通过。与禁止大火球破坏方块同时使用，点火仍可单独控制 |
| 0235 | `noGhastBlockBreaking` | 大型火球命中玻璃，开启保留玻璃，关闭按原版破坏 | 通过，另测取消 `ExplosionPrimeEvent` 时不破坏方块 |
| 0236 | `noCreeperBlockBreaking` | 苦力怕在玻璃处爆炸，开启保护、关闭恢复 | 通过。只切换方块交互模式，不取消实体伤害流程 |
| 0237 | `explosionNoBlockDamage` | 用无实体来源的爆炸检查玻璃保护开关。规则返回可修改的空候选列表，保留 Bukkit 爆炸事件和插件对列表的修改能力 | 通过开关检查；不含爆炸优化、射线算法修改和掉落重写 |

### 第二批复现与证据

- `logs/carpet-phase1-batch2-{patches,build,first,resume}.log`：补丁应用、构建、第一次启动及重启。自测插件第二批在 `PhaseOneBatchTwoTest.java`，和第一批共用 `-Dcarpet.phase1.test=true`，会在独立世界高空实际放置方块、生成菌类和引爆测试实体。**不要在正式世界加载**。重启测试准备步骤见文末。
- `notes/testplugin/batch2wire.py`：根目录执行 `python3 notes/testplugin/batch2wire.py <本地端口> <测试名> <模式>`。仅连接 `127.0.0.1` 的 26.3 隔离服。`menu` 需中文菜单和 OP；`profile`、`denied` 分别用普通玩家和 `commandProfile true`、`ops`；`calculator`、`chat` 分别要求计算器打开、关闭。实际记录见同前缀的菜单、权限、聊天及 `wire-*` 日志。
- `logs/carpet-phase1-batch2-ping-*.log` 保存各状态响应；`logs/carpet-phase1-batch2-sha256.txt` 对应两个构建产物和 `run/server.jar`。验证后撤销临时 OP 和白名单条目，独立服配置恢复测试前原值并正常停服。未操作人工测试服的配置和世界。

## Phase 1 第一批：命令、服务器列表和视距

| 补丁 | 规则 | 复测步骤与预期 | 服务端结果 |
|---|---|---|---|
| 0200 | `commandDistance` | `true` 时普通玩家运行 `/distance from 0 0 0 to 3 4 0`，球面、水平和曼哈顿距离分别为 5、3、7。`false` 隐藏命令 | 通过 |
| 0201 | `commandInfo` | `/info block ~ ~ ~ grep Hardness` 输出硬度。未加载位置拒绝查询。`false` 关闭命令 | 通过 |
| 0202 | `commandTick` | `/tick` 直接查询。`false` 时 `/tick query` 被拒，`ops` 恢复 Paper 默认管理权限 | 通过 |
| 0203 | `perfPermissionLevel` | 2 级且无额外授权的命令源，在规则为 `2` 时能用 `/perf`，`4` 时不能。保留 `minecraft.command.perf` | 通过 |
| 0204 | `forceloadLimit` | 设 `1`，`/forceload add 0 0 16 0` 拒绝 2 个区块，报错上限为 1 | 通过 |
| 0205 | `superSecretSetting` | 调试日志关闭时，启用后命令内部异常悬停中可见最多 3 帧调用信息。普通语法错误不走这一分支 | 通过，两种开关下对比失败消息的悬停组件 |
| 0206 | `customMOTD` | 改为 `Phase1Test`，刷新服务器列表，再改回 `_` 恢复原 MOTD | 已检查真实状态包 |
| 0207 | `pingPlayerListLimit` | 一位玩家在线时设 `0`，等待服务器刷新缓存，人数为 1，样本为空。`12` 沿用 Spigot 的 sample-count | 已检查真实状态包 |
| 0208 | `viewDistance` | 设 `5`，重启检查实际世界视距，设 `0` 恢复各世界配置 | 通过 Paper API 检查 |
| 0209 | `simulationDistance` | 设 `4`，重启检查实际模拟距离，设 `0` 恢复各世界配置 | 通过 Paper API 检查 |

`/info block` 的普通玩家 `grep` 按字面过滤，2 级以上支持正则。只查已加载位置，未引入上游的随机寻路模拟。视距两项 `0` 和 `1` 均回退至各世界的 Spigot 设置。单个玩家的距离覆盖仍由 Paper 管理。

## 方块和实体

| 补丁 | 规则 | 复测步骤与预期 | 服务端结果 |
|---|---|---|---|
| 0210 | `placementRotationFix` | 测试假人头部朝西、身体朝南，开关前后放置方向从西变南 | 通过 |
| 0211 | `missingTools` | 用钻石镐挖玻璃，打开后服务端计算的破坏速度提高 | 通过 |
| 0212 | `pushLimit` | 正前方 13 块石头，`12` 不可推，`13` 可推，`1` 不可推 | 通过真实活塞解析器 |
| 0213 | `railPowerLimit` | 邻接一段带电动力铁轨，`1` 不传播，`2` 传播 | 通过，先在铁轨下放红石块支撑 |
| 0214 | `quasiConnectivity` | 电源在上方两格的侧面，`0`、`1` 不响应，`2` 响应。分别测活塞和发射器，投掷器复用发射器路径 | 通过，两种信号判定均已测 |
| 0215 | `sculkSensorRange` | 普通感测体设为 `22` 返回 22，改回 `8` 后恢复 Paper 的单体覆盖。校频感测体保留自己的范围 | 通过监听器半径检查 |
| 0216 | `liquidDamageDisabled` | 水流经过火把，开启后禁止冲掉，关闭后恢复 | 通过流体判定检查 |
| 0217 | `tntDoNotUpdate` | 在已供电位置放置 TNT。开启时不触发放置点燃，关闭时遵循 Leaves 开关。后续邻居更新仍生效 | 通过 |
| 0218 | `structureBlockLimit` | 原版数据包偏移和尺寸分别按 48、64 限幅，Carpet 扩展包测试 200。原版界面的输入上限仍受客户端限制 | 通过两类包解码 |
| 0219 | `structureBlockIgnored` | 设 `minecraft:stone`，结构保存时额外忽略石头，保留原忽略列表和结构空位 | 通过合并列表检查 |
| 0220 | `creativeFlySpeed` | 空中飞行，倍率从 `1` 改 `2`，服务端相对移动速度翻倍 | 通过 |
| 0221 | `creativeFlyDrag` | 阻力 `0.5` 时无输入的水平速度从 0.2 衰减到 0.1 | 通过 |
| 0222 | `maxEntityCollisions` | 同一位置放多个可碰撞实体，比较 `1` 与 `2`。`0` 沿用 Paper 原上限，挤压伤害逻辑保留 | 通过，3 只重叠的猪，分别确认上限 1 和 2 的实际碰撞计数 |

## 并行假人

`/player` 和 `/bot` 使用同一套 Leaves 实体与动作执行器，区分创建来源、列表、可操作目标、背包开关和常驻档。名称校验、重名检查、禁用名称和在线总量上限沿用 Leaves。`/bot list` 只显示 Leaves 假人。`/player list` 只显示当前命令源可管理的 Carpet 假人。两种假人不能同时占用同一个名字。

| 规则 | 复测步骤与预期 | 服务端结果 |
|---|---|---|
| `commandPlayer` | 默认 `ops`。`/player PhaseBot spawn`，`/player PhaseBot attack interval 12`，`/player PhaseBot use continuous`，`/player PhaseBot mine interval 3`，`/player PhaseBot stop`，`/player PhaseBot kill`。设 `false` 时 `/bot` 可用。关闭 Leaves 假人后 `/player` 可用 | 通过。临时设 `true` 后普通玩家能管理自己创建的假人，另一普通玩家被拒绝 |
| `openFakePlayerInventory` | 两边分别设为相反值，检查空手右击及 `/leaves reload` 后的值。旧 Phase 0 自动生成配置首次沿用 Leaves 值，全新配置默认 `false` | 双向写入隔离、背包判定及原按钮自测通过，实际双人右击待人工复核 |
| `fakePlayerResident` | 只开 Carpet 常驻，创建两种假人并正常停服。重启后只恢复 Carpet 假人 | 通过。使用世界目录中的 `carpet_fakeplayer.dat` 和 `carpet_fakeplayerdata/` |
| `fakePlayerReloadAction` | 与 Carpet 常驻一起开启，重启后检查此前下发的攻击动作 | 通过恢复后的动作列表检查 |
| `fakePlayerAutoReplenishment` | 主手 2 个石头，背包 40 个；切换开关并触发手持物检查。只影响 Carpet 假人 | 通过 |
| `fakePlayerAutoReplaceTool` | 主手铁镐剩 4 耐久，背包另有新铁镐，切换开关并触发手持物检查 | 通过 |

未接入完整 `/player` 动作包、真人控制、`shadow`、`respawn`、跨维度/模式生成、`perTick` 及其他扩展假人规则。本阶段尚未移植 Scarpet、Folia 调度、爆炸优化和掉落管线。其余规则以 [规则索引](Carpet规则索引.md) 及菜单中的提示为准。

## Phase 1 第一批复现与证据

- 构建入口 `./build.sh patches`、`./build.sh`。对应日志 `logs/carpet-phase1-bots-patches.log`、`logs/carpet-phase1-final-build.log`。
- 只在独立测试世界加载 `notes/testplugin/LeavesSelfTest.jar` 并加 JVM 参数 `-Dcarpet.phase1.test=true`。插件会临时放置和清理方块、创建测试假人。重启专项测试另加 `-Dcarpet.test.resume=true`，预先保存名为 `PhaseBot` 的 Carpet 假人、攻击动作并关闭其背包开关。
- `logs/carpet-phase1-first.log` 保留初次测试中悬空铁轨断言失败的记录。修正测试布置后的复测和重启证据见 `logs/carpet-phase1-resume.log`。该次 Paper 版本查询网络超时，服务端已正常进入运行状态。
- 回环协议、聊天菜单、权限隔离与服务器列表测试见 `logs/carpet-phase1-*.log`。未代替真人图形客户端验收。
- 最终版复测见 `logs/carpet-phase1-final-resume.log` 和 `logs/carpet-phase1-final-errors.log`。碰撞测试需要实体正在运行的区块，测试插件会临时强制加载出生区块，并在测试后还原。异常专项使用 `-Dcarpet.test.errors=true`，仅在本地临时命令树触发两次 `/selftest_expected_error`，对应日志中的两条异常为预期输入。`[PHASE1] PASS` 记录了关闭及开启调试信息时的悬停差异。
