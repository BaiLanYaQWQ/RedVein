# RSC-Leaves 工程文件

仓库根目录对应开发机工作区的 `source/`，保留 Leaves 的 Git 历史和 Gradle 目录结构。`rsc/` 保存配套说明、测试源码、示例配置、启动脚本和验收摘要。每次记录新版本时，同步源码和配套文件。

## 本机验收版

`port/gca-inventory-26.3` 的分发核心为 `3747f8b`，后续验收脚本和文档不改变运行代码。复验见[交接文档](交接文档.md)、[整包验收摘要](logs/carpet-gca-checks.log)和[分组清单](notes/carpet-验证清单.md)。

在包含 `server/` 与 `logs/` 的开发机工作区执行 `sha256sum -c logs/carpet-gca-sha256.txt`。Git 只保存源码与配套文件。新构建会写入时间和 Git 信息，校验值会改变。上次发布的 [`carpet-494`](https://github.com/BaiLanYaQWQ/RSC-Leaves/releases/tag/carpet-494) 使用[旧验收记录](logs/carpet-494-checks.log)和[旧校验值](logs/carpet-494-sha256.txt)。

## 从源码构建

使用 JDK 25，在仓库根目录运行以下命令。

```sh
./gradlew applyAllPatches
./gradlew :leaves-server:createLeavesclipJar
```

产物在 `leaves-server/build/libs/`。切换补丁版本后，先重新应用补丁，再编译。请勿在生成目录中保留唯一一份修改。

## 在副本中验收

使用 JDK 25 和 Python 3.10 或更高版本。在仓库根目录执行，`JAVA_HOME` 指向 JDK 25。先按[安装说明](../README.md)试跑，在阅读并接受 Minecraft EULA 后，把下方路径替换成自己测试服的 `eula.txt`。

```bash
./gradlew applyAllPatches
./gradlew build :leaves-server:createBundlerJar :leaves-server:createLeavesclipJar --continue
python3 -B rsc/verify.py --mode all --eula-file ../rsc-test/eula.txt --keep
```

本轮有 14 种独立模式。`all` 按表中顺序执行，核对每种模式的 `PASS` 及最终退出码。脚本会在临时目录生成隔离世界，只监听 `127.0.0.1` 的临时端口。客户端以离线模式加入，使用白名单，不开放 RCON。它从 Bundler 提取编译依赖，将测试插件装进临时世界。`--keep` 保留日志和测试世界，失败时无论是否传参都会保留。日志目录见第一行 `Sandbox`。切勿对正式服运行测试插件或手动连接这些探针。

| `--mode` | 检查范围 |
| --- | --- |
| `full` | 空目录初启、487 项独立配置、共享设置、插件 API、权限、协议、菜单、完整 Scarpet 和冷重启 |
| `legacy` | 保留的受限解释器与只读脚本 |
| `hidden` | Org 隐藏功能、903 组规则标识与客户端权限 |
| `owner` | 服主和代理身份、设置越权保护与观察器 |
| `bots` | 命令别名、选择器、定时重登时新旧旁观者的 TAB 与队伍数据包、插件取消、附身与真人影子交还 |
| `gca` | 实际创建 `/player` 假人，空手打开、点击菜单、切换语言、验证攻击、破坏、使用和末影箱控制页。`full` 另测插件取消和物品转移 |
| `suppression` | 真实传送门拆框对照、TIS 和 AMS 两条抑制路径、双人六语告警与静默、封装异常恢复和 Bukkit 回调 |
| `servux` | 关闭 Carpet 的新服默认值、禁用重启、种子显式共享、村庄结构、HUD、实体 NBT、两版粘贴、图层、授权和中断。可附加下方模组编解码检查 |
| `rules` | 启用隐藏项，以 3 次进程启动检查 494 项写入、同步、两套配置、矿车、潜影盒、脚本自动加载和恢复默认值 |
| `clock` | 空服暂停、恢复和计时、无活动票据时的世界更新、异步任务与 Moonrise 的额外区块任务 |
| `gameplay` | 方块与生物、实际收包、假人模式与连续挖掘、服务列表、指令权限、AMS 欢迎消息、二次确认停服 |
| `string` | 四个朝向的双线刷线机，实测剪线、含水活板门放水、钩子复位及连续产线，对照 Leaves 自带开关 |
| `storage` | `/bot`、邮件、离线背包、物品影子、投掷恢复和玩家备份回退，共 17 次启动 |
| `clip` | 比对两个包的清单和还原后的核心，直接启动 Leavesclip。POSIX 上有 Bash 时还通过 `start.sh` 首启，单独打开 Carpet 协议并重启，实测假人、Scarpet 和普通玩家握手 |
| `all` | 顺序运行以上所有模式 |

`--jar` 和 `--clip` 可分别指定同一次构建的 Bundler 和 Leavesclip。`clip` 模式从 paperweight 缓存读取原版 26.3 服务端，并按 Leavesclip 清单校验 SHA-256。也可通过 `--mojang-server` 指定现有的原版 Jar。测试跳过外部语言目录下载，直接校验包内资源。Minecraft Services 发现接口或公钥请求的读取超时会单独记录，不影响离线回环协议判定。

[客户端配置](client/config/litematica.json)供没有现成配置的 Litematica 26.3 实例使用。测试用发布版 `Configs.loadFromFile` 和 `saveToFile` 在隔离游戏目录读写了配置。已有客户端请按[部署说明](server/部署说明.md#servux-与投影粘贴)在界面中合并三项。

### 用发布版模组复测 Servux

仅在 `--mode servux` 或 `--mode all` 下可选。将以下三个 **Fabric 26.3** 原始 Jar 放在同一个目录内，保持原文件名。脚本只读取指定文件，并先按 [SHA-512 清单](notes/testplugin/servux/SHA512SUMS) 校验。模组只在单独的客户端编解码进程中运行，不装入服务端或测试插件。

- [MaLiLib 0.30.4](https://modrinth.com/mod/malilib/version/FYrw9l7s)
- [Litematica 0.29.3](https://modrinth.com/mod/litematica/version/1x4fInAx)
- [MiniHUD 0.41.4](https://modrinth.com/mod/minihud/version/Z6YJFFsj)

```bash
python3 -B rsc/verify.py --mode servux --eula-file ../rsc-test/eula.txt --servux-mods ../client-mods --keep
```

前三次启动使用独立协议客户端。带 `--servux-mods` 会恢复默认配置并再启动一次，用[模组报文测试](notes/testplugin/servux/PublishedServuxCodec.java)生成请求和解码回复。核对层选区、跨区块的容器朝向、物品、进度与完成、村庄结构和 HUD。此测试不启动图形客户端。另在 `servux/codec/` 保存输入输出帧及日志。

### 对照 Lophine

`--mode all` 已包含包内接口与资源检查，以下独立命令还会读取上游源码。要复现本次对照，需有一个检出到 `ver/26.3` 的 `066b3d2` 的 Lophine 副本。将示例路径替换为该目录。比较内容包括配置模块、类型、默认值、重启标记、协议映射、规则元数据、插件 API、内置脚本、AMS 和 TIS 语言文件及 Org 动作文本。构建和运行 Leaves 均无需上游目录。

```bash
reference=../Lophine
test "$(git -C "$reference" rev-parse HEAD)" = 066b3d2e7b519005a7b04331ad2cfde545412202 &&
python3 -B rsc/check_reference.py "$reference" \
  --jar leaves-server/build/libs/leaves-bundler-26.3-R0.1-SNAPSHOT.jar
```

## 复原开发机的目录结构

需要恢复工作区布局时，在空目录内将本轮 Git 备份中的 `port/gca-inventory-26.3` 分支克隆为 `source`，然后从该空目录执行以下命令。下列步骤只还原跟踪文件并应用补丁，实际 Jar 和本机备份单独保留。

```sh
export WORKSPACE="$PWD"
cp -R source/rsc/notes source/rsc/server source/rsc/client source/rsc/logs .
cp source/rsc/build.sh source/rsc/交接文档.md .
cp source/rsc/WORKSPACE.md README.md
./build.sh patches
python3 -B notes/testplugin/check_languages.py
```

[测试插件](notes/testplugin/src) 会在独立测试世界中操作实体和方块，仅供本地隔离回归。正式服请参阅[部署说明](server/部署说明.md)。仓库不含私人世界、实际服配置、账号数据或构建缓存。历史日志链接仅在保留原始记录的工作区内可用。

基线 `carpet-156` 对应 Leaves `61984ac` 加本地已有定制和 156 项已接入行为。[基线摘要](logs/carpet-156-checks.log) 与 [Jar 校验值](logs/carpet-156-sha256.txt) 供比对。不同 Git 提交、构建时间和工具链会影响构建产物的哈希。
