# 1.21.1 整模与牵引光的渲染路径

适用 `-Pflex` 的整模、编辑窗口和三眼牵引光。环境、天空、雾、天气、世界亮度与光影包设置均由原版和玩家所选渲染器控制。此处的“开包”指 Iris 的公开 API 实际报告正在使用光影包。只安装 Iris 可以走自研路径。

## 实测版本边界

| 组件 | 本次核验对象 | 选择依据 |
| --- | --- | --- |
| Java / Minecraft / NeoForge | 21 / 1.21.1 / [21.1.269](https://maven.neoforged.net/releases/net/neoforged/neoforge/21.1.269/) | 使用该发行的客户端事件和着色器注册时机 |
| Sable | [2.0.7](https://modrinth.com/mod/sable/version/vmXpTRHT) | 发行包声明不兼容低于 0.8.14-beta.3+mc1.21.1 的 Sodium |
| Sodium | [0.8.15 NeoForge，npJ9iftz](https://modrinth.com/mod/sodium/version/npJ9iftz) | 发行包要求 NeoForge ≥21.1.262，排斥 Iris <1.8.13。另有 Veil 与 Embeddium 约束，未混装 |
| Iris | [1.8.14-beta.1 NeoForge，KduFYu4t](https://modrinth.com/mod/iris/version/KduFYu4t) | 该测试版与上述 Sodium 实际共载。Modrinth 所关联的 Sodium 0.8.13 低于 Sable 要求 |

早先试装的 Sodium 0.6.13 与 Iris 1.8.12 被加载器在 Sable 版本检查拦下。不能把只看 MC 版本号得到的组合当作兼容证据。Iris 发行描述中的 Minecraft 范围写为 `[1.21,1.21.1)`。本次 FML 4.0.46 的 `net.neoforged.fml.loading.VersionSupportMatrix` 对 1.21.1 额外纳入 1.21，且实机进入了世界。若以后换加载器，需重查该规则。未测试旧 Forge/Oculus、Fabric 或后续版本的渲染改写。

可对照 [Iris 文件元数据](https://api.modrinth.com/v2/version/KduFYu4t)、[Sodium 文件元数据](https://api.modrinth.com/v2/version/npJ9iftz) 验算 SHA-512。下列值为该次客户端文件实测，不附带第三方模组或光影包。

```text
33fddb430e16222902eac75b8b3d57c381b0f3cc729f3b56c4628df12ca108f23a0b11e2feb167923d6d14d1fc7e8ee1a977ec421b19d1951bdca74c4092b9c5  iris8.jar
6908e26136de93527135ac8985e2db6908a44f4d6177caae384a435a9cc1ca5f8f9bea8caa074ccee683284c5ee3512d30129011ae990eebacdab7a5ef8715a4  sodium8.jar
```

```sh
sha512sum iris8.jar sodium8.jar
unzip -p iris8.jar META-INF/neoforge.mods.toml
unzip -p sodium8.jar META-INF/neoforge.mods.toml
unzip -p sable-release.jar META-INF/neoforge.mods.toml
javap -public -cp iris8.jar net.irisshaders.iris.api.v0.IrisApi
javap -c -cp loader-4.0.46.jar net.neoforged.fml.loading.VersionSupportMatrix
```

## 为什么同一批顶点会消失

源码定位采用 [Iris 1.21.1 官方提交 eb7afb9](https://github.com/IrisShaders/Iris/blob/eb7afb99f747cc8ed5ee4072119539035d33cefd/build.gradle.kts#L7-L20)，时间比 Beta 1 发布早约 19 分钟。它标注 1.8.14，与本次二进制的精确构建对应关系未经发布者确认。以下说明依赖公开 API、发行版元数据和实机行为，私有源码只用于定位故障。

* [IrisConfig](https://github.com/IrisShaders/Iris/blob/eb7afb99f747cc8ed5ee4072119539035d33cefd/common/src/main/java/net/irisshaders/iris/config/IrisConfig.java#L52-L65) 默认关闭未知着色器。[MixinShaderInstance](https://github.com/IrisShaders/Iris/blob/eb7afb99f747cc8ed5ee4072119539035d33cefd/common/src/main/java/net/irisshaders/iris/mixin/MixinShaderInstance.java#L92-L120) 在管线接管世界绘制时判断是否跳过，随后 [apply/clear](https://github.com/IrisShaders/Iris/blob/eb7afb99f747cc8ed5ee4072119539035d33cefd/common/src/main/java/net/irisshaders/iris/mixin/MixinShaderInstance.java#L159-L199) 会锁定与恢复颜色和深度写入。即使上传 VBO 成功、顶点着色器能链接、控制台显示已提交，也可能一像素都没落下。
* 调整未知程序开关不能保证材质正确。[IrisRenderingPipeline](https://github.com/IrisShaders/Iris/blob/eb7afb99f747cc8ed5ee4072119539035d33cefd/common/src/main/java/net/irisshaders/iris/pipeline/IrisRenderingPipeline.java#L1351-L1362) 会把特定自定义绘制导向 [fallbackTex 对应的单独目标](https://github.com/IrisShaders/Iris/blob/eb7afb99f747cc8ed5ee4072119539035d33cefd/common/src/main/java/net/irisshaders/iris/pipeline/IrisRenderingPipeline.java#L511-L520)，无法替任意光影包生成所需的法线、材质编号、运动矢量和所有 G-buffer 附件。当前项目不要求玩家打开这个开关。
* [MixinGameRenderer](https://github.com/IrisShaders/Iris/blob/eb7afb99f747cc8ed5ee4072119539035d33cefd/common/src/main/java/net/irisshaders/iris/mixin/MixinGameRenderer.java#L55-L66) 截获 `getPositionColorShader()` 并按阶段选择 BASIC_COLOR 系列。标准顶点属性和当前阶段的标准程序需配套。只把自定义着色器的输入换成 POSITION_COLOR 无效。用 Mojang 烘焙器产出的顶点也必须选择对方认识的渲染路径。
* [Sodium 0.8.15 的 SodiumWorldRenderer](https://github.com/CaffeineMC/sodium/blob/8cd84c26d1c06a5816e9c6656945882a2e13f0a3/common/src/main/java/net/caffeinemc/mods/sodium/client/render/SodiumWorldRenderer.java#L268-L332) 分开调度区块层及方块实体。场景事件中的整模 VBO 不自动获得区块剔除、透明排序和光影包地形材质功能。当前没有把原稿拆成额外区块、方块实体或生物来获取这些功能。

## 共用边界与分级

`StormPipeline` 仅通过 [IrisApi v0](https://github.com/IrisShaders/Iris/blob/eb7afb99f747cc8ed5ee4072119539035d33cefd/common/src/api/java/net/irisshaders/iris/api/v0/IrisApi.java#L16-L63) 的 `getInstance()`、`isShaderPackInUse()`、`isRenderingShadowPass()` 查询状态。用 `MethodHandles.publicLookup()` 缓存公开方法句柄，无 Iris 时无二进制依赖。有 Iris 但查询失败时保守选标准程序，阴影阶段将无法可靠判断。这里只承诺已验证的 API 版本。

| 实际状态 | 原稿和窗口 | 牵引光 |
| --- | --- | --- |
| 原版、仅 Sodium、Iris 未开包 | 静态页放原格位置及相邻骨架帧索引。GLSL 150 在顶点阶段混合截面位置和四元数，片元处理材质 | 自研 `storm_light`。固定网格上估算眼至锥壁的弦长并计算内流光丝与稀疏粒子 |
| Iris 正在使用包 | `StormBodyCompat` 复用相同面和姿态，刚性页静态 VBO，非刚性顶点在 CPU 侧计算后提交 POSITION_COLOR，材质降为颜色近似 | `StormLightRings` 在 CPU 算出锥壁及移动色带，三头同一批标准程序，保留亮度和受伤熄灭。省略逐片元弦长和微粒 |
| [阴影通道](https://github.com/IrisShaders/Iris/blob/eb7afb99f747cc8ed5ee4072119539035d33cefd/common/src/main/java/net/irisshaders/iris/shadows/ShadowRenderer.java#L370-L390) | 检测到便跳过，防止重复绘制 | 跳过，不让光束在阴影图中写入 |
| 重载、换包、停模 | 模式改变会关闭旧网格并按新格式重新烘焙，窗口也检查模式。过渡时可能短暂不可见 | 程序由 NeoForge 重载回调更新，不缓存 Iris 内部实例。出错暂停至重载，停模时释放缓冲 |

使用 21.1.269 源码包的 `RenderLevelStageEvent.Stage.AFTER_ENTITIES` 与 `RegisterShadersEvent`。不替换区块网格构建器、不修改 FBO、没有额外全屏 pass。原稿先写不透明深度，再画只测深度、不写深度的透明光。后绘制的水、玻璃、天气和不同光影包的合成顺序仍可能改变颜色或遮挡。标准路径无法要求任意包都保留输入 alpha，亦不承诺投影阴影、反射、雾或 TAA 历史精确。

[Sodium 发行说明](https://github.com/CaffeineMC/sodium/blob/8cd84c26d1c06a5816e9c6656945882a2e13f0a3/README.md#L61-L76) 将具有新驱动的 OpenGL 4.5 硬件列入正式支持，兼容 Minecraft 3.3 的硬件也有机会运行。项目常规着色器不要求计算着色器、SSBO 或独立体积纹理。`storm_body.vsh` 的 48 个姿态矩阵、7 个调色矩阵、2 个视图投影矩阵和一个 vec4 共占 916 个标量位置，仍须在具体驱动验证编译、链接和帧时。软件光栅可验证结果和相对热点，不能据此承诺消费显卡帧率。

## 远景遮挡的取舍

普通透视矩阵 P 下，设相机空间深度 `w = -z`，`a = 1 + P.m22()`，`b = P.m32()`。当 `w` 不超过 `split = 0.50 b / a`（始终大于各视距下的 `sqrt(2) * renderDistance`），保留原始投影。更远的顶点按 C0 连续严格单调对数曲线映射：`t = log2(w / split) * 0.2`，`s = t <= 1 ? 0.95 t : 0.95 + 0.05 (1 - 1 / (1 + (t - 1)))`，`r = (a - b / split)(1 - s)`，使 NDC 深度为 `1 - r`，在切换处连续且大幅提升远景 D24 精度。标准程序无法直接改片元深度，因此 `StormDepth.project` 与 `storm_unpack.glsl` 将视空间位置沿相机射线乘以 `b / (w (a - r))`，透视除法后 x 和 y 不变；`storm_body.vsh` 与 `storm_light.vsh` 直接写入 `gl_Position.z = gl_Position.w * (1 - r)`，三处着色器由 `tools/check_storm_light.py` 统一校验。

这种方法能让数千格外的三眼、臂和已载入的实心近墙同屏，同时维持整模自身远近次序。它不会补出客户端未载入的遮挡物。原版地形超过分界后仍用原投影，深度偏差可能让稍远的原生面盖住整模。跨分界的大三角形内部、极远处的深度量化、反向 Z、正交/非标准矩阵及包自定义合成都有误差风险。数值回归 `python3 -B tools/check_storm_light.py` 覆盖远平面 32～4,096 格、89,600 个常规透视点，CPU 投影和 GLSL 公式最大 NDC 深度差约 1.19×10⁻⁷（在 `far = 4096` 跨越 `2048.0f` 指数边界处存在单点 1 ULP 的 FP32 透视除法末位舍入）。这个误差只衡量两条整模路径的一致性。

## 实机对照

探针为自写 TransitControl（单 composite 复制和 shadow），关闭允许未知程序的选项。早期只有自研程序时，成功开包后同一场的整模和光锥都消失。新增标准路径后，开启、重载、关闭均可对照。探针保持天空和原版环境的控制权，不保证每个商业或公众光影包的合成逻辑一致。

测试采用原稿 1∶1，原点 `80 1600 160`，镜头相对位置 `150 -510 3300`，看向 `0 -305 610`，FOV 48°，时刻 11500，远景冻结动作。Mesa llvmpipe LLVM 19.1.7，1280×720，视距 3，关闭垂直同步。每组预热 20 帧后，记录 100 帧或 10 秒。仅本体对照使用隔离客户端跳过光束绘制，未更改游戏权限。样本量和计时为本体/加三束光，单位毫秒。

| 1∶1 远景 | 样本 | 整帧中位数 | 整帧 P95 | 光束提交 CPU 中位数 | GL 计时中位数 |
| --- | ---: | ---: | ---: | ---: | ---: |
| 无 Sodium / Iris | 100 / 85 | 93.39 / 115.74 | 106.07 / 134.04 | 0.685 | 0.899 |
| Sodium | 91 / 71 | 108.43 / 136.92 | 134.40 / 172.98 | 0.782 | 0.105 |
| Sodium + Iris 关包 | 94 / 84 | 102.71 / 118.29 | 128.22 / 135.54 | 0.675 | 1.694 |
| Sodium + Iris 开 TransitControl | 100 / 100 | 82.33 / 84.42 | 102.85 / 101.60 | 0.497 | 0.807 |
| Sodium + Iris 开 MakeUp 9.6b | 57 / 53 | 177.89 / 191.19 | 201.18 / 217.45 | 0.565 | 2.226 |

前三项的三束远景 PNG 完全相同。第四项在 `active=true` 且 `STORM_LIGHT_COMPAT shader=basic_color` 后目检三头与三束同在，能透见躯体，锥面分层较硬。第五项用实际玩家包，三束随包的颜色处理转为偏暖的粉色，依然可见。单次试验有线程调度、软件驱动延迟和光栅覆盖干扰，不能把各行差值归因给某一渲染器。隔离探针使用 `System.nanoTime` 包围绘制提交，GL_TIME_ELAPSED 查询异步读回。即便跳过绘制，开包 GL 空测中位数仍有 0.704 ms，不能直接把 GL 时间当作真实显卡成本。判断体验优先同一路径的整帧对照和画面。

停模或切换管线后，调试日志实测自研 92 个整模 VBO、标准 53 个整模 VBO、两路径各 2 个小窗 VBO 和对应光束缓冲均为 `remaining=0`。这只验证应用层释放。同步范围见[整模观察距离](flex-stage.md#整模观察距离与离场)。

## 高速路径的边界

[Modrinth Iris 1.21.1 NeoForge 文件列表](https://api.modrinth.com/v2/project/iris/version?loaders=%5B%22neoforge%22%5D&game_versions=%5B%221.21.1%22%5D) 将 1.8.14-beta.1 标作 release，名称和版本仍为 Beta 1。上一个无 beta 名称的 1.8.12 低于 Sodium 0.8.15 的版本下限。[Sodium 列表](https://api.modrinth.com/v2/project/sodium/version?loaders=%5B%22neoforge%22%5D&game_versions=%5B%221.21.1%22%5D) 中最新发布为 0.8.15，0.8.14-beta.3 与 0.8.14 仅为版本范围候选，未实测。未经公开发行和校验的每日构建不进入默认配置。

[Sodium 0.8.15 VertexBufferWriter](https://github.com/CaffeineMC/sodium/blob/8cd84c26d1c06a5816e9c6656945882a2e13f0a3/common/src/api/java/net/caffeinemc/mods/sodium/api/vertex/buffer/VertexBufferWriter.java#L41-L83) 的 `tryOf(consumer,format)` 能检测当前消费者和顶点格式是否支持批量拷贝。`sodium$push` 要求有界连续数据和有效的 MemoryStack，调用后源内容不保证保留。它能减少逐顶点接口开销，仍须算姿态、上传 VBO 和栅格化。若场景由像素填充主导，多一份 CPU 暂存未必更快，须与直接提交实测比较。

本版 [IrisApi](https://github.com/IrisShaders/Iris/blob/eb7afb99f747cc8ed5ee4072119539035d33cefd/common/src/api/java/net/irisshaders/iris/api/v0/IrisApi.java) 提供文字顶点和若干状态入口，未见向任意活动包插入 G-buffer 程序或托管变换反馈的公共扩展点。自制整套包能单独约定合成，无法保证与玩家已有包并存。跨帧变换反馈需要独立管理光栅丢弃和 GL 状态，当前无此依赖。

## 公开接口的实机边界

Sodium 0.8.15 + Iris 1.8.14-beta.1 和未改动的 MakeUp Ultra Fast 9.6b 在 1∶1 远景实测。开包、`-Dwitherstorm.bulk=true` 后记录 `STORM_BULK active=VertexBufferWriter`，首批 8,192 个 POSITION_COLOR 顶点。仍沿用 `GameRenderer.getPositionColorShader()`。这是可选的 CPU 批写方式，不是 Iris 自定义世界程序执行许可。暂不默认开启。

[ShadowRenderer.java 469–471](https://github.com/IrisShaders/Iris/blob/eb7afb99f747cc8ed5ee4072119539035d33cefd/common/src/main/java/net/irisshaders/iris/shadows/ShadowRenderer.java#L469-L471) 调用地形渲染层。Sodium 的 [LevelRendererMixin.java 123–132](https://github.com/CaffeineMC/sodium/blob/8cd84c26d1c06a5816e9c6656945882a2e13f0a3/common/src/main/java/net/caffeinemc/mods/sodium/mixin/core/render/world/LevelRendererMixin.java#L123-L132) 继续派发事件。实测 MakeUp 有不透明、裁切、带 mipmap 的裁切和半透明四个阴影阶段，事件矩阵 p33=1。只在 AFTER_ENTITIES 计数会漏掉它们。可见性裁剪需要各自的视锥。

`StormPipeline.pack()` 未知时选择更保守的标准绘制。只有 `shadowCasting()` 明确确认活动包和阴影阶段，或 `receiving()` 明确确认活动包和非阴影阶段，才允许相应的额外受光处理。

### 眼束对附近实面的局部受光

第一轮只处理已加载、无动态形状的完整不透明面。按真实眼轴与世界第一实面作交点，在眼到交点段另测原稿实际形状，遇到未知体积不打光。受光颜色通过带深度测试的透明几何融入活动包，权重取决于眼亮度、入射角和距离。没有写入原版光照、隐形光源、方块状态或服务器授权。光影包停用、状态不明、静态量尺或受伤熄灯时不补光。可用 `-Dwitherstorm.noSpill=true` 对照。

在 1∶32、原点 (80,165,160)、MakeUp 9.6b 黄昏时，新建测试石墙 z=203，冻结同一帧比较开关此层。实机亮斑出现在 x≈80.96、y≈148.29 的石面处。新增遮挡后第一实面变为 z=198。此版本每束最多查 4,800 格，贴面半径 0.72～2.52 格。窄柱、半透明材料和已穿过镜头侧边的体积光还需要逐条光线的遮挡测试。这里检验的是局部可见颜色，未验证全局间接光。
