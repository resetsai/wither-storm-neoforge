# 全身逐格渲染

[短时断流与复用实测](flex-exact-pause.md)记录了保留时限、内存开销，以及带孔重入、关包与重新载入资源的差异。

## 验收目标

硬件目标是 [GeForce RTX 4070 Laptop GPU](https://www.nvidia.com/en-us/geforce/laptops/40-series/) 的 8 GB GDDR6 配置。驱动、独显或混合输出、功耗墙、视角、光影包、分辨率会影响结论。以实际 OpenGL 上下文和扩展为准，不依赖显卡名称或 NVIDIA 私有接口。云端 llvmpipe 只能查正确性与同条件的相对开销。

通过 JVM 参数 `-Dwitherstorm.detail=EXACT` 进入逐格试验，`-Dwitherstorm.exactCpu=true` 指定 CPU 解码作为对照，`-Dwitherstorm.exactTrace=true` 逐次打印耗时与选页。停用这些参数返回当前常规档。测试须关掉其他会改变几何或误导渲染测量的试验开关。计算程序不支持或资源编译失败时使用相同逐格数据的 CPU 解码。原有三档保留，不把出错后静默使用粗面计入达标。

### 设计依据

- [NVIDIA Ada Tuning Guide，1.2 和 1.4](https://docs.nvidia.com/cuda/ada-tuning-guide/index.html) 的相邻读、减少重复访存及分支分歧原则影响打包和批次划分。这是 CUDA 指南，不借用其中的计算能力编号判定 OpenGL 功能，也不把 AD102 的缓存数套在移动 4070 上。
- [NVIDIA 的着色程序性能建议](https://developer.nvidia.com/blog/advanced-api-performance-shaders/)及[网格着色器介绍](https://developer.nvidia.com/blog/introduction-turing-mesh-shaders/)给出分块、减少提交、早期深度测试和线程布局的讨论。这里没有安装 CUDA、DX 或网格着色器。首版每组 64 个工作项，每个工作项处理一面，需由实际负载验证。
- [Khronos glDispatchCompute](https://github.com/KhronosGroup/OpenGL-Refpages/blob/4bdf67a73d040f79bd7b087f5c1e588809e1f329/gl4/glDispatchCompute.xml)、[glMemoryBarrier](https://github.com/KhronosGroup/OpenGL-Refpages/blob/4bdf67a73d040f79bd7b087f5c1e588809e1f329/gl4/glMemoryBarrier.xml) 和 [glBindBufferRange](https://github.com/KhronosGroup/OpenGL-Refpages/blob/4bdf67a73d040f79bd7b087f5c1e588809e1f329/gl4/glBindBufferRange.xml) 定义工作组限制、存储写入与顶点读取之间的可见性，以及同时受影响的索引绑定和通用绑定。每次写重复使用的输出区之前用 shader storage 屏障，写后使用 vertex attrib array 屏障。恢复调用前的通用存储绑定和两个 SSBO 插槽范围。
- [NVIDIA 的遮挡剔除样例](https://github.com/nvpro-samples/gl_occlusion_culling/blob/831841d995dc3002422a411bb2733d82a08a530d/README.md) 和 [glMultiDrawElementsIndirect](https://github.com/KhronosGroup/OpenGL-Refpages/blob/4bdf67a73d040f79bd7b087f5c1e588809e1f329/gl4/glMultiDrawElementsIndirect.xml)说明了同一索引和缓冲配置下多批合并的条件。先用逐页保守剔除和相邻可见页合批。多绘制间接命令、层次深度和上一帧遮挡结果都还没有用作剔除条件。光照视锥独立判断，主画面之外的肢体可能给近景投影。
- [IrisApi v0](https://github.com/IrisShaders/Iris/blob/eb7afb99f747cc8ed5ee4072119539035d33cefd/common/src/api/java/net/irisshaders/iris/api/v0/IrisApi.java) 公开包和阴影阶段状态。[Sodium VertexBufferWriter](https://github.com/CaffeineMC/sodium/blob/8cd84c26d1c06a5816e9c6656945882a2e13f0a3/common/src/api/java/net/caffeinemc/mods/sodium/api/vertex/buffer/VertexBufferWriter.java) 加速支持的顶点消费者。它们没有替模组提供任意骨架解码器。本实现由 LWJGL 直接写入临时顶点缓冲，使用 Sodium 的机器上也没有走它的批量写接口。开包时仍用标准 POSITION_COLOR 和当前包实际允许的着色程序，计算阶段只生成几何与颜色，不注入或替换包。精确测试版本和适用条件见[光影兼容说明](flex-shader-compat.md)。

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
| ![黑曜石表面、内壁和洞底](media/exact/arm-BareOpen.jpg) | ![相同开口、仍使用调色板的兼容着色](media/exact/arm-Open.jpg) |

**这轮旧截图的差异。** 开包的 `basic_color` 路径保留面、逐格材料编号和局部遮蔽，按颜色显示材料。近看黑曜石的原版纹理丢失，呈平滑紫灰色。关包可直接看到每格表面纹理。两图有相同的洞，不能据此认定画面等价。

后来增加的[原格近景图集路径](flex-exact-atlas.md)在 1∶1 开包时按原格展开附近普通方块表面，包含洞口和热切换实测。远处和退化路径仍沿用原先配色。

复测仅用新建的可丢弃测试世界。创造管理员执行 `/flex storm show 1000 480 160 1`、`/flex storm bind`。在 2 号臂原格中心 `(-949,-334,245)` 附近检验 3×3×3。镜头相对原点 `(-946.2,-329.9,248.5)`，看向 `(-948.5,-333.6,245.5)`，纵向视角 57°。世界原点所在列和原格 `(-960,230)` 至 `(-935,258)` 的六列在该次试验临时加载。用原生命令在 `witherstorm:body_v1` 内将 `(-950,-336,244)` 至 `(-948,-334,246)` 移至该测试世界确认空置的 `(-950,1870,244)` 起点。打开和关闭光影后看同一口，随后移回全部 27 格并重开光影，撤销七列加载，执行 `/flex storm stop`。

| 固定外侧视角 | 原始 | 开孔 | 恢复 |
| --- | ---: | ---: | ---: |
| 主画面逐格批次矩形数 | 1,504,937 | 1,504,912 | 1,504,937 |
| 开包太阳阴影批次矩形数 | 1,264,013 | 1,263,988 | 1,264,013 |
| 单独生成的修补面数 | 0 | 61 | 0 |

开孔使原批次少 25 面。补面另计，5×5 外缘保留 16 面，加四壁 36 面和洞底 9 面。客户端记录 `holes=27 exact=27 emitted=61 overflow=false`，复原后为零。主画和影图分别筛选，计数只证明几何提交发生了相应变化，不证明特定接收面有正确的日照。两次热切换到首次记下有效帧约为 1.01 和 2.35 秒。初次异步建索引约 10.80 秒、打包约 5.57 秒，受同机其他任务影响。该样本是静止绑定姿态下的表面和真实缺格实验，不代表所有姿态、影包或玩家交互已通过。

新一轮[逐格活动范围筛选](flex-exact-bounds.md)单独核对了原格界限、洞口、主相机及太阳投影，给出了可切换的基准和局限。
