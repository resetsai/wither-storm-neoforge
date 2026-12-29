package io.github.resetsai.witherstorm.flex;

import static io.github.resetsai.witherstorm.flex.GrowthRules.require;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Explicitly enrolled, finite supply. A flight owns no material outside GrowthLedger. */
final class StormIntake {
    private record Sample(BlockPos pos, BlockState material) {}
    private final GrowthLedger ledger;
    private ServerPlayer owner;
    private UUID rig;
    private List<Sample> column;
    private int consumed, ticks;
    private enum Mode { GROW, STOCK, REPAIR }
    private Mode mode = Mode.GROW;
    private String state = "空闲";
    private GrowthLedger.Flight flight;
    private IntakeDisplay preview;
    private ProjectedGrid previous;
    private Vec3 point;

    StormIntake(GrowthLedger ledger) { this.ledger = ledger; }

    String status() {
        return "吸入 " + (owner == null ? state : flight == null ? "等待下一格" :
                consumed + "/" + column.size() + " · 飞行 " + ticks + " 刻 → " + flight.target().toShortString());
    }

    String start(VolumeAccess ctx, BlockPos from, BlockPos to) {
        return start(ctx,from,to,Mode.GROW);
    }

    String start(VolumeAccess ctx, BlockPos from, BlockPos to, boolean store) {
        return start(ctx,from,to,store ? Mode.STOCK : Mode.GROW);
    }

    String startRepair(VolumeAccess ctx, BlockPos from, BlockPos to) {
        return start(ctx,from,to,Mode.REPAIR);
    }

    private String start(VolumeAccess ctx, BlockPos from, BlockPos to, Mode nextMode) {
        require(owner == null,"已有吸入任务");
        drive(ctx);
        long dx = Math.abs((long)from.getX()-to.getX()), dy = Math.abs((long)from.getY()-to.getY());
        long dz = Math.abs((long)from.getZ()-to.getZ());
        require(dx+dy+dz <= 3 && dx+dy+dz == Math.max(dx,Math.max(dy,dz)), "只能指定 1～4 格同轴直列");
        var samples = new ArrayList<Sample>();
        for (var p : BlockPos.betweenClosed(from,to)) {
            GrowthRules.sourceAccess(ctx,p);
            var material = BlockCargo.capture(ctx.world(),p).state();
            require(!material.hasBlockEntity() || from.equals(to),"容器只能单独指定，不可拼接材料列");
            require(nextMode != Mode.REPAIR || BeamExcavation.natural(material),"伤口修复仅接受天然实心材料");
            samples.add(new Sample(p.immutable(),material));
        }
        // Peel from the closer end, independent of the order of the command arguments.
        var eye = ctx.player().getEyePosition();
        if (samples.getLast().pos.distToCenterSqr(eye) < samples.getFirst().pos.distToCenterSqr(eye))
            java.util.Collections.reverse(samples);
        var first = samples.getFirst();
        GrowthRules.source(ctx,first.pos,BlockCargo.capture(ctx.world(),first.pos),false);
        owner = ctx.player();
        rig = ctx.rig().id();
        column = List.copyOf(samples);
        consumed = 0;
        mode = nextMode;
        try {
            launch(ctx);
            return status();
        } catch (RuntimeException failure) {
            finish("启动失败");
            throw failure;
        }
    }

    private static void drive(VolumeAccess ctx) {
        GrowthRules.active(ctx);
        var rig = ctx.rig();
        require(ctx.player().isCreative(),"吸入需要创造模式");
        require(rig.obstacle() == null && rig.connectivity().driveable()
                && rig.core.denial(rig.projected().cells,rig.connectivity()) == null,"动力中断或结构受阻");
    }

    private void check(VolumeAccess ctx) {
        require(owner == ctx.player() && ctx.rig().id().equals(rig),"任务已取消");
        drive(ctx);
        var world = ctx.world();
        require(!world.captureBlockSnapshots && !world.restoringBlockSnapshots && world.capturedBlockSnapshots.isEmpty(),
                "主世界正在处理其他方块操作");
        BlockPos low = column.getFirst().pos, high = column.getLast().pos;
        if (low.compareTo(high)>0) { var swap = low; low = high; high = swap; }
        // Entire 1-block halo, including diagonals. At most 3 * 3 * 6 positions.
        for (var p : BlockPos.betweenClosed(low.offset(-1,-1,-1),high.offset(1,1,1))) {
            require(world.isInWorldBounds(p) && world.getWorldBorder().isWithinBounds(p)
                    && world.isPositionEntityTicking(p) && world.hasChunkAt(p),"材料区未加载或越界");
            BlockState expected = null;
            for (int i=consumed;i<column.size();i++) if (column.get(i).pos.equals(p)) expected = column.get(i).material;
            require(expected == null ? world.isEmptyBlock(p) && world.getFluidState(p).isEmpty() && world.getBlockEntity(p)==null
                    : world.getBlockState(p) == expected && expected.hasBlockEntity() == (world.getBlockEntity(p)!=null),
                    "材料列已改变或缺少一格隔离带");
        }
    }

    private void launch(VolumeAccess ctx) {
        check(ctx);
        var sample = column.get(consumed);
        point = Vec3.atCenterOf(sample.pos);
        java.util.function.Consumer<BlockPos> guard = target -> {
            check(ctx);
            require(GrowthRules.current(ctx) == ctx.rig().projected().cells,"工作区已改变，请等待同步");
            path(ctx,ctx.rig().projected(),ctx.center(target),sample.pos);
        };
        flight = mode == Mode.REPAIR
                ? ledger.beginRepairFlight(ctx,sample.pos,guard)
                : ledger.beginFlight(ctx,sample.pos,mode == Mode.STOCK,guard);
        consumed++;
        ticks = 0;
        check(ctx);
        previous = ctx.rig().projected();
        var display = new IntakeDisplay(ctx.world(),point,flight.state(),flight.id());
        preview = display;
        if (!ctx.world().addFreshEntity(display) || preview != display || !display.isAlive()) {
            display.discard();
            throw new IllegalStateException("无法显示飞行材料");
        }
        LogUtils.getLogger().info("FLEX_INTAKE_BEGIN rig={} operation={} n={}/{} source={} target={}",
                rig,flight.id(),consumed,column.size(),flight.source().toShortString(),flight.target().toShortString());
    }

    /** Test the route before debit, then the actual relative sweep on every accepted pose. */
    private void path(VolumeAccess ctx, ProjectedGrid from, Vec3 end, BlockPos donor) {
        var world = ctx.world();
        var delta = end.subtract(point);
        require(delta.lengthSqr()<=64*64,"飞行路径超限");
        var body = new AABB(point,point).inflate(IntakeDisplay.HALF);
        var next = ctx.rig().projected();
        if (from.cells != next.cells) from = new ProjectedGrid(next.cells,from.map);
        require(!SweepGuard.hits(from,next,body,delta),"飞行路径穿过结构");
        int count = Math.max(1,(int)Math.ceil(delta.length()/.3));
        var step = delta.scale(1.0/count);
        for (int i=0;i<count;i++) {
            var volume = body.move(step.scale(i)).expandTowards(step);
            for (var p : BlockPos.betweenClosed(BlockPos.containing(volume.minX,volume.minY,volume.minZ),
                    BlockPos.containing(volume.maxX,volume.maxY,volume.maxZ))) {
                require(world.isInWorldBounds(p) && world.getWorldBorder().isWithinBounds(p)
                        && world.isPositionEntityTicking(p) && world.hasChunkAt(p)
                        && (p.equals(donor) || world.isEmptyBlock(p)), "飞行路径未加载或被地形阻挡");
            }
            boolean atSource = donor != null && new AABB(donor).intersects(volume);
            require((atSource || world.noCollision(volume)) && GrowthRules.unoccupied(ctx,volume,preview),
                    "飞行路径被占用");
        }
    }

    void tick(FlexRig rig, ServerLevel world, ServerLevel grid) {
        if (owner == null) return;
        var ctx = new VolumeAccess(rig,world,grid,owner);
        try {
            if (flight == null) launch(ctx);
            else advance(ctx);
        } catch (IllegalStateException failure) {
            var player = ctx.player();
            String message = finish("已暂停 · " + failure.getMessage());
            if (!player.hasDisconnected() && !player.isRemoved())
                player.displayClientMessage(Component.literal(message),true);
        }
    }

    private void advance(VolumeAccess ctx) {
        check(ctx);
        GrowthRules.sourceAccess(ctx,flight.source());
        require(++ticks<=180,"飞行超时");
        require(preview.isAlive() && ctx.world().getEntity(preview.getUUID()) == preview
                && preview.position().equals(point),"飞行预览丢失");
        var target = ctx.center(flight.target());
        var delta = target.subtract(point);
        double speed = Math.min(.28,.08+.009*ticks);
        boolean arrived = delta.lengthSqr() <= speed*speed;
        var next = arrived ? target : point.add(delta.normalize().scale(speed));
        path(ctx,previous,next,null);
        previous = ctx.rig().projected();
        point = next;
        preview.moveToPoint(point,ticks,target.distanceToSqr(point)<=4.5*4.5);
        if (!arrived) return;
        preview.discard();
        preview = null;
        ledger.arrive(ctx,flight,() -> check(ctx));
        IntakeDisplay.burstArrival(ctx.world(),point);
        LogUtils.getLogger().info("FLEX_INTAKE_ARRIVE rig={} operation={} ticks={} at={}",rig,flight.id(),ticks,point);
        flight = null;
        if (consumed == column.size()) finish((mode == Mode.STOCK ? "吞入 " : mode == Mode.REPAIR ? "修复 " : "完成 ") + consumed + " 格");
    }

    FlightTarget target() {
        return flight!=null && preview!=null && preview.isAlive() && point!=null
                ? new FlightTarget(flight.id(),point,IntakeDisplay.HALF) : null;
    }

    boolean intercept(VolumeAccess ctx,UUID id) {
        var seen=target();
        if (owner==null || seen==null || !seen.id().equals(id)) return false;
        // A claimed preview is never allowed to complete its old automatic delivery.
        try {
            return ledger.intercept(ctx,flight,() -> {
                var current=target();
                return seen.equals(current) && preview.position().equals(point)
                        && ctx.world().getEntity(preview.getUUID())==preview
                        && ctx.world().isPositionEntityTicking(BlockPos.containing(point))
                        && ctx.world().mayInteract(ctx.player(),BlockPos.containing(point))
                        && current.reachable(ctx.player(),ctx.rig().projected())
                        && GrowthRules.current(ctx)==ctx.rig().projected().cells;
            });
        } finally {
            var held=ledger.carrying(ctx.player().getUUID());
            if (held!=null && held.id().equals(id)) finish("已在途中抓取");
        }
    }

    String stop() { return owner == null ? status() : finish("手动停止或结构释放"); }

    private String finish(String reason) {
        if (preview != null) preview.discard();
        if (flight != null) ledger.release(flight);
        LogUtils.getLogger().info("FLEX_INTAKE_END rig={} reason={} {}",rig,reason,ledger.status());
        state = reason;
        flight = null;
        preview = null;
        previous = null;
        owner = null;
        column = null;
        rig = null;
        return status();
    }
}
