package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.BlockEvent;

/** One authorized beam burst. Never sweeps a radius around a hit or resumes after a restart. */
final class BeamExcavation {
    private static final Set<Block> SURFACE = Set.of(Blocks.STONE,Blocks.ANDESITE,Blocks.GRANITE,Blocks.DIORITE,
            Blocks.DEEPSLATE,Blocks.TUFF,Blocks.CALCITE,Blocks.DIRT,Blocks.COARSE_DIRT,Blocks.ROOTED_DIRT,
            Blocks.GRASS_BLOCK,Blocks.CLAY,Blocks.BLACKSTONE,Blocks.NETHERRACK,Blocks.END_STONE);
    private static final int RANGE = 48, BURST = 24, GAP = 3;
    private final Set<BlockPos> removed = new HashSet<>();
    private final List<Material> moving = new ArrayList<>();
    private ServerPlayer owner;
    private BoundingBox area;
    private long opened, first, lastTick = Long.MIN_VALUE, nextCut;
    private int arrived;
    private boolean busy;

    boolean active() { return owner != null; }

    String status() {
        return "光束" + (active() ? "已授权" : "已停止") + " · 拆取 " + removed.size()
                + " · 牵引 " + moving.size() + " · 到达 " + arrived;
    }

    String start(ServerPlayer operator,BlockPos a,BlockPos b) {
        var world = operator.serverLevel();
        if (busy || active()) throw new IllegalStateException("请先停止当前光束");
        if (!authorized(operator,world)) throw new IllegalStateException("需要主世界创造管理员");
        if (Math.abs((long)a.getX()-b.getX())>8 || Math.abs((long)a.getY()-b.getY())>8
                || Math.abs((long)a.getZ()-b.getZ())>8)
            throw new IllegalStateException("光束授权区域每轴最多 9 格");
        if (!loaded(world,new AABB(Vec3.atCenterOf(a),Vec3.atCenterOf(b))))
            throw new IllegalStateException("光束授权区域越界或未加载");
        owner = operator;
        area = BoundingBox.fromCorners(a,b);
        removed.clear();
        opened = world.getGameTime();
        first = -1;
        arrived = 0;
        return status();
    }

    String stop() {
        if (active()) {
            moving.forEach(Material::release);
            moving.clear();
            owner = null;
            LogUtils.getLogger().info("FLEX_BEAM_END cut={} arrived={}",removed.size(),arrived);
        }
        return status();
    }

    private static boolean authorized(ServerPlayer player,ServerLevel world) {
        return player != null && world.getServer().isSameThread() && world.getServer().overworld()==world
                && player.serverLevel()==world && player.isAlive() && !player.isRemoved() && !player.hasDisconnected()
                && player.hasPermissions(2) && player.isCreative() && player.mayBuild() && !world.noSave;
    }

    /** Return each real entity on its first arrival only. A null hit steers existing pieces without digging. */
    List<ItemEntity> tick(ServerLevel world,Vec3 mouth,BlockHitResult hit) {
        if (!active() || busy) return List.of();
        long now = world.getGameTime();
        if (!authorized(owner,world) || now-opened>=260 || mouth==null || !Double.isFinite(mouth.lengthSqr())
                || !loaded(world,new AABB(mouth,mouth).inflate(.2))) {
            stop();
            return List.of();
        }
        if (now == lastTick) return List.of();
        lastTick = now;
        busy = true;
        try {
            var result = new ArrayList<ItemEntity>();
            for (var it = moving.iterator(); it.hasNext();) {
                var item = it.next();
                if (!item.steer(world,mouth,now)) {
                    item.release();
                    it.remove();
                } else if (item.arrival == now) {
                    arrived++;
                    result.add(item);
                    LogUtils.getLogger().info("FLEX_BEAM_ARRIVE id={} elapsed={} distance={}",item.getUUID(),
                            now-item.born,item.getBoundingBox().getCenter().distanceTo(mouth));
                }
            }
            if (first < 0 && hit != null && hit.getType()==HitResult.Type.BLOCK) first = now;
            if (first >= 0 && now-first < BURST && now>=nextCut && removed.size()<BURST/GAP
                    && hit != null && hit.getType()==HitResult.Type.BLOCK) {
                nextCut = now+GAP;
                cut(world,mouth,hit,now);
            }
            if (moving.isEmpty() && first>=0 && now-first>=BURST) stop();
            return List.copyOf(result);
        } finally {
            busy = false;
        }
    }

    /** Check every traversed chunk before vanilla's ray clip, including negative directions. */
    private static boolean loaded(ServerLevel world,AABB path) {
        var low = BlockPos.containing(path.minX,path.minY,path.minZ);
        var high = BlockPos.containing(path.maxX,path.maxY,path.maxZ);
        if (!world.isInWorldBounds(low) || !world.isInWorldBounds(high)
                || !world.getWorldBorder().isWithinBounds(low) || !world.getWorldBorder().isWithinBounds(high)) return false;
        for (int x=low.getX()>>4;x<=high.getX()>>4;x++) for (int z=low.getZ()>>4;z<=high.getZ()>>4;z++) {
            if (!world.hasChunk(x,z) || !world.isPositionEntityTicking(new BlockPos(x<<4,low.getY(),z<<4))) return false;
        }
        return true;
    }

    static boolean delivered(ServerPlayer operator,ItemEntity item) {
        if (!(item instanceof Material part) || !part.committed || part.arrival<0
                || !operator.getUUID().equals(part.operator)) return false;
        var world = operator.serverLevel();
        return authorized(operator,world) && part.valid(world) && world.isPositionEntityTicking(part.blockPosition())
                && world.getGameTime() < part.arrival+48 && part.expires>=world.getGameTime()
                && part.getBoundingBox().getCenter().distanceToSqr(part.mouth)<=.32*.32;
    }

    static boolean natural(BlockState state) {
        return SURFACE.contains(state.getBlock()) && state==state.getBlock().defaultBlockState();
    }

    private boolean visible(ServerLevel world,Vec3 mouth,BlockHitResult hit,BlockState expected) {
        var p = hit.getBlockPos();
        var delta = hit.getLocation().subtract(mouth);
        if (!authorized(owner,world) || world.captureBlockSnapshots || world.restoringBlockSnapshots
                || !world.capturedBlockSnapshots.isEmpty() || hit.isInside() || !area.isInside(p) || removed.contains(p)
                || !(delta.lengthSqr()>=.25 && delta.lengthSqr()<=RANGE*RANGE)
                || !new AABB(p).inflate(1e-5).contains(hit.getLocation())
                || !loaded(world,new AABB(mouth,hit.getLocation()).inflate(.25))
                || SubLevelContainer.getContainer(world).inBounds(p)
                || !world.mayInteract(owner,p) || owner.blockActionRestricted(world,p,owner.gameMode.getGameModeForPlayer()))
            return false;
        var state = world.getBlockState(p);
        if (!natural(state) || expected != null && state!=expected || world.getBlockEntity(p)!=null) return false;
        for (var side : Direction.values()) {
            var q = p.relative(side);
            if (!world.hasChunkAt(q) || !world.isPositionEntityTicking(q) || world.getBlockEntity(q)!=null) return false;
            var neighbor = world.getBlockState(q);
            // Reject fluids, unsupported ceilings, attached components and adjacent devices.
            if (!neighbor.getFluidState().isEmpty()
                    || !neighbor.isAir() && (side==hit.getDirection() || !natural(neighbor))) return false;
        }
        var end = hit.getLocation().add(delta.normalize().scale(1e-4));
        var actual = world.clip(new ClipContext(mouth,end,ClipContext.Block.OUTLINE,ClipContext.Fluid.ANY,owner));
        return actual.getType()==HitResult.Type.BLOCK && actual.getBlockPos().equals(p)
                && actual.getDirection()==hit.getDirection() && actual.getLocation().distanceToSqr(hit.getLocation())<1e-8;
    }

    private void cut(ServerLevel world,Vec3 mouth,BlockHitResult hit,long now) {
        if (!visible(world,mouth,hit,null)) return;
        var p = hit.getBlockPos().immutable();
        var state = world.getBlockState(p);
        var out = Vec3.atCenterOf(p).add(Vec3.atLowerCornerOf(hit.getDirection().getNormal()).scale(.68));
        if (out.distanceToSqr(mouth)>RANGE*RANGE
                || NeoForge.EVENT_BUS.post(new BlockEvent.BreakEvent(world,p,state,owner)).isCanceled()
                || !visible(world,mouth,hit,state)) return;
        var item = new Material(world,out,state,now,owner.getUUID());
        // Stage a non-pickable item first. A veto or event-side change leaves the block intact.
        try {
            if (!world.addFreshEntity(item) || !item.valid(world)
                    || item.getBoundingBox().getCenter().distanceToSqr(out)>1e-10
                    || !visible(world,mouth,hit,state)) return;
            if (!world.removeBlock(p,false) || world.getBlockState(p)==state) return;
            item.committed = true;
        } finally {
            if (!item.committed) item.discard();
        }
        removed.add(p);
        if (active() && item.steer(world,mouth,now)) moving.add(item);
        else item.release();
        world.levelEvent(2001,p,Block.getId(state));
        world.gameEvent(GameEvent.BLOCK_DESTROY,p,GameEvent.Context.of(owner,state));
        LogUtils.getLogger().info("FLEX_BEAM_CUT id={} n={} tick={} source={} material={}",
                item.getUUID(),removed.size(),now-first,p.toShortString(),state.getBlock());
    }

    /** Same vanilla item throughout. Steering changes only the next velocity, never teleports or recreates it. */
    private static final class Material extends ItemEntity {
        private final Block material;
        private final long born;
        private final UUID operator;
        private Vec3 mouth;
        private long arrival = -1, expires;
        private boolean committed, released;

        Material(ServerLevel world,Vec3 center,BlockState state,long now,UUID operator) {
            super(world,center.x,center.y-.125,center.z,new ItemStack(state.getBlock()),0,0,0);
            material = state.getBlock();
            this.operator = operator;
            born = now;
            expires = now+3;
            setNeverPickUp(); // Also prevents vanilla merging while under control.
        }

        boolean valid(ServerLevel world) {
            return !released && isAlive() && world.getEntity(getUUID())==this && !isPassenger() && !isVehicle()
                    && !noPhysics && !isInWater() && !isInLava() && getItem().is(material.asItem())
                    && getItem().getCount()==1 && getItem().getComponentsPatch().isEmpty();
        }

        boolean steer(ServerLevel world,Vec3 mouth,long now) {
            if (!valid(world) || now-born>140 || arrival>=0 && now-arrival>=48) return false;
            var box = getBoundingBox();
            var delta = mouth.subtract(box.getCenter());
            double distance = delta.length();
            if (!(distance<=RANGE)) return false;
            var move = delta.scale(Math.min(.55,.65/Math.max(.001,distance)));
            var sweep = box.expandTowards(move);
            if (!loaded(world,sweep.inflate(.02)) || !world.noCollision(this,sweep)) return false;
            for (var p : BlockPos.betweenClosed(BlockPos.containing(sweep.minX,sweep.minY,sweep.minZ),
                    BlockPos.containing(sweep.maxX,sweep.maxY,sweep.maxZ)))
                if (!world.isEmptyBlock(p) || !world.getFluidState(p).isEmpty()) return false;
            this.mouth = mouth;
            if (arrival<0 && now>born && distance<=.32) arrival = now;
            expires = now+3;
            setOnGround(false);
            setDeltaMovement(move.add(0,getGravity(),0));
            hasImpulse = hurtMarked = true;
            return true;
        }

        void release() {
            if (released) return;
            released = true;
            setNoPickUpDelay();
            setDeltaMovement(Vec3.ZERO);
            hasImpulse = hurtMarked = true;
        }

        @Override public void tick() {
            if (!released && level().getGameTime()>expires) release();
            super.tick();
        }

        // A stopped controller never leaves an uncollectable item in a saved chunk.
        @Override public boolean shouldBeSaved() { return committed && super.shouldBeSaved(); }
        @Override public void addAdditionalSaveData(CompoundTag tag) {
            super.addAdditionalSaveData(tag);
            if (!released) tag.putShort("PickupDelay",(short)0);
        }
    }
}
