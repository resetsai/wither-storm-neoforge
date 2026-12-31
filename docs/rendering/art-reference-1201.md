# 1.20.1 美术参考与实机验收方法

这里记录的是 **Cracker’s Wither Storm Mod**（CWSM）的公开展示和玩家实拍。它与《Minecraft: Story Mode》本体分开考察，[剧情行为资料另见此处](../guides/story-storm.md)。下文只依据看得到的画面提出独立设计目标。未使用该模组的程序、模型、纹理、着色器或声轨，仓库也不收录这些第三方截图。

## 版本依据

* **甲级，发布信息。** 项目作者在 Modrinth 发布了 [1.20.1-4.0.1](https://modrinth.com/mod/crackers-wither-storm-mod/version/JoDvCqWR)（2023-09-16 23:29:40 UTC）和 [1.20.1-4.2.1](https://modrinth.com/mod/crackers-wither-storm-mod/version/nY68hRY1)。后者也见 [CurseForge 文件 5619741](https://www.curseforge.com/minecraft/mc-mods/crackers-wither-storm-mod/files/5619741)（2024-08-11）。这些资料确认发行版本，无法单独证明哪张图运行了哪个包。
* **乙级，版本明确的玩家实拍。** 作者项目问题区的报告填写了游戏版本、加载器及模组版本。以下逐张查阅，日期为报告发布日期（UTC）。全部自报 **1.20.1 Forge**，无法独立复核其可执行文件、渲染设置和材质包。它们包含故障现场，只采信可见特征。
* **丙级，官方画廊。** [Modrinth 画廊](https://modrinth.com/mod/crackers-wither-storm-mod/gallery)和 [CurseForge 画廊](https://www.curseforge.com/minecraft/mc-mods/crackers-wither-storm-mod/gallery)用于确认作者选择展示的视觉方向。下表上传时间靠近 4.0.1，然而 1.19.4-3.3.1 也在同日 23:28:45 UTC 发布。**画廊图的精确游戏版本待定**。Phase 6、7 表示成长阶段。

## 乙级镜头

| 具体报告与日期 | 能直接看见的构图 | 需要排除的误读 |
| --- | --- | --- |
| [#1605](https://github.com/nonamecrackers2/crackers-wither-storm-mod/issues/1605) · 4.0.1 · 2023-10-24 | 雨中仰视，躯体近黑，齿列是分离的浅青白小块，眼前局部亮粉，紫锥内仍有蓝色雨线。 | 报告讨论船和矿车，截图无法证明其完整运动。 |
| [#1897](https://github.com/nonamecrackers2/crackers-wither-storm-mod/issues/1897) · 4.1 · 2024-05-11 | 晴空海面，暗紫的头、眼眶和齿列各成层次。锥穿过暗轮廓时呈半透紫，越出轮廓时接近白。周围有大小不同、留有明显间距的块。 | 远景眼部显示异常，不能把损坏状态当正常表情。过曝也无需照搬。 |
| [#2210](https://github.com/nonamecrackers2/crackers-wither-storm-mod/issues/2210) · 4.0.1 · 2024-09-21 | 玩家自报 Complementary 光影，夜景有实体轮廓、齿列、漂浮块和天际雾，看不到牵引光。 | 作为光影兼容反例。单看模型还在不足以说明整个管线可用。 |
| [#2552](https://github.com/nonamecrackers2/crackers-wither-storm-mod/issues/2552) · 4.2.1 · 2025-10-09 | 黄昏森林远视，低位方形亮日，淡灰粉天际，深蓝灰分层的颗粒环压过上空。浅紫白光锥内能辨认深色树木和土块。 | 报告指出远近分段渲染层次错误，不能从中推断遮挡算法。 |

另检查 [#2548](https://github.com/nonamecrackers2/crackers-wither-storm-mod/issues/2548) 与 [#2571](https://github.com/nonamecrackers2/crackers-wither-storm-mod/issues/2571)。前者是末地的异常环带，后者首图为玩家手绘示意，均未纳入主世界天空和运动基准。

## 丙级镜头

下列链接直接指向项目画廊原图，日期均为 2023-09-16。上传顺序不表示游戏内的时间顺序。

| 作者标题 | 上传时间 UTC | 画面依据 |
| --- | --- | --- |
| [Wither Storm in the distance](https://cdn.modrinth.com/data/kWjNGDUH/images/5555e3ba0736ff0ac7fd4bab05951c0e9bddd3c1.png) | 23:32:48 | 正午山海与蓝天仍占主导，远端只有小团灰黑云和很淡的光。 |
| [Phase 7 with a hole in its mass](https://cdn.modrinth.com/data/kWjNGDUH/images/e91133e53fdc92e1a28d898c459a5e2a24730231.png) | 23:33:32 | 正面低机位，近黑体块围住局部紫粉亮点，窄橙红天际衬出外轮廓。 |
| [Phase 6 in the distance](https://cdn.modrinth.com/data/kWjNGDUH/images/39aa8917d19148cb53039eff43cffa516a3207e5.png) | 23:33:50 | 夜色里保留蘑菇丘陵的前景层次。主体不到画宽的三分之一，锥更暗且互相交错。 |
| [Phase 7](https://cdn.modrinth.com/data/kWjNGDUH/images/91698927d5b7615ec4546fc332253b3a6ba7c740.png) | 23:34:04 | 近景亮粉雾中仍有黑色断面，深色块在亮锥前保持清晰剪影。 |
| [Phase 6](https://cdn.modrinth.com/data/kWjNGDUH/images/0e76ef4b390225edc7858313f6ef0f678c2ab6d4.png) | 23:34:16 | 仰视时深紫黑颗粒带环绕上方空隙，覆盖大面积天空。三束轮廓清楚，重合处接近粉白。 |
| [The bowels](https://cdn.modrinth.com/data/kWjNGDUH/images/128fcc006c8252bf959520445eb91d004f568dae.png) | 23:34:31 | 内部窄暗前景对向一处饱和品红开口。 |
| [Final boss arena](https://cdn.modrinth.com/data/kWjNGDUH/images/4233b429928321cb38e13fa7f2605184bfc770ef.png) | 23:34:52 | 腔内远处有粉雾，地面散布紫光点，眼口小面积发亮。 |

项目 [Wiki 的 Wither Storm 页面](https://crackerswitherstormmod.wiki.gg/wiki/Wither_Storm)在 1.20.1 的 4.0 变更记录中提到头部扫描减慢、光束在地面截断、碎片云重做及破损处的发光点。单帧图不能证明任何扫描角速度、攻击时序、碎块轨迹或地面动态照明算法。

## 用自研画面检验这些观察

以下是本项目的取舍和验收建议，数值并非对 CWSM 的反推。以原稿 1∶1 的正前、斜侧、地面三机位和 1∶32 的眼前近景录制同一天时、分辨率、视距与 FOV 的对照。分别检查静止、待机、牵引、受击和消退。

1. **压低远云，留出明暗差。** 根据视线与世界中的风暴中心计算覆盖率。让低频暗带、较密的云粒和一段细亮天际分开，保留太阳或亮天的局部轮廓。比较远山、上空、近处草地三个固定区域的亮度中位数，检查上空压暗后近地是否还看得清草和石头。夜间单独验收，避免把所有暗部压成同一种黑。仅改变局部渲染，不改服务器天气。
2. **拆开头、体和眼口的明度。** 用面朝向和眼口附近的局部受光区分同属黑紫的材质。保留暗面，再以短距离反光勾出眼眶、下颌和牙根。将全景缩至 320 像素宽后，检查三个头和肩线能否各自辨认。近景则检查有无覆盖每个面的紫点噪声。
3. **光锥通透，落点有局部反馈。** 用沿束轴平滑变化的透射率保留边界，避免整根发白。沿相同视线在锥前、锥内和锥后放置深色参照格，对比开关时的明度差。实心前景要能遮住光，光内要能看清材料，地面亮斑只随实际可见落点移动。用受击镜头确认单眼熄灭不影响其他两束。
4. **把真实物资与细粒分开。** 远景可用无方块轮廓的云雾纹理表现密度。凡有清晰块形的可见大块必须对应本项目的真实物资记录，避免把问题截图的颗粒数量直接当成实体预算。逐帧跟一格从来源到消失，核对授权、计数和遮挡。持续牵引时检查眼、锥和头转动是否一致，比较同一段动作的原速录像。
