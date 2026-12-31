package io.github.resetsai.witherstorm.flex;

import static io.github.resetsai.witherstorm.flex.GrowthRules.require;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/** One layer, optionally folded once on a specified convex edge. A reverse breadth-first peel keeps the remaining
 * patch connected to its last cell (the actual point of aim). */
final class StormLift {
    private static final Direction[] SIDES=Direction.values();
    private final HashMap<BlockPos,BlockState> samples=new HashMap<>();
    private final ArrayDeque<BlockPos> queue=new ArrayDeque<>();
    private final HashMap<BlockPos,Direction> faces=new HashMap<>();
    private final UUID stage;
    private final UUID batchId=UUID.randomUUID();
    private final Direction turn;
    private final long bond;
    private long paidAt=Long.MIN_VALUE;
    private boolean aborted;
    final Direction face;
    final int size,budget,resistance;

    // Precisely the plain beam palette plus existing cargo types. No change to
    // old single-cell, arm, assimilation or player build authorizations.
    static boolean material(BlockState state) {
        return BeamExcavation.natural(state) || state.is(Blocks.COBBLESTONE) || state.is(Blocks.OAK_LOG);
    }

    private static int weight(BlockState state) {
        return BeamSlab.weight(state);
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
        this(player,id,center,face,radius,null);
    }

    /** The second normal faces the eye too. No unfolding an arbitrarily
     * branching wall, no turning away from the eye or past a second edge. */
    static Direction secondary(Direction face,Vec3 toEye) {
        Direction best=null;
        double projected=.10*toEye.length();
        for (var side:SIDES) {
            if (side.getAxis()==face.getAxis()) continue;
            double dot=toEye.dot(Vec3.atLowerCornerOf(side.getNormal()));
            if (dot>projected) { best=side; projected=dot; }
        }
        require(best!=null,"视角过正，不能确认第二暴露面");
        return best;
    }

    StormLift(ServerPlayer player,UUID id,BlockPos center,Direction face,int radius,Direction turn) {
        var world=player.serverLevel();
        stage=id;
        this.face=face;
        this.turn=turn;
        bond=StormStage.bondVersion(world,id);
        require(radius>=1 && radius<=BeamSlab.MAX_RADIUS && bond>=0,"仅允许本场 1～3 格的表面授权");
        require(material(read(world,center)) && read(world,center.relative(face)).isAir(),"中心没有朝向眼部的暴露面");
        require(turn==null || turn.getAxis()!=face.getAxis() && read(world,center.relative(turn)).isAir(),
                "瞄点必须位于朝眼的凸棱上");
        faces.put(center.immutable(),face);
        queue.add(center.immutable());
        int load=0;
        var pending=new ArrayDeque<>(queue);
        while (!pending.isEmpty()) {
            var p=pending.removeFirst();
            require(player.distanceToSqr(Vec3.atCenterOf(p))<=128.*128 && world.mayInteract(player,p)
                    && StormStage.permittedTarget(world,stage,p),"表面包含未授权、被占用或未知的格子");
            var normal=faces.get(p);
            require(read(world,p.relative(normal,2)).isAir(),"牵引面前方缺少两格脱离空间");
            load+=weight(samples.get(p));
            for (var side:SIDES) {
                var q=p.relative(side);
                if (read(world,q).isAir() || faces.containsKey(q) || q.distManhattan(center)>radius) continue;
                var next=normal;
                if (side==normal.getOpposite()) {
                    // Only the edge through the target can lead around to the second sheet.
                    if (turn==null || normal!=face || p.get(turn.getAxis())!=center.get(turn.getAxis())
                            || !read(world,p.relative(turn)).isAir()) continue;
                    next=turn;
                } else if (turn!=null && normal==face && side==turn
                        && p.get(turn.getAxis())==center.get(turn.getAxis())) continue;
                else if (turn!=null && normal==turn && side==face
                        && q.get(face.getAxis())==center.get(face.getAxis())) continue;
                if (!read(world,q.relative(next)).isAir()) continue;
                faces.put(q,next);
                queue.add(q);
                pending.add(q);
            }
        }
        require(turn==null || faces.containsValue(turn),"第二面没有朝眼相连的格子");
        size=queue.size();
        require(size<=BeamSlab.maxCells(radius),"取料超过单层折面范围");
        int cost=0;
        for (var p:queue) for (var side:SIDES) {
            var q=p.relative(side);
            if (!faces.containsKey(q) && !samples.get(q).isAir())
                cost+=side==faces.get(p).getOpposite()?BeamSlab.BACK_LINK_COST:BeamSlab.SIDE_LINK_COST;
        }
        budget=BeamSlab.budgetFor(size);
        resistance=BeamSlab.layerResistance(0,cost,load);
        require(resistance<budget,"受力不足，质量与连接 "+resistance+" 达到试验阈值 "+budget);
    }

    BlockPos next() { return queue.getLast(); }
    int paid() { return size-queue.size(); }
    boolean done() { return queue.isEmpty(); }
    Direction nextFace() { return faces.get(next()); }
    Vec3 paymentPoint() {
        var p=Vec3.atCenterOf(next());
        // Aim just inside the exposed side, never through the nearer sheet.
        return nextFace()==face ? p : p.relative(nextFace(),.4975);
    }
    FlowPath.Peel peel() { return new FlowPath.Peel(nextFace(),BeamSlab.clampDelay(queue.size()-1)); }
    BeamSlab.Batch batch() {
        return new BeamSlab.Batch(batchId,size,paid(),resistance,budget,face,turn,aborted);
    }
    void abort() { aborted=true; }
    boolean aborted() { return aborted; }
    FlowPath.Peel clampAbortedPeel(FlowPath.Peel original) {
        return BeamSlab.clampPeel(original,paid(),size,true);
    }
    void acknowledge(BlockPos source,long time) {
        paidAt=time;
        require(next().equals(source),"光束实材与原格不一致");
        queue.removeLast();
        samples.put(source,Blocks.AIR.defaultBlockState());
    }

    boolean safe(ServerLevel world,ServerPlayer owner) {
        if (aborted || StormStage.bondVersion(world,stage)!=bond || done()) return false;
        if (!BeamSlab.withinGraceWindow(paidAt,world.getGameTime())) return false;
        for (var sample:samples.entrySet()) {
            var p=sample.getKey();
            if (!TendrilTrace.loaded(world,p) || world.getBlockState(p)!=sample.getValue()
                    || world.getBlockEntity(p)!=null) return false;
        }
        for (var p:queue) if (owner.distanceToSqr(Vec3.atCenterOf(p))>128.*128
                || BeamSlab.nearBondOrPet(world,stage,p)) return false;
        return StormStage.permittedTarget(world,stage,next());
    }

    String status() { return "已取 "+paid()+"/"+size+" 格，质量与连接 "+resistance+"/"+budget; }
}
