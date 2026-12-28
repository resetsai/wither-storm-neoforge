package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** One gesture. The aim can move, but the motor and the actual two-plane grip have the final say. */
final class ReachAction implements ArmAction {
    private final Motion motion;
    private final Motion.Target initial;
    private final boolean track;
    private final ServerPlayer demonstrator;
    private UUID target;
    private Motion.Step step;
    private Motion.Stage announced;
    private int age, rejected, releaseAt, capturedAt, contact;
    private boolean committed, offered;
    private double height, rise;

    private ReachAction(Motion.Target point, UUID item, ServerPlayer demonstrator) {
        this.initial = point;
        this.target = item;
        this.track = item != null;
        this.demonstrator = demonstrator;
        motion = new Motion(point,0,track,Motion.Cadence.REACH);
    }

    static ReachAction point(int yaw, int pitch) {
        if (Math.abs((long)yaw)>27 || Math.abs((long)pitch)>9)
            throw new IllegalStateException("偏航范围 ±27°，俯仰范围 ±9°");
        return new ReachAction(Motion.seat(yaw,pitch),null,null);
    }

    static ReachAction demo(FlexRig rig, ServerPlayer actor) {
        if (!permitted(actor,rig)) throw new IllegalStateException("需要附近有指令权限的创造模式玩家");
        return new ReachAction(Motion.seat(22,5),null,actor);
    }

    private static boolean permitted(ServerPlayer actor,FlexRig rig) {
        return actor.isAlive() && !actor.isRemoved() && !actor.hasDisconnected() && actor.isCreative()
                && actor.hasPermissions(2) && actor.position().distanceToSqr(rig.base())<=96*96;
    }

    static ReachAction track(FlexRig rig, ItemEntity item) {
        var aim = ArmAction.relative(rig.base(),item.getBoundingBox().getCenter());
        if (!eligible(item) || Motion.aim(aim).residual()>.65)
            throw new IllegalStateException("需要在臂尖可达范围内的掉落物");
        return new ReachAction(aim,item.getUUID(),null);
    }

    private static boolean eligible(ItemEntity item) {
        return item.getType()==EntityType.ITEM && item.isAlive() && !item.getItem().isEmpty()
                && !item.isVehicle() && !item.isPassenger() && !item.noPhysics;
    }

    private boolean assigned(Grip grip) {
        return grip.holding() && grip.cargo().id().equals(target);
    }

    Motion.Stage stage() { return motion.stage(); }
    @Override public boolean recoil() { return motion.recoil(); }

    @Override public DriveShape propose(FlexRig rig,ServerLevel world,ProjectedGrid scene) {
        Motion.Target desired=initial;
        if (track) {
            var entity = world.getEntity(target);
            if (entity instanceof ItemEntity item && eligible(item) && world.isPositionEntityTicking(item.blockPosition())) {
                desired = ArmAction.relative(rig.base(),item.getBoundingBox().getCenter());
                if (desired.minus(initial).length()>16) desired=null;
            } else desired=null;
        } else if (demonstrator!=null && (!permitted(demonstrator,rig) || demonstrator.serverLevel()!=world)) desired=null;
        if (age>650 || rejected>80) desired=null;
        var probe=desired==null || stage().ordinal()>=Motion.Stage.RETURN.ordinal()
                ? Motion.seat(0,0) : desired;
        var lift=MotionGround.lift(world,scene,ArmAction.absolute(rig.base(),probe));
        step=motion.propose(desired,lift,assigned(rig.grip),ArmAction.measured(rig,scene));
        return ArmAction.drive(step.command());
    }

    @Override public void resolve(boolean accepted) {
        committed=accepted;
        motion.resolve(accepted);
        if (accepted) age++;
        else rejected++;
    }

    @Override public boolean finished(FlexRig rig,ServerLevel world) {
        if (age>900 || rejected>200) return true;
        if (!committed) return false;
        if (announced!=stage()) {
            announced=stage();
            LogUtils.getLogger().info("FLEX_REACH stage={} t={} yaw={} tip={} item={} lifted={} caught={} release={}",
                    stage(),age,rig.pose().yaw(),rig.projected().map.project(42.5,1.125,2.125),
                    target,rise,capturedAt,releaseAt);
        }
        if (step.tryGrip()) {
            if (demonstrator!=null && !offered && ++contact>=7) {
                offered=true;
                sample(rig,world);
            }
            if (target!=null && capturedAt==0 && rig.grip.take(world,rig.projected(),rig.connectivity(),target)) {
                capturedAt=age;
                height=rig.grip.cargo().feet().y;
            } else if (target!=null && capturedAt==0 && world.getEntity(target) instanceof ItemEntity item) {
                drawIntoFork(rig,world,item);
            }
        }
        if (assigned(rig.grip)) {
            rise=Math.max(rise,rig.grip.cargo().feet().y-height);
            if (step.release()) {
                releaseAt=age;
                rig.grip.release();
            }
        }
        return stage()==Motion.Stage.DONE;
    }

    // A weak lateral pull at the lip only. Motion stays with ItemEntity.tick, collision and
    // gravity still decide whether the two required contacts ever occur on a later frame.
    private void drawIntoFork(FlexRig rig,ServerLevel world,ItemEntity item) {
        if (!eligible(item) || item.isInWater() || item.isInLava() || item.isNoGravity()) return;
        var scene=rig.projected();
        var box=item.getBoundingBox();
        if (box.getCenter().distanceToSqr(scene.map.project(42.5,1.125,2.125))>.25*.25) return;
        var fork=new GripSeat(new BlockPos(42,0,2),new BlockPos(42,1,1),.5);
        if (!rig.connectivity().controlled(fork.floor()) || !rig.connectivity().controlled(fork.tooth())) return;
        var delta=fork.displacement(scene,box);
        if (delta==null) return;
        var v=item.getDeltaMovement();
        LogUtils.getLogger().debug("FLEX_ALIGN t={} delta={} velocity={} grounded={}",age,delta,v,item.onGround());
        var horizontal=new Vec3(delta.x,0,delta.z);
        double length=horizontal.length();
        if (Math.abs(delta.y)>.12 || length<.0004 || length>.12 || v.horizontalDistanceSqr()>.025*.025) return;
        var step=horizontal.scale(Math.min(.02,Math.max(.004,length))/length);
        if (!world.noCollision(item,box.expandTowards(step))) return;
        item.setDeltaMovement(step.x,v.y,step.z);
        item.hasImpulse=true;
    }

    // Explicit, single-use Creative demonstration. The sample falls under vanilla gravity.
    // The target selector and ordinary gestures never manufacture an item.
    private void sample(FlexRig rig,ServerLevel world) {
        if (!permitted(demonstrator,rig) || demonstrator.serverLevel()!=world) return;
        var scene=rig.projected();
        var fork=new GripSeat(new BlockPos(42,0,2),new BlockPos(42,1,1),.5);
        var center=scene.map.project(42.5,1.125,2.125);
        var delta=fork.displacement(scene,AABB.ofSize(center,.25,.25,.25));
        if (delta==null || delta.length()>.1) return;
        var pt=center.add(delta).add(0,.70,.0005);
        var box=AABB.ofSize(pt,.25,.25,.25);
        if (!world.isPositionEntityTicking(BlockPos.containing(pt)) || !world.getWorldBorder().isWithinBounds(box)
                || !world.noCollision(null,box) || new SurfaceMotion(scene).intersects(box.deflate(1e-6))) return;
        var item=new ItemEntity(world,pt.x,pt.y-.125,pt.z,new ItemStack(Items.EMERALD_BLOCK),0,0,0);
        if (!world.addFreshEntity(item)) return;
        target=item.getUUID();
        world.sendParticles(ParticleTypes.END_ROD,pt.x,pt.y,pt.z,8,.08,.08,.08,.018);
        LogUtils.getLogger().info("FLEX_SAMPLE t={} item={} at={}",age,target,pt);
    }

    @Override public String status() {
        String name=switch (stage()) {
            case DELAY, WATCH -> "观察";
            case LOAD -> "蓄势";
            case REACH -> "出击";
            case BRAKE -> "减速";
            case CONTACT -> "等候接触";
            case CURL -> "回卷";
            case HOLD -> "夹持";
            case RECOIL -> "受击";
            case RETURN, SETTLE, DONE -> "复位";
        };
        return " · 长臂"+name+" · 第 "+age+" 刻";
    }
}
