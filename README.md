# 凋零风暴 · Wither Storm

Minecraft Java 版 1.21.1 模组，使用 NeoForge 21.1.269 和 JDK 21。模组 ID 为 `witherstorm`。

当前版本 0.1.0 仅包含模组入口和加载日志。凋零风暴实体和玩法尚未实现。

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

在 JDK 21 下运行 `./gradlew -PsableLab runGameTestServer`，Windows PowerShell 使用 `.\gradlew.bat -PsableLab runGameTestServer`。首次运行需联网。五项测试覆盖静态对照、移动平台交互、动态增块和六段关节。详见[实测记录](docs/sable-lab.md)。

实验代码位于 `src/sableLab`。普通构建不加载 Sable，正式 JAR 也不包含测试结构。当前验证仅限服务端。
