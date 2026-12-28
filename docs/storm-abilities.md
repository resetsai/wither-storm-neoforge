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

## 2　眼部牵引光束

**定案。** 三眼长时间扫掠地表，各自搜索、短暂停留和收光，允许三束同时展开。背景吸引和真实碎块环流持续。轻微眼缘缺损只削弱对应区域，打穿眼芯或严重缺损才让该眼熄灭。修补到位才能复明。挡住眼睛前方与破坏眼睛本身应有不同后果。

**地形按材质和连接判断。** 屋顶、墙体、地皮只是观察例子。不要查村庄、房屋或结构模板来决定是否掀起。光束从可见表面施力，将相连的一片真方块掀起，在升空中逐渐崩成小块。相同局部构造换到野外或玩家自建结构要有相同反应。普通砂土、木梁、砖石和高抗性材质分别做对照。同一材质另测悬挑、支撑、被其他材料锚住和中途被掏空。限制连通搜索，不能因为所有山体相连就把整个世界当作一片。

**创造模式。** 光锥外圈可以自行飞出，中心比主动飞行强。保留转向、切换快捷栏、原版物品使用和搭建操作，各自仍受触及距离、目标、冷却和权限限制。试验用真实掩体遮住光路、用末影珍珠落到光外、接近后开挖眼芯。只按物品实际生效后的世界状态复核牵引。当前不做光束救人机制，末影人和其他生物采用通用受力，不增加反拆风暴的行为。

### 剧情与接入

[第一集传送门救援](https://www.gamepressure.com/minecraftstorymode/chapter-4-episode-1-the-order-of-the-stone/z080c5)有两个目标分别悬在光束中的画面。[第三集的合成](https://minecraft.wiki/w/Story_Mode:Formidi-bomb#History)说明人、工作台和材料共同升空时仍有行动机会。第四集可以[引末影人进入光束](https://www.gamepressure.com/minecraftstorymode/chapter-6-episode-4-a-block-and-a-hard-place/z58373)，并在[体内](https://minecraft.wiki/w/Story_Mode:Wither_Storm%27s_Insides#History)主动借光上升、伤眼脱离。

[欣荣镇](https://minecraft.wiki/w/Story_Mode:Boom_Town#Gallery)和[红石尼亚](https://minecraft.wiki/w/Story_Mode:Redstonia#Gallery)属于不同选择。公开画面能看到光束展开程度不同，且触手能与光束协同。不能据此推算所有眼睛的固定占空比。

可以复用[眼轴反解](flex-storm-aim.md)、[三眼光形](flex-storm-light.md)、[实格首碰](flex-storm-grip.md)与[局部连续开采实验](flex-beam-excavation.md)。这些结果各自有条件，光照覆盖范围本身不构成拆取授权。

验收时从同一只眼睛的实际发光面出发，分别测单墙、门洞、墙后实体和两光束交叠。完整屋顶被掀走之前，不能先拉穿屋内目标。双束同时作用时同一格只能离开一次，原 ID、状态和适用数据随真实材料移动。按[拦截约定](decisions/0006-interception.md)取走其中一格后，原片失去这格，再检查分裂与剩余受力。破坏眼芯后独立停止该眼的力，确认悬空物体恢复后续的正常运动。其他眼和背景吸引不随之全部停摆。

## 3　巨颌咬合与吞噬

[体内记录](https://minecraft.wiki/w/Story_Mode:Wither_Storm%27s_Insides#History)中有牙齿勾住目标的情节。第三集爆炸后有人获救，第四集体内仍有[受害者](https://minecraft.wiki/w/Story_Mode:Otis)。接触、被咬住、被吞入与死亡是可以分开的事件。原作没有提供对每种实体的统一结算表。

**模型约束。** [三头源稿](../models/storm-v1/src/heads.py)在上颌深处填了厚颈，[调色板](../models/storm-v1/src/palette.py)里的 `void` 代表黑色混凝土。原稿静态中央头 X=26、Y=−477，沿 −Z 从 1010 到 845 为空气，844 到 784 连续 61 格黑色混凝土。可以用 [reader.py](../models/storm-v1/reader.py) 的 `state_at(26,-477,z)` 复查。这个截面没有直通内室的食道。镜头看进黑暗不能作为可通行的证据。

## 4　触手抽击、抓取与拆除

[第一集传送门](https://minecraft.wiki/w/Story_Mode:Gabriel%27s_Fortress)能定位击飞，[第三集护甲分支](https://minecraft.wiki/w/Story_Mode:The_Last_Place_You_Look#Chapter_6)能定位致命打击。[触手说明](https://minecraft.wiki/w/Story_Mode:Wither_Storm#Tentacles)称紧握可以破坏黑曜石。这个能力不能直接推广到光束、弹体或所有高抗性方块。

## 5　凋零病

[衰弱与病变](https://minecraft.wiki/w/Story_Mode:Wither#Signs_and_symptoms)和[失忆](https://minecraft.wiki/w/Story_Mode:Mad_Wither)要分开核对。传送门处救下的一人逐步衰弱，另一人被卷走，获救时表现为失忆。严重凋零病的精确传播途径仍不明确。不能由故事推出碰到光必定感染或清空库存、村民职业与记忆。

## 6　护符跨图追踪

[第四集洞穴对质](https://minecraft.wiki/w/Story_Mode:A_Block_and_a_Hard_Place#Chapter_2)说明追踪依据是护符的持有者，交接可将追击引开。[追踪说明](https://minecraft.wiki/w/Story_Mode:Wither_Storm#Amulet_tracking)将范围限定在主世界。[护符定位岩石之令成员](https://minecraft.wiki/w/Story_Mode:Amulet)是另一项功能。千格外持续追踪，并不要求同时加载沿途所有区块。
