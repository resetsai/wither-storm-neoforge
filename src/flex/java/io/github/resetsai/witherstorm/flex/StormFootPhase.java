package io.github.resetsai.witherstorm.flex;

import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import io.github.resetsai.witherstorm.flex.motion.StormRig;
import io.github.resetsai.witherstorm.flex.motion.StormScore;
import java.lang.ref.WeakReference;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/** Render-side receipt pair only. Never feeds the authoritative collision, camera or movement. */
final class StormFootPhase {
    record Step(int age, Vec3 at, StormSupport pose) {}
    private static WeakReference<Entity> viewer = new WeakReference<>(null);
    private static Step previous, current;
    private static StormPacket update;
    private static long first;
    private static final boolean TRACE=Boolean.getBoolean("witherstorm.showcase")
            && Boolean.getBoolean("witherstorm.chaseCamera");

    static void clear() {
        viewer.clear();
        previous = current = null;
        update = null;
    }

    static void received(StormPacket stage, boolean consecutive) {
        if (!consecutive || !sameIdle(update,stage)) {
            previous = current = null;
            first = stage.serverTime();
        }
        update = stage;
    }

    // Called only after a real support witness and a non-overlap test.
    static void remember(Entity actor, StormSupport pose) {
        if (actor!=viewer.get() || pose.cells().site==null || pose.mode()!=StormPacket.Mode.LIVE) return;
        if (current==null || current.age!=actor.tickCount) previous=current;
        current=new Step(actor.tickCount,actor.position(),pose);
    }

    private static boolean idle(StormPacket state) {
        return state!=null && state.divisor()==1 && state.mode()==StormPacket.Mode.LIVE
                && state.cue().beat()==StormScore.Beat.IDLE && !state.liveUpdates() && state.focus()==null
                && state.pressure()==null;
    }

    private static boolean sameIdle(StormPacket left, StormPacket right) {
        return idle(left) && idle(right) && left.id().equals(right.id()) && left.origin().equals(right.origin())
                && left.epoch()==right.epoch() && left.cue().equals(right.cue()) && left.prior().equals(right.prior());
    }

    static double clock(Step a, Step b, StormSupport latest, StormPacket visible, StormPacket newest,
                        long firstTick, int age, Vec3 from, Vec3 at, double partial) {
        if (a==null || b==null || latest==null || !sameIdle(visible,newest) || !Double.isFinite(partial)
                || a.age+1!=age || b.age!=age || !a.at.equals(from) || !b.at.equals(at)
                || !a.pose.sameStream(b.pose) || !b.pose.sameStream(latest)
                || latest.cells().site==null || latest.mode()!=newest.mode() || latest.tick()!=newest.serverTime()
                || latest.epoch()!=newest.epoch() || !latest.id().equals(newest.id())
                || !latest.origin().equals(newest.origin()) || latest.tick()<visible.serverTime()
                || latest.tick()-visible.serverTime()>=20 || a.pose.tick()<firstTick
                || a.pose.tick()<newest.cue().start()+StormScore.INTERRUPT_TICKS
                || b.pose.tick()<a.pose.tick() || b.pose.tick()-a.pose.tick()>6
                || latest.tick()<b.pose.tick() || latest.tick()-b.pose.tick()>3) return Double.NaN;
        return a.pose.tick()+(b.pose.tick()-a.pose.tick())*Math.clamp(partial,0,1);
    }

    static StormFrame sample(Level level, Entity actor, StormPacket stage, StormRig rig, long age, float partial) {
        if (viewer.get()!=actor) {
            viewer = new WeakReference<>(actor);
            previous = current = null;
        }
        if (actor!=null && actor.level()==level && actor.isAlive() && actor.onGround()
                && current!=null && current.pose.frame().rig()==rig) {
            var old=new Vec3(actor.xOld,actor.yOld,actor.zOld);
            double at=clock(previous,current,StormSupport.current(level),stage,update,first,
                    actor.tickCount,old,actor.position(),partial);
            if (TRACE && current.age==actor.tickCount && stage.mode()==StormPacket.Mode.LIVE)
                com.mojang.logging.LogUtils.getLogger().debug(
                        "STORM_FOOT_FRAME left={} right={} delta={} nominal={} shown={}",
                        previous==null?-1:previous.pose.tick(),current.pose.tick(),(double)partial,
                        stage.serverTime()+Math.clamp(age,0L,40L)+(double)partial,at);
            if (Double.isFinite(at)) {
                if (at==current.pose.tick()) return current.pose.frame();
                if (at==previous.pose.tick()) return previous.pose.frame();
                return rig.frame(stage.sample(rig,at));
            }
        }
        return stage.render(rig,age,partial);
    }

    private StormFootPhase() {}
}
