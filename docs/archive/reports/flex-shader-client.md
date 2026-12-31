# 客户端光影实机检查

## 工程与可重复性

* 使用独立的实验目录，Minecraft 1.21.1、NeoForge 21.1.269、Sable 2.0.7、JDK 21。启动参数含 `-Pflex -Pshowcase`，只重开本项目的开发用创造模式存档。每次启动从同一份未运行的副本开始。开关诊断包在同一次启动内完成。测试不会写入用户存档，不改服务端天气，不需要把光影依赖加入项目。
* 1280 × 720，原版快速画质，视距 3、模拟距离 5，关闭垂直同步。测试用 Xvfb 和 Mesa llvmpipe 软件渲染。帧时仅作故障定位，无法代表独显性能。地面和远景初始日时均为 11500，副本内关闭日夜轮换。独立镜头不代替玩家加载区块。
* 检查安装包来自项目在 Modrinth 的发布页，逐一比对文件大小、SHA-512 及 SHA-1。既核对发布页的游戏和加载器标记，也核对文件元数据与实际加载器结果。没有修改第三方包、兼容性检查、用户环境或 Iris 未知着色器策略。
* 在隔离副本的开发录制器加了诊断调用。`Minecraft.reloadResourcePacks()` 是这里使用的 F3+T 等价入口，重载完成后提交后等 74 客户端刻，再核对重载完成日志和画面。检查主体顶点缓存和光锥资源的释放调用。调用 `close()` 只能证明程序走到回收路径，不能独自证明显存没有泄漏。

## 机位

| 检查 | 位置与视向 | 观察点 |
| --- | --- | --- |
| 地面，1∶1 | 原点 (80,1600,160)，眼位 (−1497.5,94.62,974.5)，偏航 −117.308°，俯仰 −22.500°，FOV 81° | BIND 静置结束后与 IDLE 进入 70 刻后的同机位比较。观察前景草叶、天空与躯体剪影。 |
| 全景，1∶1 | 眼位 (230,1090,3460)，看向 (80,1295,770)，FOV 48° | 头、三束和多臂的轮廓。 |
| 中近景，1∶1 | 眼位 (−170,1301,1590)，看向 (110,1160,1071)，FOV 53° | 观察眼口亮度、锥边与遮挡。 |
| 近景，1∶32 | 原点 (80,165,160)，眼位 (80,151,218)，看向 (80,152,186)，FOV 69° | 在相机前方的空气格 (80,151,213) 和下方放石块，其西侧放浅蓝染色玻璃。检查实心深度与透明叠加，执行重载并复拍。 |

每个帧时样本预热 20 帧，然后记录 100 帧或 10 秒，以先到者为准。统计 `RenderFrameEvent.Pre` 相邻两次的墙钟间隔，含整个客户端的工作。用 `RenderLevelStageEvent.AFTER_ENTITIES` 配合 Iris v0 的 `isRenderingShadowPass` 区分经过该事件的主绘制和阴影调用。阴影计数为零只说明没采到对应调用。


| 发布版 | 来源 | 校验通过的 SHA-1 |
| --- | --- | --- |
| Sodium 0.8.15 | [NeoForge + MC 1.21.1](https://modrinth.com/mod/sodium/version/npJ9iftz) | `68c5a80d9b4d9a11ff585862cc2ad4b5d44f1d2e` |
| Iris 1.8.14-beta.1 | [NeoForge + MC 1.21.1](https://modrinth.com/mod/iris/version/KduFYu4t) | `1bd129cf7bce65d6b1c0543045f0620c98a0f885` |
| Sodium 0.6.13 | [NeoForge + MC 1.21.1](https://modrinth.com/mod/sodium/version/Pb3OXVqC) | `38af70fa4dc4b2aaac636e92fdba3bedd5a025e1` |
| Iris 1.8.12 | [NeoForge + MC 1.21.1](https://modrinth.com/mod/iris/version/t3ruzodq) | `a3e6355915c7d3b2bc392724795113e51d289378` |
| MakeUp Ultra Fast 9.6b | [Iris + MC 1.21.1](https://modrinth.com/shader/makeup-ultra-fast-shaders/version/lmC9ppNR) | `a9c8a6e6282baa102002a59a848430346ea81996` |

本轮查询 Modrinth 对 MC 1.21.1、NeoForge 标记的版本，前两项是最新发布组合的实测候选。Iris 为测试版。其项目元数据指向的早期 Sodium 0.8.13 低于 Sable 要求的版本，故本次采用更新的 0.8.15。第三、四项列作诊断记录，Sodium 0.6.13 单装即被 Sable 拒绝，未将它和 Iris 1.8.12 混装或强制加载。

## 同相位对照

本轮使用 `0ee4acc` 和同期方形眼端渐入版的 `StormLightView`、`StormLightShape`、`storm_light.fsh`、`storm_light.vsh`。只在独立副本中把传给 `StormPacket.sample` 的客户端计时固定在待机 2060 刻。服务器正常运行，GPU 仍逐帧绘制。它衡量的是同一构图的整帧成本，不能替代动态动作、服务器 TPS 或多人性能。空场用 `/flex storm stop`，保留其余所有模组。仅主体跳过光锥绘制。三束使用默认 ORCHID。画面尺寸、照明日时、镜头和光束相位不变。Iris 开包需切换为内置顶点颜色通路，主要验证可见性与遮挡，明暗和质感不作逐像素相同的要求。

| 客户端 | 空场 FPS | 仅主体 FPS | 三束 FPS | 三束中位 ms | 三束 p95 ms | 最慢 ms | 三束样本 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 自研 | 115.07 | 10.62 | 8.48 | 115.74 | 134.04 | 149.71 | 85 |
| Sodium | 107.99 | 9.07 | 7.1 | 136.92 | 172.98 | 261.91 | 71 |
| Sodium + Iris 关包 | 109.77 | 9.33 | 8.37 | 118.29 | 135.54 | 146.32 | 84 |
| Sodium + Iris 诊断包 | 83.61 | 11.61 | 11.56 | 84.42 | 101.6 | 107.77 | 100 |
| Sodium + Iris MakeUp | 9.09 | 5.62 | 5.22 | 191.19 | 217.45 | 228.32 | 53 |

帧率以样本数除以窗口总时长。Mesa llvmpipe 由 CPU 执行图形任务，驱动和游戏线程竞争同一组核。样本不做跨机器推断，不从单轮相邻帧率差折算某个 shader 的绝对成本。

## 可证伪的检查

* 首次验证发现 Iris 在启用诊断包时，只能看见天空、前景石块和染色玻璃，整模和三束都消失。关包后恢复。保持 Iris 的默认未知着色器策略。整模改用标准属性和按页缓存，光锥改用标准颜色顶点，随后按同机位重测。
* 1∶1 全景确认主体、三束与轮廓。1∶32 近景检查前景石块遮住远景、玻璃保留背景，并在等价 F3+T 后复拍。阴影贴图是否存在与对象是否投影分开记录。仅看到阴影采样或收到阴影事件，均不代表整模已正确投影。
* `TransitControl` 在关包启动后先开包、重载再关包。单独一次启动读取未经更改的 MakeUp Ultra Fast 9.6b 默认配置。第三方光影包仅供本次测试，不随工程分发。
* 无光影包的三个配置在全景三束截图得到相同的 SHA-256，`78f34bab2246c98c3e1cd6289d7b997d6a328a8a5fb0ba47837c4da140b2ab78`。开包两例均记录 `STORM_LIGHT_COMPAT shader=basic_color`，主画面可见三束和整模。标准通路的透明锥体能看到层次分段，MakeUp 对主体和背景施加暖色。项目没有切换天气、雾或环境着色。
* 自研、Sodium、Iris 开两种包分别实拍了近景石块和玻璃，均在重载完成后保留前后关系。Iris 关包启动时仅测全景和中景，关闭诊断包后另复拍近景，未在关包状态单独重载。淡蓝玻璃仍能透见眼和光锥，石块挡住其后的主体。各轮退出时对应着色路径均记录 `STORM_LIGHT_CLOSED`、`STORM_MESH_CLOSED` 的 `remaining=0`。全部样本在监测事件的阴影调用计数为零。


## 最小测试包

在本次隔离环境手写了一个诊断包 `TransitControl`。它没有色调映射、额外材质或专有代码。用下面四个文件放在临时包的 `shaders` 目录，用 Iris 公开设置 API 切换开关。左下角 8% 宽、14% 高的区域显示采样到的阴影深度，可与 Iris 报告的开启状态相互核对。阴影几何只覆盖相机附近 48 格。该步骤不检验体积云、光追或具有专用延迟管线的其他光影包。


`composite.vsh`

```glsl
#version 120
varying vec2 probeUV;
void main() {
    gl_Position=ftransform();
    probeUV=gl_MultiTexCoord0.xy;
}
```

`composite.fsh`

```glsl
#version 120
varying vec2 probeUV;
uniform sampler2D colortex0;
uniform sampler2D shadowtex0;
const int shadowMapResolution=512;
const float shadowDistance=48.0;
/* DRAWBUFFERS:0 */
void main() {
    vec2 uv=probeUV;
    vec3 color=texture2D(colortex0,uv).rgb;
    // Show the actual depth texture in a tiny diagnostic corner.
    if (uv.x<0.08 && uv.y<0.14)
        color=vec3(texture2D(shadowtex0,uv/vec2(.08,.14)).r);
    gl_FragData[0]=vec4(color,1.0);
}
```

`shadow.vsh`

```glsl
#version 120
void main() {
    gl_Position=ftransform();
}
```

`shadow.fsh`

```glsl
#version 120
/* DRAWBUFFERS:0 */
void main() {
    gl_FragData[0]=vec4(1.0);
}
```
