package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.util.Locale;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.saveddata.SavedData;

/** Server-owned registry for the first single assembly. Persistent addresses, disposable runtime. */
final class FlexRig extends SavedData {
    private static final String FILE = "witherstorm_flex";
    private static final Factory<FlexRig> FACTORY = new Factory<>(() -> {
        throw new UnsupportedOperationException("Use build");
    }, FlexRig::read);
    private final UUID id;
    private final BlockPos anchor;
    private final BlockPos origin;
    private final Observers observers = new Observers();
    final Interactions actions = new Interactions();
    final Landings landings = new Landings();
    private long version;
    private boolean installed, sleeping;
    // A one-shot, in-memory capability. A deserialized record is never authorized to rebuild a machine.
    private boolean fresh;
    private int bend, pitch, shift, sway;
    private double phase;
    private double angle, inclination, offset;
    private GridLease lease;
    private SableMotor motor;
    private PoseSample pose, lastSafe;
    private String obstacle;
    private int blockedTicks;
    private ProjectedGrid projected;
    final java.util.Deque<ProjectedGrid> recent = new java.util.ArrayDeque<>();
    private long revision;
    private String error;
    private int waiting;

    FlexRig(UUID id, BlockPos anchor, BlockPos origin) {
        this.id = id;
        this.anchor = anchor.immutable();
        this.origin = origin.immutable();
        this.fresh = true;
    }

    static FlexRig find(ServerLevel world) {
        return world.getDataStorage().get(FACTORY, FILE);
    }

    static FlexRig build(ServerLevel world, BlockPos anchor) {
        if (world.getServer().overworld() != world || world.getServer().getLevel(Workshop.KEY) == null)
            throw new IllegalStateException("请在主世界创建，确认工作区维度可用");
        if (find(world) != null) throw new IllegalStateException("已有结构，不能覆盖原有方块");
        Workshop.requireClear(world, anchor);
        var rig = new FlexRig(UUID.randomUUID(), anchor, Workshop.ORIGIN);
        world.getDataStorage().set(FILE, rig);
        rig.setDirty();
        return rig;
    }

    static FlexRig read(CompoundTag tag, HolderLookup.Provider access) {
        if (tag.getInt("Format") != 1 || !tag.hasUUID("Id") || !tag.contains("Origin") || !tag.contains("Anchor"))
            throw new IllegalArgumentException("Invalid flexible structure header");
        var rig = new FlexRig(tag.getUUID("Id"), BlockPos.of(tag.getLong("Anchor")), BlockPos.of(tag.getLong("Origin")));
        rig.fresh = false;
        rig.installed = tag.getBoolean("Installed");
        rig.sleeping = tag.getBoolean("Sleeping");
        rig.version = tag.getLong("Version");
        rig.revision = tag.getLong("Revision");
        rig.bend = Mth.clamp(tag.getInt("Bend"), -32, 32);
        rig.pitch = Mth.clamp(tag.getInt("Pitch"), -14, 14);
        rig.shift = Mth.clamp(tag.getInt("Shift"), -3, 3);
        rig.sway = Mth.clamp(tag.getInt("Sway"),0,32);
        rig.phase = tag.getDouble("Phase");
        if (!Double.isFinite(rig.phase)) rig.phase = 0;
        rig.angle = Mth.clamp(tag.getDouble("Angle"), -32, 32);
        rig.inclination = Mth.clamp(tag.getDouble("Inclination"), -14, 14);
        rig.offset = Mth.clamp(tag.getDouble("Offset"), -3, 3);
        if (tag.contains("SafePose")) {
            rig.lastSafe = PoseSample.read(tag.getCompound("SafePose"));
            if (rig.lastSafe.start().distanceToSqr(net.minecraft.world.phys.Vec3.atCenterOf(rig.anchor)) > 64
                    || !Lattice.workshop(rig.lastSafe).safe()) throw new IllegalArgumentException("Invalid stored reference pose");
        }
        if (!rig.installed || !Double.isFinite(rig.angle + rig.inclination + rig.offset)) {
            rig.sleeping = true;
            rig.error = "未完成装配或存储异常，保留原始区块";
        }
        return rig;
    }

    @Override public CompoundTag save(CompoundTag tag, HolderLookup.Provider access) {
        tag.putInt("Format", 1);
        tag.putUUID("Id", id);
        tag.putLong("Anchor", anchor.asLong());
        tag.putLong("Origin", origin.asLong());
        tag.putBoolean("Installed", installed);
        tag.putBoolean("Sleeping", sleeping);
        tag.putLong("Version", version);
        tag.putLong("Revision", revision);
        tag.putInt("Bend", bend);
        tag.putInt("Pitch", pitch);
        tag.putInt("Shift", shift);
        tag.putInt("Sway",sway);
        tag.putDouble("Phase",phase);
        tag.putDouble("Angle", angle);
        tag.putDouble("Inclination", inclination);
        tag.putDouble("Offset", offset);
        if (lastSafe != null) tag.put("SafePose",lastSafe.save());
        return tag;
    }

    UUID id() { return id; }
    BlockPos anchor() { return anchor; }
    BlockPos origin() { return origin; }
    long version() { return version; }
    PoseSample pose() { return pose; }
    ProjectedGrid projected() { return projected; }
    long revision() { return revision; }
    boolean active() { return !sleeping && projected != null && motor != null && lease != null; }
    boolean ownsResources() { return lease != null || motor != null; }
    Object activation() { return lease; }
    String obstacle() { return obstacle; }
    boolean canRestore() { return installed && !sleeping && error == null; }

    void setTarget(String action, int n) {
        if (!active()) throw new IllegalStateException("当前结构尚未就绪或已休眠");
        obstacle = null;
        blockedTicks = 0;
        switch (action) {
            case "bend" -> {
                sway = 0;
                bend = Mth.clamp(n,-32,32);
            }
            case "sway" -> {
                sway = Mth.clamp(n,0,32);
                bend = 0;
            }
            case "pitch" -> pitch = Mth.clamp(n, -14, 14);
            case "shift" -> shift = Mth.clamp(n, -3, 3);
            default -> throw new IllegalArgumentException("Unknown motor " + action);
        }
        setDirty();
    }

    void resume() {
        if (!installed && !fresh) throw new IllegalStateException("装配未完成，已隔离");
        sleeping = false;
        error = null;
        setDirty();
    }

    void sleep() {
        sleeping = true;
        setDirty();
        release();
    }

    /** Called on explicit sleep, observation range exit, dimension loss and server shutdown. */
    void release() {
        actions.release();
        observers.reset(this);
        pose = null;
        projected = null;
        recent.clear();
        waiting = 0;
        if (!ownsResources()) return;
        int tickets = lease == null ? 0 : lease.size();
        try {
            if (motor != null) {
                motor.close();
                if (motor.live()) throw new IllegalStateException("物理句柄未释放");
                motor = null;
            }
        } finally {
            if (lease != null) {
                lease.close();
                lease = null;
            }
        }
        LogUtils.getLogger().info("FLEX_RELEASE id={} pose={} ticketsRemoved={} handles=0", id, version, tickets);
    }

    void tick(ServerLevel world, ServerLevel grid) {
        if (sleeping) return;
        if (grid == null || !world.isPositionEntityTicking(anchor) || !world.isPositionEntityTicking(anchor.east(12))) {
            release();
            return;
        }
        if (lease == null) lease = new GridLease(grid, id, origin);
        if (!lease.ready()) {
            if (pose != null) release();
            else if (++waiting > 300) throw new IllegalStateException("等待工作区区块更新超时");
            return;
        }
        if (!installed) {
            if (!fresh) throw new IllegalStateException("拒绝重建丢失的机器");
            fresh = false;
            Workshop.install(grid, origin);
            installed = true;
            setDirty();
            LogUtils.getLogger().info("FLEX_INSTALL id={} dim={} origin={}", id, grid.dimension().location(), origin.toShortString());
        }
        if (motor == null) {
            motor = new SableMotor(world, anchor, angle, inclination, offset);
            LogUtils.getLogger().info("FLEX_WAKE id={} origin={} pose={} tickets={} wait={}",
                    id, origin.toShortString(), version, lease.size(), waiting);
        }
        if (sway > 0) phase = (phase+Math.min(.035,.75/sway)) % (Math.PI*2);
        angle += Mth.clamp((sway == 0 ? bend : sway*Math.sin(phase)) - angle, -.8, .8);
        inclination += Mth.clamp(pitch - inclination, -.35, .35);
        offset += Mth.clamp(shift - offset, -.05, .05);
        var proposed = motor.advance(angle, inclination, offset, 1);
        var candidate = Lattice.workshop(proposed);
        var previous = projected == null ? null : projected.cells;
        var current = CellGrid.capture(grid, origin, previous);
        if (current != previous) revision++;
        var from = previous == current ? projected : lastSafe == null ? null
                : new ProjectedGrid(current,Lattice.workshop(lastSafe));
        if (from == null) Lattice.accept(null,candidate);
        else {
            // A motor can run ahead during a blockage. Consume the backlog in bounded, tested steps.
            for (int i = 0; i < 10 && !from.map.withinStep(candidate,.22); i++) {
                proposed = lastSafe.interpolate(proposed,.5);
                candidate = Lattice.workshop(proposed);
            }
        }
        var next = new ProjectedGrid(current,candidate);
        String denied = from == null ? null : SweepGuard.obstacle(world,from,next);
        if (denied == null) {
            projected = next;
            pose = lastSafe = proposed;
            if (obstacle != null) LogUtils.getLogger().info("FLEX_CLEAR id={} v={}",id,version);
            obstacle = null;
            blockedTicks = 0;
        } else {
            // Keep the accepted geometry, even across a sleep or restart. The motor can retreat or wait.
            if (obstacle == null) LogUtils.getLogger().info("FLEX_BLOCKED id={} v={} reason={} at={}",
                    id,version,denied,lastSafe.start());
            obstacle = denied;
            projected = from;
            pose = lastSafe;
            if (++blockedTicks == 4 && denied.equals("形变预算")) sway = bend = pitch = 0;
        }
        if (previous != current) recent.clear();
        recent.addFirst(projected);
        if (recent.size() > 4) recent.removeLast();
        version++;
        setDirty();
        observers.publish(this, world);
        actions.expire(world);
    }

    void fail(RuntimeException ex) {
        LogUtils.getLogger().error("FLEX_SUSPEND id={}", id, ex);
        error = ex.getMessage();
        sleep();
    }

    String status() {
        return String.format(Locale.ROOT, "%s · 工作区 %s · v%d · %s · %d 张票 · 实测偏航 %.2f°",
                id, origin.toShortString(), version, error != null ? error : active() ? "运行" : sleeping ? "休眠" : "等待区块",
                lease == null ? 0 : lease.size(), pose != null ? pose.yaw() : 0.0)
                + (obstacle == null ? "" : " · 受阻 " + obstacle);
    }
}
