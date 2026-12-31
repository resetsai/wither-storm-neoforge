> 历史快照。下文路径与命令针对提交 `5f15ab9`。当前工程须加 `-PlegacyTendril` 运行旧示例。

# 凋零风暴 · Wither Storm

Minecraft Java 版 1.21.1 模组，使用 NeoForge 21.1.269 和 JDK 21。模组 ID 为 `witherstorm`。

0.2.0 是可玩的单条柔性触手原型。它会摆动，能逐节生长、弯曲、伸缩和逐格挖穿。尚未实现完整首领。普通模组无需安装 Sable。

## 在游戏里看

将 `witherstorm-0.2.0.jar` 放入 Minecraft 1.21.1 的 NeoForge 实例 `mods` 目录，移走同一模组的旧版。建议在开阔地创建允许命令的创造模式测试存档。面朝北方（−Z），稍微抬头，依次输入以下指令。生成位置在你北面 22 格、偏西 7 格，触手会向东弯曲。

```mcfunction
/tendril spawn ~-7 ~-1 ~-22
/tendril grow 9
/tendril stretch 111
/tendril bend 132
```

靠近至正常挖掘距离，瞄准表皮短按左键，每次破坏一格。朝同一处连续点击可以挖穿。伤口跟随触手运动，生长、读档均保留。用 `/tendril heal` 修复，或 `/tendril remove` 移除整条触手。

| 命令 | 效果 |
| --- | --- |
| `/tendril spawn [坐标]` | 在指定位置生成，省略坐标时位于脚下 |
| `/tendril grow [节数]` | 默认加 1 节，初始 18 节，最长 36 节，每 4 游戏刻增加一节 |
| `/tendril bend <0–150>` | 设定目标弯曲角度，短而粗的触手会限制弯曲幅度，另有摆动 |
| `/tendril stretch <80–140>` | 将基础节距调整到指定百分比，弯曲和伸缩均在 30 游戏刻内过渡 |
| `/tendril cut [格子编号]` | 省略编号时沿视线选取最远 128 格内的格子，可用于远距离演示 |

指令需要权限等级 2，编辑对象按当前维度内已加载触手的根部距离选择。普通攻击无需指令权限。表皮由局部体素组成，用一个控制实体同步整条触手。当前玩家可以穿过表皮，无法站在上面、直接放置箱子或运行红石。真实方块的物理验证在独立实验中进行。

## 本地开发

安装 JDK 21，用 IntelliJ IDEA 打开工程根目录，将 Gradle JVM 设为 JDK 21。首次同步需要联网下载依赖。

| 操作 | Windows PowerShell | Linux / macOS |
| --- | --- | --- |
| 启动开发客户端 | `.\gradlew.bat runClient` | `./gradlew runClient` |
| 构建模组 | `.\gradlew.bat build` | `./gradlew build` |

启动后在模组列表中查找 Wither Storm，或在 `run/logs/latest.log` 中搜索 `Wither Storm initialized`。构建成功后可在 `build/libs/` 找到 JAR。

## 工程结构

- 模组入口位于 `src/main/java/io/github/resetsai/witherstorm/WitherStorm.java`。
- 在 `gradle.properties` 修改版本和模组信息。
- 在 `src/main/templates/META-INF/neoforge.mods.toml` 配置依赖。

工程基于 [NeoForge 官方 MDK](https://github.com/NeoForgeMDKs/MDK-1.21.1-ModDevGradle/tree/90b2b51b593c2dd1f03c6267000d2dd9c1f3cf66)，模板许可见 TEMPLATE_LICENSE.txt。

## Sable 物理实验

在 JDK 21 下运行 `./gradlew -PsableLab runGameTestServer`，Windows PowerShell 使用 `.\gradlew.bat -PsableLab runGameTestServer`。首次运行需联网。十项测试覆盖静态对照、移动平台交互、动态增块、六段关节、同步破坏与修复、网格闭合、贯穿洞命中和读档。详见[实测记录](sable-lab.md)。

实验代码位于 `src/sableLab`。普通构建不加载 Sable，正式 JAR 也不包含测试结构。客户端实测了独立触手，Sable 关节与真实方块联动在服务端测试。详见[连续表皮实现与实机复现](tendril.md)。
