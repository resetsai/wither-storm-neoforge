# 完全体的六种能力

本文是[创造模式本体](creative-body.md)的 M6 玩法设计记录。**定案**约束后续实现，**试验**用于比较方案，**剧情**只说明原作表现。各项是否已能在游戏里使用，见[路线图](../ROADMAP.md)及相应测试。讨论中的数值和举例没有进入默认玩法。

原作部分核对了公开截图、分支攻略和社区资料，详细剧情见[分集纪事](story-storm.md)。不从单帧推定持续时间、发射频率或命中规则。美术和动作按项目的 [3,000 格方块原稿](../models/storm-v1/README.md)独立制作，不随项目分发资料图。

## 1　烈焰凋灵之首

**定案。** 有明确目标就会主动开火。优先打挡住猎物的掩体、远处威胁和刚逃脱牵引的目标。一发应足以掀掉普通房屋，在山体上留下醒目的缺口。弹头要与巨口、飞行距离和撞击结果相称。

### 剧情与动作

[英文条目](https://minecraft.wiki/w/Story_Mode:Wither_Storm#Flaming_wither_skull)记载各头都能由口中发射，爆炸强于普通凋灵之首。[中文条目](https://zh.minecraft.wiki/w/Story_Mode:Wither_Storm#攻击)明确写到飞行尾焰和落点起火。[配图说明](https://minecraft.wiki/w/File:MCSM_Wither_Storm_Skull.webp)注明是社区展示。可辨的黑色方头、后拖的橙黄火焰供分辨弹体与牵引光使用。没有找到可信的完全体射击间隔、制导能力或穿透黑曜石的数值。

建议用一小段停视让玩家看到某颗头已经选中自己。先收颌再张口，暖光从口腔深处照到牙根。发射瞬间头颈后挫，身体稍迟承受反力，旁头可继续取料。无声画面也应看得清瞄准、出膛和落点。光影包开启时才考虑给邻近场景补光，遵守[照明边界](decisions/0010-pack-lighting.md)。

[第三集的雕像](https://minecraft.wiki/w/Story_Mode:Reuben#The_Last_Place_You_Look)和[第四集有条件出现的烟花](https://minecraft.wiki/w/Story_Mode:Firework_Rocket#A_Block_and_a_Hard_Place)可转移注意。可试用烟花发射器引开一颗正在瞄准的头。需区分引起转头、改变攻击目标和改变整座风暴的行进目标。没有证据表明它必定炮击每朵烟花。

### 接入与验收

- **取发射口。** 随服务端接受的头颌姿态测量上下齿间的自由空间。现有 `StormMouth` 描述的是眼睛的阶梯形光孔。弹头需要从齿列后方通过真实口腔。[原格牙距](flex-storm-teeth-results.txt)中西、中、东头全张的前齿保守间距约为 85.14、84.59、85.30 格。这只测前排。先比较宽 12、16、20 格的黑色弹头，查口内、擦牙、偏航、额外建筑和邻头阻挡。火尾不扩大碰撞体。
- **飞行。** 试验发射前预判，发射后按原方向前进。以整个弹体从上一姿态到下一姿态的扫掠取首碰。墙角、薄墙和在飞行途中搭起的墙都要能挡住。飞行物可以有自己的生命周期，风暴主体继续由真实方块构成。未加载的地形无法证明为空，禁止跳过未知段直接在目标处爆炸。高空段还要检查活动实体和风暴自身。
- **命中。** 1.21.1 的 `WitherSkull.onHit` 默认强度为 1，关闭火焰。直接复用它也会带入原版射程显示、伤害及药效逻辑。应按物理命中点结算。通过 NeoForge 的 `ProjectileImpactEvent`、`ExplosionEvent.Start` 和 `ExplosionEvent.Detonate` 等兼容事件，分别检查弹体、爆炸、最终受影响的块与实体。地形破坏和点燃各自检查权限，事件取消不补做手动破坏。只对真实保留下来的材料记一次账，不能同时发出原版掉落和同源的整格飞块。
- **对照。** [原版爆炸](flex-explosion-test.md)和[原版投射物](flex-explosion-projectiles.md)有单独基线。新试验分别击中木屋、石屋、山壁与黑曜石，记录命中处、屋顶及承重墙实损、破口宽深、火点、实体与服端耗时。注明建筑尺寸、入射角、爆炸中心和重复次数。关掉生物破坏、取消事件、改变目标、卸载与重开分别验证。强度 4 只能用作 TNT 威力对照，实际掉落规则和材料抗性会改变结果。

### 已有试验证据

[口内净空](flex-skull-clearance.md)用三头各自领咬的姿态测了三种宽度。宽 16 格时，882 至 885 刻沿固定世界方向取七个样本，最小纵向余量 5.70 格。到第 887 刻，同一走廊在三颗头上都已被真实上颌挡住。由此需要在开火前检查整个出膛过程，不能只等“张口”标记。尚未证明连续时刻都能通过。

[150 次爆炸对照](flex-flame.md)将屋墙前 0.1 格作为命中点。试验限定几种普通材料的有效爆炸抗性后，强度 8 在 288 格的木板屋与圆石屋上分别造成 226 至 239、231 至 245 格实损。石壁开口的包围宽高约 13 至 15 格，最深 6 格。这是已知落点的单发夹具，未验证正式发射。地形破坏被拒绝时必须另行禁止点火，原生生物爆炸的对照仍会留下火。

## 2　眼部牵引光束

**定案。** 三眼长时间扫掠地表，各自搜索、短暂停留和收光，允许三束同时展开。背景吸引和真实碎块环流持续。轻微眼缘缺损只削弱对应区域，打穿眼芯或严重缺损才让该眼熄灭。修补到位才能复明。挡住眼睛前方与破坏眼睛本身应有不同后果。

**地形按材质和连接判断。** 屋顶、墙体、地皮只是观察例子。不要查村庄、房屋或结构模板来决定是否掀起。光束从可见表面施力，将相连的一片真方块掀起，在升空中逐渐崩成小块。相同局部构造换到野外或玩家自建结构要有相同反应。普通砂土、木梁、砖石和高抗性材质分别做对照。同一材质另测悬挑、支撑、被其他材料锚住和中途被掏空。限制连通搜索，不能因为所有山体相连就把整个世界当作一片。

**创造模式。** 光锥外圈可以自行飞出，中心比主动飞行强。保留转向、切换快捷栏、原版物品使用和搭建操作，各自仍受触及距离、目标、冷却和权限限制。试验用真实掩体遮住光路、用末影珍珠落到光外、接近后开挖眼芯。只按物品实际生效后的世界状态复核牵引。当前不做光束救人机制，末影人和其他生物采用通用受力，不增加反拆风暴的行为。

### 剧情与接入

[第一集传送门救援](https://www.gamepressure.com/minecraftstorymode/chapter-4-episode-1-the-order-of-the-stone/z080c5)有两个目标分别悬在光束中的画面。[第三集的合成](https://minecraft.wiki/w/Story_Mode:Formidi-bomb#History)说明人、工作台和材料共同升空时仍有行动机会。第四集可以[引末影人进入光束](https://www.gamepressure.com/minecraftstorymode/chapter-6-episode-4-a-block-and-a-hard-place/z58373)，并在[体内](https://minecraft.wiki/w/Story_Mode:Wither_Storm%27s_Insides#History)主动借光上升、伤眼脱离。

[欣荣镇](https://minecraft.wiki/w/Story_Mode:Boom_Town#Gallery)和[红石尼亚](https://minecraft.wiki/w/Story_Mode:Redstonia#Gallery)属于不同选择。公开画面能看到光束展开程度不同，且触手能与光束协同。不能据此推算所有眼睛的固定占空比。

可以复用[眼轴反解](flex-storm-aim.md)、[三眼光形](flex-storm-light.md)、[实格首碰](flex-storm-grip.md)与[局部连续开采实验](flex-beam-excavation.md)。这些结果各自有条件，光照覆盖范围本身不构成拆取授权。

验收时从同一只眼睛的实际发光面出发，分别测单墙、门洞、墙后实体和两光束交叠。完整屋顶被掀走之前，不能先拉穿屋内目标。双束同时作用时同一格只能离开一次，原 ID、状态和适用数据随真实材料移动。按[拦截约定](decisions/0006-interception.md)取走其中一格后，原片失去这格，再检查分裂与剩余受力。破坏眼芯后独立停止该眼的力，确认悬空物体恢复后续的正常运动。其他眼和背景吸引不随之全部停摆。

## 3　巨颌咬合、卡住与撕扯

**定案。** 暂不做吞入。巨颌对建筑、巨石和飞行中的地形按实际啮合位置与材料硬度咬断。被卡住时摇头撕扯，视结果再咬或松口。保持原稿口腔和内腔，咬中不触发转移、消失或自动入库。创造玩家在齿间如何脱困仍待讨论。独立的[持续吸引与余料入库](decisions/0005-full-size-intake.md)沿用既有约定。

### 剧情与原稿

第四集经[外壳破口](https://www.gamepressure.com/minecraftstorymode/chapter-6-episode-4-a-block-and-a-hard-place/z58373)进入。[体内记录](https://minecraft.wiki/w/Story_Mode:Wither_Storm%27s_Insides#History)和[画面](https://minecraft.wiki/w/File:MCSM_Inside_the_wither_storm.png)显示，内部有被困者、紫色晶光、菌菇、线路和深坑。中央黑曜石平台上有命令方块，周围的拱形触手会反击。场地翻转后，杰西借体内头颅的牵引光上升。鲁本被牙齿勾住后坠落。原作描写了[被困的居民](https://minecraft.wiki/w/Story_Mode:Otis)，没有交代各张嘴如何连接内室，也无法据此推断一个固定的吞入流程。

项目的[原稿内室](../models/storm-v1/src/sanctum.py)有四条廊道、五条内臂和 18×18×18 的方块核心。核心范围为 X、Z 各 −9 至 8，Y 为 378 至 395。它不运行原版命令。下图按局部坐标 X=0 切开静态原稿，横轴向右为 +Z，纵轴向上为 +Y。图中颜色标识分组，未修改原稿。

![原稿中央头部至核心的局部剖面。口腔后有实墙，核心内腔另有通往外界的廊道。](media/motion/interior-section.png)

[头颌源稿](../models/storm-v1/src/heads.py)在上颌深处填了厚颈。[调色板](../models/storm-v1/src/palette.py)中的 `void` 代表黑色混凝土。在 X=0 和 X=26 两条线上，固定 Y=−477，沿 −Z 从 1010 到 845 均为空气，从 844 到 784 均为连续 61 格黑色混凝土。可以用 [reader.py](../models/storm-v1/reader.py) 的 `Volume().state_at(x,-477,z)` 复核。61 格只是该处一层的厚度，不代表距核心的距离。

### 试验与验收

1. 用上下牙实际经过的体积求第一处抵触。咬空、只擦到一边、夹住中段、目标在闭合前移走分别试验。正在运动的地形要用同一时刻的相对位置判定。
2. 让木梁、石柱与硬质支撑分别进入后齿、前齿和嘴角，比较先断在哪一格。遇到无法切断的障碍，下颌在接触处停住。头颈转向施力，躯干稍晚跟上。障碍消失才继续合口，受阻时可换角度或松口。
3. 记录实际断开的材料归属、方块实体数据与掉落。撤销授权、卸载、重入或材料已被取走时不能重复结算。玩家和生物保留原身份。松开后应能自然离开，未被碰到的目标不能被吸到咬合中心。

## 4　触手抽击、抓取与拆除

[第一集传送门](https://minecraft.wiki/w/Story_Mode:Gabriel%27s_Fortress)能定位击飞，[第三集护甲分支](https://minecraft.wiki/w/Story_Mode:The_Last_Place_You_Look#Chapter_6)能定位致命打击。[触手说明](https://minecraft.wiki/w/Story_Mode:Wither_Storm#Tentacles)称紧握可以破坏黑曜石。这个能力不能直接推广到光束、弹体或所有高抗性方块。

## 5　凋零病

[衰弱与病变](https://minecraft.wiki/w/Story_Mode:Wither#Signs_and_symptoms)和[失忆](https://minecraft.wiki/w/Story_Mode:Mad_Wither)要分开核对。传送门处救下的一人逐步衰弱，另一人被卷走，获救时表现为失忆。严重凋零病的精确传播途径仍不明确。不能由故事推出碰到光必定感染或清空库存、村民职业与记忆。

## 6　护符跨图追踪

[第四集洞穴对质](https://minecraft.wiki/w/Story_Mode:A_Block_and_a_Hard_Place#Chapter_2)说明追踪依据是护符的持有者，交接可将追击引开。[追踪说明](https://minecraft.wiki/w/Story_Mode:Wither_Storm#Amulet_tracking)将范围限定在主世界。[护符定位岩石之令成员](https://minecraft.wiki/w/Story_Mode:Amulet)是另一项功能。千格外持续追踪，并不要求同时加载沿途所有区块。
