package io.github.resetsai.witherstorm.flex;

import static io.github.resetsai.witherstorm.flex.GrowthRules.require;

import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.motion.StormAim;
import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import io.github.resetsai.witherstorm.flex.motion.StormScore;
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

/** Light reaches the first known surface. Only an explicit single-cell order can debit terrain. */
final class StormBeam {
    private final BiFunction<ServerLevel,UUID,ServerPlayer> session;
    StormBeam(BiFunction<ServerLevel,UUID,ServerPlayer> session) { this.session=session; }

    private record Order(ServerPlayer owner,BlockPos block,BlockState expected,StormScore.Cue cue) {}
    private Order order;
    private StormPacket.Light light;

    StormPacket.Light light() { return light; }
    BlockPos target() { return order==null?null:order.block; }
    boolean armed() { return order!=null; }
    void reset() { order=null; light=null; }

    void arm(ServerPlayer owner,BlockPos target,StormScore.Cue cue) {
        var world=owner.serverLevel();
        require(order==null && cue.start()==world.getGameTime(),"上次光束尚未结算或目标时钟不匹配");
        require(cue.beat()==StormScore.Beat.PULL && TendrilTrace.loaded(world,target)
                && owner.distanceToSqr(Vec3.atCenterOf(target))<=128.*128,"目标须在附近的已激活区块");
        var expected=world.getBlockState(target);
        require(BeamExcavation.natural(expected) && world.getBlockEntity(target)==null,"光束仅拆取已授权的天然实心方块");
        var request=new Order(owner,target.immutable(),expected,cue);
        require(valid(world,request),"需要目标附近的主世界创造管理员");
        order=request;
    }

    private boolean valid(ServerLevel world,Order shot) {
        var p=shot.owner;
        double age=world.getGameTime()-shot.cue.start();
        return world.getServer().isSameThread() && world.getServer().overworld()==world
                && p.serverLevel()==world && p.isAlive() && !p.isRemoved() && !p.hasDisconnected()
                && session.apply(world,p.getUUID())==p && p.mayBuild()
                && age>=0 && age<=128 && p.isCreative() && p.hasPermissions(2)
                && p.distanceToSqr(Vec3.atCenterOf(shot.block))<=128.*128 && !world.noSave
                && TendrilTrace.loaded(world,shot.block) && world.getBlockState(shot.block)==shot.expected
                && world.getBlockEntity(shot.block)==null;
    }

    private static Vec3 vec(Vector3dc v) { return new Vec3(v.x(),v.y(),v.z()); }

    private static StormRay cast(ServerLevel world,Vec3 source,Vec3 direction,double length,
                                 StormFrame frame,int head,int divisor,StormWindow window) {
        var ray=StormRay.cast(world,source,direction,length);
        // The emitter is exactly on the outside of its glass. Exclude only the
        // originating plane from the closed-segment test, in source block units.
        double epsilon=1.e-4;
        if (ray.length()*divisor<=epsilon) return StormRay.CLOSED;
        var eye=frame.eye(head);
        var axis=frame.forward(head);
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
            report(order,"已取消，目标、授权或原方块变化");
            order=null;
        }
        var cue=state.current(state.serverTime());
        if (frame.action()==null || cue.discharge() || (cue.beat()!=StormScore.Beat.PULL && cue.beat()!=StormScore.Beat.SWEEP))
            return List.of();
        int head=cue.lead();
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
        // One paid impulse. A blocked sight line or a cancelled event consumes the request.
        order=null;
        if (ray.stopped() || !shot.block.equals(ray.block())) {
            report(shot,"光束被拦截，未取走材料");
            return List.of();
        }
        int group=10+head*2;
        double range=length;
        try {
            cut.aperture(shot.owner,head,shot.block,()->valid(world,shot)
                    && ray.equals(cast(world,source,direction,range,frame,head,state.divisor(),window)));
            var receipt=cut.tick(world,group,List.of(ray.last(source,direction)));
            if (!receipt.isEmpty()) light=new StormPacket.Light(head,ray.length(),true);
            report(shot,receipt.isEmpty()?"已瞄准，方块保护或地形条件不允许拆取":"命中授权格，材料进入交付记录");
            return receipt;
        } finally { cut.stop(group); }
    }

    private void report(Order shot,String message) {
        if (!shot.owner.hasDisconnected()) shot.owner.sendSystemMessage(Component.literal("光束 · "+message));
        LogUtils.getLogger().info("STORM_STRIKE head={} cell={} result={}",shot.cue.lead(),shot.block.toShortString(),message);
    }
}
