# Carpet 移植方案（Lophine → RedVein 26.3）

## RedVein 26.3 R1

本版继承 RSC-Leaves 的移植进度。运行代码 `b2a3c87`，主配置 `redvein.yml`。首次启动会改名迁移单份 `leaves.yml` 或 `Leaves.yml`。下方保留历史版本名、配置路径及当时的测试数据。

[本版验收](../logs/redvein-26.3-checks.log) · [迁移步骤](../server/部署说明.md#从-rsc-leaves-升级) · [复测命令](../交接文档.md#复测整包)

## 2026-12-30 验收进度

当前核心 `60321df` 位于 `main`。两个同批分发包已通过[整包验收](carpet-验证清单.md)，启动与回退方法见[交接文档](../交接文档.md)。正式服保持原状。

- 参考 [Lophine 26.3 的 `066b3d2`](https://github.com/LophineLabs/Lophine/tree/066b3d2e7b519005a7b04331ad2cfde545412202)。上游 API `0015`、Paper `0025`、Minecraft `0131–0134` 和 `0158` 的路径见[对照基线](RSC-Carpet.md#对照基线)。
- Leaves 沿用自己的补丁序列。Minecraft `0620–0631` 与 Paper `0237–0240` 覆盖假人交互、双线刷线、活塞、死亡掉落、感测体、日志和空服调度。保留 `CarpetServerProtocol` 和 `leaves-carpet-support`，运行时无需上游仓库。
- [规则索引](Carpet规则索引.md)列出 494 项有效配置。默认隐藏 12 项 Org 规则。完整 Scarpet 和受限模式都保留。下方规划中的工期和阶段性统计只用于追溯。

## 历史调研与分阶段记录

> 以下保留 `carpet-156` 及此前的规划和验证记录，供追溯当时的设计选择。

> 编写日期：2026-12-26
> Lophine 调研基线：`LophineLabs/Lophine` 分支 `ver/26.3`，commit `be99dfe`（本地克隆于 `./lophine-src`，26 MB）
> Leaves 基线：`dev/26.3` @ `61984ac`，构建产物 `server/leaves-26.3.jar`
> 补丁和文件数按本地基线统计，风险分档数量和工期为调研估算。

---

## 156 项基线进度（2026-12-29）

`/carpet list implemented` 有 **156 项**（149 项独立、7 项共享，20 页）。另有 338 项仅存储同步、1 项占位。下方各阶段保留当时的数字和原始规划。当前行为以[规则索引](Carpet规则索引.md)、[部署说明](../server/部署说明.md)和[验证清单](carpet-验证清单.md)为准。

- Phase 2 第五批接入 `optimizedTNT`、`tntRandomRange`（0259）和 `fakePlayerDefaultSurvivalMode`、`fakePlayerNamePrefix`、`fakePlayerNameSuffix`。管理员可按维度和模式生成 Carpet 假人。普通玩家仍受当前位置和生存模式限制。
- Phase 4 先接入 5 条 TIS 规则（0260–0264），涉及耕地与海龟蛋踩踏、雪层融化、亡灵日晒和凋零玫瑰支撑判定。
- Phase 3 第一批通过 0265 注册 `/script`，接入 `commandScript`、`commandScriptACE`、`scriptsOptimization` 和 `scriptsDebugging`。本地脚本在主线程同步执行，应用仅手动加载。执行和管理仍限可信管理员或本机控制台。

### 新增的 19 条规则（0281–0284）

- `0281` 在标准商人入口和交易次数递增处分别处理 `villagerInfiniteTrade`、`infiniteTrades`。前者先清零并冻结，后者仅在应增加次数时清零。保留 Paper 交易事件及 Leaves 虚空交易设置。`quickVillagerLevelUp` 先升级，`easyRefreshTrades` 再判定新手、经验及主手绿宝石块。首次懒加载避免重复生成，无交易集的插件村民保留原交易。
- `0282` 处理蝙蝠自然生成、苦力怕选目标及高压苦力怕的多头颅掉落、领头僵尸初始生命值和凋灵蓝色头颅。`blueSkullController never` 优先于 `moreBlueSkulls`，同时关闭副头闲置射击。保留死亡取消和生物掉落开关。
- `0283` 在珊瑚存活检查中覆盖已排定的死亡刻，堆肥默认一层并让插件最终决定。营火只修改放置初态，龙蛋左右键共用传送检查，滴水石锥只让玩家回到普通摔伤计算。
- `0284` 在 `ServerExplosion` 和 `ItemEntity` 分开处理实体影响、水中保护、玩家风弹和物品防爆。`itemAntiExplosion` 只拦截爆炸类伤害，`no_blast_wave` 还忽略冲击。`itemEntitySkipMovementDisabled` 取消低速落地物品跳过移动的优化。
- 19 个键沿用已有校验和持久化格式。完整规则、默认值和组合优先级见[部署说明](../server/部署说明.md)。

### Phase 3 第六批的只读方块遍历

`BlockIterators` 增加 `neighbours`、`rect`、`diamond`、`scan` 和 `volume`。矩形按 X、Z、Y 从快到慢遍历，扫描与对角取样按 Z、X、Y 遍历。迭代器只保留范围、进度和维度键，读取时检查当前维度及区块加载状态，每格计入执行预算。`scan` 和 `volume` 支持 `break`、`continue`，嵌套或抛错后恢复 `_`、`_x`、`_y`、`_z`。不写世界，不自动加载区块或应用。

### Paper 启动版本检查

Paper 补丁 `0202` 把 `GlobalConfiguration.UpdateChecker.enabled` 的默认值改为 `false`。保留已有显式配置、原 JVM 参数和手动 `/version`。这项调整不计入 Carpet 规则数量。

### 137 项版新增的 17 条规则（0276–0280）

- `0276` 在水桶放置事件之后处理水蒸发，按玩家身份及创造模式决定是否放行。普通床和重生锚分别按当前位置的环境属性判断。保留稻草床逻辑，避免将普通床的爆炸保护扩展到其他床。
- `0277` 调整经验球搜索距离和加速度。默认半径 8 沿用原公式，0 关闭追踪，非默认半径下避免脚底和视线高度差导致的异常加速。熔炉经验开关保留事件。背包经验修补使用有限槽位列表，每件最多尝试一次，接受插件取消、改量和换物。
- `0278` 按上游规则说明将导弹免疫和禁漂浮限制在玩家。珍珠免伤只影响传送后的伤害。强制末影螨只覆盖随机判断。钓鱼只改变开放水域判定。
- `0279` 复用箱子的 `ignoreObstructions` 参数，末影箱和潜影盒只放宽对应的遮挡判断。保留容器锁及插件打开事件。创造破坏时仅拦截非空潜影盒的额外物品掉落，避免二次破坏。
- `0280` 发射器和向世界投放的投掷器使用副本，后者转入容器仍消耗物品。与 Lophine 在传输入口直接返回的写法有一处差异。这里按 `hopperSuctionDisabled` 的说明只停方块漏斗吸入，保留输出，亦覆盖掉落物碰撞和 Leaves 无限速计数器。
- 已有的 `forceOpenContainer` 枚举和 `xpTrackingDistance` 范围校验继续使用。配置结构无变化，原先保存的非默认值升级后会生效。详见[部署说明](../server/部署说明.md)。

### Phase 3 第五批的只读环境查询

`EnvironmentAccess` 接入 `weather`、`top`、`inhabited_time`、`biome`、`loaded_status`、`loaded_ep`、`block_list` 和 `block_tags`。原有三个时钟函数移到同一模块。生物群系沿用原版缩放与采样算法，目标和取样区块均须已加载。允许从注册表列举或按名字查询，不做多噪声参数反查。禁止写天气、时间和生物群系。这些函数不计入规则数量。

### 120 项版新增的 20 条规则（0270–0275）

- `0270` 在中继器两处调度处理减半延迟。侦测器只拦截新检测。红石粉、中继器、比较器的下方形状更新与已有 Leaves 设置取并集。
- `0271` 在 TNT 实体初始化时读取威力和引信，在放置、邻居更新两处处理红石点燃。依据实体存档和合并上限，威力限制为 -1 或 0 至 128。
- `0272` 接入世界底部偏移、伤害量、按游戏模式免疫。默认偏移和伤害量沿用 Paper 世界配置。校验拒绝溢出伤害和末尾空模式。
- `0273` 分别控制服务端冷却判定、创造模式写入和烟花成功发射后的 5 刻冷却，包含 Leaves 代理飞行路径。`0274` 接入进食和蛋糕回收，在共享的 `CakeBlock.eat` 入口先做拦截，避免返回失败时蛋糕已经被吃。回收走玩家成功破坏并允许掉落的分支。
- `0275` 接入成年生物繁殖冷却、猪灵交易计时和海龟蛋孵化。保留 Paper 生长及孵化取消语义。字段与命令示例见[部署说明](../server/部署说明.md)。

### Phase 3 第四批的记分板查询

`ScoreboardAccess` 在每次调用时访问主记分板和自定义 Boss 栏。`scoreboard` 使用只读成绩接口，`scoreboard_property` 可查计分项属性，`team_list` 与 `team_property` 可查成员和队伍设置，`bossbar` 可列出 ID 或查属性。只返回数值、纯文本、布尔值、列表和已有的实体引用。拒绝写入，包括上游单参数创建 Boss 栏的用法。仍未开启脚本自动加载或世界写入。这 5 个接口不计入规则数。

### Phase 3 第二批（不新增规则）

- 参考 Lophine `CarpetExpression.scriptRunCommand`，给 `LeavesScriptHost.context()` 的三个坐标值分别绑定变量名。保留 Leaves 原有小数坐标。函数签名解析仍拒绝常量，函数参数按调用值绑定，命令之间不共享坐标赋值。
- 参考 `api/WorldAccess`、`api/Auxiliary` 和 `value/BlockValue`，接入 22 个函数，涵盖维度、视距、坐标、区块加载状态、方块属性与光照。使用命令执行期间的 `ScopedValue` 查找当前维度，避免应用函数捕获加载者。所有现场读取先检查区块是否已加载。
- `block` 保存不可变的方块状态与可选的维度、坐标，不保留世界或方块实体。允许用字符串解析方块状态。现场光照查询要求快照有位置且维度匹配。方块状态字符串不接受 NBT，方块快照不读取方块实体数据，不提供世界写入。脚本 API 的数量与已接入规则数分别统计。

### Phase 3 第三批的实体与库存只读接口

- 新增 12 个函数。`player`、`entity_id`、`entity_area`、`query` 配合 `p`、`~`、`pos(entity)` 使用。`EntityValue` 只保存 UUID 和可选维度，查询时再解析，不把玩家或世界对象长期留在应用中。区域查询限制范围和结果数。
- `stack_limit`、`item_list`、`item_tags`、`crafting_remaining_item` 使用当前注册表。`inventory_size`、`inventory_has_items`、`inventory_get`、`inventory_find` 复用方块参数和已加载区块检查。手持物、掉落物和库存共用物品三元组和只读 NBT 路径查询。
- 只访问已存在的容器。双箱须有匹配的另一半，任一侧有待生成战利品时都返回 `null`。不提供库存写入、实体修改、事件回调或定时任务。未激活 `scriptsAutoload` 和 `scriptsAppStore`。

### 新增 13 项行为（0266–0269）

- 0266 复用 Leaves 植物计划刻分支，接入 5 个单项和 1 个总开关。沿用存活检查、原版生长条件和 Bukkit 生长事件，避免重叠触发。
- 0267 将 5 项末影人规则分别放在拾取目标、方块筛选、随机传送、注视判定前和 Paper 事件后。保留定向传送与受击反击。
- 0268 接入 `silverFishDropGravel`，适配 Paper 生成取消语义。只有 `addFreshEntity` 成功才走 `popResource`。0269 在 `Biome.shouldFreeze` 的三参数实现接入 `disableWaterFreezes`，覆盖两个重载。
- 13 个值均已存在于 `carpet/general.yml`，沿用旧值与热改同步，不新增配置键。规则范围和示例见[部署说明](../server/部署说明.md)。

## Phase 2 前四批（历史，2026-12-27）

已做四批 B2/B3 行为，**阶段仍在进行**。`/carpet list implemented` 从 50 项增至 **73 项**（66 项独立、7 项共享，10 页）。494 条有效规则中仍有 421 条只存储和同步；另外有 `removed` 占位。菜单分类、协议条目和完成度不是同一指标。

### 人工反馈修正：Carpet 多语言（不新增规则）

- 固定语言仍由 `carpet/general.yml` 的 `carpet.language` 决定，默认 `en_us`，不覆盖旧服已保存的 `zh_cn`。增加 `auto` 选项，按每条命令的发送者解析语言。六套资源位于 `assets/carpet/lang/`。菜单、搜索、悬停、规则详情、常见输入错误、`/player` 创建和管理提示共用该词典。缺词回退英文和英文规则元数据，命令字、规则标识符、参数值和文件路径保持原样。扩展规则不是每种语言都有完整译文。
- `0258` 在已接受的客户端设置包改变语言后通知 `CarpetServerProtocol`，仅在 `auto` 且对方已握手时向该玩家补发一条 `language`。全量握手和规则变更也只下发六个合法语言代码之一，避免让上游客户端解析本地专用的 `auto` 值。玩家切换客户端语言不会改写全服的 `auto` 选项；不改变协议默认开关，也不要求安装客户端模组。

### 人工反馈修正：命令补全和仙人掌扳手（不新增规则）

- `/player` 的原有目标列表只包含能管理的在线假人，因此空服只有 `list`。按上游补上 `Steve`、`Alex` 两个可用示例名，不混入真人、Leaves 假人或别人的假人。直接执行 `/player` 或查询空列表会提示可点击的创建示例，默认权限仍是 `ops`。
- `0253` 对六向方块的主手操作按反馈偏离上游：普通右击按北、东、南、西、上、下轮换，潜行右击恢复原有的 180° 翻面。漏斗在水平四向和下方之间循环。保留 Bukkit 事件否决、冷却、主副手和多方块结构保护。副手反向放置和 `0254` 发射器自动旋转不变。

### 第一批：并行假人和基础世界行为（+8）

- `/player` 复用 Leaves 动作执行器，不另起一套 tick。控制范围和常驻档按创建来源隔离。支持指定位置和朝向生成（管理权限）、持续/延迟/间隔动作、双轴移动、转向、潜行、疾跑、跳跃、快捷栏、交换、丢弃、上下载具和唤醒。命令、背包按钮和重启恢复读取同一组动作。`attack` 无实体目标时尝试挖掘，`mine` 只挖掘。保留 `/bot` 独立的背包开关、动作和权限语义。
- `CarpetBotSupplies` 仅供 Carpet 来源假人使用。接入 `fakePlayerAutoFish` 和 `fakePlayerAutoReplenishmentFormShulkerBox`（保留上游拼写），无需引入 ORG 菜单和 Folia 任务系统。
- `0238–0242`：经验拾取、黑石、远古守卫者、雷击掉落物保护、沙漠枯树。`renewableDeepslate` 直接复用已有的两处熔岩逻辑，`renewableSponges` 复用已有转化并补齐 Bukkit 生成原因和取消处理。两个共享值以 `leaves.yml` 为准，升级时备份含旧占位的 `carpet/general.yml` 后移除重复键；当前独立配置 487 项。

### 第二批：结构刷怪、伤害和活塞（+8）

- `0243–0245`：沙漠神殿尸壳、末地城潜影贝、堡垒遗迹猪灵系列，按结构范围或部件读取刷怪表，不修改注册表。`0246–0247`：命令雷击的骷髅陷阱马与爆炸经验，按 Paper 实际的生成和经验事件路径实现。
- `0248–0250`：受伤冷却、肩上鹦鹉和锁链粘连。只绕过受伤冷却，不绕过无敌或插件取消；肩上鹦鹉改为伤害被接受后再进行释放判定。锁链粘连沿用 `pushLimit`，未连带开启可移动方块实体。

### 第三批：方块更新、仙人掌旋转和实体优化（+6）

- `0251 fillUpdates` 只作用于 `/fill`、`/clone`、`/setblock` 和结构方块载入。正常放置复用 26.3 的 `strict`，`destroy` 的实际破坏另作局部处理，不把所有指令都变成无更新指令。`0252 interactionUpdates` 在玩家挖掘、跨刻完成破坏、对方块使用和直接使用物品时进入独立作用域；不接管 Leaves 全局开关或假人动作。保留客户端通知、POI、掉落、放置取消和回滚。
- `0253 flippinCactus` 主手旋转不发邻居更新，副手影响部分放置方向。`0254 rotatorBlock` 独立控制发射器，有正常更新和发射事件，保护门、床、箱子和活塞部件。兼容剪刀扳手和 `placementRotationFix`；不含 AMS 额外方块和音效。
- `0255 mergeTNT` 只合并同刻已完成移动、引信递减和流体处理的兼容静止 TNT。单实体上限 128；已合并组关闭规则或存读后仍保留次数。每组一次预引爆事件，放行后每次爆炸都走 Paper 的原路径，不改变爆炸算法。
- `0256 lagFreeSpawning` 只优化主线程自然生成。一次 `spawnCategoryForPosition` 调用只保留一个未公开、位置判定失败的同种候选，进入初始化前释放引用。空列快路径仍检查硬碰撞实体，复杂形状等回退原检查。未实现跨区块、跨 tick 缓存或异步地形生成优化，未做吞吐量承诺。

### 第四批：活塞移动方块实体（+1）

- `0257 movableBlockEntities` 默认关闭。对照 0131 的活塞、区块挂接及 0134 的载荷接线，适配 Paper 的活塞防复制路径和 Leaves 新旧移除逻辑。`CarpetPistonMove` 在事件放行后读取库存；插件替换源实体、占用目标、规则失效或仍有玩家查看时不搬运。双箱必须同种、同朝向且左右互指，受 `pushLimit` 限制。
- 不修改原实体的 `final` 坐标，不复用旧区块的 ticker。按存档格式在目标位置重建，移动中用 `carriedTileEntityCM` 保存，网络更新标签不含库存。`CarriedBlockEntityPlacement` 在 `onPlace` 和比较器读取前交给区块，仅限该世界、该坐标的一次放置。关闭规则不清除在途数据。
- 与参考实现有意不同：不放宽命令方块，保护试炼刷怪笼和宝库，不推正在由玩家查看的容器。其余仍遵循原版硬度、世界边界和活塞反应（砂轮例外），不额外开启 AMS 自定义可推方块。普通不携带方块实体的活塞仍遵循 Paper 的复制设置。回退不认识载荷的旧核心前务必让移动完成并备份世界。
- 复现见 [验证清单](carpet-验证清单.md)，状态见 [规则索引](Carpet规则索引.md)。`shadow`、跨维度/模式生成、每刻多次动作、完整 Scarpet 及扩展规则仍未完成。

## Phase 1 第二批实施记录（历史，2026-12-26）

- 新增 Minecraft `0224–0237`、Paper `0201-Carpet-allowListingFakePlayers.patch`。14 项新行为使 `/carpet list implemented` 从 36 项增至 **50 项**，含 5 项 Leaves 共享行为。其余 444 条规则仅存储同步，另有 1 个只读占位。规则数不是工作量或阶段完成率。
- 命令与聊天：`/profile health|entities [ticks]` 按 Leaves 主线程采集真实 tick、世界分段和实体/方块实体耗时，不移植 Folia 区域采样器；`simpleInGameCalculator` 使用与上游相同的 exp4j 0.4.8，只给发送者返回结果。`allowListingFakePlayers` 只影响服务器列表中的 Carpet 假人，不修改 `/bot`、实际在线人数接口或人数上限。
- 判定：基岩硬度与镐速、TNT 初始方向和动量、蓝色凋灵之首概率、粗菌柄、生物小火球点火、大火球点火与方块破坏、苦力怕方块破坏、全局爆炸候选方块列表。`disableBlazeFire` 来自上游 0109，其余参考 0131 和相应规则类。仅在现有流程插入条件，保留 Bukkit 事件和实体伤害路径。没有引入爆炸优化或改写掉落管线。
- 已用 Java 25 构建、隔离自测服两次启动和 26.3 回环客户端核对。逐条步骤见 [验证清单](carpet-验证清单.md)。后续继续筛选能独立验证的命令和判定；复杂动作、刷怪、爆炸算法、Scarpet 和扩展规则仍分阶段处理。

## Phase 1 第一批实施记录（历史，2026-12-26）

- 已核实 0131 共 785 个改动块，涉及 281 个文件。原 B1 的 300 个改动块为粗估，含大量关联脚本、日志和调度依赖。第一批接入 23 条基础规则和 6 条假人规则。Minecraft 新补丁为 `0200` 至 `0223`，另有 Paper `0200-Carpet-fakePlayerResident.patch`。直接修改的 Leaves Java 类随源码保存。每项适用范围、测试证据和待验收项见 [验证清单](carpet-验证清单.md)。
- 假人决策已更新。`/bot` 和 `/player` 并行，底层共用 ServerBot，按创建来源选择规则、管理权限、背包及常驻存档。Carpet 端先支持 `spawn`、`kill`、`stop`、`use`、`mine`、`attack` 和 `list`。后续动作扩展也应保持隔离。
- `/carpet list implemented` 共 36 项。全量索引仍有 495 项。`carpet/general.yml` 独立保存 489 项，剩余 5 项复用 Leaves，1 项只读占位。升级自动生成的 Phase 0 文件时，缺失的 `openFakePlayerInventory` 只继承一次 Leaves 值。之后两个开关各自保存。
- 后续继续评估 0131 中依赖其他模块的命令和判定。伤害、掉落、刷怪、活塞结构改写、交互更新、反作弊改动、爆炸与脚本不计入本批。以下调研中的原始估算及记录以本节和验证清单为准。

## Phase 0 实施记录（历史，2026-12-26）

下文保留原始调研与计划。实际实现采用独立 `carpet/general.yml`（488 项），6 个已有功能复用 Leaves `VerifiedConfig`，不复制到新文件。Lophine 的 `RemovedConfig` 属于 `REMOVED` 类别，原注册表未加载它；此处为对齐 495 项清单仅做只读占位。实际同步 494 条规则及原有 PCA 项。详细路径、默认值、热改/重启分类见 [Carpet规则索引.md](Carpet规则索引.md)。

命令和协议默认仅 OP 可改；联机需开启 `settings.protocol.leaves-carpet-support`。标准 `carpet:hello` 中的 `clientCommand` 仅接受 `/carpet`，另兼容方案中的 `carpet:rule`（NBT 字符串 `Rule`、`Value`）。插件可监听 `org.leavesmc.leaves.event.carpet.CarpetRuleChangeEvent`；尚未移植 Lophine 的完整插件 API、Scarpet、`/player` 或新 NMS 行为。不能把注册条目数当作已移植功能数。

## 0. 一句话结论

技术上可行，但不能"搬代码"，只能"按层重建"：Lophine 的 Carpet 是**长在 Folia + Luminol 配置框架上的 10 万行改造件**，而 Leaves 是 **Paper 单线程 + 自有 GlobalConfigManager**。两者同源于 Paper 26.3，规则逻辑与 NMS 注入点可以大半复用，但配置层、协议层、假人层必须重写，补丁层必须重新落地（122 个目标文件与 Leaves 现有补丁重叠）。

建议按 **4 档范围 + 5 个阶段**推进，先拿下"规则骨架 + /carpet 命令 + 协议双向"这个最小可用闭环，再逐批灌规则。

---

## 1. Lophine 的 Carpet 是怎么接进去的（解剖）

Carpet 原本是 Fabric mod，靠 Mixin 注入。Lophine 做了三件事：把 Mixin 全部改写成 Paperweight 补丁、把规则系统搬到 Luminol 配置框架、把 Fabric API 调用替换为 NMS 直调。结果是这样六层：

| 层 | 位置 | 体量 | 说明 |
|---|---|---|---|
| 规则层 | `lophine-server/src/main/java/fun/bm/lophine/carpet/`（根 84 文件） | 约 48,398 行 / 237 文件（含下三层） | `CarpetRuleRegistry`（361 行）反射绑定注解字段；`CarpetRuleMetadata`、`CarpetRuleChanges`、`CarpetRuleObservers`、`CarpetConfigLifecycle`、`CarpetConfigHooks` 约 900 行 |
| 规则定义 | `carpet/config/modules/*.java` | 1,930 行 | `GeneralCompatConfig` 1,840 行 / **481 条** `@ConfigInfo`；FakePlayerCompatConfig 11 条、WoolHopperCounterConfig 2 条、RemovedConfig 1 条 → **合计 495 条规则** |
| 命令层 | `fun/bm/lophine/carpet/*Command*.java` | 15 个命令类 | `CarpetCompatCommand`（/carpet）、/player、/log、/tick、/script、/perf、/distance、/draw、/info、/spawn、/kill、/mobAI、/perimeter、/compat |
| 协议层 | `CarpetProtocalDataBase.java` + `fun/bm/lophine/protocol/*` | 584 + 2,291 行 | AMS 网络协议 450、Carpet logger 协议 479、Org finder 协议 20、配方同步 758 |
| 行为层 | `minecraft-patches/features/0131~0134` | **1,473 hunk / 411 目标文件** | 0131 Carpet 主体（785 hunk / 281 文件）、0132 AMS（154/97）、0133 ORG（194/75）、0134 TIS（340/143）；另有 0158 配方匹配修复（3 文件） |
| 脚本层 | `carpet/script/`（207 文件）+ `carpet/script/external/`（14,539 行） | 43,806 行 | 解释器主体接近原版 Carpet；external 包是 Lophine 自己写的 Folia/ThreadLocal/线程适配层 |
| API 层 | `lophine-api/.../api/carpet/`（8 文件）+ 0025 paper patch | 约 950 行 | `CarpetApi` / `CarpetRuleChangeEvent` / `ScarpetRegistration`；patch 在 `CraftServer` 加 `getCarpet()` |

关键事实：**`fun/bm/lophine/carpet` 的规则字段是 Luminol 的 `@ConfigInfo` 注解静态字段**（`me.earthme.luminol.api.config.annotation.*`，配置文件落在 `carpet/general.yml`，按 `section = "carpet|ams|org|tis"` 分节）。补丁里 1473 个 hunk 中约 600 处是直接读这些字段（`fun.bm.lophine.carpet.config.*` 全限定引用实测：0131 126 次、0132 177 次、0133 98 次、0134 201 次，合计 602），另有 1,282 处引用 `carpet.script`（1140/35/65/42）。

---

## 2. Leaves 侧可复用的底座（这决定了工作量）

| Leaves 现有设施 | 位置 | 与 Lophine 的对应关系 |
|---|---|---|
| `GlobalConfigManager` + `@GlobalConfig` 注解 + `ConfigValidator` | `org/leavesmc/leaves/config/`（1,157 行） | **与 Luminol 的 `ConfigManager`/`@ConfigInfo` 结构同构**，可直接当规则注册表底座。这是本次移植最大的运气 |
| `CarpetServerProtocol` | `protocol/CarpetServerProtocol.java`（130 行） | 已有 `carpet:hello` 握手（HI=69 / HELLO=420）与 `CarpetRule`/`CarpetRules` 广播，但**只单向：服务器 → 客户端展示**，收到修改无处落地 |
| bot 系统 | `org/leavesmc/leaves/bot/`（含 `BotInventoryContainer` 等） | 与 Lophine 的 carpet 假人（`CarpetFakePlayer*` / `org/OrgPlayerManager` 1,176 行 / `OrgPlayerInventoryMenus` 1,158 行）有重叠，现已按创建来源并行 |
| `HopperCounter` / `alternate.current` / `FertilizableCoral` / `BlockPatternHelper` / `CarpetAlternativeBlockPlacement` | `org/leavesmc/leaves/util`、`protocol` | 分别对应 carpet 的 `hopperCounters`、`fastRedstoneDust`、`renewableCoral`、`fillUpdates` 等规则，已被 Leaves 实现过一遍 |
| 补丁体系 | `minecraft-patches/features/` 138 个 patch、233 个目标文件 | 格式与 Lophine 完全一致（paperweight git format-patch），可直接按文件搬 |

**结论：规则骨架、协议、假人这三层都不需要从零写，但要写"翻译层"。**

---

## 3. 六项架构映射决策

| # | 维度 | Lophine | Leaves 目标 | 处理方式 |
|---|---|---|---|---|
| 1 | 线程模型 | Folia 区域化（22 个文件引用 `threadedregions`，补丁里 28 处） | Paper 单线程 tick | **降级简化**：区域调度改主线程调度或直接同步执行；`CarpetRegionLease`、`CarpetPlayerSpawnContinuations`、`ScarpetNativeWork` 的异步等待可大幅删减。这一步是**减负**，不是负担 |
| 2 | 规则存储 | Luminol `ConfigManager` → `carpet/general.yml` | Leaves `GlobalConfigManager` → `leaves.yml` | 495 条 `@ConfigInfo(name=..., section=...)` 机械转成 `@GlobalConfig(value=...)` + `@GlobalConfigCategory`；`CarpetRuleRegistry.Binding` 的 `path()` 改成 Leaves 的配置路径 |
| 3 | 协议 | `CarpetProtocalDataBase` 双向（收规则修改、发日志、发 Scarpet 形状） | `CarpetServerProtocol` 单向广播 | 以 Leaves 现有类为骨架扩展：加接收分支、加规则变更回推、加 logger 协议（`CarpetLoggerProtocol` 479 行可整体搬） |
| 4 | 假人 | carpet 自有 Org 假人（86 文件 / 21,507 行） | `org.leavesmc.leaves.bot` | 共用实体执行器，`/player` 与 `/bot` 分别管理各自假人，后续继续扩展动作 |
| 5 | 注入方式 | 4 个大 patch | 138 个细粒度 patch | 按"一个功能一个 patch"重切，便于日后同步上游 |
| 6 | 配置注解语义 | `volatile` 静态字段 + 运行时可写 | `@GlobalConfig` + validator（部分字段 final/需 reload） | 需逐条核对哪些规则 Leaves 侧支持热改，哪些必须重启（对应 carpet 的 `isReloadable`/`restart` 语义） |

---

## 4. 移植范围分档（建议只做 A+B，C/D 视需求）

| 档 | 内容 | 体量 | 价值 |
|---|---|---|---|
| **A 骨架** | 规则注册表 + 495 条规则定义 + `/carpet` 命令 + 协议双向 + 规则变更事件 + 配置生命周期 | 约 6,000 行 + 极少量补丁 | 装完就能让 carpet 客户端看到并能改规则，是所有后续的地基 |
| **B 规则主体** | 0131 的 785 hunk（基础 carpet 规则 300+ 条行为） | 785 hunk / 281 文件 | 真正让"carpet 功能"生效 |
| **C Scarpet** | `carpet/script` 43,806 行 + external 14,539 行移植 | 约 5.8 万行 | /script 脚本能力，独立性强、可后置 |
| **D 扩展包** | AMS（97 文件 / 154 hunk）、ORG（75 / 194）、TIS（143 / 340） | 693 hunk | 各类小众规则，装齐才完整，但可单独开关 |

**B 档内部再按风险分层**（这是排期的核心依据）：

- B1 纯判定类（`if (rule) return ...`，不动世界状态）：约 300 hunk（估，按 hunk 内是否出现写操作粗分），冲突率最低，先做
- B2 逻辑改写类（改随机数、改掉落、改伤害）：约 250 hunk（估），需逐个跑行为验证
- B3 结构改动类（改容器槽位、改 tick 流程、改爆炸管线）：约 235 hunk（估），与 Leaves 现有补丁最易撞车

---

## 5. 分阶段实施计划

### Phase 0：骨架打通（预计 1.5–2 天）

任务：
1. 新建 `org/leavesmc/leaves/carpet/` 包，搬 `CarpetRuleRegistry`，把 `Binding` 从 Luminol 的 `ConfigInfo` 反射改为 Leaves 的 `GlobalConfigManager.getVerifiedConfig(path)` 驱动
2. 495 条规则定义批量转注解（脚本化转换 + 人工抽查）
3. 搬 `CarpetCompatCommand`（/carpet），对齐 Leaves 的 `CommandUtils.registerPermissions`（已支持 `PermissionDefault`）
4. 扩展 `CarpetServerProtocol`：加 `carpet:rule` 接收分支、规则变更回推、`CarpetRuleChangeEvent` 派发
5. 搬 `CarpetConfigLifecycle` / `CarpetConfigHooks`（配置重载副作用）

验收（硬指标）：
- `./build.sh` 通过
- 带 Carpet 客户端进服，`/carpet list` 列出 495 条、值正确
- `/carpet <rule> <value>` 修改后写入 `leaves.yml`，客户端规则面板即时更新，重启后保持
- `notes/testplugin` 自测插件补一条"规则注册表完整性"断言并通过

### Phase 1：B1 低风险规则（预计 2–3 天）

- 搬 0131 里不触碰世界状态的 hunk（命令类规则、判定类规则）
- 每条规则配一个补丁文件，命名 `02xx-Carpet-<rule>.patch`
- 验收：构建通过 + 逐条规则在测试服手工验证（写入 `notes/carpet-验证清单.md`）

### Phase 2：B2/B3 行为规则（预计 4–6 天）

- 处理 122 个重叠文件（见第 6 节），先做无冲突的 289 文件，再逐个 rebase 冲突文件
- 假人相关规则：保持两套命令与规则并行，继续把 `CarpetPlayerActionPack` 的动作映射到 Leaves bot API
- 验收：`/player` 假人可用 Leaves 那套动作（含本地定制的背包按钮），且 carpet 客户端能看到 `fakePlayer*` 规则

### Phase 3：Scarpet（预计 3–5 天，可选）

- `carpet/script` 整体搬入，`external` 层重写：删掉 Folia 区域等待、ThreadLocal 域作用域改为单线程直接执行
- 依赖 `carpet.script.external.Carpet`（读规则表）与 `ScarpetRuntime`（1,149 行）重点改造
- 验收：`/script run` 跑通官方示例集，`/script load_app` 可用

### Phase 4：AMS / ORG / TIS（预计 3–4 天，可选）

- 三套扩展独立成 patch 组，通过 `carpet/general.yml` 的 section 开关
- 注意：ORG 扩展 86 文件里假人占比极高，ORG 假人扩展需单独适配 Carpet 来源的实体

---

## 6. 补丁合并策略（122 个重叠文件）

实测重叠：Lophine 4 个 carpet patch 覆盖 411 个目标文件，Leaves 现有 138 个 patch 覆盖 233 个，**交集 122 个**，集中在 `net/minecraft/world/level`（54）、`world/entity`（32）、`world/item`（8）。

分三类处理：

| 类别 | 数量 | 处理 |
|---|---|---|
| 完全无重叠 | 289 | 改 patch 头 + 直接 `git apply`，验证编译 |
| 同文件不同位置 | 约 95 | `git apply --3way` 落地；冲突时手动取 Lophine 侧新增、保留 Leaves 侧既有 |
| 真正同行冲突 | 约 27（估） | 逐个手工 rebase，优先保 Leaves 已有定制（`0007-Leaves-Fakeplayer` 的 `doClickCheck` 分支等） |

⚠️ 硬约束：`0007-Leaves-Fakeplayer.patch` 里本地加的 `handleButtonClick` 分支**不能丢**（交接文档第 6 节），补丁重排后必须重新确认。

---

## 7. 风险清单

| 风险 | 影响 | 对策 |
|---|---|---|
| 122 文件补丁冲突 | 构建挂掉 | 按第 6 节分三类推进，每类做完就 `./build.sh` 验证，不要攒着一起合 |
| 假人体系双实现 | 编译期符号冲突 + 运行期行为打架 | 按来源分开配置、目标和存档，复用实体及动作调度 |
| `@ConfigInfo` → `@GlobalConfig` 语义不等价 | 部分规则热改失效或重启后丢值 | Phase 0 逐条核对 495 条，建"可热改/需重启"双表 |
| Scarpet 的 Folia ThreadLocal 语义 | 脚本行为异常、性能退化 | Phase 3 单线程重写，`ScarpetRuntime` 不保留区域作用域 |
| carpet 客户端协议版本 | 客户端不认规则列表 | 对齐 `PROTOCOL_ID`/`VERSION` 与握手 HI/HELLO，用真客户端联调 |
| Leaves 已有 4 条同名规则 | `movableAmethyst`/`creativeNoClip`/`renewableCoral` 撞名（`LeavesConfig` 472/641/758 行） | Phase 0 就清理：删掉 Leaves 侧旧的 `CarpetRules.register` 调用，统一走新注册表 |
| 495 条规则名与上游 carpet 大小写/拼写差异 | 客户端显示不对 | 以 Lophine 的 `@ConfigInfo(name)` 为准（已对齐上游） |
| 与现有本地定制（配置注释表）冲突 | `LeavesConfigComments` 插入点错乱 | carpet 规则不进 `leaves.yml` 主表，走独立 `carpet: general` 节，注释表只加节头 |

---

## 8. 原方案的决策记录

1. **假人已确定并行。** 两套命令、规则和常驻文件分离，详见本页 Phase 2 进度和 Phase 1 实施记录。
2. **做到哪一档？** 只做 A+B（能改规则 + 基础 carpet 行为），还是连 Scarpet 和 AMS/ORG/TIS 一起？ → 推荐先 A+B 打通，再评估
3. **规则配置已确定。** `carpet/general.yml` 保留 4 个 section，7 项共享设置只写 `leaves.yml`。
4. **补丁粒度？** 按 Lophine 原样 4 个大 patch（快，但日后同步上游痛苦）还是重切成一规则一 patch（慢，但干净）？ → 推荐按 B1/B2/B3 分 3 组
5. **要不要保留插件 API（`CarpetApi`/Scarpet 扩展注册）？** → 推荐保留，成本约 950 行，但决定是否需要动 `CraftServer` 与插件生命周期补丁

---

## 9. 迁移首批产物清单（Phase 0 交付物）

```
source/leaves-server/src/main/java/org/leavesmc/leaves/carpet/
├── CarpetRuleRegistry.java          ← 从 Lophine 搬 + 改绑定源
├── CarpetRuleMetadata.java          ← 直接搬
├── CarpetRuleChanges.java           ← 直接搬
├── CarpetRuleObservers.java         ← 直接搬
├── CarpetConfigLifecycle.java       ← 改：去掉 Folia/Scarpet 依赖
├── CarpetConfigHooks.java           ← 改
├── CarpetCompatCommand.java         ← 搬 + 改权限注册
├── config/modules/GeneralCompatConfig.java   ← 495 条注解转换
└── carpet/protocol/CarpetServerProtocol  ← 扩展现有类（双向）
```

Lophine 侧源码保留在 `./lophine-src`（26 MB，`ver/26.3` @ `be99dfe`），作为对照基线，不参与构建。
