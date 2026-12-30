package org.leavesmc.leaves.config;

import org.jetbrains.annotations.NotNull;
import org.leavesmc.leaves.LeavesConfig;
import org.leavesmc.leaves.LeavesLogger;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Leaves 配置文件的注释表与写入器。
 *
 * <p>每条配置的说明写在对应配置行的<b>下面</b>，紧跟在 {@code true}/{@code false} 之后，
 * 而不是 YAML 默认的上方。</p>
 *
 * <p>写入前会先移除文件里已有的同款注释，配合 {@code LeavesConfig} 关闭 YAML 注释解析，
 * 反复启动、反复保存都不会出现重复注释行。表中只放叶子配置项，不含分类节点与文件头。</p>
 */
public final class LeavesConfigComments {

    private static final Pattern KEY_LINE = Pattern.compile("^(\\s*)([A-Za-z0-9_.-]+):(.*)$");

    private static final Map<String, List<String>> COMMENTS = new LinkedHashMap<>();

    /** 全部注释文本，用于清理历史遗留的重复行（文件头除外）。 */
    private static final Set<String> KNOWN_TEXTS = new HashSet<>();

    static {
        put("settings.modify.fakeplayer.enable", "是否开启假人相关功能。");
        put("settings.modify.fakeplayer.unable-fakeplayer-names", "禁止假人使用的名称列表。");
        put("settings.modify.fakeplayer.limit", "指定假人的最大数量。");
        put("settings.modify.fakeplayer.prefix", "指定假人名称前缀。需要符合 Minecraft 用户名规范。");
        put("settings.modify.fakeplayer.suffix", "指定假人名称后缀。需要符合 Minecraft 用户名规范。");
        put("settings.modify.fakeplayer.regen-amount", "假人每游戏刻恢复的生命值。");
        put("settings.modify.fakeplayer.resident-fakeplayer", "是否在服务器关闭时保存假人并在下次开启服务器时恢复。");
        put("settings.modify.fakeplayer.open-fakeplayer-inventory", "是否允许玩家按下使用键打开假人背包。");
        put("settings.modify.fakeplayer.use-action", "是否允许假人使用动作。");
        put("settings.modify.fakeplayer.modify-config", "是否允许修改假人配置。");
        put("settings.modify.fakeplayer.manual-save-and-load", "是否允许手动保存和加载假人");
        put("settings.modify.fakeplayer.cache-skin", "是否缓存假人皮肤以加快假人二次创建的速度，缓存只会在重启服务器后失效。");
        put("settings.modify.fakeplayer.in-game.always-send-data", "是否一直向与假人处于同一维度的玩家发送该假人的数据。这将跳过追踪距离的限制。");
        put("settings.modify.fakeplayer.in-game.skip-sleep-check", "是否不将假人计入跳过夜晚所需睡眠的人数。");
        put("settings.modify.fakeplayer.in-game.spawn-phantom", "是否允许假人生成幻翼。");
        put("settings.modify.fakeplayer.in-game.tick-type", "假人的默认实体刻类型。");
        put("settings.modify.fakeplayer.in-game.simulation-distance", "假人的模拟距离，这将影响区块更新和生物生成");
        put("settings.modify.fakeplayer.in-game.enable-locator-bar", "是否将假人添加到玩家的定位栏中。");
        put("settings.modify.minecraft-old.block-updater.instant-block-updater-reintroduced", "是否重新引入 1.19 版本前的瞬时方块更新机制。 有关此功能更详细的说明，请参阅 【我的世界】瞬时科技相关介绍。");
        put("settings.modify.minecraft-old.block-updater.cce-update-suppression", "是否允许利用 ClassCastException 进行更新抑制。 有关此功能更详细的说明，请参阅 关于强转抑制器的笔记。");
        put("settings.modify.minecraft-old.block-updater.sound-update-suppression", "是否允许利用 IllegalArgumentException 进行更新抑制。 有关此功能更详细的说明，请参阅 【MC】新的更新抑制器：声音抑制 [1.19~1.21]【Igna778】。");
        put("settings.modify.minecraft-old.block-updater.redstone-ignore-upwards-update", "是否重新引入 1.20 版本前的机制：红石粉不会连接四周开启的活板门上的红石粉。 1.20.2 版本前的机制：红石粉、红石中继器和红石比较器收到来自下侧的状态更新时不检查附着。");
        put("settings.modify.minecraft-old.block-updater.old-block-remove-behaviour", "是否重新引入 1.21 版本前的方块实体相关行为。 这将允许方块被破坏后保留其方块实体，进行方块实体替换等操作。");
        put("settings.modify.minecraft-old.shears-in-dispenser-can-zero-amount", "是否重新引入 18w44a 版本前的机制：发射器可以将剪刀使用至负耐久度。");
        put("settings.modify.minecraft-old.villager-infinite-discounts", "是否重新引入 1.20.2 版本前的机制：村民被多次感染并治愈时，所提供的折扣翻倍。");
        put("settings.modify.minecraft-old.copper-bulb-1gt-delay", "是否重新引入 23w46a 版本前的机制：铜灯在红石信号变化时延迟 1 游戏刻之后切换状态。");
        put("settings.modify.minecraft-old.crafter-1gt-delay", "是否重新引入 23w42a 版本前的机制：合成器输出物品的频率为 1 游戏刻。");
        put("settings.modify.minecraft-old.zero-tick-plants", "是否重新引入 1.5 版本前的 零刻作物催熟技术。");
        put("settings.modify.minecraft-old.rng-fishing", "是否重新引入 1.20 版本前的机制：利用 RNG 操作战利品表。这将允许破解钓鱼随机发生器。");
        put("settings.modify.minecraft-old.allow-entity-portal-with-passenger", "是否允许带有乘客的实体穿过传送门。关闭后，实体穿过传送门的逻辑将恢复至 1.21 版本前。");
        put("settings.modify.minecraft-old.disable-gateway-portal-entity-ticking", "是否禁用 1.21 版本引入的机制：实体穿过折跃门时，折跃门方块可以加载区块。");
        put("settings.modify.minecraft-old.disable-LivingEntity-ai-step-alive-check", "是否禁用 LivingEntity 中 Aistep 的存活检查。 有关此功能更详细的说明，请参阅 [MC]鹦鹉复制！活体克隆技术大突破！。");
        put("settings.modify.minecraft-old.spawn-invulnerable-time", "是否重新引入 1.21.4 版本前的机制：允许玩家在进入游戏后的几秒内免疫伤害。");
        put("settings.modify.minecraft-old.old-hopper-suck-in-behavior", "是否重新引入 1.20.5 版本前的机制：漏斗上方有碰撞箱完整的方块时，仍然会检测物品实体。 开启后可能会降低性能。");
        put("settings.modify.minecraft-old.old-zombie-piglin-drop", "是否重新引入 1.21.5 版本前的机制：处于发怒状态的僵尸猪灵被任何因素杀死都会掉落经验和稀有掉落物。");
        put("settings.modify.minecraft-old.old-raid-behavior", "是否重新引入 1.21 版本前的袭击机制。这将使大部分袭击塔恢复运作。");
        put("settings.modify.minecraft-old.old-zombie-reinforcement", "是否重新引入 1.21.2 版本前的机制：当僵尸村民、尸壳、溺尸或僵尸猪灵被伤害时，它们生成普通僵尸增援。");
        put("settings.modify.minecraft-old.allow-anvil-destroy-item-entities", "是否重新引入 1.20 版本前的机制：下落的铁砧能摧毁地上的物品实体。");
        put("settings.modify.minecraft-old.tripwire-and-hook-behavior.string-tripwire-hook-duplicate", "是否重新引入 1.21.2 版本前的常亮绊线和绊线复制技术。 有关此功能更详细的说明，请参阅 这玩意儿啾竟怎么刷的？刷线机原理探讨 - 含手动刷线机和【百万】无人刷线机。");
        put("settings.modify.minecraft-old.tripwire-and-hook-behavior.tripwire-behavior", "指定末地黑曜石平台与常亮绊线之间的互动行为。 'VANILLA_21' 使用 1.21 版本后的机制：常亮绊线无法阻止平台生成，平台会使被其替代的方块掉落。");
        put("settings.modify.minecraft-old.void-trade", "是否重新引入 1.21.4 版本前的机制：村民离开交互范围时，村民交易窗口不关闭。");
        put("settings.modify.minecraft-old.disable-item-damage-check", "禁用 物品修复 的耐久度检查。");
        put("settings.modify.minecraft-old.old-throwable-projectile-tick-order", "是否恢复 1.21.4 前的投掷物残留刻复制行为。 有关残留刻的更详细的说明，请参阅 【MC】这也能复制？！");
        put("settings.modify.minecraft-old.keep-leash-connect-when-use-firework", "拴绳不会在使用烟花火箭加速时断开。");
        put("settings.modify.minecraft-old.tnt-wet-explosion-no-item-damage", "是否恢复 1.21.2-1.21.5 中 TNT 接触到水但爆炸中心不处于水中时，可以破坏方块但不会炸毁掉落物实体的特性。");
        put("settings.modify.minecraft-old.old-projectile-explosion-behavior", "是否恢复 1.21.4 对箭矢蓄能的修复。");
        put("settings.modify.minecraft-old.ender-dragon-part-can-use-end-portal", "是否恢复 1.21 前末影龙部件可穿过末地门的特性。");
        put("settings.modify.minecraft-old.old-minecart-motion-behavior", "是否恢复旧版矿车穿过下界传送门时的速度和旋转处理。开启后会保留传送前的运动状态。");
        put("settings.modify.minecraft-old.allow-inf-nan-motion-values", "是否允许实体运动和旋转保留 Infinity、NaN 等非有限数值。此功能用于兼容依赖该行为的技术玩法，可能造成异常实体状态。");
        put("settings.modify.elytra-aeronautics.no-chunk-load", "是否在玩家使用鞘翅以指定的高度与速度飞行时不加载区块。");
        put("settings.modify.elytra-aeronautics.no-chunk-height", "玩家进入不加载区块状态需要的飞行高度。");
        put("settings.modify.elytra-aeronautics.no-chunk-speed", "玩家进入不加载区块状态需要的飞行速度。");
        put("settings.modify.elytra-aeronautics.message", "是否在玩家进入不加载区块状态时显示提示。");
        put("settings.modify.elytra-aeronautics.message-start", "在玩家进入不加载区块状态时显示的提示。");
        put("settings.modify.elytra-aeronautics.message-end", "在玩家脱离不加载区块状态时显示的提示。");
        put("settings.modify.redstone-shears-wrench", "是否允许玩家使用剪刀调整部分红石元件方块朝向，并且不会产生更新。");
        put("settings.modify.movable-budding-amethyst", "是否允许活塞推动紫水晶母岩。");
        put("settings.modify.spectator-dont-get-advancement", "是否阻止旁观者模式下的玩家获取进度。");
        put("settings.modify.stick-change-armorstand-arm-status", "是否允许玩家在潜行状态下手持木棍对盔甲架按下使用键切换盔甲架手臂的显示状态。");
        put("settings.modify.snowball-and-egg-can-knockback-player", "是否允许鸡蛋和雪球击退玩家。");
        put("settings.modify.flatten-triangular-distribution", "是否将随机发生器改为平均分布。这将使边缘事件更容易发生。");
        put("settings.modify.player-operation-limiter", "是否限制玩家的动作执行速度。开启后每个游戏刻只能破坏 1 个方块或放置 2 个方块。");
        put("settings.modify.renewable-elytra", "当潜影贝击杀幻翼时掉落破损的鞘翅的概率。设置为 '-1.0' 以禁用此功能。");
        put("settings.modify.shulker-box.stackable-shulker-boxes", "设置潜影盒的最大堆叠数量。 'false'：不堆叠 '2'-'99'：指定最大堆叠数量 此功能不会影响物品本身的数据。堆叠的潜影盒将在漏斗中分离，理论上不会影响红石机器正常工作。");
        put("settings.modify.shulker-box.same-nbt-stackable", "使相同数据 (NBT) 的潜影盒能进行堆叠，而不是仅堆叠空盒子。");
        put("settings.modify.force-void-trade", "是否允许玩家强制进行虚空交易。开启后，将重新引入 1.21.4 版本前的机制：村民离开交互范围时，村民交易窗口不关闭。同时玩家在通过折跃门后，无需等待区块卸载，即可进行虚空交易。");
        put("settings.modify.mc-technical-survival-mode", "是否开启生电模式。 开启后部分上游修改将被禁用，以下配置项将被强制覆盖为下方的值并忽略原始配置文件中的值。");
        put("settings.modify.return-nether-portal-fix", "是否修复玩家从下界返回主世界时传送门位置异常的问题。其功能类似于 NetherPortalFix 这可能会导致原有的下界传送门链接不可用。");
        put("settings.modify.use-vanilla-random", "是否使用原版随机数。开启后将略微降低性能，但允许玩家破解随机发生器。");
        put("settings.modify.fix-update-suppression-crash", "是否阻止由于更新抑制导致的崩溃。");
        put("settings.modify.fix-stuck-zombified-piglin-anger-target", "是否修复僵尸猪灵对已经失效的玩家目标持续愤怒的问题。");
        put("settings.modify.bedrock-break-list", "是否开启破基岩榜。此功能的行为与 FZBBL 一致。");
        put("settings.modify.disable-distance-check-for-use-item", "是否禁用使用物品时的距离检测。");
        put("settings.modify.no-feather-falling-trample", "是否允许玩家在穿戴拥有摔落缓冲魔咒的靴子时掉落在耕地上不会导致其退化为泥土。");
        put("settings.modify.shared-villager-discounts", "是否允许所有玩家共享同一村民治愈折扣。");
        put("settings.modify.disable-check-out-of-order-command", "是否禁用聊天信息顺序检查。此问题于使用 Litematica 的一键放置功能时常会发生。");
        put("settings.modify.despawn-enderman-with-block", "是否允许手持方块的末影人自然消失。");
        put("settings.modify.creative-no-clip", "是否允许玩家在创造模式下飞行时禁用碰撞箱。 此功能需要启用 'settings.protocol.leaves-carpet-support'。 且需要客户端安装 Carpet Mod。");
        put("settings.modify.shave-snow-layers", "是否允许对雪使用锹时减少雪层并掉落雪球。 尽管八层雪与雪块十分相似，但此功能仅对八层雪生效。");
        put("settings.modify.disable-packet-limit", "是否禁用发包限制。");
        put("settings.modify.lava-riptide", "是否允许玩家在熔岩中使用激流。 此功能需要启用 'settings.protocol.bladeren.protocol'。 且需要客户端安装 Bladeren Mod。");
        put("settings.modify.no-block-update-command", "是否启用 '/leaves blockupdate' 命令，此命令让玩家可以控制服务器内全局方块更新是否发生。");
        put("settings.modify.no-tnt-place-update", "是否在放置 TNT 时不进行方块更新。");
        put("settings.modify.container-passthrough", "是否允许玩家在使用 '告示牌/物品展示框' 时可以直接打开后方的容器。启用后将会改变原有操作逻辑。 对于告示牌，只有在手中无物品且潜行时才可编辑文字。 对于物品展示框，只有在潜行时才可正常旋转物品。");
        put("settings.modify.avoid-anvil-too-expensive", "是否允许铁砧修复花费可以高于 40 并且不会因为过于昂贵无法使用。 要正确显示真实的经验消耗等级，需要启用 'settings.protocol.leaves-carpet-support'， 且需要客户端安装 Plusls Carpet Addition。");
        put("settings.modify.bow-infinity-fix", "是否允许生存模式下的玩家在物品栏中无箭矢时仍可使用拥有无限魔咒的弓。");
        put("settings.modify.hopper-counter.enable", "是否启用漏斗计数器。");
        put("settings.modify.hopper-counter.unlimited-speed", "是否解除漏斗计数器的速度限制，这将提升测试高效率机器的准确性。");
        put("settings.modify.spider-jockeys-drop-gapples", "当蜘蛛骑士死亡时掉落附魔金苹果的概率。设置为 '-1.0' 以禁用此功能。");
        put("settings.modify.renewable-deepslate", "是否使得在主世界 'Y < 0' 的区域，熔岩流在水平方向或上方触碰水源或水流时将会变为深板岩圆石而不是普通圆石，在非水平方向上将变成深板岩而不是石头。");
        put("settings.modify.renewable-sponges", "是否允许守卫者在被闪电束击中后转化为远古守卫者。");
        put("settings.modify.renewable-coral", "是否允许使用骨粉催熟珊瑚类植物。 'FALSE' 不允许使用骨粉催熟珊瑚类植物。 'TRUE' 允许使用骨粉催熟珊瑚。 'EXPANDED' 允许使用骨粉催熟珊瑚和珊瑚扇。");
        put("settings.modify.disable-vault-blacklist", "是否禁用宝库黑名单系统。这将使得玩家可以无限次打开同一个宝库。");
        put("settings.modify.exp-orb-absorb-mode", "是否允许玩家更快地吸取经验球。 'FAST' 允许所有模式下的玩家快速吸取经验球。");
        put("settings.modify.follow-tick-sequence-merge", "是否让物品实体按当前游戏刻的扫描顺序选择合并目标。可避免较大合并半径下物品堆停在意外位置，但会改变合并目标的选择顺序。");
        put("settings.performance.remove.tick-guard-lambda", "是否在运算实体列表时不使用 'Lambda'。 这个功能产生的优化微乎其微。");
        put("settings.performance.remove.damage-lambda", "是否在计算伤害时不使用 'Lambda'。 这个功能产生的优化微乎其微。");
        put("settings.performance.optimized-dragon-respawn", "是否优化末影龙重生，其功能等同于 Optimized Dragon Respawn");
        put("settings.performance.dont-send-useless-entity-packets", "是否减少发送无用实体包。 这可能会破坏利用这些无用实体包的模组。");
        put("settings.performance.enable-suffocation-optimization", "是否将窒息检测频率提高为 20 游戏刻。玩家很难（但不是不可能）注意到这一变化。");
        put("settings.performance.inactive-goal-selector-disable", "是否限制非活跃实体的目标查找器的运行。 启用此项目后，非活跃实体的目标查找器 (Goal Selector) 将会每 20 游戏刻运行一次，而不是每刻运行。");
        put("settings.performance.reduce-entity-allocations", "是否缓存实体的属性实例 (Attribute Instance)，这将略微减少内存分配。");
        put("settings.performance.cache-climb-check", "是否缓存攀爬检查结果。");
        put("settings.performance.reduce-chuck-load-and-lookup", "是否减少末影人传送处理的不必要的区块查找和加载。 启用此功能后，末影人的'内部随机传送'和'向目标附近传送'将不再尝试传送至未加载的区块。 插件或外部产生的传送效果不受影响。");
        put("settings.performance.cache-ignite-odds", "是否开启对火焰蔓延检测中对方块燃烧概率的短暂缓存。");
        put("settings.performance.faster-chunk-serialization", "是否使用 Lithium 的快速区块保存序列化。");
        put("settings.performance.skip-secondary-POI-sensor-if-absent", "是否跳过寻找不存在的村民次要兴趣点。 启用此功能后，如果村民的次要工作点 (Secondary Job Site) 不存在，将直接跳过并清除村民的这部分记忆。");
        put("settings.performance.store-mob-counts-in-array", "是否在生物生成上限计算时使用数组，而不是映射 (Map)。 这个功能产生的优化微乎其微。");
        put("settings.performance.optimize-noise-generation", "是否使用 Concurrent Chunk Management Engine 的世界生成噪声优化，这有助于提高快速生成大量区块的速度。 这是一个实验性功能。");
        put("settings.performance.optimize-sun-burn-tick", "是否优化实体的阳光照射检测。");
        put("settings.performance.optimized-CubePointRange", "是否优化 CubePointRange。");
        put("settings.performance.check-frozen-ticks-before-landing-block", "是否在尝试生成冰的时候优先检查游戏刻而不是先检查方块是否为空气。");
        put("settings.performance.skip-entity-move-if-movement-is-zero", "是否跳过完全没有移动的实体的位移计算。");
        put("settings.performance.skip-cloning-advancement-criteria", "是否跳过创建进度时对准则 (Criteria) 的复制。");
        put("settings.performance.skip-negligible-planar-movement-multiplication", "是否跳过玩家移动中不必要的乘法计算。");
        put("settings.performance.sleeping-block-entity", "是否启用 Lithium 的方块实体休眠功能。 这将大大减小开口漏斗的性能开销，并一定程度上优化其他方块实体。");
        put("settings.performance.equipment-tracking", "是否启用 Lithium 的实体装备变化追踪，减少每刻重复比较装备的开销。此项需要重启服务器后生效。");
        put("settings.protocol.strict-mode", "协议处理发生异常时是否直接抛出异常。关闭时只记录错误日志，通常仅在调试协议兼容问题时开启。");
        put("settings.protocol.bladeren.protocol", "是否开启 Bladeren 协议支持。");
        put("settings.protocol.bladeren.mspt-sync-protocol", "是否开启 MSPT 同步协议。");
        put("settings.protocol.bladeren.mspt-sync-tick-interval", "MSPT 同步频率（单位：游戏刻）。");
        put("settings.protocol.syncmatica.enable", "是否开启 Syncmatica 协议支持。");
        put("settings.protocol.syncmatica.quota", "是否限制投影文件大小。");
        put("settings.protocol.syncmatica.quota-limit", "投影文件体积上限（单位：字节）。");
        put("settings.protocol.pca.pca-sync-protocol", "是否开启 Plusls Carpet Addition数据同步，其作用相当于在服务端安装了 PCA-Protocol。");
        put("settings.protocol.pca.pca-sync-player-entity", "指定哪些玩家可以同步 Plusls Carpet Addition 的数据。 'NOBODY' 所有玩家的数据都无法同步。");
        put("settings.protocol.appleskin.protocol", "是否开启 AppleSkin 协议支持。");
        put("settings.protocol.appleskin.sync-tick-interval", "指定 AppleSkin 同步频率（单位：游戏刻）。");
        put("settings.protocol.servux.structure-protocol", "是否开启 Servux 的结构探测协议支持。");
        put("settings.protocol.servux.entity-protocol", "是否开启 Servux 的生物数据协议支持。");
        put("settings.protocol.servux.hud-metadata-protocol", "是否开启 Servux 的世界元数据协议支持。");
        put("settings.protocol.servux.hud-logger-protocol", "是否开启 Servux 的服务器记录器数据协议支持。");
        put("settings.protocol.servux.hud-enabled-loggers", "指定启用哪些记录器 'TPS' 记录服务器TPS和MSPT 'MOB_CAPS' 记录服务器生物上限和当前数量");
        put("settings.protocol.servux.hud-update-interval", "指定 Servux 记录器同步频率（单位：游戏刻）。");
        put("settings.protocol.servux.hud-metadata-protocol-share-seed", "是否通过 Servux 分享世界种子。新配置默认关闭。");
        put("settings.protocol.servux.litematics.enable", "启用 Servux 投影粘贴。需要创造模式和 leaves.protocol.litematics 权限，默认仅 OP。客户端需开启 entityDataSync 和 pasteUsingServux。");
        put("settings.protocol.servux.litematics.max-nbt-size", "Servux 粘贴解压后的 NBT 读取预算（字节），默认 2097152。");
        put("settings.protocol.bbor-protocol", "是否开启 BBOR 协议支持。");
        put("settings.protocol.jade-protocol", "是否开启 Jade 协议支持。");
        put("settings.protocol.alternative-block-placement", "指定精确放置协议类型。 'NONE' 关闭精确放置协议。");
        put("settings.protocol.xaero-map-protocol", "是否开启 Xaero 的世界地图 协议支持。");
        put("settings.protocol.xaero-map-server-id", "Xaero 的世界地图使用此唯一标识符确定服务器，请确保每个服务器使用唯一的标识符。 这是一个 int 范围内的随机值。如果你不清楚这个范围，请使用服务器生成的随机值。");
        put("settings.protocol.leaves-carpet-support", "是否开启 Carpet 客户端握手和规则同步。客户端修改规则需要 leaves.command.carpet 权限；此开关不影响服务端 /carpet 命令。");
        put("settings.protocol.leaves-carpet-full-scarpet", "仅在启用 Carpet 协议后加载完整 Scarpet。停服修改并重启，使用前检查主世界 scripts/。");
        put("settings.protocol.rei-server-protocol", "是否开启 Roughly Enough Items 协议支持。");
        put("settings.protocol.chat-image-protocol", "是否开启 ChatImage 协议支持。 此功能需要启用 'settings.fix.vanilla-display-name'。");
        put("settings.fix.vanilla-hopper", "开启后会使用较为激进的方案将漏斗的运行逻辑还原为原版行为。 开启后可能会轻微降低性能。");
        put("settings.fix.vanilla-display-name", "是否将聊天中的玩家名解析为 文本组件，这会影响到玩家名改变颜色等功能。");
        put("settings.fix.vanilla-portal-handle", "是否使用原版原版地狱门传送时间判定，如不启用，则实体接触传送门后被传送的时间较原版快 1 游戏刻，这将略微影响实体过门后的位置和速度，可能导致时序相当精确的跨维度机器无法使用。");
        put("settings.fix.collision-behavior", "指定服务器使用何种实体碰撞计算方式。 'BLOCK_SHAPE_VANILLA' 对于方块使用 Paper 的计算方式，其它使用原版的计算方式，兼顾性能优化和遵循原版。");
        put("settings.fix.stacked-container-destroyed-drop", "堆叠容器物品被摧毁时，是否按照堆叠数量分别掉落每个容器中的物品。");
        put("settings.misc.async-keepalive.enable", "是否使用独立线程处理玩家 KeepAlive。可减少主线程卡顿时的误判，此项需要重启服务器后生效。");
        put("settings.misc.async-keepalive.timeout-seconds", "异步 KeepAlive 响应允许的最长时间，单位为秒，必须大于 0。");
        put("settings.misc.extra-yggdrasil-service.enable", "是否开启额外的 Yggdrasil 验证服务器。");
        put("settings.misc.extra-yggdrasil-service.login-protect", "是否开启登录保护，开启后将不允许用户名相同而 UUID 不同的玩家加入服务器。");
        put("settings.misc.extra-yggdrasil-service.urls", "指定 Yggdrasil API 地址。");
        put("settings.misc.disable-method-profiler", "是否禁用方法检查器。这可能对服务端调试造成影响，但不影响实际生产环境。关闭后可以部分提升服务端性能。");
        put("settings.misc.no-chat-sign", "是否禁用聊天举报。");
        put("settings.misc.dont-respond-ping-before-start-fully", "在服务器完全启动前是否不响应客户端请求。");
        put("settings.misc.server-lang", "指定服务端的语言。 'en_us' 英语（美国） 'zh_cn' 简体中文（中国）");
        put("settings.misc.server-mod-name", "指定服务端名称。");
        put("settings.misc.bstats-privacy-mode", "是否开启 bStats 隐私模式。开启后，Leaves 将停止收集服务端版本、游玩人数、Java 版本等用户信息。");
        put("settings.misc.force-minecraft-command", "是否令插件命令不覆盖原版指令。");
        put("settings.misc.leaves-packet-event", "是否启用 Leaves 提供的发包事件系统。这可能影响到服务器性能。");
        put("settings.region.format", "指定区域文件格式。 'ANVIL' 为 Anvil 文件格式（.mca） 'BLINEAR' 为 BLinear 文件格式（.b_linear），可大幅压缩存档占用，但属于实验性功能，存在数据风险。");
        put("settings.region.blinear.compression-level", "区域文件的压缩等级。应填写 '1' - '22' 之间的数字。");
        put("settings.region.blinear.io-flush-delay-ms", "指定每个区域后保存的等待时间，单位为毫秒。");
        put("settings.region.blinear.io-thread-count", "指定保存区域时使用的最大线程数。");
        put("settings.misc.auto-update.enable", "是否开启服务端自动更新。开启后在设定的时间自动检查并下载新版本，此项需要重启服务器后生效。自动更新并非完全安全，请自行承担数据风险。");
        put("settings.misc.auto-update.download-source", "指定自动更新的下载源。 'application' 从 Leaves 官方接口获取， 'cloud' 从云端镜像获取。");
        put("settings.misc.auto-update.allow-experimental", "是否允许自动更新到实验性版本。");
        put("settings.misc.auto-update.time", "自动检查更新的时间点，格式为 'HH:mm'，可填写多个。");
    }

    private LeavesConfigComments() {
    }

    private static void put(final @NotNull String path, final @NotNull String... comment) {
        COMMENTS.put(path, List.of(comment));
        KNOWN_TEXTS.addAll(List.of(comment));
    }

    /**
     * 把注释写入已保存的 leaves.yml：先移除同款旧注释，再按路径写一份到配置行下面。
     */
    public static void inject(final @NotNull File file) {
        if (!file.exists()) {
            return;
        }

        try {
            String original = Files.readString(file.toPath(), StandardCharsets.UTF_8);
            String rendered = render(original);
            if (!rendered.equals(original)) AtomicConfigFile.write(file.toPath(), rendered);
        } catch (final IOException ex) {
            LeavesLogger.LOGGER.error("Unable to inject leaves config comments", ex);
        }
    }

    /** Format the complete YAML in memory, before replacing any live file. */
    public static @NotNull String render(final @NotNull String yaml) {
        List<String> lines = stripKnownComments(yaml.lines().toList());

        List<Integer> insertAfter = new ArrayList<>();
        List<String> insertText = new ArrayList<>();
        List<String> keys = new ArrayList<>();
        List<Integer> indents = new ArrayList<>();

        for (int i = 0; i < lines.size(); i++) {
            Matcher matcher = KEY_LINE.matcher(lines.get(i));
            if (!matcher.matches()) {
                continue;
            }
            int indent = matcher.group(1).length();
            String key = matcher.group(2);
            while (!indents.isEmpty() && indents.get(indents.size() - 1) >= indent) {
                indents.remove(indents.size() - 1);
                keys.remove(keys.size() - 1);
            }
            indents.add(indent);
            keys.add(key);

            List<String> comment = COMMENTS.get(String.join(".", keys));
            if (comment == null) {
                continue;
            }

            int end = i;
            for (int j = i + 1; j < lines.size(); j++) {
                String line = lines.get(j);
                if (line.isBlank()) {
                    continue;
                }
                int lineIndent = indentOf(line);
                boolean listItem = line.stripLeading().startsWith("- ");
                // 列表项与键同级缩进，仍属于该配置项的块
                if (lineIndent < indent || (lineIndent == indent && !listItem)) {
                    break;
                }
                end = j;
            }

            StringBuilder builder = new StringBuilder();
            for (String part : comment) {
                builder.append(" ".repeat(indent)).append("# ").append(part).append('\n');
            }
            insertAfter.add(end);
            insertText.add(builder.toString());
        }

        StringBuilder out = new StringBuilder();
        int cursor = 0;
        for (int c = 0; c < insertAfter.size(); c++) {
            int at = insertAfter.get(c);
            for (; cursor <= at; cursor++) {
                out.append(lines.get(cursor)).append('\n');
            }
            out.append(insertText.get(c));
        }
        for (; cursor < lines.size(); cursor++) {
            out.append(lines.get(cursor)).append('\n');
        }

        String result = out.toString();
        // 关闭 YAML 注释解析后 snakeyaml 不再输出 header，这里补回文件头
        String header = "# " + LeavesConfig.CONFIG_HEADER;
        if (!result.startsWith(header)) {
            result = header + "\n\n" + result;
        }
        return result;
    }

    private static @NotNull List<String> stripKnownComments(final @NotNull List<String> lines) {
        List<String> kept = new ArrayList<>(lines.size());
        for (String line : lines) {
            String trimmed = line.strip();
            if (trimmed.startsWith("#") && KNOWN_TEXTS.contains(trimmed.substring(1).strip())) {
                continue;
            }
            kept.add(line);
        }
        return kept;
    }

    private static int indentOf(final @NotNull String line) {
        int i = 0;
        while (i < line.length() && (line.charAt(i) == ' ' || line.charAt(i) == '\t')) {
            i++;
        }
        return i;
    }
}
