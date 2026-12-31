# M5.3 专用服启动、重开与普通包检查

**同一个隔离专用服完成了两次启动和正常停服。** [控制台记录](../logs/flex-server-results.txt)中，989 格长臂重开后沿用同一 UUID、工坊原点和姿态版本。五个漏斗均空，箱内仍有三颗钻石。两次都没有玩家在线。服主明确接受许可并只授权这一个测试实例，许可文件仅写在该实例的 `run/flex-server` 目录。

另见[旧登记保护与同服更新](flex-migration.md)。在这两次启动之后，同世界又完成两次新构建的进程级恢复。

## 本地开发服的监听设置

ModDevGradle 2.0.152 的 `RunGameTask.exec()` 在 `doFirst` 之后用 `gameDirectory` 重设工作目录。只检查 `JavaExec.workingDir` 会验证错误的配置。开发 JVM 缺省的 `online-mode` 是 false。一轮准备试验由此启动了默认新世界，短时监听所有接口的 25565 端口。发现后已停服，日志无玩家接入，未加载目标旧档。这次失败不计入上面的同世界复测。

[开发服预检](../../../gradle/flex-server.gradle)直接读取任务的 `gameDirectory`。经服主授权，本分支已将开发服默认配置切换为离线局域网模式：首次运行 `-Pflex runServer` 时，缺失的 `server.properties` 会以仅回环（`127.0.0.1`）、`online-mode=false`、`enforce-secure-profile=false`、`white-list=false`、关闭远程控制和查询的设置创建，本地 `eula.txt` 缺失或非 `eula=true` 时会自动写入 `eula=true`（不入库），回环及 RFC1918 私有局域网测试的全新 Sable 配置同时关闭额外 UDP。预检不改已有 `server.properties` 与 Sable 配置，仍拒绝空监听地址和通配地址（`0.0.0.0`/`::`），并在离线模式（`online-mode=false`）下拒绝非回环且非 RFC1918 私有局域网 IPv4 地址。普通发布 JAR、GameTest 和集成服不执行这段 Gradle 代码。

使用不启动任何 Minecraft 进程的临时 Gradle 任务复查过新目录、通配地址和显式关闭认证三组配置。只有新目录通过，另外两组保持原文件逐字节不变。随后用真实任务的最终目录和本机 TCP 监听再做了一轮交叉核对。测试服停止后，两个涉及的端口都没有监听。

## 专用服实测

使用与下方普通包相同的独立源码快照，通过 NeoForge 的 `-Pflex runServer` 开发类路径启动。[build.gradle](../../../build.gradle) 已指定 `--nogui` 和独立工作目录。两个 JVM 先后加载同一份全新测试世界 `flex-audit`，都在控制台执行 `save-all flush`、`stop`，两次进程退出码均为 0。最终服务器已关闭。

| 观测 | 首次启动 | 同一世界重开 |
| --- | --- | --- |
| 结构 | 仅一次 `FLEX_INSTALL`，工坊原点 12, 110, 0 | 自动 `FLEX_WAKE`，没有再次装配 |
| 运动 | 3 个控制点起步，5 点实测偏航 70.00°，9 点行波幅度 18.0° | 仍为 9 点，行波幅度 18.0°，姿态版本继续推进 |
| 物料 | 向 X=15 的原有漏斗放入 3 钻，转弯期间五漏斗清空，X=20 的箱子收到 3 钻 | 未投料，五漏斗为空，箱内 3 钻 |
| 红石 | 工坊拉杆切换，灯灭、亮、灭均通过原版 `if block` 查询 | 再次通过三次状态检查 |
| 释放和恢复 | v946 休眠后原版本唤醒，运行至 v1099 停服 | 从 v1099 唤醒，v1620 休眠，移除所有本次强加载 |
| 资源 | 休眠和停服各归还 4 张工作区票、0 个残留句柄 | 休眠归还 4 张票、0 个残留句柄，主世界强加载数归零 |

行波幅度取自控制状态，实测偏航取自姿势。这些记录没有逐点测量波形。漏斗验收覆盖弯折中的跨区块运输和持久化。拉杆用控制台设置，未模拟真人瞄准和点击。

### 复现步骤

只在服主已经接受许可并授权的独立实例内运行。备好与下方一致的依赖和资产缓存，给空白世界使用独立名称。以下是本轮设置。两次均保留正版认证。Sable 默认会尝试使用 UDP，本轮额外禁用该通路。

```properties
# run/flex-server/server.properties
server-ip=127.0.0.1
server-port=39362
enable-query=false
enable-rcon=false
enable-status=false
online-mode=true
enforce-secure-profile=true
white-list=true
level-name=flex-audit
level-type=minecraft:flat
generate-structures=false
pause-when-empty-seconds=-1
view-distance=6
simulation-distance=6
max-players=2
difficulty=peaceful
```

```toml
# run/flex-server/config/sable-common.toml
disable_udp_pipeline = true
attempt_udp_networking = false
```

第一次启动时配置加载器补全了 Sable 的其他默认配置，复查两个 UDP 设置仍为上述值。两个进程都打印了 `Starting Minecraft server on 127.0.0.1:39362`。首次启动后用 `ss -H -ltn 'sport = :39362'` 核对 TCP 监听仅绑定回环，最终停服后同一查询无输出。

本轮使用仅存在于隔离副本的 Gradle 初始化脚本 `console.gradle` 转发标准输入。没有改变项目构建文件。下列命令假定 Linux 能使用编号 3、4 的逻辑 CPU，且本地已有 `build/flex/moddev/minecraft_assets.properties`。新副本缺少资产索引时应通过正常依赖准备任务生成，避免跳过所需输入。

```groovy
allprojects {
    tasks.configureEach { t ->
        if (t.name == "runServer" && t instanceof org.gradle.api.tasks.JavaExec) {
            t.standardInput = System.in
            t.systemProperty("terminal.jline", "false")
            t.systemProperty("terminal.ansi", "false")
        }
    }
}
```

```sh
JAVA_TOOL_OPTIONS=-XX:ActiveProcessorCount=2 taskset --cpu-list 3,4 ./gradlew \
  --no-daemon --no-configuration-cache --console=plain --offline --max-workers=2 \
  -I console.gradle -Pflex runServer -x downloadAssets
```

1. 控制台出现 `Done` 后按[记录](../logs/flex-server-results.txt)的首轮输入分批执行。用 `forceload add 64 96 143 191` 保持主世界 30 个区块加载，等区块就绪再执行 `flex arm 80 118 160`。确认工作区加载、`flex status` 返回运行且有 4 张票，再下达弯曲与漏斗命令。
2. 等待偏航稳定后执行 `flex wave 18`。先回正再增加幅度，检查状态显示 9 点和 18.0°。按记录核实库存及红石，输入 `flex sleep`、`flex wake`，分别确认释放与唤醒。第一轮保持主世界强加载，待结构恢复运行后保存停服。
3. 同一目录再次运行启动命令。不要重新装配、投料或再次请求行波。等自动唤醒后比对 UUID、原点、版本、控制状态及五个漏斗和箱子的库存，复测红石。最后休眠，执行 `forceload remove 64 96 143 191` 及 `forceload query`，确认无剩余强加载，保存停服。

### 日志中的限制

首次使用超平坦类型且未指定自定义层列表时出现 `No key layers in MapLike[{}]`，世界仍正常生成和重开。本轮只要求测试高度空旷。两次启动均出现 Sable 查找未安装的 `create:flywheel` 的错误，未验证 Create 兼容性。环境无法获取 Yggdrasil 公钥，认证配置保持开启，没有进行玩家登录。

## 可离线复核的部分

在只包含仓库源码与构建文件的独立副本中，使用已缓存的 Gradle 依赖、JDK 21、Python 3.11 或更高版本。下面的命令不需要启动游戏或登录。首次准备依赖须使用项目固定的 NeoForge 和 Sable 版本。

```sh
./gradlew --offline --no-daemon --max-workers=2 -Pflex verifySableRelease build -x downloadAssets
jar=build/flex/libs/witherstorm-0.4.0-alpha.1.jar
python3 -B tools/verify_flex.py --jar "$jar"
sha256sum "$jar"
jdeps --multi-release 21 --ignore-missing-deps -verbose:class -filter:none "$jar" |
  awk '$2 == "->" && $3 ~ /^(net\.minecraft\.client\.|net\.neoforged\.neoforge\.client\.|com\.mojang\.blaze3d\.|io\.github\.resetsai\.witherstorm\.(RigRenderer|flex\.(FlexRenderer|FlexInput)))/ { print $1 }' |
  sort -u
pkg=io.github.resetsai.witherstorm
javap -classpath "$jar" -v "$pkg.RigRenderer" "$pkg.flex.FlexInput" \
  "$pkg.flex.FlexRenderer" "$pkg.flex.FlexRenderer\$Reload" |
  grep -E '^public final class |EventBusSubscriber\(|value=.*Dist.*CLIENT'
```

这次隔离构建限用 2 个逻辑 CPU，Temurin 21.0.13.1、Minecraft 1.21.1、NeoForge 21.1.269、Sable NeoForge 2.0.7。以下是同一个开发快照的记录。后续源码变动需重新核验，校验和仅标识本次产物。

| 观测 | 结果 |
| --- | --- |
| Gradle | `verifySableRelease` 通过，`BUILD SUCCESSFUL`，`test NO-SOURCE` |
| 普通 JAR | 255,043 字节，54 个顶层类，含内部类共 84 个 class 文件 |
| SHA-256 | `44b5cd8d9cf132e8292ff53eac89aa7d556ccb2d0a95ad88d987715f0d80e29e` |
| [verify_flex.py](../../../tools/verify_flex.py) | `PASS plain flex jar: 0.4.0-alpha.1, 54 production classes plus nested classes` |
| `jdeps` | 直接引用所列游戏客户端包的只有 RigRenderer、FlexInput、FlexRenderer、FlexRenderer$Mesh、FlexRenderer$Mesh$1 和 FlexRenderer$Reload。未见这三个类族以外的项目类静态引用它们 |
| `javap` | RigRenderer、FlexInput、FlexRenderer、FlexRenderer$Reload 的事件订阅注解均限定 `Dist.CLIENT` |

`verify_flex.py` 还会检查归档的生存及重开日志。这里只采用它的 JAR 结果。脚本核对源码类名、四个公共混入的配置、工坊维度及资源、模组元数据和依赖，拒绝开发入口、测试类、第三方字节码和嵌套 JAR。普通 `build` 的 `test NO-SOURCE` 不代表 GameTest 已执行。

`jdeps` 只看本项目 JAR 的符号引用，未传入游戏和加载器类路径，外部依赖显示 `not found` 属预期。上面的命令同时列出直接引用客户端 API 的类和引用这三个类族的内部辅助类。若出现其他类须复核引用链。静态检查无法排除运行时反射、物理端裁剪、混入失败、注册次序或本机原生库问题。

## 安装和已知限制

- 开发版的版本号为 `0.4.0-alpha.1`。客户端与专用服均使用 Java 21、Minecraft 1.21.1、NeoForge 21.1.269，双方的 `mods` 目录各放同一份普通柔性 JAR 和单独取得的 [Sable NeoForge 2.0.7](https://modrinth.com/mod/sable/version/vmXpTRHT)。[构建脚本](../../../gradle/sable-lab.gradle) 固定 Sable 的 SHA-512。普通包未捆绑 Sable。正式分发前仍需复核授权及分发说明。
- 模组元数据要求双方均有 Minecraft `[1.21.1]`、NeoForge `[21.1.269,)` 和 Sable `[2.0.7]`，本模组排在 Sable 之后。这里只验证了下限对应的加载器构建。默认 `0.3.0`、历史版和柔性版共用模组 ID `witherstorm`，不能并装。普通柔性包仍包含主源集的 `/blockrig`，新测试使用 `/flex`。
- 此快照在公共入口注册材料块和物品。柔性通道版本为 `flex9`（保留同化外观位，加入双臂头颚布局和手持通道，旧客户端需要同时更新），姿态和落脚包发往客户端，交互包发往服务端。请核对两端 JAR 校验和，版本字符串相同的开发快照也可能有不同的注册表或协议。
- 测试世界含 `witherstorm:workshop` 维度及新增方块。只用独立测试世界。保留停服后的整个世界、配置和双方 JAR 清单。回退时恢复整份备份及配套版本，尚未验证原地降级、移除模组后继续读档或从旧版迁移。

## 后续专用服手测边界

开发类路径能启动和重开，仍要在独立 NeoForge 发行实例安装普通 JAR 后重测。需另行验证两名正版客户端登录、管理权限隔离、真实菜单交互、跨维度与重连，检查不会重复消耗物品或生成掉落。客户端随动和运动纠正应按实机日志验收，不能套用[集成服双端结果](../logs/flex-pair-results.txt)。默认 UDP 通路、非回环网络、异常退出与迁移也未覆盖。旧存档的迁移和备份回退应在另一个可丢弃的副本验证。
