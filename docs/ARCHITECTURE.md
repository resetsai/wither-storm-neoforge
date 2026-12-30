# ba06b9e 的基线架构与不变量

范围锁定 `ba06b9e17b5780c673945f62cb4ce14939eb1cbd`。此页只列该提交里的实现和边界。设计目的与反例见 [DECISIONS](DECISIONS.md)，验证顺序见 [HANDOFF](HANDOFF.md)。原有小写 [architecture.md](architecture.md) 保留长期设计，包含尚未交付的目标。

下文及两份配套文档用 `相对路径::类名.成员` 导航。路径前缀均相对仓库根，省去的 `.java` 按原大小写补齐。

| 前缀 | 展开 |
|---|---|
| `F/` | `src/flex/java/io/github/resetsai/witherstorm/flex/` |
| `T/` | `src/flexTests/java/io/github/resetsai/witherstorm/flex/` |
| `S/` | `src/flexShowcase/java/io/github/resetsai/witherstorm/flex/` |

## 1. 运行边界与真值来源

| 场景 | 持久真值 | 临时表示与限制 |
|---|---|---|
| 原稿整模，`-Pflex` | `F/StormStage::StormStage.save` 在主世界保存场景数据，键为 `witherstorm_stage`。实际方块在 `witherstorm:body_v1`。整模收据与材料另按场景 UUID 保管 | 一个活动整模。自研动作、局部投影与接触。画整座不要求加载全部原格，画面或蓝图不能代替已生成区块授权操作 |
| 小型机房与工程臂，`-Pflex` | `F/FlexRig::FlexRig.save` 使用 `witherstorm_flex`，真实方块在 `F/Workshop::Workshop.KEY` 对应的 `witherstorm:workshop`，原点 (12,110,0) | `F/SableMotor::SableMotor.advance`、`F/Lattice::Lattice.safeTo`、`F/ProjectedGrid::ProjectedGrid.pick` 属于工程夹具。44 格臂测试不能外推到整模 |
| 旧试验 | `src/main/` 默认 0.3.0 双 Plot，`src/legacy/` 另用 `-PlegacyTendril` | 跨 Plot 造型和端口是对照。不能把旧存储、票据或控制实体接回整模 |
| 构建边界 | `build.gradle` 按属性选择源码与 `build/<profile>/`，`gradle/sable-lab.gradle` 锁定 Sable 2.0.7 | 柔性构建 0.4.0-alpha.1。叠加 `-PsableLab` 才编译 T，`-Pshowcase` 引入脚本客户端。前者的测试维度不替代正式 `body_v1` 实测 |

### 原稿到原格

1. `models/storm-v1/data/volume.json` 和 `blocks.svol.gz` 是建筑交付物，来源 `65c11af`。绑定在 `src/flex/resources/data/witherstorm/rig/storm-v1.json`，另有 `storm-v1-jaw.json`。核对入口 `tools/bind_storm.py`，默认只读。
2. `F/StormAssets::StormAssets.load` 异步取得 `F/motion/StormDesign::StormDesign.bundled` 和 `F/motion/StormRig::StormRig`。体积读取走 `F/volume/StormVolume::StormVolume.load`、`F/volume/SvolIndex::SvolIndex.build`。解包大小为 `8 + 14 × boxCount`，盒使用左闭右开边界。
3. [体积实测](flex-storm-volume-results.txt) 有 976,066 盒、4,293,537,655 个非空气格、26 种调色板状态、21 组、148 个路径点。总方块数超过有符号 32 位，计数和乘法用 `long`。13 臂为组 2–9、16–20，不能把 2–20 当连续臂号。头序 0、1、2 为西、中、东。
4. `F/StormGenerator::StormGenerator.fillFromNoise` 仅生成请求到的缺列。生成器要求 `F/volume/StormColumn::StormColumn.LOW` 与 `HIGH` 对应 Y ∈ [−2032,2032)，共 4064 层、254 个 16 高截面。3,000 是原稿总高度。原格坐标零偏移，已生成列由原版保存，重载不能重新按蓝图铺满玩家挖开的空气。
5. `F/motion/StormRig::StormRig.corner` 取得原稿角点的绑定，`F/motion/StormFrame::StormFrame.project` 先形变再应用躯体变换。主世界点按场景原点加投影坐标除以 `divisor`；反查先减原点再乘比例，随后在变形几何上求原格。没有一个逆刚体矩阵能完成全身反查。比例允许 1–128，`divisor=1` 才是 1∶1。

## 2. 单刻主控与网络

- `F/FlexEvents::FlexEvents.tick` 在服务端 Post 先调 `F/StormStage::StormStage.update`，再独立更新现有工程臂和降落，最后 `F/CarryNet::CarryNet.publish`。进入存档、逻辑时钟和渲染插值是三种时序。
- `F/StormPacket::StormPacket` 携带 id、serverTime、origin、divisor、mode、epoch、前后 cue 等。模式为 STOP、BIND、LIVE、DEMO。停播或资源未就绪时不推进正常整模帧。姿态与权限不能靠客户端动画重建。
- `F/StormStage::StormStage.update` 检查夹咬、巡视和目标授权，调用 `F/StormWork::StormWork.tick`。后者要求同一场景、服务端当前刻，重复刻直接返回，跳刻会 reset。BIND 取静止姿态，夹咬取压力样本，普通路径由 `F/motion/ArmDirector::ArmDirector.update` 求已接受帧。随后更新窗口、再查目标。禁止存盘时停拆、停光束取料、撤广播。
- 可存盘时先尝试补交待付收据，推进在途材料，再接收光束与触手本刻的新收据，最后发布材料。返回场景层复核牵引视线，交给 `F/StormSupport::StormSupport.accept`，完成夹咬结算、施加牵引、发布场景，再推进已授权弹体或巡视扫描。改变次序须检查同刻撤权和双扣。
- 场景发布 `F/StormStage::StormStage.near` 的退出距离为 `min(8192,6600/divisor+320)`，加入阈值另减 `clamp(600/divisor,16,192)`。此处比较距离平方。它不授予区块票、材料广播、碰撞或编辑权限。
- `F/FlexEvents::ModEvents.registerPayloads` 分别注册 `jaw1` 场景、`flow2` 材料、`flex10` 工程帧等。原格右键由 `F/StormNativePress::StormNativePress.register` 单独注册 `storm_native1`。改字段须同时查两端编解码、冷加入、旧包、断流与重登。

## 3. 原格更改、缺口与眼部

| 层 | 精确契约 |
|---|---|
| 成功写入 | `F/mixin/AuthoredSection::AuthoredSection.witherstorm$observe` 在 `LevelChunk.setBlockState` 返回非空时通知 `F/StormScars::StormScars.observe`。只处理服务端主线程的身体维度，先使支撑失效、通知眼部，再标记重查截面。该信号本身不证明破坏者、掉落去向或可领取材料 |
| 显示缺口 | `F/StormScars::StormScars.sample` 只读已加载列，原稿非空气、当前严格为 `Blocks.AIR` 且无方块实体才纳入缺口。列附件最多四个 long 存重查位，队列 512，每刻 4，`F/StormScarPacket::StormScarPacket.LIMIT` 为 2048。容量、延迟或未知替代物可能造成视觉遗漏，不能据此修补或扣账 |
| 局部覆盖 | `F/volume/StormEdits::StormEdits.Cell` 的 AIR=(0,−1)，UNKNOWN=(−1,−2)，材料编码 1–255，组号 0–20。MAX_EDITS=1,048,576，MAX_SECTIONS=65,536。`F/volume/StormEditsWindow::StormEditsWindow.MAX_CELLS` 为 65,536。覆盖、快照和客户端补面均非可操作库存 |
| 查询结果 | `F/motion/StormSpatial::StormSpatial.query` 有 HIT、MISS、UNKNOWN。MAX_REGIONS=16,384，MAX_CELLS=512，盒单轴跨度上限 64。预算耗尽、非法几何或窗口不匹配不能视为射线畅通。明确的原格窗口写入见 `F/StormWindowEditor::StormWindowEditor.edit` |
| 三眼 | `F/StormEyeLedger::StormEyeLedger.observe`、`F/StormEyeLayout::StormEyeLayout.resolve` 和 `restored` 各眼独立。任一核心光路完全失去原材即闩锁，须该路全部恢复。受损地址 n 满足 `2n ≥ area` 置面积锁，降至 `5n ≤ area` 才解。中眼 44×44，深度 9，阈值 968/387。侧眼按斜向真实光路计算。未核实掩码为暗，不能用中眼的世界 Z 列代替侧眼 |

[爆炸对照](flex-explosion-test.md) 区分主世界地形和身体原格。主世界投影旁的普通 TNT 不会自动在另一维度写缺口。眼部复明已有实际补格对照，未交付自动补眼。

## 4. 承托、移交与主世界交互

1. **申请列**。`F/StormWindow::StormWindow.tick` 与 `F/StormLandingLease::StormLandingLease.request` 管理原格申请。1∶1，原申请最多 4 列，DURATION=1200 刻，`witherstorm_local` 票据超时 30 刻。核实前不降落。到期、离开、失效、停播须撤回。不能把票超时、申请期限与材料片寿命混用。
2. **取材料片**。`F/StormSupport::StormSupport.area` 的 site 半径 R=6，即 13³；site 为空走下颌专用 GRID，半开范围 [−6,11)×[−594,−572)×[987,1004)。`F/StormWorkset::StormWorkset.update` 的近身 CAP=4、TTL=40、MAX_PROBES=4。它限制运行中近身材料片和探测，不划分机器区域。
3. **同步**。`F/StormSupport::StormSupport.publish` 初次、材料 revision 不同或服务端刻为 40 的倍数时发完整材料。其余帧可复用。`F/StormSupportPacket::StormSupportPacket` 的 air、fixtures 同有或同无，上界分别为 2048、512。原格改动须让所有重叠片失效。客户端 `receive` 保留至多 12 个已供姿态。
4. **随动**。`F/mixin/EntityMovement::EntityMovement.witherstorm$collide` 以原版 `Entity.collide` 返回值为输入。联查 `F/FlexBodies::FlexBodies.collide`、`F/StormFloor::StormFloor.before`、`after`、`carry` 与 `F/mixin/ServerMovement`。以真实足迹区分支撑带动与自身步行。缺包、换材料、换玩家对象、跳离均不能套用旧位移。
5. **移交**。同片续帧和换原格片是两条证明链，材料移交成功也不自动转移观察中心。详见下表与 [最后的上升臂对照](flex-storm-lease-handoff.md)。

| 符号 | 必查条件 |
|---|---|
| `F/StormSupport::StormSupport.sameStream`、`chain` | id、origin、revision、epoch、mode 一致，cells 与 rig 同一对象。每个中间刻齐全，链跨度受 `F/RideHistory::RideHistory.MAX_BATCH` = 10 限制。这是验链上限，不许可一次走完 10 段 |
| `F/StormSupport::StormSupport.latestReachable`、`catchUp`、`confirmedStep` | 追帧分支一次最多 6 段，片中心距离平方 ≤81。可拆批不代表能跳过中间姿态。先验真实脚点，区分重复与相邻逻辑刻。固定边界 2490→2493 可接、2490→2494 超限，下一输入补余段 |
| `F/StormJoin::StormJoin.paired` | 两个不同 site 的 LIVE 片必须同 id、epoch、tick、原点和同一帧对象，均无 parts。中心差逐轴 ≤6，还须逐格核对重叠和所属组。不能仅以两片相交认定可接 |
| `F/StormLandingLease::Watch.next` | LIVE、1∶1、IDLE、无压力、无 liveUpdates，前一刻移交证明有效。新 site 所需列是原集合的子集。当前帧旧锚距离 ≤24、新锚 ≤6 且更近。只移观察中心，保留申请足迹与原截止刻 |
| `F/StormNativePress::StormNativePress.matches`、`register` | id、epoch、revision、site 与命中格匹配。请求刻在 [片刻−3,片刻]，同连接序号从正数严格递增，接收间隔至少 3 刻。此处 3 刻不是所有数据包的通用宽限 |

**原格右键**。`F/StormNativeInput::StormNativeInput.click` → `F/StormNativeAim::StormNativeAim.pick` → `F/StormNativePress` → `F/StormNativeAction::StormNativeAction.handle`。服务器独立重验授权、双世界边界和会话、原格来源、最近可见面、回调后现场。当前面向主世界创造管理员，空手打开或以无额外组件的石头、木桶、箱子尝试放置。`F/StormStorage::StormStorage.isolated` 拒绝自动连箱、邻列未知和开盖受阻。原生方块实体拥有 27 格库存，支撑包不携带容器 NBT。详见 [单桶和单箱](flex-native-cell.md)。

## 5. 材料所有权

### 整模

`F/TendrilCut::TendrilCut.debit` 检查无待付、来源加载、路径及授权，捕获货物，发破坏事件，重验现场。随后依次执行 `F/TendrilJournal::TendrilJournal.prepare` → `F/BlockCargo::BlockCargo.remove` → `F/GrowthChunk::GrowthChunk.confirm` 回读空气 → journal.commit。触手常量 TICKS=2400、POINTS=64、CUTS=256、RANGE=128，分别约束许可时长、扫掠点、许可内移除数和距离。

- `F/StageSupply::StageSupply.accept` 读取同一场景的 pending，校验唯一 ID、来源距离和扣格证据。先持久化新 ID 与在途记录，再由本层调用 `TendrilCut.ack`。已收但未确认仅补 ack。`receive` 返回 false 不能销毁收据。存盘不明时停止并保留现场。
- `F/StageSupply::StageSupply.balance` 约束 **已收唯一 ID 数 = 在途数 + 托管手持数 + 仓内数 + 已确认放回数**，且 `reserve.packed()==0`。Format=1。hands ≤1024，flights ≤8192，首次来源距离 ≤8192。ID 页见 `F/StageSupplyIds::StageSupplyIds.PAGE` =4096、PAGES=1024。不能凭工坊支持 NBT 就放宽整模的材料域。
- `F/StageSupply::StageSupply.tick` 同一服务端刻去重，无在途则不推进 clock。每 100 有效刻或发生入仓变更时保存。`F/FlowPath::FlowPath.position` 用种子低两位选 4 条轨道，半径为 `r × (1+0.12×band)`，`F/StormWork::StormWork.radius` 给出 `r=3000/divisor`。有效半径 12–4096。年龄达到 `ingress + 400` 才按状态入仓。不能按墙钟、停机时间或出生后固定 400 刻结算。
- `F/FlowBroadcast::FlowBroadcast.publish` 以运动包围盒为准，加入/保留距离 96/112，基线间隔 100。`F/FlowPacket::FlowPacket.LIMIT` 为 8192。包传运动增量，不传物品内容。`F/FlowReplica::FlowReplica.accept` 验序号及基线，TIMEOUT=12，`draw` 与 `hit` 共用显示点。最终以服务器 `StageSupply.pick` 重算为准。
- `F/CarryRack::CarryRack.available` 要求主世界在线创造、可建造、空主手、未在使用物品且无外部菜单。`StageSupply.intercept` 二次重验同一最近命中才转入托管。放回由 `StageSupply.place` 与 `F/CargoPlacement::CargoPlacement.place` 处理，不确定的放置意图保留锁定。整档一起备份场景、实际区块、`data/witherstorm_tendril/` 和 `data/witherstorm_stage_supply/<UUID>/`，详见 [存档协议](flex-stage-supply.md)。

### 工程臂

- `F/GrowthLedger::GrowthLedger.recover` 按 PREPARED、HELD、INSTALLING 等阶段恢复材料转移。与整模分账。`F/BlockCargo::BlockCargo.capture`、`matches`、`verifyStored` 限制可支持的状态、方块实体和组件。不能接受客户端自报 NBT。
- `F/GrowthLedger::GrowthLedger.heal` 只接受 `F/BeamExcavation::BeamExcavation.delivered` 确认的实际到货。经 `F/TissueRepair::TissueRepair.install`、区块回读、`F/TissueBook::TissueBook.assimilate` 再保存账本。该顺序不保证跨文件断电原子性。
- `F/WoundFront::WoundFront.inspect` 先验已登记、已损、未永久保护、目标为空。六邻面至少一面是完整、结构有效、未保护且连根的组织。普通玻璃占目标会挡住，邻面玻璃只挡该面。可生长面与玩家挖掘权分开。
- `F/TissueHarvest::TissueHarvest.destroy` 对已核实的同化组织，精准走 `BlockCargo.silk`，普通仅给一个风暴方块，不额外吐内容。现有箱子外观、状态或 NBT 相同不足以证明仍是原实例。

## 6. 动作、攻击和权限

| 入口 | 约束与执行边界 |
|---|---|
| `F/StormConfig::StormConfig.register`、`F/StormPolicy::StormPolicy.allows` | `/flex storm spawn` 可委托配置，`/stormconfig` 只管理所属风暴。默认 MONSTERS，另有 ALL、NONE；半径 8–96，默认 96，实体类型与玩家表各最多 32 条。先拒绝异场、无效或死亡目标、创造、旁观、受托人及其 `OwnableEntity`，再依次看显式拒绝、显式允许、默认模式 |
| `F/StormHunt::StormHunt.scan`、`F/StormPatrol::StormPatrol.valid` | 候选常量 64、尝试常量 8。普通巡视期限 2400 刻，主动模式 400 刻。关注、预判、牵引、出膛与实际拆取各有授权，不能以名单匹配代替写入许可 |
| `F/motion/StormScore::StormScore.sample`、`F/motion/StormHeads::StormHeads.coordinate`、`F/motion/StormAim::StormAim.solve` | 共享时钟，头部协调和动作解算各有边界。肩部 `jointLimit` 对索引 0 返回 24.4，其余 23.25，限制组合转角。锁定求解另取 `F/motion/StormReach` 的 YAW=18、PITCH=12。不能混作单一轴上下限 |
| `F/StormBeam::StormBeam.update`、`F/StormDraft::StormDraft.tick`、`F/StormLift::StormLift` | 显示光锥、拉动物体、取走方块为不同路径。光线查询 `F/StormRay::StormRay.MAX` 为 6144，显示 `F/StormLightShape::StormLightShape.REACH` 为 5200。牵引场 RADIUS=24、RANGE=192、LIMIT=48；表面拆取半径仅 1–3，单层计划最多 `1+2r(r+1)` 格 |
| `F/StormVolley::StormVolley.tick` → `F/StormShot::StormShot.tick` | 飞行上限 24 步、速度 16、半径 8。场景 epoch、会话、当前授权、保护或时间不连续均须复核。`F/StormShotSweep::StormShotSweep.scan` 与 `F/StormShotMotion::StormShotMotion.review` 查首碰，UNKNOWN 取消。无损演练与授权地形爆破分别核验 |
| `F/StormShotWard::StormShotWard.live`、`F/StormImpact::StormImpact.apply` | 发射、途中换绑、共乘或受托人进入危险区均要检查。地形爆破 POWER=10、LIMIT=12、REACH=22，三者分别用于爆炸强度、可改格半径和安全复核。事件内的投射物上下文不代表风暴拥有生命实体 |
| `F/StormClamp::StormClamp.advance`、`F/motion/StormBite::StormBite.constrain`、`F/StormWork::StormWork.pinch` | 夹咬仅认授权的 1–32 格竖柱，首挡决定止点。旁柱、半砖、横梁可挡住，不能因此取得旁物的扣格权。触手末端另查 `F/StormContact::StormContact.paths` 和扫掠首碰 |

## 7. 客户端表皮和光影

- `F/StormView::StormView.receive` 接受场景，`bake`/模型准备走资源与姿态绑定，`render` 按渲染阶段分流。默认 `-Dwitherstorm.detail=STANDARD`，实验逐格用 `EXACT`。显示精度不能改命中格、接触范围和服务器权限。
- `F/skin/ExactPages::ExactPages.build` 按 SIZE=64 分页；`F/StormExactData` 按同组、LIMIT=32768 面组织批次，WORDS=7。`F/StormExactRenderer::StormExactRenderer.draw` 和 `F/StormScarView::StormScarView.render` 需同时处理删去原面与补露出面。静态 [44,712,048 个单位面](flex-storm-exact.md) 不能直接当每帧提交量。`F/StormExactPause::StormExactPause.LIFETIME` 为 30 秒，资源重载、不同来源与不同缺口须另验。
- `F/StormPipeline::StormPipeline.shadowCasting`、`receiving`、`bulk` 分别探测影子、受光和批量接口。联查 `F/StormShadow::StormShadow.render`、`F/StormBodyCompat::StormBodyCompat.draw`。原版、Sodium、Iris 关包、Iris 开包分测，不能用加载到模组类替代有效包或正确影子证据。
- `F/StormDepth::StormDepth.project` 处理远距深度；`F/StormMaterialPass::StormMaterialPass.draw`、`F/StormShotView::StormShotView.mouth`、`F/StormLightView::StormLightView.render` 与主体的遮挡要同机位复核。`F/FlowRenderer::FlowRenderer.render` 有自己独立的实体材质和视锥路径，主体可见不保证材料可见。

## 8. 隐蔽耦合速查

| 改 A | 必查 B | 最小反例 |
|---|---|---|
| 原稿、调色板、盒边界、绑定 | 21 组编号与父子接面、`StormColumn`、眼路、牙列、旧存档的生成版本 | 盒边界相切、同一接面两侧角点、已挖空气重开 |
| 根姿、头部、颌骨或待机时钟 | `StormFrame.project`、`StormFrame.eye`、`StormContact`、`StormAim`、渲染与阴影姿态 | 大角度侧头、肩部、交叉光束、闭口齿距、攻击中途撤销 |
| `StormSupport` 追帧或 `StormJoin` | `StormFloor` 实际脚点、`StormFootPhase`、原版移动校验、`Watch.next` 和旧片撤销 | 连续、重复、缺一刻、原格改版、脚点加高 0.001 |
| 票据、工坊或近身窗口 | 原格激活与卸载、支撑重叠、会话身份、菜单存活、撤票 | 列仍在加载、玩家换维、切片切换时容器换实例 |
| 任意方块写入 | `AuthoredSection`、`StormSupport.invalidate`、`StormScars`、`StormEyeLedger`、真实容器和事件回滚 | 同刻写后撤销、玻璃占位、非空气换材、重开后同一格 |
| 授权或名单 | `StormStage.revokeUnsafe`、`StormShotWard`、`StormDraft`、`StormWork.canDebit` 与实际作用点 | 旧目标变受托人、与受托人同乘、掩体挡住自身、第三方爆炸 |
| 材料状态或落点 | journal、ID 页、守恒式、`FlowPacket`、`FlowReplica`、`CarryNet` 与 `CargoPlacement` | 已存未 ack、冷区、重复请求、事件换块、两人抢同一份 |
| 剔除、材质、着色器、视距 | 远近投影、深度恢复、洞壁补面、近墙、包内投影和重载缓存 | 同一缺口两侧、牙缝、墙后弹体、停播重入和热重载 |
| 构建配置或网络协议 | `build.gradle`、`gradle/sable-lab.gradle`、`tools/verify_flex.py`、普通 JAR 与测试 JAR 的类边界 | 无客户端类的专用服、旧协议、错误模板、意外打入演示工具 |
