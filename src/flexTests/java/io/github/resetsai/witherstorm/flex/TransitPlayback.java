package io.github.resetsai.witherstorm.flex;

import java.util.ArrayDeque;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

/** Pure observer experiment. Times are local estimates of server game ticks, not wall time. */
final class TransitPlayback {
    static final int DELAY = 8, EXTRAPOLATE = 2, TIMEOUT = 15;
    private final UUID structure,batch;
    private int base,units;
    private long seed;
    private final ArrayDeque<TransitAnchor> history = new ArrayDeque<>();
    private long epoch, sequence, stamp;
    private boolean closed;

    TransitPlayback(UUID structure,UUID batch) { this.structure = structure; this.batch = batch; }

    boolean accept(TransitAnchor next,long now) {
        if (!structure.equals(next.structure()) || !batch.equals(next.batch()) || next.epoch()<epoch
                || epoch!=0 && (base!=next.base() || units!=next.units() || seed!=next.seed())
                || next.epoch()==epoch && (closed || next.sequence()<=sequence || next.tick()<stamp)) return false;
        boolean hide = next.kind()==TransitAnchor.Kind.HIDE;
        if (!hide && (next.tick()>now || now-next.tick()>TIMEOUT)) return false;
        if (next.epoch()!=epoch || history.isEmpty() || next.kind()!=history.getFirst().kind()
                || next.tick()-stamp>10 || hide) history.clear();
        // Keep only the final roster per tick. No replay of obsolete intermediate effects.
        if (!history.isEmpty() && next.tick()==stamp) history.removeFirst();
        base = next.base();
        units = next.units();
        seed = next.seed();
        epoch = next.epoch();
        sequence = next.sequence();
        stamp = next.tick();
        closed = hide;
        if (!hide) history.addFirst(next);
        while (history.size()>12) history.removeLast();
        return true;
    }

    private TransitAnchor live(double now) {
        if (now-stamp>TIMEOUT) history.clear();
        return history.peekFirst();
    }

    boolean contact(int slot,int entity,UUID identity,double now) {
        var frame = live(now);
        return frame!=null && frame.local(slot,entity,identity);
    }

    /** This stream owns only the far and grouped representation. Contacts are gated by contact(). */
    Vec3 at(int slot,double now) {
        var frame = live(now);
        if (frame==null) return null;
        double time = now-DELAY;
        boolean paused = frame.kind()==TransitAnchor.Kind.PAUSE;
        if (frame.far(slot)) return path(seed,slot-base,paused ? frame.phase() : frame.phase()+time-stamp);
        var group = frame.find(slot);
        if (group==null) return null;
        int offset = slot-group.first();
        return (paused ? group.position() : smooth(frame,group,time)).add(offset&1,(offset>>1)&1,(offset>>2)&1);
    }

    private Vec3 smooth(TransitAnchor last,TransitAnchor.Group current,double time) {
        if (time>=stamp) return current.position().add(current.velocity().scale(Math.min(time-stamp,EXTRAPOLATE)));
        long end = stamp;
        for (var frame : history) {
            if (frame==last) continue;
            var older = frame.find(current.first());
            if (!current.sameGroup(older)) {
                if (frame.far(current.first())) return path(seed,current.first()-base,frame.phase()+time-frame.tick());
                break;
            }
            if (frame.tick()<=time) return interpolate(older,current,end-frame.tick(),time-frame.tick());
            current = older;
            end = frame.tick();
        }
        // Cold joins, newly visible group IDs and resume use the first available position.
        return current.position();
    }

    private static Vec3 interpolate(TransitAnchor.Group a,TransitAnchor.Group b,long dt,double elapsed) {
        double u = elapsed/dt, t = u*u;
        return a.position().scale(1-3*t+2*t*u).add(b.position().scale(3*t-2*t*u))
                .add(a.velocity().scale(dt*(u-2*t+t*u))).add(b.velocity().scale(dt*(t*u-t)));
    }

    // Analytic test flight. Only the roster can authorize the display of an offset.
    static Vec3 path(long seed,int i,double t) {
        double angle = .09*t+.37*(i/8)+(seed&0xffff)*.0001;
        return new Vec3(2.35*StrictMath.cos(angle)+(i&1),.3*StrictMath.sin(.7*angle)+((i>>1)&1),
                2.35*StrictMath.sin(angle)+((i>>2)&1));
    }

    static Vec3 velocity(long seed,int i,double t) {
        double angle = .09*t+.37*(i/8)+(seed&0xffff)*.0001;
        return new Vec3(-.2115*StrictMath.sin(angle),.0189*StrictMath.cos(.7*angle),.2115*StrictMath.cos(angle));
    }
}
