package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Locale;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;

/** Server-owned registry for the first single assembly. Persistent addresses, disposable runtime. */
final class FlexRig extends SavedData {
    private static final String FILE = "witherstorm_flex";
    private static final Factory<FlexRig> FACTORY = new Factory<>(() -> {
        throw new UnsupportedOperationException("Use build");
    }, FlexRig::read);
    private final UUID id;
    private final TravelPlan travel;
    final BeaconGuide guide = new BeaconGuide();
    private final BlockPos origin;
    private final Observers observers = new Observers();
    private final PlateContacts plates = new PlateContacts();
    final DoorSafety doors = new DoorSafety();
    final Interactions actions = new Interactions();
    final Landings landings = new Landings();
    private long version;
    private boolean installed, sleeping;
    private final boolean arm;
    final PulseCore core = new PulseCore();
    final GrowthLedger growth = new GrowthLedger();
    final StormIntake intake = new StormIntake(growth);
    final Grip grip = new Grip();
    final CarryNet hands = new CarryNet();
    private ArmAction action;
    private Connectivity links;
    // A one-shot, in-memory capability. A deserialized record is never authorized to rebuild a machine.
    private boolean fresh;
    private int bend, pitch, shift, sway;
    private double phase;
    private int wave;
    private double amplitude, wavePhase;
    private int twist;
    private double roll;
    private int extend;
    private double stretch = 1;
    private double angle, inclination, offset;
    private GridLease lease;
    private SableMotor motor;
    private PoseSample pose, lastSafe;
    private String obstacle;
    private int blockedTicks;
    private ProjectedGrid projected;
    final RideHistory rides = new RideHistory();
    final java.util.Deque<ProjectedGrid> recent = new java.util.ArrayDeque<>();
    private long revision;
    private String error;
    private int waiting;

    FlexRig(UUID id, BlockPos anchor, BlockPos origin) { this(id,anchor,origin,false); }

    FlexRig(UUID id, BlockPos anchor, BlockPos origin, boolean arm) {
        this.arm = arm;
        this.id = id;
        travel = new TravelPlan(anchor);
        this.origin = origin.immutable();
        this.fresh = true;
    }

    static FlexRig find(ServerLevel world) {
        return world.getDataStorage().get(FACTORY, FILE);
    }

    static FlexRig build(ServerLevel world, BlockPos anchor) { return build(world,anchor,false); }

    static FlexRig build(ServerLevel world, BlockPos anchor, boolean arm) {
        if (world.getServer().overworld() != world || world.getServer().getLevel(Workshop.KEY) == null)
            throw new IllegalStateException("请在主世界创建，确认工作区维度可用");
        requireVacant(find(world),world.getServer().getWorldPath(LevelResource.ROOT).resolve("data"));
        Workshop.requireClear(world, anchor, arm);
        var rig = new FlexRig(UUID.randomUUID(), anchor, Workshop.ORIGIN, arm);
        world.getDataStorage().set(FILE, rig);
        rig.setDirty();
        return rig;
    }

    static void requireVacant(FlexRig current, Path directory) {
        if (current != null) throw new IllegalStateException("已有结构，不能覆盖原有方块");
        // DimensionDataStorage also caches null after a failed read. Only a proven
        // absence permits a new registration, before any tickets or blocks are touched.
        if (!Files.notExists(directory.resolve(FILE+".dat"), LinkOption.NOFOLLOW_LINKS))
            throw new IllegalStateException("结构登记文件已存在或无法访问，拒绝覆盖。请停服备份并核对版本及日志");
    }

    static FlexRig read(CompoundTag tag, HolderLookup.Provider access) {
        if (!tag.contains("Format",Tag.TAG_INT) || tag.getInt("Format") != 1 || !tag.hasUUID("Id")
                || !tag.contains("Origin",Tag.TAG_LONG) || !tag.contains("Anchor",Tag.TAG_LONG))
            throw new IllegalArgumentException("Invalid flexible structure header");
        var rig = new FlexRig(tag.getUUID("Id"), BlockPos.of(tag.getLong("Anchor")), BlockPos.of(tag.getLong("Origin")),tag.getBoolean("Arm"));
        rig.travel.read(tag);
        rig.core.read(tag,rig.arm);
        rig.growth.read(tag.getCompound("Growth"),rig);
        rig.extend = Mth.clamp(tag.getInt("Extend"),0,12);
        rig.stretch = Mth.clamp(tag.getDouble("Stretch"),1,1.12);
        rig.fresh = false;
        rig.installed = tag.getBoolean("Installed");
        rig.sleeping = tag.getBoolean("Sleeping");
        rig.version = tag.getLong("Version");
        rig.revision = tag.getLong("Revision");
        int yaw = rig.maxYaw(), pitch = rig.maxPitch();
        rig.bend = Mth.clamp(tag.getInt("Bend"), -yaw, yaw);
        rig.pitch = Mth.clamp(tag.getInt("Pitch"), -pitch, pitch);
        rig.shift = Mth.clamp(tag.getInt("Shift"), -3, 3);
        rig.sway = Mth.clamp(tag.getInt("Sway"),0,yaw);
        rig.wave = rig.arm ? Mth.clamp(tag.getInt("Wave"),0,22) : 0;
        rig.amplitude = rig.arm ? Mth.clamp(tag.getDouble("Amplitude"),0,22) : 0;
        rig.wavePhase = tag.getDouble("WavePhase");
        rig.phase = tag.getDouble("Phase");
        if (!Double.isFinite(rig.phase)) rig.phase = 0;
        rig.angle = Mth.clamp(tag.getDouble("Angle"), -yaw, yaw);
        rig.inclination = Mth.clamp(tag.getDouble("Inclination"), -pitch, pitch);
        rig.offset = Mth.clamp(tag.getDouble("Offset"), -3, 3);
        if (tag.contains("Twist") || tag.contains("Roll")) {
            rig.twist = tag.getInt("Twist");
            rig.roll = tag.getDouble("Roll");
            if (!tag.contains("Twist",Tag.TAG_INT)
                    || !tag.contains("Roll",Tag.TAG_DOUBLE)
                    || !rig.canTwist() || Math.abs((long)rig.twist) > DriveShape.MAX_TWIST
                    || !(Math.abs(rig.roll) <= DriveShape.MAX_TWIST)
                    || (rig.twist != 0 && rig.extend != 0) || (rig.roll != 0 && rig.stretch > 1.000001))
                throw new IllegalArgumentException("Invalid stored twist");
        }
        if (tag.contains("SafePose")) {
            rig.lastSafe = PoseSample.read(tag.getCompound("SafePose"));
            if (rig.lastSafe.start().distanceToSqr(net.minecraft.world.phys.Vec3.atCenterOf(rig.anchor())) > 64
                    || !Lattice.workshop(rig.lastSafe,rig.arm).safe()) throw new IllegalArgumentException("Invalid stored reference pose");
        }
        if (!rig.installed || !Double.isFinite(rig.angle + rig.inclination + rig.offset + rig.stretch + rig.amplitude + rig.wavePhase)) {
            rig.sleeping = true;
            rig.error = "未完成装配或存储异常，保留原始区块";
        }
        return rig;
    }

    @Override public CompoundTag save(CompoundTag tag, HolderLookup.Provider access) {
        tag.putInt("Format", 1);
        tag.putUUID("Id", id);
        tag.putBoolean("Arm",arm);
        core.save(tag);
        tag.put("Growth",growth.save());
        tag.putInt("Extend",extend);
        tag.putDouble("Stretch",stretch);
        travel.save(tag);
        tag.putLong("Origin", origin.asLong());
        tag.putBoolean("Installed", installed);
        tag.putBoolean("Sleeping", sleeping);
        tag.putLong("Version", version);
        tag.putLong("Revision", revision);
        tag.putInt("Bend", bend);
        tag.putInt("Pitch", pitch);
        tag.putInt("Shift", shift);
        tag.putInt("Sway",sway);
        tag.putInt("Wave",wave);
        tag.putDouble("Amplitude",amplitude);
        tag.putDouble("WavePhase",wavePhase);
        tag.putDouble("Phase",phase);
        tag.putDouble("Angle", angle);
        tag.putDouble("Inclination", inclination);
        tag.putDouble("Offset", offset);
        if (twist != 0 || roll != 0) {
            tag.putInt("Twist",twist);
            tag.putDouble("Roll",roll);
        } else {
            tag.remove("Twist");
            tag.remove("Roll");
        }
        if (lastSafe != null) tag.put("SafePose",lastSafe.save());
        return tag;
    }

    UUID id() { return id; }
    boolean arm() { return arm; }
    GridLayout layout() { return GridLayout.of(arm); }
    boolean contains(BlockPos p) { return Workshop.contains(p,arm); }
    Connectivity connectivity() { return links; }
    BlockPos anchor() { return travel.anchor(); }
    Vec3 base() { return travel.base(); }
    Vec3 goal() { return travel.goal(); }
    BlockPos origin() { return origin; }
    long version() { return version; }
    PoseSample pose() { return pose; }
    int controlCount() { return motor == null ? 0 : motor.count(); }
    ProjectedGrid projected() { return projected; }
    long revision() { return revision; }
    boolean active() { return !sleeping && projected != null && lease != null && links != null && (motor != null || !links.driveable() || obstacle != null || core.denial(projected.cells,links) != null); }
    boolean ownsResources() { return lease != null || motor != null; }
    double waveAmplitude() { return amplitude; }
    Object activation() { return lease; }
    String obstacle() { return obstacle; }
    boolean canRestore() { return installed && !sleeping && error == null; }

    private int maxYaw() { return arm ? 120 : 32; }
    private int maxPitch() { return arm ? 42 : 14; }

    private void checkDrive() {
        if (!active()) throw new IllegalStateException("当前结构尚未就绪或已休眠");
        String cause = core.denial(projected.cells,links);
        if (cause != null) throw new IllegalStateException(cause);
        if (!links.driveable()) throw new IllegalStateException("承重断开");
    }

    boolean performing() { return action != null; }

    void begin(ArmAction next) {
        checkDrive();
        if (!arm || obstacle != null || performing() || grip.holding() || guide.active()
                || !travel.base().equals(travel.goal()) || !pose.straight() || pose.stretch()>1.000001
                || bend!=0 || pitch!=0 || sway!=0 || wave!=0 || twist!=0 || shift!=0 || extend!=0
                || angle!=0 || inclination!=0 || amplitude!=0 || roll!=0 || offset!=0 || stretch!=1)
            throw new IllegalStateException("需要静止、未夹持且各轴归零的长臂");
        action = java.util.Objects.requireNonNull(next);
    }

    boolean recoil() { return performing() && action.recoil(); }

    void stopAction() {
        if (performing()) {
            grip.clear();
            action = null;
        }
    }

    private void manual() {
        if (performing()) throw new IllegalStateException("动作进行中，用 /flex halt 退出");
    }

    void travel(BlockPos relative) {
        manual();
        checkDrive();
        travel.travel(relative,obstacle == null ? null : measuredBase());
        guide.stop();
        setDirty();
    }

    void follow(boolean enabled) {
        if (enabled) {
            manual();
            if (!arm) throw new IllegalStateException("短机房不支持信物引导");
            checkDrive();
            halt();
            guide.start();
        } else if (guide.active()) halt();
    }

    void halt() {
        stopAction();
        guide.stop();
        travel.halt(obstacle == null ? null : measuredBase());
        setDirty();
    }

    private Vec3 measuredBase() {
        return lastSafe == null ? travel.base() : lastSafe.start().subtract(0,.5,3+offset);
    }

    void setCore(boolean on) {
        core.configure(arm,on);
        setDirty();
    }

    private boolean canTwist() {
        return arm && sway == 0 && wave == 0 && amplitude == 0
                && Math.max(Math.abs(angle),Math.abs(bend)) <= DriveShape.TWIST_YAW
                && Math.max(Math.abs(inclination),Math.abs(pitch)) <= DriveShape.TWIST_PITCH;
    }

    void setTarget(String action, int n) {
        manual();
        if (!active()) throw new IllegalStateException("当前结构尚未就绪或已休眠");
        String cause = core.denial(projected.cells,links);
        if (cause != null) throw new IllegalStateException(cause);
        if (action.equals("twist") && !arm) throw new IllegalStateException("扭转仅用于长臂");
        long magnitude = Math.abs((long)n);
        if (action.equals("twist") && magnitude > DriveShape.MAX_TWIST)
            throw new IllegalStateException("扭转上限为 ±" + DriveShape.MAX_TWIST + "°");
        boolean twisting = twist != 0 || roll != 0;
        if (switch (action) {
            case "twist" -> n != 0 && !canTwist();
            case "wave", "sway" -> twisting && n != 0;
            case "bend" -> twisting && magnitude > DriveShape.TWIST_YAW;
            case "pitch" -> twisting && magnitude > DriveShape.TWIST_PITCH;
            default -> false;
        }) throw new IllegalStateException("扭转期间请关闭行波与摆动，偏航限 ±" + DriveShape.TWIST_YAW
                + "°，俯仰限 ±" + DriveShape.TWIST_PITCH + "°。请等各轴回到范围内再试");
        obstacle = null;
        blockedTicks = 0;
        if (magnitude > switch (action) {
            case "bend", "sway" -> maxYaw();
            case "pitch" -> maxPitch();
            default -> Integer.MAX_VALUE;
        }) throw new IllegalStateException("当前结构角度上限为偏航 " + maxYaw() + "°、俯仰 " + maxPitch() + "°");
        if (action.equals("bend") || action.equals("sway") || action.equals("pitch")) extend = wave = 0;
        switch (action) {
            case "extend" -> {
                extend = Mth.clamp(n,0,12);
                if (extend > 0) twist = wave = sway = pitch = bend = 0;
            }
            case "twist" -> {
                twist = n;
                if (twist != 0) extend = 0;
            }
            case "wave" -> {
                if (!arm) throw new IllegalStateException("行波仅用于长臂");
                wave = Mth.clamp(n,0,22);
                extend = sway = pitch = bend = 0;
            }
            case "bend" -> {
                sway = 0;
                bend = n;
            }
            case "sway" -> {
                sway = Math.max(0,n);
                bend = 0;
            }
            case "pitch" -> pitch = n;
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
        intake.stop();
        stopAction();
        guide.stop();
        grip.clear();
        actions.release();
        plates.release(this);
        doors.release(this);
        observers.reset(this);
        pose = null;
        projected = null;
        recent.clear();
        rides.clear();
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
        var anchor = anchor();
        if (grid == null || !world.isPositionEntityTicking(anchor) || !world.isPositionEntityTicking(anchor.east(12))) {
            release();
            return;
        }
        if (lease == null) lease = new GridLease(grid, id, origin, arm);
        if (!lease.ready()) {
            if (pose != null) release();
            else if (++waiting > 300) throw new IllegalStateException("等待工作区区块更新超时");
            return;
        }
        if (!installed) {
            if (!fresh) throw new IllegalStateException("拒绝重建丢失的机器");
            fresh = false;
            Workshop.install(grid, origin, arm);
            growth.registerArm(this,grid);
            installed = true;
            setDirty();
            LogUtils.getLogger().info("FLEX_INSTALL id={} dim={} origin={}", id, grid.dimension().location(), origin.toShortString());
        }
        doors.tick(this,grid);
        plates.tick(this,world,grid);
        var previous = projected == null ? null : projected.cells;
        var current = CellGrid.capture(grid, origin, previous, arm);
        growth.reconcile(this,current);
        current = current.cover(growth.tissue.covered());
        PoseSample reweigh = null;
        if (current != previous) {
            revision++;
            links = Connectivity.analyze(current,arm);
            if (motor != null && !motor.matches(links)) {
                if (links.driveable()) reweigh = obstacle == null ? motor.measured(stretch) : lastSafe;
                motor.close();
                motor = null;
            }
        }
        var from = previous == current ? projected : lastSafe == null ? null
                : new ProjectedGrid(current,Lattice.workshop(lastSafe,arm));
        String cause = links.driveable() ? core.denial(current,links) : "承重断开";
        if (cause != null) {
            stopAction();
            guide.stop();
            if (motor != null) {
                motor.close();
                motor = null;
            }
            if (from == null) throw new IllegalStateException("缺少安全的断开姿势");
            if (!cause.equals(obstacle))
                LogUtils.getLogger().info("FLEX_DISCONNECT id={} v={} {}",id,version,links.status());
            // Preserve all grid addresses and the last accepted pose, including independent inventories.
            obstacle = cause;
            projected = from;
            pose = lastSafe;
            publish(world,previous,current);
            return;
        }
        // Uncoil first. A new bend takes priority and retracts the existing material before turning.
        boolean retracted = stretch <= 1.000001;
        boolean canTurn = retracted && amplitude == 0;
        if (sway > 0 && canTurn) phase = (phase+Math.min(.035,(arm ? .36 : .75)/sway)) % (Math.PI*2);
        double speed = arm ? .38 : .8;
        double destination = canTurn ? (sway == 0 ? bend : sway*Math.sin(phase)) : 0;
        angle += Mth.clamp(destination - angle, -speed, speed);
        inclination += Mth.clamp((canTurn ? pitch : 0) - inclination, -.35, .35);
        // The accepted pose may still be stretched after the setpoint has retracted at an obstacle.
        boolean canRoll = canTurn && (lastSafe == null || lastSafe.stretch() <= 1.000001);
        roll += Mth.clamp((canRoll ? twist : 0) - roll,-.45,.45);
        offset += Mth.clamp(shift - offset, -.05, .05);
        boolean centered = angle == 0 && inclination == 0;
        double goal = centered && retracted ? wave : 0;
        amplitude += Mth.clamp(goal-amplitude,-.13,.13);
        if (amplitude > 0) {
            double progress = goal == amplitude ? .17 : .06;
            wavePhase = (wavePhase+Math.min(.025,progress/amplitude)) % (Math.PI*2);
        } else wavePhase = 0;
        if (extend == 0 || lastSafe != null && centered && roll == 0 && amplitude == 0 && lastSafe.straight())
            stretch += Mth.clamp((1+.01*extend) - stretch,-.0025,.0025);
        var target = new DriveShape(angle,inclination,amplitude,wavePhase,roll);
        if (performing()) target = action.propose(this,world,from);
        int prior = motor != null ? motor.count() : lastSafe == null ? 3 : lastSafe.controls().size();
        int n = performing() ? 9 : target.resolution(arm,grip.holding(),prior);
        if (motor != null && n != motor.count()) {
            motor.close();
            motor = null;
        }
        if (motor == null) {
            motor = new SableMotor(world, travel.base(), target, offset, arm, n, links,
                    reweigh != null && reweigh.controls().size()==n ? reweigh : null);
            LogUtils.getLogger().info("FLEX_{} id={} origin={} pose={} tickets={} wait={} mass={}/{}/{} controls={}",
                    previous == null ? "WAKE" : "REWEIGH",id,origin.toShortString(),version,lease.size(),waiting,
                    links.sectionMass(0),links.sectionMass(1),links.sectionMass(2),n);
        }
        var measured = measuredBase();
        boolean guiding = guide.active() && from != null;
        var nextBase = guiding ? travel.preview(measured,guide.steer(world,from)) : travel.preview(measured);
        var proposed = motor.advance(nextBase, target, offset, stretch);
        var candidate = Lattice.workshop(proposed,arm);
        if (from == null) Lattice.accept(null,candidate);
        else {
            // A motor can run ahead during a blockage. Consume the backlog in bounded, tested steps.
            for (int i = 0; i < 10 && !from.map.withinStep(candidate,.22); i++) {
                proposed = lastSafe.interpolate(proposed,.5);
                candidate = Lattice.workshop(proposed,arm);
            }
        }
        var next = new ProjectedGrid(current,candidate);
        String denied = from == null ? null : SweepGuard.obstacle(world,from,next);
        if (performing()) action.resolve(denied==null);
        if (denied == null) {
            // The drive setpoint follows accepted sweeps only. A blocked trip accrues no backlog.
            var oldBase = travel.base();
            travel.accept(nextBase);
            if (guiding) {
                // A restart never inherits an unverified target. Persist only the accepted travel.
                travel.halt(null);
                guide.accept(nextBase.distanceTo(oldBase));
            }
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
            if (++blockedTicks == 4 && denied.equals("形变预算")) twist = wave = sway = bend = pitch = 0;
        }
        publish(world,previous,current);
    }

    private void publish(ServerLevel world,CellGrid previous,CellGrid current) {
        DeckItems.move(world, recent.peekFirst(), projected, grip);
        grip.tick(this, world);
        if (performing() && action.finished(this,world)) stopAction();
        if (previous != current) recent.clear();
        recent.addFirst(projected);
        rides.accept(projected);
        if (recent.size() > 4) recent.removeLast();
        version++;
        setDirty();
        observers.publish(this, world);
        intake.tick(this, world, lease.grid);
        LooseDrops.tick(this, world, lease.grid);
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
                + (pose == null ? "" : String.format(Locale.ROOT," · 长度 %.1f%% · %d 个物理控制段 · %d 个姿态样本 · 行波 %.1f°",pose.stretch()*100,controlCount(),pose.controls().size(),amplitude))
                + (pose == null || twist == 0 && roll == 0 ? "" : String.format(Locale.ROOT,
                        " · 实测扭转 %.2f°，目标 %d°",pose.twist(),twist))
                + travel.status() + guide.status() + (performing() ? action.status() : "")
                + (obstacle == null ? "" : " · 受阻 " + obstacle)
                + (links == null ? "" : " · " + links.status()) + (arm ? " · " + grip.status() + " · " + core.status(projected,links) : "");
    }
}
