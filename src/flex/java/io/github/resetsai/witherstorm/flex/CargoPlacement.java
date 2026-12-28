package io.github.resetsai.witherstorm.flex;

import static io.github.resetsai.witherstorm.flex.GrowthRules.require;

import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3d;
import dev.ryanhcode.sable.sublevel.SubLevel;
import java.util.ArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.BlockSnapshot;
import net.neoforged.neoforge.event.EventHooks;

/** World side of an exclusive, journalled cargo handoff. No material is owned by this adapter. */
final class CargoPlacement {
    private static final ThreadLocal<Boolean> WRITING = new ThreadLocal<>();
    private CargoPlacement() {}

    /** Caller records this immutable target and the exclusive delivery intent before place(). */
    static BlockPos preflight(ServerPlayer player,BlockHitResult exactSurface,BlockCargo cargo) {
        require(WRITING.get()==null,"正在放置材料");
        var at=exactSurface.getBlockPos().relative(exactSurface.getDirection()).immutable();
        check(player,player.serverLevel(),exactSurface,cargo,at,false);
        return at;
    }

    /**
     * True acknowledges durable delivery. False allows the caller to revert to held.
     * On exception retain the unresolved intent and never retry a write automatically.
     */
    static boolean place(ServerPlayer player,BlockHitResult exactSurface,BlockCargo cargo,BlockPos expectedTarget) {
        require(WRITING.get()==null,"正在放置材料");
        var world=player.serverLevel();
        var at=expectedTarget.immutable();
        WRITING.set(true);
        try {
            try { check(player,world,exactSurface,cargo,at,false); }
            catch (IllegalStateException rejected) { return false; }
            var stage=stage(world,at,cargo);
            boolean accepted=false;
            try {
                // All listeners see the actual state but only an empty, uncredited container.
                if (EventHooks.onBlockPlace(player,stage.before,exactSurface.getDirection())) return false;
                stage.check(true);
                try { check(player,world,exactSurface,cargo,at,true); }
                catch (IllegalStateException rejected) { return false; }
                stage.check(true);
                accepted=true;
            } finally {
                if (!accepted) stage.rollback();
            }
            // From here onwards a callback may already have seen the delivered inventory.
            // Never undo, refill or drop it on a later failure.
            cargo.restore(world,at);
            stage.check(false);
            var state=cargo.state();
            state.onPlace(world,at,stage.before.getState(),false);
            world.markAndNotifyBlock(at,stage.chunk,stage.before.getState(),state,Block.UPDATE_ALL,512);
            stage.check(false);
            GrowthChunk.confirm(world,at,cargo);
            stage.check(false);
            return true;
        } finally { WRITING.remove(); }
    }

    /** Evidence only. A matching image cannot establish who wrote it after a process restart. */
    static boolean confirmed(ServerPlayer player,BlockPos at,BlockCargo cargo) {
        var world=player.serverLevel();
        if (WRITING.get()!=null || !world.getServer().isSameThread() || world!=world.getServer().overworld()
                || !world.isInWorldBounds(at) || !world.isPositionEntityTicking(at)) return false;
        try {
            var chunk=loaded(world,at);
            var actual=chunk.getBlockEntities().get(at);
            if ((actual!=null)!=cargo.state().hasBlockEntity() || actual!=null && actual.isRemoved()
                    || !cargo.matches(world,at)) return false;
            var image=world.getChunkSource().chunkMap.read(chunk.getPos()).join();
            if (image.isEmpty()) return false;
            GrowthChunk.verify(image.get(),at,cargo.state(),cargo);
            return chunk==loaded(world,at) && chunk.getBlockEntities().get(at)==actual && cargo.matches(world,at);
        } catch (RuntimeException unavailable) { return false; }
    }

    private record Stage(ServerLevel world,BlockPos at,BlockCargo cargo,BlockSnapshot before,
                         LevelChunk chunk,BlockEntity shell) {
        void check(boolean blank) {
            require(loaded(world,at)==chunk && chunk.getBlockState(at)==cargo.state()
                    && chunk.getBlockEntities().get(at)==shell && (shell==null || !shell.isRemoved())
                    && (blank ? cargo.emptyShell(world,at) : cargo.matches(world,at)),
                    "放置期间方块或库存被替换，暂停核账");
        }

        void rollback() {
            check(true);
            require(idle(world),"世界正在处理其他操作，暂停回滚");
            world.restoringBlockSnapshots=true;
            try {
                int flags=Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;
                require(before.restore(flags) && chunk.getBlockState(at)==before.getState()
                        && chunk.getBlockEntities().get(at)==null,"放置回滚不明确");
            } finally { world.restoringBlockSnapshots=false; }
            GrowthChunk.confirm(world,at,before.getState());
        }
    }

    private static Stage stage(ServerLevel world,BlockPos at,BlockCargo cargo) {
        var chunk=loaded(world,at);
        var changes=new ArrayList<BlockSnapshot>(1);
        world.captureBlockSnapshots=true;
        try {
            require(world.setBlock(at,cargo.state(),Block.UPDATE_ALL),"放置写入不明确");
        } finally {
            world.captureBlockSnapshots=false;
            changes.addAll(world.capturedBlockSnapshots);
            world.capturedBlockSnapshots.clear();
        }
        var box=chunk.getBlockEntities().get(at);
        require(changes.size()==1 && changes.getFirst().getPos().equals(at)
                && changes.getFirst().getState().is(Blocks.AIR) && (box!=null)==cargo.state().hasBlockEntity(),
                "放置快照不明确");
        var stage=new Stage(world,at,cargo,changes.getFirst(),chunk,box);
        stage.check(true);
        return stage;
    }

    private static boolean idle(ServerLevel world) {
        return !world.noSave && !world.captureBlockSnapshots && !world.restoringBlockSnapshots
                && world.capturedBlockSnapshots.isEmpty();
    }

    private static LevelChunk loaded(ServerLevel world,BlockPos p) {
        var chunk=world.getChunkSource().getChunkNow(p.getX()>>4,p.getZ()>>4);
        require(chunk!=null && world.isPositionEntityTicking(p),"放置区域尚未加载");
        return chunk;
    }

    private static void check(ServerPlayer player,ServerLevel world,BlockHitResult face,BlockCargo cargo,
                              BlockPos at,boolean staged) {
        require(world.getServer().isSameThread() && world==world.getServer().overworld()
                && player.serverLevel()==world && player.isCreative() && player.isAlive() && !player.isRemoved()
                && !player.hasDisconnected() && player.mayBuild() && !player.isUsingItem()
                && player.getMainHandItem().isEmpty() && player.containerMenu==player.inventoryMenu && idle(world),
                "请在主世界使用创造模式空手放置");
        var base=face.getBlockPos();
        var eye=player.getEyePosition();
        var point=face.getLocation();
        double range=Math.min(8,player.blockInteractionRange());
        require(face.getType()==HitResult.Type.BLOCK && !face.isInside() && base.relative(face.getDirection()).equals(at)
                && world.isInWorldBounds(base) && world.isInWorldBounds(at)
                && new AABB(base).inflate(1e-5).contains(point) && eye.distanceToSqr(point)<=range*range,
                "目标面或距离不符");
        var end=eye.add(player.getViewVector(1).scale(range));
        var halo=new AABB(eye,end).minmax(new AABB(at)).inflate(1.01);
        var low=BlockPos.containing(halo.getMinPosition());
        var high=BlockPos.containing(halo.getMaxPosition());
        for (int x=low.getX()>>4;x<=high.getX()>>4;x++)
            for (int z=low.getZ()>>4;z<=high.getZ()>>4;z++) loaded(world,new BlockPos(x<<4,at.getY(),z<<4));
        var spaces=SubLevelContainer.getContainer(world);
        for (var p : new BlockPos[]{base,at}) {
            require(world.getWorldBorder().isWithinBounds(p) && !spaces.inBounds(p) && world.mayInteract(player,p)
                    && !player.blockActionRestricted(world,p,player.gameMode.getGameModeForPlayer()),"没有放置权限");
        }
        var state=cargo.state();
        require(player.mayUseItemAt(at,face.getDirection(),new ItemStack(state.getBlock()))
                && state.canSurvive(world,at),"方块不能放在此处");
        var volume=new AABB(at).deflate(1e-6);
        if (!staged) {
            require(world.getBlockState(at).is(Blocks.AIR) && world.noCollision(volume),"目标位置已有方块");
            cargo.destination(world,at);
        }
        for (var direction : Direction.values()) {
            var p=at.relative(direction);
            var neighbor=world.getBlockState(p);
            var block=neighbor.getBlock();
            require(!neighbor.hasBlockEntity() && neighbor.getFluidState().isEmpty() && !neighbor.isSignalSource()
                    && (neighbor.isAir() || (BlockCargo.supports(block) || BlockEdits.ordinary(block)
                    || ShellBlocks.isShell(block) || neighbor.is(Blocks.GLASS))
                    && neighbor.isCollisionShapeFullBlock(world,p)),"目标紧邻设备、流体或不稳定方块");
        }
        require(world.getBlockState(base).isFaceSturdy(world,base,face.getDirection())
                && !player.getBoundingBox().intersects(volume)
                && world.getEntities((Entity)null,volume,e -> e instanceof Player || !e.isSpectator()).isEmpty(),"目标无支撑或有实体");
        var ray=new ClipContext(eye,end,ClipContext.Block.OUTLINE,ClipContext.Fluid.ANY,player);
        var seen=staged ? new Before(world,at).clip(ray) : world.clip(ray);
        require(seen.getType()==HitResult.Type.BLOCK && !seen.isInside() && seen.getBlockPos().equals(base)
                && seen.getDirection()==face.getDirection() && seen.getLocation().distanceToSqr(point)<=1e-8
                && ProjectileUtil.getEntityHitResult(player,eye,point,new AABB(eye,point).inflate(1),
                        e -> !e.isSpectator() && e.isPickable(),eye.distanceToSqr(point))==null,
                "最近命中面已变化");
        for (var sub : spaces.getAllSubLevels())
            require(clearRigid(sub,eye,point,volume),"刚性结构遮挡或占用");
        var rig=FlexRig.find(world);
        if (rig!=null && rig.projected()!=null) {
            var ctx=new VolumeAccess(rig,world,world.getServer().getLevel(Workshop.KEY),player);
            require(ctx.grid()!=null && rig.active() && GrowthRules.current(ctx)==rig.projected().cells
                    && clearProjection(rig.projected(),eye,point,volume),"活动结构遮挡、占用或正在更新");
        }
    }

    // A freshly assembled Sable 2.0.7 body can precede its cached world bounds by a tick.
    // Invert the small candidate volume and sight line, and inspect only resident plot chunks.
    private static boolean clearRigid(SubLevel sub,Vec3 eye,Vec3 point,AABB volume) {
        var pose=sub.logicalPose();
        var local=new BoundingBox3d(volume).transformInverse(pose).toMojang();
        var start=pose.transformPositionInverse(eye);
        var end=pose.transformPositionInverse(point);
        var path=new AABB(start,end).minmax(local);
        if (!(path.getXsize()<=24 && path.getYsize()<=24 && path.getZsize()<=24)) return false;
        var plot=sub.getPlot();
        var lo=BlockPos.containing(path.getMinPosition());
        var hi=BlockPos.containing(path.getMaxPosition());
        for (var holder : plot.getLoadedChunks()) {
            var chunk=holder.getChunk();
            if (chunk==null) return false;
            var cp=chunk.getPos();
            int x=cp.x,z=cp.z;
            if (x<(lo.getX()>>4) || x>(hi.getX()>>4) || z<(lo.getZ()>>4) || z>(hi.getZ()>>4)) continue;
            for (var cell : BlockPos.betweenClosed(Math.max(x<<4,lo.getX()),lo.getY(),Math.max(z<<4,lo.getZ()),
                    Math.min((x<<4)+15,hi.getX()),hi.getY(),Math.min((z<<4)+15,hi.getZ()))) {
                if (chunk.getBlockState(cell).isAir()) continue;
                var box=new AABB(cell);
                if (box.intersects(local) || box.contains(start) || box.clip(start,end).isPresent()) return false;
            }
        }
        var box=sub.boundingBox().toMojang();
        return !box.intersects(volume) && !box.contains(eye) && box.clip(eye,point).isEmpty();
    }

    static boolean clearProjection(ProjectedGrid grid,Vec3 eye,Vec3 point,AABB target) {
        if (grid.pick(eye,point)!=null) return false;
        for (var part : grid.parts) if (part.bounds().intersects(target)) return false;
        return true;
    }

    /** Ignore exactly our staged block when checking for a new wall after the place callback. */
    private record Before(ServerLevel world,BlockPos at) implements BlockGetter {
        @Override public int getHeight() { return world.getHeight(); }
        @Override public int getMinBuildHeight() { return world.getMinBuildHeight(); }
        @Override public BlockState getBlockState(BlockPos p) {
            return p.equals(at) ? Blocks.AIR.defaultBlockState() : loaded(world,p).getBlockState(p);
        }
        @Override public FluidState getFluidState(BlockPos p) { return getBlockState(p).getFluidState(); }
        @Override public BlockEntity getBlockEntity(BlockPos p) {
            return p.equals(at) ? null : loaded(world,p).getBlockEntities().get(p);
        }
    }
}
