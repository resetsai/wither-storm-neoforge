package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.util.Locale;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.phys.Vec3;

/** Transient server-side constraint. Never serializes an item, its stack or a second inventory. */
final class Grip {
    private static final double MAX_STEP = .23;
    private static final double MAX_LOAD = .27;
    private ItemEntity held;
    private GripSeat seat;
    private ProjectedGrid previous;
    private Vec3 velocity = Vec3.ZERO;
    private double load;
    private String state = "空闲";

    FramePacket.Cargo cargo() {
        return held == null ? null : new FramePacket.Cargo(held.getId(),held.getUUID(),held.position());
    }

    boolean holding() { return held != null; }
    double load() { return load; }

    String status() {
        return String.format(Locale.ROOT, "抓取 %s · 速度 %.4f 格/刻 · 单位质量受力 %.4f",
                held == null ? state : "已夹持 " + held.getId(), velocity.length(), load);
    }

    void take(FlexRig rig, ServerLevel world) {
        if (rig.performing()) throw new IllegalStateException("动作进行中，无法手动夹持");
        if (!rig.arm() || !rig.active() || rig.obstacle() != null)
            throw new IllegalStateException("需要处于活动且未受阻的长臂");
        if (holding()) throw new IllegalStateException("请先释放已夹持的掉落物");
        if (!take(world, rig.projected(), rig.connectivity()))
            throw new IllegalStateException("需要低速掉落物同时接触连通的槽底和叉壁");
    }

    boolean take(ServerLevel world, ProjectedGrid view, Connectivity links) {
        return take(world,view,links,null);
    }

    boolean take(ServerLevel world, ProjectedGrid view, Connectivity links, java.util.UUID target) {
        if (holding() || !links.driveable()) return false;
        var area = view.bounds(new BlockPos(40, 1, 2)).minmax(view.bounds(new BlockPos(43, 1, 3))).inflate(1);
        for (var item : world.getEntitiesOfClass(ItemEntity.class, area)) {
            if (target != null && !target.equals(item.getUUID())) continue;
            if (!usable(item) || item.getDeltaMovement().length() > MAX_STEP) continue;
            var constraint = GripSeat.find(view, links, item.getBoundingBox());
            if (constraint == null) continue;
            var support = new Vec3(0, item.getGravity(), 0);
            double impulse = support.distanceTo(item.getDeltaMovement());
            if (impulse > MAX_LOAD) continue;
            held = item;
            seat = constraint;
            previous = view;
            velocity = Vec3.ZERO;
            load = impulse;
            // Balance the next vanilla gravity step. Never persist NoGravity or change pickup/age.
            item.setDeltaMovement(support);
            LogUtils.getLogger().info("FLEX_GRIP item={} count={} contacts={}+{} pos={} load={}",
                    held.getUUID(), held.getItem().getCount(), seat.floor(), seat.tooth(), held.position(), load);
            return true;
        }
        return false;
    }

    private static boolean usable(ItemEntity item) {
        return item.getType() == EntityType.ITEM && item.isAlive() && !item.getItem().isEmpty()
                && !item.isPassenger() && !item.isVehicle() && !item.noPhysics && !item.isInWater() && !item.isInLava();
    }

    void tick(FlexRig rig, ServerLevel world) {
        if (!holding()) return;
        if (!rig.arm() || !rig.active() || rig.obstacle() != null) clear();
        else follow(world, rig.projected(), rig.connectivity());
    }

    void follow(ServerLevel world, ProjectedGrid next, Connectivity links) {
        if (!holding()) return;
        if (!usable(held) || world.getEntity(held.getUUID()) != held) {
            stop("目标离开", null);
            return;
        }
        if (!links.controlled(seat.floor()) || !links.controlled(seat.tooth())) {
            stop("接触处断开", Vec3.ZERO);
            return;
        }
        var box = held.getBoundingBox();
        if (!seat.touches(previous.map, box) || held.getDeltaMovement().length() > MAX_STEP) {
            stop("脱离接触", null);
            return;
        }
        var delta = seat.displacement(next, box);
        var support = new Vec3(0, held.getGravity(), 0);
        if (delta == null || delta.length() > MAX_STEP || delta.subtract(velocity).add(support).length() > MAX_LOAD) {
            stop("超出夹持能力", Vec3.ZERO);
            return;
        }
        var sweep = box.expandTowards(delta).deflate(1e-5);
        var from = previous.cells == next.cells ? previous : new ProjectedGrid(next.cells, previous.map);
        if (!world.isPositionEntityTicking(BlockPos.containing(held.position().add(delta)))
                || !world.getWorldBorder().isWithinBounds(sweep)) {
            stop("超出活动区", Vec3.ZERO);
            return;
        }
        if (!world.noCollision(held, sweep)) {
            stop("前方地形受阻", Vec3.ZERO);
            return;
        }
        if (SweepGuard.hits(from, next, box.deflate(.0015), delta)) {
            stop("臂内受阻", Vec3.ZERO);
            return;
        }
        load = delta.subtract(velocity).add(support).length();
        velocity = delta;
        previous = next;
        held.setPos(held.position().add(delta));
        held.hasImpulse = true;
        held.setDeltaMovement(support);
    }

    void release() {
        if (!holding()) throw new IllegalStateException("没有夹持掉落物");
        if (usable(held)) held.setOnGround(false);
        stop("主动释放", velocity);
    }

    void clear() {
        if (holding()) stop("停机或受阻", Vec3.ZERO);
    }

    private void stop(String reason, Vec3 launch) {
        if (launch != null && usable(held)) {
            held.setDeltaMovement(launch);
            held.hurtMarked = true;
        }
        LogUtils.getLogger().info("FLEX_DROP item={} reason={} pos={} velocity={} load={}",
                held.getUUID(), reason, held.position(), held.getDeltaMovement(), load);
        state = reason;
        held = null;
        seat = null;
        previous = null;
        velocity = launch == null ? Vec3.ZERO : launch;
        load = 0;
    }
}
