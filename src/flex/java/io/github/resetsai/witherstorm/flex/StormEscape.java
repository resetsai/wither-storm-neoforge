package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.util.IdentityHashMap;
import java.util.function.Predicate;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

/** Short-lived observations for one live stage. No addresses, UUID chasing,
 * saved grants, damage or target selection. Only an already eligible subject
 * in a fresh hunt can receive this contribution to the ordinary ranking. */
final class StormEscape {
    // A draft can end eleven ticks after the last impulse. A fresh action
    // then needs a 32-tick transition and patrol waits twelve ticks to scan.
    // Retain the conservative motion filter through that first fresh scan.
    static final int LIMIT=64, DRIFT=64, LIFETIME=160;
    private static final int ANY=StormBeam.HEADS;
    private static final long NONE=Long.MIN_VALUE/2;
    private static final double BONUS=.24;

    record Contact(Vec3 mid,Vec3 axis,Vec3 radial,double width,double power,Vec3 impulse) {
        // Test displacement in the PREVIOUS field. A moving eye, a contracting
        // cone, weakening light or vertical drift cannot manufacture an exit.
        boolean outward(Vec3 current,boolean beyond) {
            var delta=current.subtract(mid);
            double r=radial.length();
            if (!(r>1 && r<width && Double.isFinite(width) && power>=.35 && power<=1
                    && Math.abs(axis.lengthSqr()-1)<1.e-6 && Math.abs(axis.dot(radial))<1.e-5
                    && delta.lengthSqr()<=1.500001*1.500001)) return false;
            var lateral=delta.subtract(axis.scale(delta.dot(axis)));
            // Falling for several ticks can build much more than one gravity
            // increment. Do not credit any radial gain from descent alone.
            double retreat=(lateral.dot(radial)-Math.max(0,impulse.dot(radial))
                    -Math.min(0,delta.y)*Math.min(0,radial.y))/r;
            if (!(retreat>.04)) return false;
            return StormDraft.strength(r/width,power)>=StormDraft.MIN_FORCE && (!beyond
                    || StormDraft.strength(radial.add(lateral).length()/width,power)<StormDraft.MIN_FORCE);
        }
    }

    private static final class Track {
        long pull=NONE,order=NONE;
        Contact contact;
        boolean leaving;

        void touch(long t,long start,Contact here) {
            if (pull==t) return;
            leaving=order==start && t==pull+1 && contact!=null && contact.outward(here.mid,false);
            pull=t;
            order=start;
            contact=here;
        }

        boolean candidate(long t,long start,Vec3 mid) {
            return leaving && t==pull+1 && order==start && contact!=null && contact.outward(mid,true);
        }

        void clear() {
            leaving=false;
            contact=null;
        }
    }

    static final class History {
        private long pull=NONE,escape=NONE;
        private final Track[] tracks=new Track[ANY+1];

        private static int slot(int head) {
            return head>=0 && head<=ANY?head:ANY;
        }

        private Track track(int head) {
            int s=slot(head);
            var tr=tracks[s];
            if (tr==null) tr=tracks[s]=new Track();
            return tr;
        }

        boolean passive(long t) { return pull!=NONE && t>=pull && t-pull<=DRIFT; }
        double bonus(long t) {
            if (escape==NONE) return 0;
            long age=t-escape;
            return age<0 || age>=LIFETIME?0:BONUS*(1.-age/(double)LIFETIME);
        }
        boolean stale(long t) { return !passive(t) && bonus(t)==0; }

        void touch(long t,long start,Contact here) { touch(t,start,ANY,here); }
        void touch(long t,long start,int head,Contact here) {
            track(head).touch(t,start,here);
            if (pull==NONE || t>pull) pull=t;
        }

        boolean candidate(long t,long start,Vec3 mid) { return candidate(t,start,ANY,mid); }
        boolean candidate(long t,long start,int head,Vec3 mid) {
            // Still actively pulled by another overlapping beam on this tick: not escaped.
            if (pull==t) return false;
            var tr=tracks[slot(head)];
            return tr!=null && tr.candidate(t,start,mid);
        }

        Vec3 backtrack(long t,long start,int head,Vec3 mid) {
            if (candidate(t,start,head,mid)) return tracks[slot(head)].contact.mid.subtract(mid);
            if (head!=ANY && tracks[ANY]!=null && candidate(t,start,ANY,mid))
                return tracks[ANY].contact.mid.subtract(mid);
            return null;
        }

        boolean release(long t,long start,Vec3 mid) { return release(t,start,ANY,mid); }
        boolean release(long t,long start,int head,Vec3 mid) {
            if (!candidate(t,start,head,mid)) return false;
            escape=t;
            for (var tr:tracks) if (tr!=null) tr.clear();
            return true;
        }
    }

    private final IdentityHashMap<LivingEntity,History> recent=new IdentityHashMap<>();
    private long previous=NONE;

    void clear() { recent.clear(); }
    void tick(long now,Predicate<LivingEntity> allowed) {
        if (now==previous) return;
        if (now!=previous+1) clear();
        previous=now;
        if (!recent.isEmpty())
            recent.entrySet().removeIf(e->e.getValue().stale(now) || !allowed.test(e.getKey()));
    }

    void touch(LivingEntity entity,long time,long start,Contact contact) {
        touch(entity,time,start,ANY,contact);
    }

    void touch(LivingEntity entity,long time,long start,int head,Contact contact) {
        if (recent.size()>=LIMIT && !recent.containsKey(entity)) return;
        recent.computeIfAbsent(entity,k->new History()).touch(time,start,head,contact);
    }

    Vec3 backtrack(LivingEntity entity,long time,long start,Vec3 mid) {
        return backtrack(entity,time,start,ANY,mid);
    }

    Vec3 backtrack(LivingEntity entity,long time,long start,int head,Vec3 mid) {
        var row=recent.get(entity);
        return row==null?null:row.backtrack(time,start,head,mid);
    }

    void leave(LivingEntity entity,long time,long start,Vec3 mid,int head) {
        var row=recent.get(entity);
        if (row==null) return;
        boolean released=row.release(time,start,head,mid);
        if (!released && head!=ANY && row.tracks[ANY]!=null)
            released=row.release(time,start,ANY,mid);
        if (released)
            LogUtils.getLogger().info("STORM_ESCAPE t={} head={} id={} type={} bonus={}",
                    time,head,entity.getUUID(),entity.getType(),row.bonus(time));
    }

    boolean passive(LivingEntity entity,long time) {
        var row=recent.get(entity);
        return row!=null && row.passive(time);
    }

    double bonus(LivingEntity entity,long time) {
        var row=recent.get(entity);
        return row==null?0:row.bonus(time);
    }
}
