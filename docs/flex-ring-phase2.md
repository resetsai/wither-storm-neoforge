# 环流第二期：击落、落地与五层环盘

本文记录[环流设计](design/ring-mechanics-and-art.md)第七节第二期的实现边界。它接续[第一期](flex-ring-lifecycle.md)，不是第三期实机定参，也不是全尺寸客户端验收。

## 当前结论

玩家近战挥击、合法弹射物或爆炸半径覆盖环流块时，该块离开外环，并在主世界生成承接轨道位置与切向速度的 `FallingBlockEntity`。在轨阶段仍不生成实体。同一 ID 只属于环流或下坠之一。

`ATTRACTED` 落地还原原始方块，`DEBRIS` 落地变为风暴方块。落点不可立块时转为掉落物。原版 `FallingBlockEntity.tick` 直接 `level.setBlock`，不会发 `BlockEvent.EntityPlaceEvent`。带 `witherstorm_ring_fall` 的下坠体在 tick 结束时记录实际落格或掉落；账本只按这份记录结算，并在该格启动 80 刻防再吸。实体消失但没有记录结果时，不按附近旧方块推断，也不再生成第二个下坠体。落地后 80 刻内，`StormWork.canDebit` 与牵引候选会拒绝立刻再吸。

`FlowPath` 在入轨后改走 `RingDisk`：五层同心阶梯、约 15° 独立倾角、慢进动、逐层滞后和内快外慢。`ATTRACTED` 落在第 4–5 层，`DEBRIS` 落在第 1–2 层。渲染继续用视锥剔除和朝向相机的面，并按吸引、残骸、修补、退场四态着色。调度选中后先进入 `REPAIRING` 并保持可见，下一帧再经 `WoundFront` 落格；失败则退回 `ORBIT`。

## 夹具与未验证项

`RingPhase2Tests` 使用夹具槽位 610–629。几何与颜色测试不改世界。击落与落地夹具在工坊主世界生成真实下坠方块，不代表 `witherstorm:body_v1` 或 3,000 格原稿已验收。真实客户端瞄准、专用服联机、Sodium/Iris 和第三期波纹未做。

本地快速校验只跑离线护栏与构建。全量 GameTest 以当次 CI 的 `All N required tests passed` 为准。基线现为 451 项。

## 失败场次

- `2d8391f` 的独立审查指出落地误匹配、重载重复下坠实体、爆炸冲量为零、吸引块未偏外层、修补态未出现。已按审查修正。
- CI `52643401962` 失败 9 项：落地观察挂在未触发的 `EntityPlaceEvent` 上，倾角试件取在旋转轴上，`FlowPacket` 拉长了旧线格式并撑破稳态增量，大半径入轨步长超过 1。本轮改为记录真实下坠结果、恢复旧包布局并把 `look` 写入标志高位、滞后由环心本地跟随、入轨时长按实际盘面弦长计算。全量 GameTest 仍以当次 CI 为准。
