# 整模排练

在新创造测试存档、主世界管理员权限下使用。输入点为原稿的 (0,0,0)。Z 正向是正面。X、Z 要在已加载区块内。省略末尾倍率时为原稿的 1∶1 尺寸，显示范围可能超过主世界建筑高度。倍率 32 对应约 94 格高，适合短距离检查。所有模式都从相同的 [原稿世界数据](flex-original-world.md) 和绑定曲线读取。

```mcfunction
/flex storm show ~ 1650 ~
/flex storm bind
/flex storm demo
/flex storm idle
/flex storm search 0 -12 7
/flex storm sweep 2 15 -8
/flex storm pull 1 4 -9
/flex storm bite 0
/flex storm hurt 2
/flex storm guard
/flex storm move
/flex storm status
/flex storm stop
```

可在飞行状态用 `/tp @s ~ 1202 ~4352 180 -6` 从前方观看首条命令建立的体积，先记下返回位置，首次移动到陌生地形可能会等待区块生成。头号 0、1、2 按原稿西、中、东排列。前两个角度以度计，表示偏航和仰俯请求。受创参数为原稿组号。动作自然结束后过渡到待机。排练命令本身不会拆地形、派发战利品或载入沿途区块。

[原姿态实机全景](media/original/realone.jpg) · [待机](media/original/prevfar2.jpg) · [逐格原稿存档复查](flex-original-world.md)

服务器保留一座结构的 UUID、原点、倍率和模式，不重放已发的打击。客户端按同一组时间和命令计算姿势，异步扫描 SVOL，用一次性静态顶点缓冲和逐帧截面矩阵渲染。表面网格用作观察，不能拿远景的粗格去判定拾取或命中。重进、资源重载、换维度都要复查。未签收整模外壳的站立和跨区块机器，旧工程臂的验收不能替代这一步。
[十三条触手的近根发力、下探、活动范围和逐帧复查](flex-root-motion.md) · [内腔守卫](flex-sanctum-motion.md) · [开口与牙缝](flex-storm-teeth.md)
