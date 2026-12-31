package io.github.resetsai.witherstorm.flex;

import static io.github.resetsai.witherstorm.flex.GrowthRules.require;

import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.motion.StormAim;
import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import io.github.resetsai.witherstorm.flex.motion.StormScore;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.BiFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/** Light reaches the first known surface. Terrain warrants are cell-specific, even during a bounded surface peel. */
final class StormBeam {
    private final BiFunction<ServerLevel,UUID,ServerPlayer> session;
    StormBeam(BiFunction<ServerLevel,UUID,ServerPlayer> session) { this.session=session; }

    private record Order(ServerPlayer owner,BlockPos block,BlockState expected,StormScore.Cue cue,StormLift lift) {}
    private final ArrayList<UUID> abortedPeels=new ArrayList<>();
    private Order order;
    private StormPacket.Light light;

    StormPacket.Light light() { return light; }
    BlockPos target() { return order==null?null:order.block; }
    boolean armed() { return order!=null; }
    void reset() {
        recordAbortedPeel(order);
        order=null;
        light=null;
    }

    List<UUID> pendingAbortedPeels() {
        return abortedPeels.isEmpty()?List.of():List.copyOf(abortedPeels);
    }

    void clearAbortedPeels() {
        abortedPeels.clear();
    }

    private void recordAbortedPeel(Order shot) {
        if (shot!=null && shot.lift!=null && shot.lift.paid()>0 && !shot.lift.done()) {
            abortedPeels.addAll(shot.lift.debitedIds());
            if (abortedPeels.size()>256) abortedPeels.subList(0,abortedPeels.size()-256).clear();
        }
    }

    void arm(ServerPlayer owner,BlockPos target,StormScore.Cue cue) {
        arm(owner,target,cue,null);
    }

    void arm(ServerPlayer owner,BlockPos target,StormScore.Cue cue,StormLift lift) {
        var world=owner.serverLevel();
        require(order==null && cue.start()==world.getGameTime(),"上次光束尚未结算或目标时钟不匹配");
        require(cue.beat()==StormScore.Beat.PULL && TendrilTrace.loaded(world,target)
                && owner.distanceToSqr(Vec3.atCenterOf(target))<=128.*128,"目标须在附近的已激活区块");
        require(!StormEyeLedger.sample(world,cue.lead()).dark(),"该眼已失能，请修复后重新授权");
        var expected=world.getBlockState(target);
        require((lift==null?BeamExcavation.natural(expected):StormLift.material(expected))
                && world.getBlockEntity(target)==null,"光束仅拆取已授权的实心材料");
        var request=new Order(owner,target.immutable(),expected,cue,lift);
        require(valid(world,request),"需要目标附近的主世界创造管理员");
        order=request;
    }

    private boolean valid(ServerLevel world,Order shot) {
        var p=shot.owner;
        double age=world.getGameTime()-shot.cue.start();
        return world.getServer().isSameThread() && world.getServer().overworld()==world
                && !StormEyeLedger.sample(world,shot.cue.lead()).dark()
                && p.serverLevel()==world && p.isAlive() && !p.isRemoved() && !p.hasDisconnected()
                && session.apply(world,p.getUUID())==p && p.mayBuild()
                && age>=0 && age<=128 && p.isCreative() && p.hasPermissions(2)
                && p.distanceToSqr(Vec3.atCenterOf(shot.block))<=128.*128 && !world.noSave
                && TendrilTrace.loaded(world,shot.block) && world.getBlockState(shot.block)==shot.expected
                && world.getBlockEntity(shot.block)==null && (shot.lift==null || shot.lift.safe(world,p));
    }

    private static Vec3 vec(Vector3dc v) { return new Vec3(v.x(),v.y(),v.z()); }

    static StormRay cast(ServerLevel world,Vec3 source,Vec3 direction,double length,
                                 StormFrame frame,int head,int divisor,StormWindow window) {
        var ray=StormRay.cast(world,source,direction,length,frame);
        // The emitter is exactly on the outside of its glass. Exclude only the
        // originating plane from the closed-segment test, in source block units.
        double epsilon=1.e-4;
        if (ray.length()*divisor<=epsilon) return StormRay.CLOSED;
        var eye=frame.eye(head);
        var axis=new Vector3d(direction.x,direction.y,direction.z);
        var material=window.beam(frame,new Vector3d(eye).fma(epsilon,axis),
                eye.fma(ray.length()*divisor,axis));
        if (material.clear()) return ray;
        if (material.hit()==null) return StormRay.CLOSED;
        return new StormRay((epsilon+material.hit().distance())/divisor,null,true);
    }

    List<TendrilCut.Receipt> update(ServerLevel world,StormFrame frame,StormPacket state,TendrilCut cut,
                                    StormWindow window) {
        light=null;
        if (order!=null && (!valid(world,order) || !order.cue.equals(state.cue())
                || !order.block.equals(state.focus()))) {
            recordAbortedPeel(order);
            report(order,"已取消，目标、授权或原方块变化");
            order=null;
        }
        var cue=state.current(state.serverTime());
        if (frame.action()==null || cue.discharge() || (cue.beat()!=StormScore.Beat.PULL && cue.beat()!=StormScore.Beat.SWEEP))
            return List.of();
        int head=cue.lead();
        if (StormEyeLedger.sample(world,head).dark()) return List.of();
        double power=frame.action().head(head).power();
        if (!(power>0)) return List.of();
        var source=Vec3.atLowerCornerOf(state.origin()).add(vec(frame.eye(head)).scale(1./state.divisor()));
        var direction=vec(frame.forward(head));
        double length=4200./state.divisor();
        if (state.focus()!=null) length=Math.min(StormRay.MAX,Math.max(length,source.distanceTo(Vec3.atCenterOf(state.focus()))+1));
        var ray=cast(world,source,direction,length,frame,head,state.divisor(),window);
        if (ray.length()>1.e-4)
            light=new StormPacket.Light(head,ray.length(),false);
        if (order==null || power<.95) return List.of();
        var shot=order;
        var target=StormPacket.target(shot.block,state.origin(),state.divisor());
        var alignment=StormAim.measure(frame,head,target);
        if (!alignment.within(1.e-4*state.divisor())) return List.of();
        // Keep the focus cell intact until every approved neighbour has been
        // paid for. Never replace a concealed target with the new obstacle.
        order=null;
        if (ray.stopped() || !shot.block.equals(ray.block())) {
            if (shot.lift!=null && shot.lift.absorbStall()) {
                order=shot;
                return List.of();
            }
            recordAbortedPeel(shot);
            report(shot,"光束被拦截，未取走材料");
            return List.of();
        }
        int group=10+head*2;
        var cell=shot.lift==null?shot.block:shot.lift.next();
        boolean central=cell.equals(shot.block);
        var aim=(shot.lift==null?Vec3.atCenterOf(cell):shot.lift.paymentPoint()).subtract(source);
        var axis=central?direction:aim.normalize();
        // Keep the paid patch inside a conservative 2.8 degree inner cone.
        // Re-evaluate the exact world and authored first hit for each cell.
        double range=length;
        double reach=central?range:aim.length()+.01;
        if (axis.dot(direction)<.9988 || reach>StormRay.MAX) {
            recordAbortedPeel(shot);
            report(shot,"牵引面离开光轴，结束拆取");
            return List.of();
        }
        var edge=central?ray:cast(world,source,axis,reach,frame,head,state.divisor(),window);
        var sweep=edge.last(source,axis);
        var touch=shot.lift==null?null:TendrilTrace.first(world,sweep);
        if (edge.stopped() || !cell.equals(edge.block()) || shot.lift!=null
                && (touch==null || touch.face()!=shot.lift.nextFace())) {
            if (shot.lift!=null && shot.lift.absorbStall()) {
                order=shot;
                return List.of();
            }
            recordAbortedPeel(shot);
            report(shot,"牵引面受遮挡或朝向改变，结束拆取");
            return List.of();
        }
        try {
            cut.aperture(shot.owner,head,cell,()->valid(world,shot)
                    && ray.equals(cast(world,source,direction,range,frame,head,state.divisor(),window))
                    && (central || edge.equals(cast(world,source,axis,reach,frame,head,state.divisor(),window))),shot.lift);
            var receipt=cut.tick(world,group,List.of(sweep));
            if (!receipt.isEmpty()) {
                light=new StormPacket.Light(head,ray.length(),true);
                if (shot.lift!=null) {
                    shot.lift.acknowledge(receipt.getFirst(),world.getGameTime());
                    if (!shot.lift.done()) {
                        order=shot;
                        return receipt;
                    }
                }
            } else {
                recordAbortedPeel(shot);
            }
            report(shot,receipt.isEmpty()?"已瞄准，方块保护或地形条件不允许拆取":"命中授权格，材料进入交付记录");
            return receipt;
        } finally { cut.stop(group); }
    }

    private void report(Order shot,String message) {
        if (shot.lift!=null) message+=" · "+shot.lift.status();
        if (!shot.owner.hasDisconnected()) shot.owner.sendSystemMessage(Component.literal("光束 · "+message));
        LogUtils.getLogger().info("STORM_STRIKE head={} cell={} result={}",shot.cue.lead(),shot.block.toShortString(),message);
    }
}
