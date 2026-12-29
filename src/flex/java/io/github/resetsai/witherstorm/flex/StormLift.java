package io.github.resetsai.witherstorm.flex;

import static io.github.resetsai.witherstorm.flex.GrowthRules.require;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/** Temporary, one-layer lift. A reverse breadth-first peel keeps the remaining
 * patch connected to its last cell (the actual point of aim). */
final class StormLift {
    private static final Direction[] SIDES=Direction.values();
    private final HashMap<BlockPos,BlockState> samples=new HashMap<>();
    private final ArrayDeque<BlockPos> queue=new ArrayDeque<>();
    private final UUID stage;
    private final long bond;
    private long paidAt=Long.MIN_VALUE;
    final Direction face;
    final int size,budget,resistance;

    // Precisely the plain beam palette plus existing cargo types. No change to
    // old single-cell, arm, assimilation or player build authorizations.
    static boolean material(BlockState state) {
        return BeamExcavation.natural(state) || state.is(Blocks.COBBLESTONE) || state.is(Blocks.OAK_LOG);
    }

    private static int weight(BlockState state) {
        if (state.is(Blocks.DIRT) || state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.COARSE_DIRT)
                || state.is(Blocks.ROOTED_DIRT) || state.is(Blocks.CLAY)) return 2;
        if (state.is(Blocks.OAK_LOG)) return 4;
        if (state.is(Blocks.DEEPSLATE)) return 7;
        return 6;
    }

    private BlockState read(ServerLevel world,BlockPos p) {
        return samples.computeIfAbsent(p,key->{
            require(TendrilTrace.loaded(world,key),"取料表面或相邻区域未激活");
            var state=world.getBlockState(key);
            require((state.isAir() || material(state)) && world.getBlockEntity(key)==null,
                    "取料面接触设备、流体、高抗性或未授权材料");
            return state;
        });
    }

    StormLift(ServerPlayer player,UUID id,BlockPos center,Direction face,int radius) {
        var world=player.serverLevel();
        stage=id;
        this.face=face;
        bond=StormStage.bondVersion(world,id);
        require(radius>=1 && radius<=3 && bond>=0,"仅允许本场 1～3 格的表面授权");
        require(material(read(world,center)) && read(world,center.relative(face)).isAir(),"中心没有朝向眼部的暴露面");
        var selected=new HashSet<BlockPos>();
        selected.add(center.immutable());
        queue.add(center.immutable());
        int cost=0,load=0;
        var pending=new ArrayDeque<>(queue);
        while (!pending.isEmpty()) {
            var p=pending.removeFirst();
            require(player.distanceToSqr(Vec3.atCenterOf(p))<=128.*128 && world.mayInteract(player,p)
                    && StormStage.permittedTarget(world,stage,p),"表面包含未授权、被占用或未知的格子");
            require(read(world,p.relative(face,2)).isAir(),"牵引面前方缺少两格脱离空间");
            load+=weight(samples.get(p));
            for (var side:SIDES) {
                var q=p.relative(side);
                if (read(world,q).isAir() || selected.contains(q)) continue;
                if (side==face.getOpposite()) { cost+=8; continue; }
                if (q.distManhattan(center)>radius || !read(world,q.relative(face)).isAir()) {
                    cost+=3;
                    continue;
                }
                selected.add(q);
                queue.add(q);
                pending.add(q);
            }
        }
        size=queue.size();
        budget=9*size;
        resistance=cost+load;
        require(resistance<budget,"受力不足，质量与连接 "+resistance+" 达到试验阈值 "+budget);
    }

    BlockPos next() { return queue.getLast(); }
    int paid() { return size-queue.size(); }
    boolean done() { return queue.isEmpty(); }
    FlowPath.Peel peel() { return new FlowPath.Peel(face,queue.size()-1); }
    void acknowledge(BlockPos source,long time) {
        paidAt=time;
        require(next().equals(source),"光束实材与原格不一致");
        queue.removeLast();
        samples.put(source,Blocks.AIR.defaultBlockState());
    }

    boolean safe(ServerLevel world,ServerPlayer owner) {
        if (StormStage.bondVersion(world,stage)!=bond || done()) return false;
        if (paidAt!=Long.MIN_VALUE && world.getGameTime()-paidAt>1) return false;
        for (var sample:samples.entrySet()) {
            var p=sample.getKey();
            if (!TendrilTrace.loaded(world,p) || world.getBlockState(p)!=sample.getValue()
                    || world.getBlockEntity(p)!=null) return false;
        }
        for (var p:queue) if (owner.distanceToSqr(Vec3.atCenterOf(p))>128.*128
                || StormStage.nearBond(world,stage,p)) return false;
        return StormStage.permittedTarget(world,stage,next());
    }

    String status() { return "已取 "+paid()+"/"+size+" 格，质量与连接 "+resistance+"/"+budget; }
}
