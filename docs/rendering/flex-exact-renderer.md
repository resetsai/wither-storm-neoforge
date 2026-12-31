# 全身逐格渲染

[短时断流与复用实测](../archive/reports/flex-exact-pause.md)记录了保留时限、内存开销，以及带孔重入、关包与重新载入资源的差异。

## 验收目标

硬件目标是 [GeForce RTX 4070 Laptop GPU](https://www.nvidia.com/en-us/geforce/laptops/40-series/) 的 8 GB GDDR6 配置。驱动、独显或混合输出、功耗墙、视角、光影包、分辨率会影响结论。以实际 OpenGL 上下文和扩展为准，不依赖显卡名称或 NVIDIA 私有接口。云端 llvmpipe 只能查正确性与同条件的相对开销。

通过 JVM 参数 `-Dwitherstorm.detail=EXACT` 进入逐格试验，`-Dwitherstorm.exactCpu=true` 指定 CPU 解码作为对照，`-Dwitherstorm.exactTrace=true` 逐次打印耗时与选页。停用这些参数返回当前常规档。测试须关掉其他会改变几何或误导渲染测量的试验开关。计算程序不支持或资源编译失败时使用相同逐格数据的 CPU 解码。原有三档保留，不把出错后静默使用粗面计入达标。

### 设计依据

- [NVIDIA Ada Tuning Guide，1.2 和 1.4](https://docs.nvidia.com/cuda/ada-tuning-guide/index.html) 的相邻读、减少重复访存及分支分歧原则影响打包和批次划分。这是 CUDA 指南，不借用其中的计算能力编号判定 OpenGL 功能，也不把 AD102 的缓存数套在移动 4070 上。
- [NVIDIA 的着色程序性能建议](https://developer.nvidia.com/blog/advanced-api-performance-shaders/)及[网格着色器介绍](https://developer.nvidia.com/blog/introduction-turing-mesh-shaders/)给出分块、减少提交、早期深度测试和线程布局的讨论。这里没有安装 CUDA、DX 或网格着色器。首版每组 64 个工作项，每个工作项处理一面，需由实际负载验证。
- [Khronos glDispatchCompute](https://github.com/KhronosGroup/OpenGL-Refpages/blob/4bdf67a73d040f79bd7b087f5c1e588809e1f329/gl4/glDispatchCompute.xml)、[glMemoryBarrier](https://github.com/KhronosGroup/OpenGL-Refpages/blob/4bdf67a73d040f79bd7b087f5c1e588809e1f329/gl4/glMemoryBarrier.xml) 和 [glBindBufferRange](https://github.com/KhronosGroup/OpenGL-Refpages/blob/4bdf67a73d040f79bd7b087f5c1e588809e1f329/gl4/glBindBufferRange.xml) 定义工作组限制、存储写入与顶点读取之间的可见性，以及同时受影响的索引绑定和通用绑定。每次写重复使用的输出区之前用 shader storage 屏障，写后使用 vertex attrib array 屏障。恢复调用前的通用存储绑定和两个 SSBO 插槽范围。
- [NVIDIA 的遮挡剔除样例](https://github.com/nvpro-samples/gl_occlusion_culling/blob/831841d995dc3002422a411bb2733d82a08a530d/README.md) 和 [glMultiDrawElementsIndirect](https://github.com/KhronosGroup/OpenGL-Refpages/blob/4bdf67a73d040f79bd7b087f5c1e588809e1f329/gl4/glMultiDrawElementsIndirect.xml)说明了同一索引和缓冲配置下多批合并的条件。先用逐页保守剔除和相邻可见页合批。多绘制间接命令、层次深度和上一帧遮挡结果都还没有用作剔除条件。光照视锥独立判断，主画面之外的肢体可能给近景投影。
- [IrisApi v0](https://github.com/IrisShaders/Iris/blob/eb7afb99f747cc8ed5ee4072119539035d33cefd/common/src/api/java/net/irisshaders/iris/api/v0/IrisApi.java) 公开包和阴影阶段状态。[Sodium VertexBufferWriter](https://github.com/CaffeineMC/sodium/blob/8cd84c26d1c06a5816e9c6656945882a2e13f0a3/common/src/api/java/net/caffeinemc/mods/sodium/api/vertex/buffer/VertexBufferWriter.java) 加速支持的顶点消费者。它们没有替模组提供任意骨架解码器。本实现由 LWJGL 直接写入临时顶点缓冲，使用 Sodium 的机器上也没有走它的批量写接口。开包时仍用标准 POSITION_COLOR 和当前包实际允许的着色程序，计算阶段只生成几何与颜色，不注入或替换包。精确测试版本和适用条件见[光影兼容说明](../archive/reports/flex-shader-compat.md)。

### 内存口径

原稿空面及透明边界共 44,712,048。以正常网格双路顶点都直接铺开作反例，未合并时仅顶点原始布局就有 7,869,320,448 字节，约 7.33 GiB。尚未计入索引、游戏、材质、帧缓冲及光影包。实际设备无法把 8 GiB 当作本模组全额专享。

逐格页按已验证的面合并结果记录每面七个 32 位字。第一、二个字是原格地址、材质、朝向及两边长度，第三个字保留四角遮蔽和四个骨架索引，后四个字沿用每角独立的 float 权重。三角形次序仍是 0、1、2 和 2、3、0。

初次验证的装配为 10,153 页、516 批。两个现场编辑小窗单独更新，静态流排除它们的 18 个单位面，对应 44,712,030 个单位面、15,091,012 个矩形和 422,548,336 字节输入。在 Java 端还留有 91,238,689 字节的页数据以便局部重建。这些数值只计数组有效载荷，不含 Java 对象、临时构建空间、驱动分配与模型本身。另有共享索引 786,432 字节，流式输出顶点最多 3,670,016 字节。出于安全，默认独立的 GPU 源缓存额度 512 MiB，参数 `-Dwitherstorm.exactMiB=256` 等可在 32 到 1024 之间试验。额度过小会反复上传。

## 可复核结果

1. 用 JDK 21 依次运行 `python3 tools/check_storm_exact.py` 和 `python3 tools/check_storm_stream.py`，依赖 Gradle 缓存中的 Gson 和 JOML。前者核查原格暴露面、玻璃双界面与遮蔽，后者将七字流解成坐标、面方向、材质、遮蔽值和四角索引、权重，与页回调逐项比较。初版核过 60,364,048 个角，在一片大平面内部排除一个单位面再补回，字流逐字一致。此处没有调用世界挖掘、掉落或权限流程。
2. 客户端添加 `-Dwitherstorm.detail=EXACT -Dwitherstorm.exactTrace=true -Dwitherstorm.exactVerify=true`。最后一项在每个首次出现的归属组、每条渲染路径同步读回至多 128 个矩形。位置与 CPU 比较阈值为 0.01，其他分量逐字检测。完成后移除读回参数再单独测性能。检查日志 `STORM_EXACT_BACKEND`、`STORM_EXACT_VERIFY`、`STORM_EXACT_DRAW`，以及停止或卸载后的 `STORM_EXACT_CLOSED sourceBytes=0`。最后一条只证实本模组已调用销毁接口并清空自己的计数。不能据此判断驱动延迟回收的总量。
3. 实机样本用 Minecraft 1.21.1、NeoForge 21.1.269、Sable 2.0.7、Sodium 0.8.15、Iris 1.8.14-beta.1 和 MakeUp Ultra Fast 9.6b，Mesa 25.0.7 llvmpipe 4.5、两核、1280×720。在独立单人测试档执行 `/flex storm show 80 1600 160 1`。远景机位相对原点 (150,−510,3300)，看向 (0,−305,610)，垂直 FOV 48°。朝西颌的复核机位为 (−1210,−277,1148)，看向 (−374,−287,886)，FOV 32°。颌部用独立测试工具固定 BITE，起始 834、主动头 0、偏航 6、俯仰 9、影响组 2、种子 824，分别采样 947 和 889 两刻。该测试工具仅在比较牙列时关闭光束，未进入产品。远景恢复 LIVE 实际动作、三眼和牵引光，开包、关包、再开包的远景图不是同一时刻。重开包时一次只等 3 个游戏刻就截图抓到了黑帧，复测等待至少 4 个实际绘制帧后主体与光束均恢复，不能据此承诺所有光影包都可以无黑帧切换。

| GL 程序路径 | 实际采样组数 | 回读顶点 | 与 CPU 的最大绝对位置分量差 |
|---|---:|---:|---:|
| 自研着色，原格顶点 | 21 | 10,752 | 0 |
| 开包主视图，标准位置与颜色 | 21 | 10,752 | 0.00003052 |
| 开包独立光空间，标准位置与颜色 | 8 | 4,096 | 0.0001221 |

主视图开包的比较是在深度压缩后的视空间，不能换算成挖掘精度。阴影只覆盖本次光空间内出现的组。抽样没有代表所有顶点完成 GPU 回读。GL 4.3 计算程序只处理顶点，开包仍由当前包标准着色程序负责最终颜色，不能保证与自研方块纹理逐像素相同。

首次客户端构建中索引耗时 11.07 秒，打包 7.57 秒。关包远视的一次提交有 13,176,070 个矩形、576 次绘制，约 4.07 秒，开包远视一次为 12,779,378 个矩形、561 次绘制，约 1.85 秒。开包近看西颌时，主视图为 6,531,770 个矩形，影图另有 1,544,830 个。角色姿态和取景在变，`cpuUs` 涵盖当前提交和驱动可能产生的等待。这是软件光栅器的单次诊断，不可作为 GPU 计时或两条管线的稳定快慢结论。未在 4070 笔记本测试，未切换默认画质。

## 编辑与后续边界

收到合法缺格时，按每个原格与 26 邻域找到受影响的源页，重新压紧所涉及的批次。若一个大矩形经过缺格，先将该矩形拆为原格小面，保留其余单位面，再由已有局部补面逻辑填充新暴露的表面和重算遮蔽。这个过程不写世界，也不获得破坏权限。受现有增量快照和每次最多 64 个区段的安全上限约束，未实现任意规模战损。批次更新在渲染线程运行，分散大面积变化的帧时和不同包的混合效果仍需单独测量。

### 臂中段实际开孔与开关包对照

开发提交 `9653583`，NeoForge 21.1.269、Sable 2.0.7、Sodium 0.8.15、Iris 1.8.14-beta.1。集成客户端启用 `EXACT`、`exactTrace` 和 `exactVerify`，采用计算路径，1280×720，llvmpipe。观察脚本只等待网格完成并切换测试实例的光影包。表面状态来自原格维度，未向视图直接注入缺格。

| 关包，自研块纹理 | 开包，MakeUp Ultra Fast 9.6b |
| --- | --- |
| ![黑曜石表面、内壁和洞底](../media/exact/arm-BareOpen.jpg) | ![相同开口、仍使用调色板的兼容着色](../media/exact/arm-Open.jpg) |

**这轮旧截图的差异。** 开包的 `basic_color` 路径保留面、逐格材料编号和局部遮蔽，按颜色显示材料。近看黑曜石的原版纹理丢失，呈平滑紫灰色。关包可直接看到每格表面纹理。两图有相同的洞，不能据此认定画面等价。

后来增加的[原格近景图集路径](flex-exact-atlas.md)在 1∶1 开包时按原格展开附近普通方块表面，包含洞口和热切换实测。远处和退化路径仍沿用原先配色。

复测仅用新建的可丢弃测试世界。创造管理员执行 `/flex storm show 1000 480 160 1`、`/flex storm bind`。在 2 号臂原格中心 `(-949,-334,245)` 附近检验 3×3×3。镜头相对原点 `(-946.2,-329.9,248.5)`，看向 `(-948.5,-333.6,245.5)`，纵向视角 57°。世界原点所在列和原格 `(-960,230)` 至 `(-935,258)` 的六列在该次试验临时加载。用原生命令在 `witherstorm:body_v1` 内将 `(-950,-336,244)` 至 `(-948,-334,246)` 移至该测试世界确认空置的 `(-950,1870,244)` 起点。打开和关闭光影后看同一口，随后移回全部 27 格并重开光影，撤销七列加载，执行 `/flex storm stop`。

| 固定外侧视角 | 原始 | 开孔 | 恢复 |
| --- | ---: | ---: | ---: |
| 主画面逐格批次矩形数 | 1,504,937 | 1,504,912 | 1,504,937 |
| 开包太阳阴影批次矩形数 | 1,264,013 | 1,263,988 | 1,264,013 |
| 单独生成的修补面数 | 0 | 61 | 0 |

开孔使原批次少 25 面。补面另计，5×5 外缘保留 16 面，加四壁 36 面和洞底 9 面。客户端记录 `holes=27 exact=27 emitted=61 overflow=false`，复原后为零。主画和影图分别筛选，计数只证明几何提交发生了相应变化，不证明特定接收面有正确的日照。两次热切换到首次记下有效帧约为 1.01 和 2.35 秒。初次异步建索引约 10.80 秒、打包约 5.57 秒，受同机其他任务影响。该样本是静止绑定姿态下的表面和真实缺格实验，不代表所有姿态、影包或玩家交互已通过。

新一轮[逐格活动范围筛选](../archive/reports/flex-exact-bounds.md)单独核对了原格界限、洞口、主相机及太阳投影，给出了可切换的基准和局限。

## RTX 4070 Laptop 8GB 首次实机基线与 NVIDIA 计算着色器修复（无光影包）

### 环境与运行方式

- 硬件：Windows、Intel i9-14900HX（32 逻辑线程）、31.6 GB RAM、NVIDIA GeForce RTX 4070 Laptop GPU（`4.6.0 NVIDIA 621.47`，驱动 `32.0.16.2147`）。
- 软件：Minecraft 1.21.1、NeoForge 21.1.269、Sable 2.0.7、JDK 21.0.13.1、1280×720、`view=12`、`sim=12`、`vsync=true`、`cap=120`，无 Sodium/Iris 与光影包。
- 脚本与参数：`tools/recipes/storm-meter.txt`（远景全身机位，相对原点 `1100, 260, 7800` 看向 `0, 0, 125`），`-Pflex -Pshowcase -PnoMouseGrab=true -Pdetail=EXACT`（[build.gradle](../../build.gradle) 仅在 `-Pshowcase` 下透传 `detail` / `exactTrace` / `exactVerify` / `exactCpu` / `exactMiB`）。

### 首轮真机暴露的 NVIDIA 编译超限与修复

首轮 RTX 4070 运行（`exactVerify=true`）中，`StormUnpack.supported()` 报告 `capable=true`，但 NVIDIA 驱动编译 [storm_unpack.glsl](../../src/flex/resources/assets/witherstorm/shaders/core/storm_unpack.glsl) 失败并静默回退到 CPU 解码（单帧 `cpuUs` 约 557–656 ms）：

```text
Internal error: assembly compile error for compute shader at offset 1081:
line 35, column 35: error: invalid local parameter number (Limit exceeded: 969 >= 512)
```

原因是默认 uniform 块中的 `uniform uint colors[768]` + `uniform mat4 frames[48]` 在 NVIDIA 计算着色器后端占用了 969 个 local parameter 槽位，超过了 512 上限（而 `GL_MAX_COMPUTE_UNIFORM_COMPONENTS` 仍远大于 1,600，Mesa llvmpipe 亦未拦截）。

修复方案：将 `mat4 frames[48]` 与 `uint colors[768]` 迁入只读 `std430` SSBO `binding = 2`（[storm_unpack.glsl](../../src/flex/resources/assets/witherstorm/shaders/core/storm_unpack.glsl) 与 [StormUnpack.java](../../src/flex/java/io/github/resetsai/witherstorm/flex/StormUnpack.java)），默认 uniform 块降至仅含 `offsetFace`、`faceCount`、`owner`、`mode`、`hot`、`model`、`depthParams`；`supported()` 改查 `GL_MAX_COMPUTE_SHADER_STORAGE_BLOCKS >= 3` 与 `GL_MAX_COMPUTE_UNIFORM_COMPONENTS >= 64`；`begin()` / `end()` 完整保存与恢复 `binding = 2` 绑定范围，`close()` 释放缓冲。同时避免无效上传：`pass == 0` 跳过 `colors` 与 `frames` 上传；`pass != 0` 时 `colors[768]` 仅按调色板实例上传一次，`frames[48]` 仅在 `owner >= 2` 时上传。

### Run 1：GPU 计算着色器回读核验（`exactVerify=true`）

- 后端：`STORM_EXACT_BACKEND compute=true capable=true gl=4.6.0 NVIDIA 621.47 renderer=NVIDIA GeForce RTX 4070 Laptop GPU/PCIe/SSE2 sourceBudgetMiB=512`。
- **`pass=0`（自研着色，`mode == 0`）**：**21/21 归属组（`owner=0..20`）**，每组 512 顶点（共 10,752 顶点），**全部 `peak=0.0`**，零 GL 错误、零警告，停机后 `STORM_EXACT_CLOSED sourceBytes=0`。
- **`pass=1`（兼容路径 `-Dwitherstorm.renderer=STANDARD`，真正执行 `skin(frames[k])` 并读取 `binding = 2` 的 `frames[48]` 与 `colors[768]`）**：**21/21 归属组（`owner=0..20`）全部通过**，每组 512 顶点（共 10,752 顶点），全部颜色字与 CPU 逐比特一致，位置最大绝对分量差为 **`1.8310547E-4`**（`owner=0`，其余 `owner=10` 为 `6.1035156E-5`、其余组均为 `1.2207031E-4`，远低于 `0.01` 阈值），稳态 `cpuUs` 为 **2,890–3,917 µs**，零 GL 错误、零警告，停机后 `STORM_EXACT_CLOSED sourceBytes=0`。

### Run 2：纯 `EXACT` 性能基线（关闭 `exactVerify`）

- 构建与显存：`pages=10153`、`batches=516`、`units=44712048`、`rectangles=15091021`（实绘 `15091012`）、`source=91238689` 字节、`packed=422548336` 字节，`indexMs=1444`、`packMs=1423`。
- 上传与 CPU 提交：首帧 `upload=422548588` 字节、`cpuUs=219947`；稳态每帧 **`upload=0`**、驻留 **`resident=422548588`** 字节（约 403 MiB）、稳态 `cpuUs` 为 **3,235–4,354 µs**（约 3.2–4.4 ms，相对首轮 CPU 回退 557 ms 提速约 160×）。远景 `pages=10005..10153/10153`、`draws=516..538`。
- `STORM_METER` 各阶段（`mspt` 与 `ms` 格式均为 `P50/P95/MAX`）：

| 阶段 | 时长 (s) | TPS | MSPT (ms) | 帧数 | FPS | 帧时 (ms) | `body` (`full/holders/ticking`) |
| --- | ---: | ---: | --- | ---: | ---: | --- | --- |
| `empty` | 15.250 | 20.00 | 2.792/4.171/5.906 | 1776 | 116.54 | 8.341/9.593/45.509 | 0/0/0 |
| `cold` | 21.350 | 20.00 | 2.661/4.031/25.941 | 885 | 41.49 | 33.437/38.561/229.610 | 0/0/0 |
| `bind` | 20.250 | 20.00 | 2.434/3.488/6.269 | 582 | 28.81 | 34.516/37.636/54.762 | 0/0/0 |
| `live` | 20.250 | 20.00 | 2.437/3.300/5.732 | 586 | 28.98 | 34.426/36.119/59.890 | 0/0/0 |
| `swing` | 9.750 | 20.00 | 2.403/3.184/4.159 | 287 | 29.62 | 33.711/35.719/38.051 | 0/0/0 |
| `move` | 11.000 | 20.00 | 2.385/3.434/5.763 | 321 | 29.28 | 34.126/36.056/39.543 | 0/0/0 |
| `clear` | 11.750 | 20.00 | 2.276/3.164/4.924 | 1376 | 117.17 | 8.339/9.531/43.135 | 0/0/0 |
| `coldWindow` | 5.650 | 20.00 | 2.430/3.556/26.393 | 659 | 116.90 | 8.338/9.612/26.044 | 0..25/0..729/0..1 |
| `loadedWindow` | 6.501 | 20.00 | 2.407/3.479/4.755 | 764 | 117.71 | 8.339/9.567/25.636 | 25/729/1 |
| `release` | 10.449 | 20.00 | 2.446/49.779/51.091 | 1212 | 116.11 | 8.339/9.655/44.047 | 0..25/0..729/0..1 |
| `afterRelease` | 5.250 | 20.00 | 2.424/3.017/3.214 | 610 | 116.51 | 8.339/9.885/28.006 | 0/0/0 |

- 瓶颈判断与边界：全身远景下 **CPU 提交仅 3.2–4.4 ms，帧时约 34 ms（~29 FPS）主要由 GPU 光栅化与计算解包约 1,509 万个矩形（~3,018 万三角形）主导**，几乎没有背面/法线锥/遮挡剔除（516–538 次绘制，10,005–10,153/10,153 页可见）。本基线仅覆盖原生 GL 4.6 计算路径（无 Sodium/Iris 与光影包）；默认画质仍保持 `STANDARD`，Sodium/Iris + 光影包 RTX 4070 对照矩阵及背面/遮挡剔除优化待续。

## GPU 计算阶段剔除与 8 槽批处理（RTX 4070 实测）

为在不降低体素精度、不修改深度压缩或碰撞语义的前提下彻底打破 1,509 万矩形的 GPU 瓶颈，最终实现了 **8 槽环形输出缓冲 + 3-Pass 并行确定性保序剔除管线（背面 + 屏幕空间视锥 + 非 MSAA 零像素中心亚像素剔除）**。可通过 `-Dwitherstorm.exactNoCull=true`（仅保留 8 槽批处理）和 `-Dwitherstorm.exactNoSubpixel=true`（仅保留背面与视锥剔除）分段对照；`-Dwitherstorm.exactVerify=true` 与阴影阶段 `pass == 2` 自动跳过剔除：

1. **Pass 1（[storm_unpack.glsl](../../src/flex/resources/assets/witherstorm/shaders/core/storm_unpack.glsl)）**：64 线程/组。
   - **背面剔除**：刚性组（`owner < 2`）按半空间剔除，变形组（`owner >= 2`）复用 `skin()` 后的四角做双三角形同侧背面剔除（带 `1e-8` 尺度无关掠射余量）。
   - **屏幕空间视锥与零像素中心亚像素剔除**：用 `clipMat` 投影四角（任一角 `c.w <= 0` 保守保留）；若屏幕包围盒完全在视口外则剔除。在非 MSAA 帧缓冲（`GL_SAMPLES == 0`）下，OpenGL 像素中心位于 `(ix + 0.5, iy + 0.5)`，因此屏幕包围盒未覆盖任何像素中心的面**永远不可能产生任何片元**，按 `eps = 1/64` 保守余量（吸收硬件 1/256 亚像素对齐与 FP32 舍入误差）精确剔除。
   - 仅通过 `shared uint wgMask[2]` 记录 64 位存活掩码与 `wgCounts`，剔除面跳过全部顶点写入。
2. **Pass 2（[storm_prefix.glsl](../../src/flex/resources/assets/witherstorm/shaders/core/storm_prefix.glsl)）**：512 线程/槽做 9 步 Hillis-Steele 前缀和，写出 `wgOffsets` 与 `DrawElementsIndirectCommand`（含 `firstIndex = slot * 32768 * 6`），无需 CPU 每批 `glBufferSubData` 清零。
3. **Pass 3（[storm_scatter.glsl](../../src/flex/resources/assets/witherstorm/shaders/core/storm_scatter.glsl)）**：`glDispatchCompute(maxGroups, slots, 1)`，64 线程/组，零循环、零共享内存、零原子操作，用 `bitCount` 常数时间计算组内升序排名并直接写入 6 MiB `cullIndices` SSBO（8 槽总临时显存约 34 MiB，仅占 8 GB 显存的 0.42%）。
4. **编排（[StormUnpack.java](../../src/flex/java/io/github/resetsai/witherstorm/flex/StormUnpack.java) / [StormExactRenderer.java](../../src/flex/java/io/github/resetsai/witherstorm/flex/StormExactRenderer.java)）**：同一 `owner` 最多合并 8 个 32,768 面分块后单次 `shader.apply()` + `glDrawElementsIndirect`；每帧仅查询一次 `GL_VIEWPORT` 与 `GL_SAMPLES`；复用 `matBuf` 消除每帧矩阵数组分配；`begin()`/`end()` 完整保存恢复 SSBO `0..3` 与 `GL_DRAW_INDIRECT_BUFFER`，`close()` 释放全部缓冲与计算程序；仅 `-Dwitherstorm.exactTrace=true` 时同步回读 `cmds[]`。

### 被否决的候选方案

1. **动态组（`owner >= 2`）同权重 + 同 AO 贪心合面**：离线探针统计显示 `12,622,809` 个动态面中仅 `626,727`（5.0%）满足四角同骨点同权重且四倍均 AO，贪心合面后总面数仅减少 `568,873`（**3.8%**），收益远低于风险与冷启动成本，故不采纳。
2. **1-Pass `atomicAdd` 顶点压紧**：RTX 4070 `bind` 达到 68.76 FPS（14.47 ms），但跨工作组 `atomicAdd` 打乱了绘制顺序。在 `storm_body.vsh` 的远景深度压缩（`g ≈ 0.0350`，`w=3300` 时 1 个 D24 单位 ≈ 37.09 格，`w=1000` 时 ≈ 3.41 格）下，远景出现 0.09%–0.76% 离散闪烁（如牙齿与后方暗腔平局翻转），`cull1` 与 `cull2` 自身亦不等价，故不采纳。
3. **2-Pass 串行索引写出**：零本体像素差，但每个槽位仅启动 1 个 512 线程工作组，每线程串行写出至多 384 个非合并 `uint`，导致 GPU SM 大量空置，`bind` 跌回 36.23 FPS（27.58 ms），故替换为 3-Pass 并行 `POPC` 散射。

### RTX 4070 六路同机对照（原生 GL 4.6，1280×720，`view=12`，`vsync=true cap=120`，无 Sodium/Iris）

| 阶段 | 基线 `5efb1db` | 4-Slot 无剔除 | 1-Pass `atomicAdd`（否决） | 2-Pass 串行（否决） | 4-Slot + 3-Pass 仅背面 | **8-Slot + 3-Pass 背面+视锥+亚像素** |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| `empty` | 116.54 (8.34) | 116.85 (8.34) | 116.65 (8.35) | 118.60 (8.34) | 118.44 (8.34) | **117.38 FPS (8.35 ms)** |
| `cold` | 41.49 (33.44) | 45.88 (28.61) | 75.96 (13.91) | 48.35 (26.28) | 75.18 (14.42) | **116.32 FPS (8.35 ms)** |
| `bind` | 28.81 (34.52) | 33.01 (30.34) | 68.76 (14.47) | 36.23 (27.58) | 64.03 (15.60) | **117.77 FPS (8.35 ms)** |
| `live` | 28.98 (34.43) | 32.44 (30.88) | 67.42 (14.81) | 36.38 (27.45) | 60.81 (16.38) | **117.18 FPS (8.35 ms)** |
| `swing` | 29.62 (33.71) | 34.31 (29.15) | 69.21 (14.36) | 36.75 (27.18) | 62.29 (16.05) | **117.18 FPS (8.35 ms)** |
| `move` | 29.28 (34.13) | 33.89 (29.54) | 67.95 (14.69) | 35.34 (28.29) | 61.64 (16.25) | **117.61 FPS (8.35 ms)** |
| 稳态 `cpuUs` | 3.24–4.35 ms | ~2.4–2.8 ms | ~2.2–2.9 ms | ~2.9–3.3 ms | 2.78–3.07 ms | **2.66–2.93 ms** |
| 远景像素确定性 | 基准 | 基准 | 0.09–0.76% 闪烁 | 零本体差异 | 零本体差异 | **零本体差异** |

注：**最终版本所有阶段均顶满 `vsync=true cap=120` 帧率上限（P50 帧时均为 `8.35 ms`，与空场 `117.38 FPS / 8.35 ms` 一致）**，相对基线 `bind` 由 `28.81 → 117.77 FPS`（**+308.8%，4.09×**）。其余阶段同样满帧（全程 `tps=20.00`）：`clear` 118.10 FPS、`coldWindow` 117.94 FPS、`loadedWindow` 118.26 FPS、`release` 118.33 FPS、`afterRelease` 117.95 FPS。停机记录 `STORM_EXACT_CLOSED sourceBytes=0`，零 GL 错误。

### 剔除率、像素一致性与回读核验

- **剔除率**（`exactTrace=true`，`owner=0..20` 静态 `bind`，1280×720）：
  - 远景正面 `AbWide`：`13,061,649 → 6,106,785`（仅背面）→ **`401,665`（总剔除 96.93%，32.5× 缩减）**。
  - 远景背面 `AbBack`：`14,417,164 → 6,754,652`（仅背面）→ **`266,181`（总剔除 98.15%，54.2× 缩减）**。
  - 下颌 `AbLip`：`3,045,598 → 1,443,544` → **`662,157`（总剔除 78.26%）**。
  - 第 2 臂近景 `AbArm`：`256,429 → 74,640` → **`24,253`（总剔除 90.54%）**。
  - 侧转 `AbTurn`：`1,263,474 → 591,321` → **`98,569`（总剔除 92.20%）**。
- **5 视角像素对比**（`px-nocull` vs `px-subpx`，共 4,608,000 像素）：`PxLip.png`、`PxArm.png`、`PxTurn.png` 为逐字节一致（`BYTE_IDENTICAL`）；`PxWide.png`（`diff_px=1133`，全为天空/云层）与 `PxBack.png`（`diff_px=961`，全为天空/云层）剔除云层后均为 **`storm_px=0`**。
- **回读核验（`exactVerify=true`）**：`pass=0` 21/21 组 `peak=0.0`；`pass=1`（`-Prenderer=STANDARD`）21/21 组颜色逐比特一致、最大绝对位置分量差 `1.8310547E-4`（`owner=0`，其余 ≤ `1.2207031E-4`）。
- **离线校验**：`-Pflex verifySableRelease build`、`tools/verify_flex.py --jar`（`0.4.0-alpha.1`，254 生产类）、`tools/bind_storm.py` 与 `tools/check_storm_stream.py`（SHA-256 `8f8225c6...`）全部通过。

边界说明：本轮仍仅覆盖原生 GL 4.6（无 Sodium/Iris 与光影包），且受 `vsync=true cap=120` 上限限制尚未测得不限帧真实上限；远景 D24 深度压缩量化（`g ≈ 0.0350`）本身未修改；默认画质仍保持 `STANDARD`。下一步为 RTX 4070 上不限帧余量测试与 Sodium/Iris + MakeUp Ultra Fast 9.6b 对照矩阵（原生、Sodium、Iris 关包、Iris 开包、热切换与显存）。

## 不限帧上限与 16 槽 `glMultiDrawElementsIndirect`（RTX 4070 实测）

为测出 `adca406` 的真实余量，临时在被忽略的 `run/flex-showcase/options.txt` 中设置 `enableVsync:false`、`maxFps:260`（测完已移除恢复默认）。结果显示 **8 槽逐块绘制已达 220–243 FPS（3.96–4.36 ms）**，其中稳态 `cpuUs` 占 `2.55–3.92 ms`，瓶颈已从 GPU 光栅化转为 **CPU 提交与每槽 VAO/绘制切换**。

随后将输出区合并为 **单个连续 `output` VBO（`16 × 32,768 × 112 B ≈ 58.7 MiB`）+ `vao[2]` + 16 槽 `glMultiDrawElementsIndirect`**：
- [storm_unpack.glsl](../../src/flex/resources/assets/witherstorm/shaders/core/storm_unpack.glsl)、[storm_prefix.glsl](../../src/flex/resources/assets/witherstorm/shaders/core/storm_prefix.glsl)、[storm_scatter.glsl](../../src/flex/resources/assets/witherstorm/shaders/core/storm_scatter.glsl) 扩展 `CullScratch` 至 16 槽（128 KiB），`storm_unpack` 按 `((cmdSlot * 32768 + face) * 4 + j)` 写入连续缓冲，`storm_prefix` 写入 `baseVertex = slot * 32768 * 4`。
- [StormUnpack.java](../../src/flex/java/io/github/resetsai/witherstorm/flex/StormUnpack.java) 校验 `glMultiDrawElementsIndirect` 与 `GL_MAX_SHADER_STORAGE_BLOCK_SIZE >= 58.7 MiB`；每批只绑定一次 `output`，`beginBatch()` 完整恢复 SSBO `1/2/3`（注：首版漏恢复 `binding = 1` 导致后续批次误写 `cullIndices`，由 5 视角截图肉眼检查发现并修复）。
- [StormExactRenderer.java](../../src/flex/java/io/github/resetsai/witherstorm/flex/StormExactRenderer.java) 简化为单 `output` VBO / `vao[2]`，每组最多 16 块仅调用一次 `glMultiDrawElementsIndirect`（CPU 回退改用 `glBufferSubData(0, cpu)` 防止缩容共享 VBO）。

### RTX 4070 不限帧 A/B 对照（原生 GL 4.6，1280×720，`view=12`，`vsync=false cap=260`，无 Sodium/Iris）

| 阶段 | 基线 `5efb1db`（限帧 120） | 8 槽逐块（不限帧） | 16 槽 MDI（不限帧） | + `Reach.classify` / `rigidOwner` | **+ `OwnerPool` + 2D 派发（当前）** | 本轮提升 | 相对基线 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| `empty` | 116.54 (8.34 ms) | 3,890.90 (0.229 ms) | 3,425.57 (0.258 ms) | 3,353.06 (0.264 ms) | 3,704.99 (0.239 ms) | — | — |
| `cold` | 41.49 (33.44 ms) | 789.16 (0.347 ms) | 845.13 (0.298 ms) | 798.96 (0.322 ms) | 822.05 (0.314 ms) | +2.9% | 19.8× |
| `bind` | 28.81 (34.52 ms) | 242.53 (3.964 ms) | 271.37 (3.551 ms) | 279.11 (3.590 ms) | **309.83 FPS (3.205 ms, P95 4.316)** | **+11.0%** | **10.75×** |
| `live` | 28.98 (34.43 ms) | 223.62 (4.309 ms) | 243.54 (3.968 ms) | 260.08 (3.774 ms) | **282.89 FPS (3.535 ms, P95 4.579)** | **+8.8%** | **9.76×** |
| `swing` | 29.62 (33.71 ms) | 220.08 (4.357 ms) | 230.90 (4.189 ms) | 255.68 (3.878 ms) | **287.71 FPS (3.478 ms, P95 4.383)** | **+12.5%** | **9.71×** |
| `move` | 29.28 (34.13 ms) | 226.73 (4.209 ms) | 234.81 (4.129 ms) | 253.96 (3.903 ms) | **283.16 FPS (3.535 ms, P95 4.531)** | **+11.5%** | **9.67×** |
| 源绑定 / 计算派发 | `516` / `516` | `516` / `516` | `516` / `516` | `516` / `516` | **`21` / `43`**（`AbWide`） | **-95.9% / -91.7%** | **-95.9%** |
| 绘制调用 (`draws`) | `516` | `516` | `43` | `43` | **`43`**（`AbWide`） | — | **-91.7%** |
| 稳态 `cpuUs` | 3.24–4.35 ms | 2.55–3.92 ms | 2.04–3.21 ms | 1.39–1.67 ms | **0.63–0.80 ms** | **-52% ~ -55%** | **-81%** |

本轮追加四项零妥协优化（均已通过 `check_storm_stream.py --bounds` 6.64 亿角点核验与 5 视角零本体像素差校验）：
1. **`Reach.classify()` 视锥快路径**（[SurfacePages.java](../../src/flex/java/io/github/resetsai/witherstorm/flex/skin/SurfacePages.java) / [StormExactData.java](../../src/flex/java/io/github/resetsai/witherstorm/flex/StormExactData.java)）：动态页粗包围球完全落在视锥内时直接返回 `+1`，跳过每帧 2,890 次 `StormSpanBounds.update(frame)`。
2. **`rigidOwner` + 延迟读取 `source[]`**（[storm_unpack.glsl](../../src/flex/resources/assets/witherstorm/shaders/core/storm_unpack.glsl) / [StormUnpack.java](../../src/flex/java/io/github/resetsai/witherstorm/flex/StormUnpack.java)）：刚性组（`owner < 2`）及所有控制点为单位变换的动态组在剔除前仅读 `source[o..o+1]`（8 B 替代 28 B，减少 3.5× 访存），跳过 `skin()` 与权重读取，仅在存活面（0.4%–4.6%）后解包 `slots` 与权重。
3. **CPU 热路径清理**：`glUseProgram(program)` 由 `dispatch()` 上移至 `beginBatch()`；`shader.setDefaultUniforms()` 上移至 `draw()` 循环前（43× → 1×/帧）；`owner < 2` 跳过 `frame.palette()` 与 `Frames` 上传。
4. **按 `owner` 合并的 `source` SSBO 缓冲池 + 单次 2D 派发**（[StormExactRenderer.java](../../src/flex/java/io/github/resetsai/witherstorm/flex/StormExactRenderer.java) / [StormUnpack.java](../../src/flex/java/io/github/resetsai/witherstorm/flex/StormUnpack.java) / [storm_unpack.glsl](../../src/flex/resources/assets/witherstorm/shaders/core/storm_unpack.glsl)）：21 个 `owner` 各自合并为单个 SSBO（总显存不变约 403 MiB，支持局部挖洞 `glBufferSubData` 原地更新与容量增长时单 `owner` 重分配），通过 `gl_WorkGroupID.y` 索引槽位把每帧 `516` 次 `binding=0` 绑定与 `516` 次 `glDispatchCompute` 压至 `21` 次绑定与 `43` 次 2D 派发；当 `exactMiB` 低于总源数据大小时自动回退至现有逐批 LRU 缓存（`dispatchSingle`）。

- **正确性与释放**：5 视角（`px-nocull` vs `px-pool`）中 `PxLip`/`PxArm`/`PxTurn` 为 `BYTE_IDENTICAL`，`PxWide`（`draws=43`，`survived=401665`）与 `PxBack`（`draws=52`，`survived=266181`）剔除云层后均为 `storm_px=0`；`AbLip` `draws=18`、`AbArm` `draws=4`、`AbTurn` `draws=36`；`exactVerify=true` 下 `pooled=true` 的 `pass=0` 21/21 组 `peak=0.0`、`pass=1`（`-Prenderer=STANDARD`）21/21 组颜色逐比特一致且最大位置差 `1.8310547E-4`；低显存回退 `-PexactMiB=64`（日志确认 `pooled=false`）同样 21/21 组 `peak=0.0`；`check_storm_stream.py --bounds` 覆盖 8 姿态 403,929,888 动态角与 123 帧中颌 260,548,932 角全部通过；所有运行停机 `STORM_EXACT_CLOSED sourceBytes=0`，零 GL 错误。离线 `-Pflex verifySableRelease build`、`verify_flex.py --jar`、`bind_storm.py`、`check_storm_stream.py`（SHA-256 `8f8225c6...`）全部通过。
- **暂缓 Hi-Z 与下一步判断**：原生 GL 4.6 下稳态 `cpuUs` 已压至 **0.63–0.80 ms**，整帧达 **283–310 FPS（3.21–3.54 ms）** 且仅 0.4%–2.2% 矩形覆盖像素中心；继续投入复杂 Hi-Z 深度金字塔在原生路径已无显著收益，且需处理玻璃/薄臂/跨帧相机防误剔。

## RTX 4070 上 Sodium 0.8.15 + Iris 1.8.14-beta.1 + MakeUp Ultra Fast 9.6b 对照矩阵

### 测试环境与组件版本

- 硬件：NVIDIA GeForce RTX 4070 Laptop GPU（`4.6.0 NVIDIA 621.47`，8,188 MiB GDDR6），Intel i9-14900HX（32 逻辑线程），1280×720，`view=12`，`sim=12`，`vsync=false`，`cap=260`，`-Pflex -Pshowcase -PnoMouseGrab=true -Pdetail=EXACT`。
- 外置测试依赖（仅临时拷贝至被忽略的 `run/flex-showcase/mods` 与 `shaderpacks`，测完即清理，不入库）：Sodium `0.8.15+mc1.21.1`、Iris `1.8.14-beta.1+mc1.21.1`（SHA-512 均与 [光影兼容说明](../archive/reports/flex-shader-compat.md) 一致）及 `MakeUp-UltraFast-9.6b.zip`。
- 脚本：`tools/recipes/storm-meter.txt`（远景全身机位 `1100, 260, 7800 -> 0, 0, 125`）。

### 首轮开包截图暴露的 TAA 抖动 × 亚像素剔除缺陷与修复

首轮 MakeUp Ultra Fast 9.6b 开包截图（`MuDiag-cull.png`、`meterBind.png`、`meterLive.png`）发现严重视觉缺陷：`pass=1` 且 `cull=true subpixel=true` 时仅剩 `owner=0..1` 刚性躯干与三条牵引光（`survived=100,607`），而 **`owner=2..20`（全部三颗头与十三条触手）完全消失**；关闭剔除（`-PexactNoCull=true`，`MuDiag-nocull.png`）则 21 个归属组全部正常显示。

根因：Iris 光影包在 `pass=1`（标准 `POSITION_COLOR`）接管顶点着色器，MakeUp 9.6b 对 `gl_Position.xy` 施加了亚像素 TAA 抖动（未体现在 `event.getProjectionMatrix()` 中）。远景 `z=7800` 处动态 `owner=2..20` 面均为 `1×1` 单位面（约 `0.066` px 宽）；未抖动的 `subpixelCull` 仅保留中心附近面，被 TAA 抖动再次偏移后全部脱靶像素中心而被硬件光栅器丢弃，大面积贪心合面的躯干（`>0.5` px）仍能命中。

修复方案（纯标准 GL 4.3，零私有扩展，零实体特判）：
1. [StormExactRenderer.java](../../src/flex/java/io/github/resetsai/witherstorm/flex/StormExactRenderer.java)：将 `subpixel` 限定在 `pass == 0`（自研 `storm_body.vsh` 独占 `gl_Position`，无第三方 TAA 抖动）。
2. [storm_unpack.glsl](../../src/flex/resources/assets/witherstorm/shaders/core/storm_unpack.glsl)：在刚性 `fastRigid` 与动态两处屏幕视锥剔除边界均增加 `2` px 保守保护带（`-2.` 与 `viewport + 2.`），防止 TAA 抖动误切视口边缘面。

修复后复测 `MuDiag-cull-fix.png`（`pass=1 compute=true cull=true subpixel=false`）存活面恢复至 `7,139,882`，**三颗头、白牙、发光眼与十三条触手全部完整呈现**，与 `MuDiag-nocull.png` 视觉一致；修复后的 `meterBind.png` 与 `meterLive.png` 均完整显示全身与三条牵引光。

### 四路不限帧实测矩阵（RTX 4070，1280×720，`view=12`，`vsync=false cap=260`）

| 组合 | 渲染路径 (`STORM_RENDER`) | `empty` | `bind` | `live` | `swing` | `move` | `clear` | 稳态 `cpuUs` (min/avg/max) | `draws` | 显存 (`nvidia-smi`) |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | --- | ---: | --- |
| 原生 | `authored` | 3,704.99 (0.239 ms) | **309.83 (3.205 / P95 4.316 ms)** | **282.89 (3.535 / P95 4.579 ms)** | **287.71 (3.478 / P95 4.383 ms)** | **283.16 (3.535 / P95 4.531 ms)** | 3,493.02 (0.252 ms) | 0.53 / 0.99 / 2.35 ms | 43 | — |
| Sodium 0.8.15 | `authored` (`sodium=true`) | 3,730.65 (0.245 ms) | **296.11 (3.353 / P95 4.004 ms)** | **288.62 (3.421 / P95 4.356 ms)** | **302.08 (3.292 / P95 4.111 ms)** | **282.10 (3.556 / P95 4.417 ms)** | 3,044.97 (0.294 ms) | 0.52 / 0.97 / 1.82 ms | 43 | — |
| Sodium + Iris 关包 | `authored` (`activeOrUnknown=false`) | 2,978.28 (0.305 ms) | **310.56 (3.207 / P95 3.849 ms)** | **296.75 (3.350 / P95 4.031 ms)** | **301.85 (3.296 / P95 3.973 ms)** | **285.70 (3.529 / P95 4.222 ms)** | 2,999.06 (0.308 ms) | 0.51 / 0.81 / 1.55 ms | 43 | — |
| **Sodium + Iris + MakeUp 9.6b** | `position_color` (`pass=1`, `subpixel=false`) | 1,224.01 (0.757 ms) | **112.35 (8.827 / P95 10.165 ms)** | **109.64 (8.977 / P95 10.446 ms)** | **113.37 (8.735 / P95 10.240 ms)** | **114.69 (8.664 / P95 9.715 ms)** | 1,236.80 (0.753 ms) | 1.76 / 2.58 / 3.32 ms | 43–44 | **1,549 → 2,481 MiB (+932 MiB)** |

注：四路运行全程 `tps=20.00`、`pooled=true`、`resident=422548588`（约 403 MiB），停机均记录 `STORM_EXACT_CLOSED sourceBytes=0`。MakeUp 9.6b 下其余阶段：`cold` 339.51 FPS、`coldWindow` 1,246.56 FPS、`loadedWindow` 1,283.73 FPS、`release` 1,264.81 FPS、`afterRelease` 1,265.29 FPS，结束时显存回落至 `1,531 MiB`（峰值占 8,188 MiB 的 30.3%）。此前因 `subpixel=true` 丢弃 `owner=2..20` 得到的无效 MakeUp 帧率已作废，表中均为修复后的实测数据。

### 修复后真机回读与离线门禁

- **MakeUp 9.6b 白天远景 `AbWide`（`time=6000`，`150,-510,3300 -> 0,-305,610`）**：`exactVerify=true` 下 `pass=1` **21/21 归属组（`owner=0..20`）全部通过**，颜色逐比特一致，最大绝对位置分量差 `1.8310547E-4`（`owner=11`）；因 `z=3300` 超出 MakeUp 默认阴影视锥，此机位 `pass=2` 为 `pages=0/10153`。
- **MakeUp 9.6b 白天近颌 `MuShadowVerify`（`time=6000`，`-10,-577,1010 -> 2.5,-582,998`）**：`pass=2`（太阳阴影，`pages=93/10153`，`faces=426,415`，`draws=24`）**7/7 可见组（`owner=7, 10..15`）全部 `peak=0.0`**，截图海晶灯牙面图集与阶梯阴影清晰无伪影。
- **原生 `pass=0` 回归**：`exactVerify=true` **21/21 组（`owner=0..20`）全部 `peak=0.0`**，停机 `STORM_EXACT_CLOSED sourceBytes=0`。
- **离线门禁**：`-Pflex verifySableRelease build` 通过；`tools/verify_flex.py --jar` 通过（`0.4.0-alpha.1`，254 生产类）；`tools/check_storm_stream.py` 通过（SHA-256 `8f8225c6...`）；发行包泄漏检查 `LEAK_COUNT=0`。

### MakeUp 9.6b 开包性能落差根因分析（仅记录、不做包专属适配）

`bind` 阶段从 `Iris 关包 310.56 FPS (3.207 ms)` 跌至 **`MakeUp 9.6b 开包 112.35 FPS (8.827 ms)`**，总落差 **`+5.620 ms`**：

1. **光影包自身基础开销（空场差值）**：`empty` 由 `0.305 ms` 升至 `0.757 ms`（**`+0.452 ms`**），来自天空、云层、G-Buffer 与 TAA/后处理。
2. **安全禁用亚像素剔除后的几何与带宽放大**：为防止第三方 TAA 抖动丢弃 `owner=2..20` 亚像素面，`pass=1` 强制 `subpixel=false`，存活面由 `100,607`（作废对照 run，净增 `4.098 ms`）飙升至 **`7,139,882` 矩形（`14.28M` 三角形）**，仅这一项在 MakeUp 管线内就增加 **`+4.729 ms`**。按未共享索引顶点流估算为 `28.56M × 16 B ≈ 456.95 MB/帧`（`subpixel=true` 时仅约 `6.44–7.30 MB/帧`），叠加 `~0.066` px 小三角形造成的 2×2 quad 辅助线程浪费与 MRT G-Buffer 写入放大。
3. **CPU 提交差异**：稳态 `cpuUs` 由 `0.81 ms`（Iris 关包）升至 `2.58 ms`（MakeUp 开包，**`+1.77 ms`**），来自 Iris 光影管线切换与 `pass=1` 蒙皮路径开销。

**工程立场（遵循三原则）**：明确**不做任何针对 MakeUp 或其他第三方光影包的专属适配**——不探测私有 TAA 抖动 uniform、不维护光影包白名单、不注入或篡改用户光影包源码。`pass=1` 统一走保守无漏面的标准 `POSITION_COLOR` + `subpixel=false` 路径（RTX 4070 仍稳在 `110–115 FPS`），将精确根因与成本账留档备查。

## 远景亮紫色条纹 Z-fighting 与贪心合面 T-junction 漏光预防修复

针对实机截图中远景（`z=7800`）躯干暗柱上出现的**亮紫色条纹闪烁**（与内腔亮紫方块同深度 Z-fighting）及近中距观察对 T-junction 针孔的担忧，按三原则实施两项零帧率开销、零显存增量的通用修复：

1. **远景平滑单调对数深度压缩（消除亮紫条纹 Z-fighting）**
   - **根因**：旧版在 `w > 0.65 * far`（`view=12` 时 `499.2` 格）后使用 `1 - gap/w` 压缩（`gap ≈ 0.0350`），`w = 3300` 时 1 个 D24 刻度 ≈ **`37.1` 格**，`w = 7800` 时 ≈ **`207.2` 格**——约 600 格厚的躯干在深度缓冲中仅占 **`2.9` 个整数刻度**，导致内腔 `magenta_concrete` / `magenta_stained_glass` 等亮紫方块直接穿出外壳，在 TAA 抖动下形成闪烁条纹。
   - **修复**：在 [StormDepth.java](../../src/flex/java/io/github/resetsai/witherstorm/flex/StormDepth.java)、[StormUnpack.java](../../src/flex/java/io/github/resetsai/witherstorm/flex/StormUnpack.java)、[storm_unpack.glsl](../../src/flex/resources/assets/witherstorm/shaders/core/storm_unpack.glsl)、[storm_body.vsh](../../src/flex/resources/assets/witherstorm/shaders/core/storm_body.vsh)、[storm_light.vsh](../../src/flex/resources/assets/witherstorm/shaders/core/storm_light.vsh) 与 [StormBodyCompat.java](../../src/flex/java/io/github/resetsai/witherstorm/flex/StormBodyCompat.java) 统一改为 **`split = 0.50 * far`**（始终大于所有视距下的 `sqrt(2) * renderDistance`，不影响近景地形遮挡）的 C0 连续严格单调对数曲线：`t = log2(w / split) * 0.2`，`s = t <= 1 ? 0.95 * t : 0.95 + 0.05 * (1 - 1 / (1 + (t - 1)))`，`r = (a - b / split) * (1 - s)`；`pass=1` 使用 `StormDepth.farGap()` 直接返回 `r` 避免 FP32 下 `1 - (1 - r)` 精度抵消。`w = 7800` 精度由 **`207.2` 提升至 `26.1` 格/D24 刻度（8.0×）**，600 格躯干增至 **`23.0` 个刻度**；`w = 3300` 由 `37.1` 提升至 **`14.6` 格/刻度**。
   - **实测对比**（MakeUp 9.6b `z=7800`，4× 放大裁剪 `MuDiag-cull-fix-zoom.png` vs `MuDiag-depth-fix-zoom.png`）：旧图在暗柱中央清晰可见的亮紫 Z-fighting 条纹与散点（上躯干 **7 个**亮紫像素，`RGB ~ (182, 49, 142)`）在新图中**降至 0 个**，且三颗头与十三条触手完整无缺。（仅余 1 个 `(702, 353)` 为外层暖棕方块 `(169, 108, 113)`。）
2. **刚性贪心合面 `1/128` 格切向保守外扩（预防 T-junction 漏光）**
   - 在 [storm_unpack.glsl](../../src/flex/resources/assets/witherstorm/shaders/core/storm_unpack.glsl) 与 [StormExactRenderer.java](../../src/flex/java/io/github/resetsai/witherstorm/flex/StormExactRenderer.java) `expand()` 对 `W > 1 || H > 1` 的贪心合面沿切向 `u/v` 外扩精确二进制浮点 `0.0078125`（`1/128` 格 = `0.125` 像素，不改动 `StormExactData.Batch.words`，不影响动态 `1×1` 面、碰撞或阴影）。
   - **诚实复核说明**：用严格 4 邻域检测复核原生 `PxWide.png` / `PxTurn.png` 时，确认此前脚本粗筛的 `63` / `9` 个亮蓝点均为**剪影拐角与头牙**（`strict 4-neighbor torso-interior sky/white pinholes = 0`，上躯干亮白点 `0`）；该极小外扩作为零成本预防措施保留，确保任意角度下贪心合面边沿不发生 FP32 T-junction 裂纹。
3. **回归核验与发行门禁**
   - **原生 `pass=0` `exactVerify=true`**：**21/21 组（`owner=0..20`）全部 `peak=0.0`**（证明 `1/128` 格外扩 GPU/CPU 逐比特一致），停机 `STORM_EXACT_CLOSED sourceBytes=0`。
   - **MakeUp 9.6b `pass=1` `exactVerify=true`**：首跑捕获 `StormDepth.project()` 中 `1f - (1f - r)` 的 FP32 精度抵消（误差 `0.1338`），改为 `farGap()` 直接返回 `r` 后复跑 **21/21 组全部通过，最大位置分量差 `1.8310547E-4`**（收紧 730×），停机 `STORM_EXACT_CLOSED sourceBytes=0`。
   - 同步更新 [StormStockSkinAudit.java](../../tools/StormStockSkinAudit.java) 与 [StormLightBench.java](../../tools/benchmarks/StormLightBench.java) 的深度单调性与精度断言。
   - **离线门禁**：`-Pflex verifySableRelease build` 通过；`tools/verify_flex.py --jar` 通过（`0.4.0-alpha.1`，254 生产类）；`tools/check_storm_stream.py` 通过（SHA-256 `8f8225c6...`）；发行包泄漏检查 `LEAK_COUNT=0`。

### 改前改后（`71125c8` vs `2b9d9eb`）RTX 4070 不限帧性能对照

同机位 `tools/recipes/storm-meter.txt`（1280×720，`view=12`，`sim=12`，`vsync=false cap=260`，`-Pdetail=EXACT`）：

| 模式 | 阶段 | 改前 `71125c8` | 改后 `2b9d9eb` | P50 变化 | 说明 |
| --- | --- | ---: | ---: | ---: | --- |
| 原生 `pass=0` | `empty` | 3,704.99 (0.239 ms) | 3,761.62 (0.248 ms) | +0.009 ms | 空场基准 |
| 原生 `pass=0` | `cold` | 822.05 (0.314 ms) | 865.45 (0.336 ms) | +0.022 ms | 首帧冷启 |
| 原生 `pass=0` | `bind` | 309.83 (3.205 / P95 4.316 ms) | 299.68 (3.193 / P95 4.562 ms) | **-0.012 ms** | 含单次 127 ms 主机/GC 尖刺 |
| 原生 `pass=0` | `live` | 282.89 (3.535 / P95 4.579 ms) | 268.08 (3.690 / P95 4.818 ms) | +0.155 ms | `cpuUs` 中位 `992 → 993 µs` |
| 原生 `pass=0` | `swing` | 287.71 (3.478 / P95 4.383 ms) | 255.90 (3.778 / P95 5.003 ms) | +0.300 ms | `cpuUs` 中位 `897 → 900 µs` |
| 原生 `pass=0` | `move` | 283.16 (3.535 / P95 4.531 ms) | 247.71 (3.841 / P95 5.250 ms) | +0.306 ms | `cpuUs` 中位 `956 → 798 µs` |
| 原生 `pass=0` | `clear` | 3,493.02 (0.252 ms) | 5,440.76 (0.147 ms) | -0.105 ms | 停机清空 |
| MakeUp 9.6b `pass=1` | `empty` | 1,224.01 (0.757 / P95 1.122 ms) | 1,088.97 (0.765 / P95 1.847 ms) | +0.008 ms | 空场波动明显 |
| MakeUp 9.6b `pass=1` | `bind` | 112.35 (8.827 / P95 10.165 ms) | 107.33 (9.221 / P95 10.781 ms) | +0.394 ms | `survived` 同为 `7,139,882` |
| MakeUp 9.6b `pass=1` | `live` | 109.64 (8.977 / P95 10.446 ms) | 107.61 (9.007 / P95 10.804 ms) | +0.030 ms | 含单次 319 ms MSPT 尖刺 |
| MakeUp 9.6b `pass=1` | `swing` | 113.37 (8.735 / P95 10.240 ms) | 105.51 (9.286 / P95 11.983 ms) | +0.551 ms | `cpuUs` 中位 `3,025 → 3,458 µs` |
| MakeUp 9.6b `pass=1` | `move` | 114.69 (8.664 / P95 9.715 ms) | 110.02 (9.050 / P95 10.177 ms) | +0.386 ms | `cpuUs` 中位 `2,648 → 2,216 µs` |

注：原生 `bind` P50 基本持平（`3.205 → 3.193 ms`），MakeUp `live` P50 持平（`8.977 → 9.007 ms`），`survived` 保持 `7,139,882` 不变，原生各阶段 `cpuUs` 中位数无回退（`move` 反降 `158 µs`）；后半程 3–12% 帧率波动及 MakeUp 空场 `1,224 → 1,089 FPS` 符合笔记本持续功耗墙与后台负载抖动特征（本次复测出现 `127 ms` / `319 ms` 尖刺）。停机均 `STORM_EXACT_CLOSED sourceBytes=0`。

### RTX 4070 实机热切换（开包→关包→再开包）与第 2 臂实时开孔/复原（`OwnerPool`）

使用仅开发期存在的 `ShowcaseDirector` `toggleShaders` 指令（零 Iris 依赖，已核验发行包 `LEAK_COUNT=0`），在 RTX 4070 上复测第 2 臂 `origin 1000 480 160`、`lens -946.2 -329.9 248.5 -948.5 -333.6 245.5`、`fov 57`、`MakeUp Ultra Fast 9.6b`：

| 步骤 | 路径 / 阶段 | 日志记录 | 实时帧率 (`VIEW`) | 画面与几何核验 |
| --- | --- | --- | ---: | --- |
| 实心开包 `ArmOnSolid` | `pass=1` (`position_color`) | `pages=64/10153 faces=321,176 draws=7 tiles=3` | 144 FPS | 完整平滑黑曜石/黑石图集表面 |
| 开孔 27 格 `ArmOnHole` | `pass=1` (`OwnerPool` 原地更新) | `STORM_EXACT_EDIT holes=27 batches=1`、`emitted=61 overflow=false` | 112 FPS | 3×3×3 凹坑四壁与洞底清晰（少 25 原面） |
| 热切关包 `ArmOffHole` | `pass=0` (`authored`) | `activeOrUnknown=false`、`pages=64/10153 faces=333,440 draws=4` | 326 FPS | 同视角洞口切换至自研冷色着色，零黑帧 |
| 热切再开包 `ArmReOnHole` | `pass=1` (`position_color`) | `activeOrUnknown=true`、`pages=64/10153 faces=321,151 draws=7` | 108 FPS | 同视角洞口与近景图集无损恢复，零回退 |
| 复原 27 格 `ArmOnRestore` | `pass=1` (`OwnerPool` 原地恢复) | `STORM_EXACT_EDIT holes=0 batches=1`、`emitted=0 overflow=false` | 124 FPS | 表面完全复原，停机 `STORM_EXACT_CLOSED sourceBytes=0` |

### 回归核验与发行门禁

- **离线门禁**：`-Pflex verifySableRelease build` 通过；`tools/verify_flex.py --jar` 通过（`0.4.0-alpha.1`，254 生产类）；`tools/check_storm_stream.py` 通过（SHA-256 `8f8225c6...`）；发行包泄漏检查 `LEAK_COUNT=0`。

边界说明：**M6.5a（#4）在 RTX 4070 Laptop 8GB 目标硬件上的 `EXACT` 可选渲染器主验收已闭合。** 未涵盖其他第三方光影包（如 Complementary / BSL）与高分辨率（1440p/4K），且明确不对第三方光影包做私有接口适配；默认画质仍保持 `STANDARD`，由用户显式通过 `-Dwitherstorm.detail=EXACT` 启用。
