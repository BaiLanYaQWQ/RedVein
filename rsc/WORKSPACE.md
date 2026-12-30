# RedVein · RSC 生电服工作区

[GitHub 仓库](https://github.com/BaiLanYaQWQ/RedVein) · [下载 R1](https://github.com/BaiLanYaQWQ/RedVein/releases/tag/v26.3-r1) · [部署与迁移](server/部署说明.md) · [验收记录](logs/redvein-26.3-checks.log) · [交接](交接文档.md)

我用 RedVein（红脉）维护自己的 RSC 生电服。Minecraft 26.3、Leaves `61984ac`、Paper #248、JDK 25。Carpet 对照 [Lophine `066b3d2`](https://github.com/LophineLabs/Lophine/tree/066b3d2e7b519005a7b04331ad2cfde545412202)，共 494 项有效配置，默认显示 482 项。见[规则索引](notes/Carpet规则索引.md)。

## 26.3 R1

分发包 `server/redvein-26.3.jar` 启动时显示 `RedVein 26.3-DEV-main@b2a3c87`。从这个目录运行 `sha256sum -c logs/redvein-26.3-sha256.txt` 核对两个 Jar。正式服未换包。

首次启动会把同目录的 `leaves.yml` 或 `Leaves.yml` 自动改名为 `redvein.yml`。如果新文件已经存在则优先使用它。两份不同的旧文件同时存在时，按[迁移说明](server/部署说明.md#从-rsc-leaves-升级)指定来源。自定义名称、原权限、`/leaves` 和 `/bot` 保留。升级时先完整备份。

## 备份位置

`backups/redvein-26.3-r1/` 保存发行附件、分发包、Git 历史和本机验收数据。在备份目录下运行 `sha256sum -c SHA256SUMS` 校验。`backups/carpet-gca-3747f8b/` 保留改名前的本地包、上一版 GitHub 的 `carpet-494` 和仅供复测的客户端模组。

| 位置 | 用途 |
| --- | --- |
| `source/README.md` | 面向本服的安装步骤和常用命令 |
| `server/` | 构建好的核心、示例、启动脚本和 `部署说明.md` |
| [`client/config/litematica.json`](client/config/litematica.json) | 仅给没有现成配置的客户端使用。已有配置的玩家只调整三个选项 |
| `source/` | Git 工作树，`main` 对应 RedVein。`origin` 指向 Leaves 上游，`redvein` 是发布仓库，`rsc` 保留旧地址 |
| `source/rsc/` | 随提交保存的说明、脚本和测试。本文件的仓库副本为 `rsc/WORKSPACE.md` |
| `gradle-home/` | 本机依赖和 wrapper 缓存 |
| `notes/testplugin/` | 仅用于隔离副本的插件和协议客户端，测试会操作方块、实体与存档 |
| `backups/` | 本机备份，包括移植前的源码包、原核心及校验值 |

## 构建和试跑

以下命令从本工作区执行。切换 Git 版本或修改补丁后，先检查生成目录的未保存改动，再重新应用补丁。用 Gradle 在构建目录生成候选包，保留 `server/` 中的已验收版本。

```bash
git -C source status --short --branch
export JAVA_HOME=/usr/lib/jvm/java-25-openjdk
export PATH="$JAVA_HOME/bin:$PATH"
export GRADLE_USER_HOME="$PWD/gradle-home"
(cd source && ./gradlew applyAllPatches && ./gradlew build :leaves-server:createBundlerJar :leaves-server:createLeavesclipJar --continue)
```

`./build.sh` 会重新构建并直接覆盖 `server/` 中的两个 Jar。验收时保留同批产物，校验值与实际发布的文件一一对应。首次试跑把 `server/redvein-26.3.jar`、`server/start.sh` 复制到全新目录再执行 `MEMORY=4G bash start.sh`。先阅读 Minecraft EULA，仅在接受后编辑测试目录里的 `eula.txt`。正式服升级前一并备份核心、插件、配置和全部世界。

## 本服设置

- 停服后在 `redvein.yml` 的 `settings.protocol` 下启用 `leaves-carpet-support`。完整 Scarpet 默认随协议开启，先检查主世界的 `scripts/`。保留受限模式时将 `leaves-carpet-full-scarpet` 设为 `false` 并重启。
- 玩家直接修改一般规则时默认临时生效，点击「永久更改」或使用 `/carpet setDefault <规则名> <值>` 保存。`carpet/general.yml` 保存一般规则。7 项共享配置以 `redvein.yml` 为准。`/bot` 和 `/player` 保留独立存档。
- `/carpet setDefault language auto` 让 GCA 和更新抑制提示跟随玩家语言。`/carpet setDefault openFakePlayerInventory true` 开启空手右击。注意生存假人的背包可被附近玩家操作。
- 新版 Litematica 的 Generic 选项打开 `entityDataSync` 和 `pasteUsingServux`，关闭 `pasteToMcFunctionFiles`。用有 `leaves.protocol.litematics` 权限的创造玩家验证。只贴可见层时选 `rendered_only`。
- 新配置默认关闭 Paper 启动版本检查。已有配置在 `config/paper-global.yml` 里设 `update-checker.enabled: false`，然后重启。
- 中文注释保存在 `LeavesConfigComments.java`。`notes/注释表-最终版.json` 用于维护叶子配置项，修改时同步两边。保存后自动去除重复注释并保留文件头。

## 版本管理

在 `source/` 中提交代码和补丁。生成的 Minecraft 源码会在重新应用补丁时重建，行为改动要保留在 `leaves-server/minecraft-patches/` 等受控目录内。工作区的说明、配置示例和测试更新后同步到 `source/rsc/`。私有配置、存档和密钥留在仓库之外。

用 `git -C source log -1 --oneline` 确认当前提交，`git -C source tag --list` 查看检查点。要重建早期版本，在空目录执行 `git -C source worktree add --detach ../baseline-494 carpet-494`，按该版本的说明构建。回滚正式服时同时恢复相应时间点的世界和配置。
