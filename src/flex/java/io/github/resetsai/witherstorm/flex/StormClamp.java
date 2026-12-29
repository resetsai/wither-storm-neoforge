package io.github.resetsai.witherstorm.flex;

import static io.github.resetsai.witherstorm.flex.GrowthRules.require;

import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.motion.StormBite;
import io.github.resetsai.witherstorm.flex.motion.StormRig;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/** A single, stationary, full-size material trial. The upper dentition is
 * fixed in bind, and only this specific post can produce a receipt. */
final class StormClamp {
    private static final int OPEN=24, APPROACH=24, REST=6, BACKOFF=8, SEAT=2, RETURN=20;
    private static final TicketType<UUID> READ=TicketType.create("witherstorm_teeth",UUID::compareTo,30);
    private final ServerPlayer operator;
    private final ServerLevel level;
    private final UUID id;
    private final long opened;
    private final BlockPos origin;
    private final StormRig rig;
    private final int head;
    private final StormBite tooth;
    private final BlockState[] palette;
    private long last;
    private double before,gape;
    private Job job;
    private final UUID ticket=UUID.randomUUID();
    private ServerLevel body;
    private Set<ChunkPos> held=Set.of();
    private Job site;
    private long deadline,refresh,nextRequest;
    private boolean verified;
    private String result="张开";

    StormClamp(ServerPlayer operator,StormPacket packet,StormRig rig,int head) {
        require(packet.divisor()==1 && packet.mode()==StormPacket.Mode.BIND,"请先把 1∶1 整模置于 bind 原稿姿态");
        this.operator=operator;
        level=operator.serverLevel();
        id=packet.id();origin=packet.origin();opened=last=packet.serverTime();
        this.rig=rig;this.head=head;
        tooth=new StormBite(rig,head);
        palette=StormGenerator.states(rig.design().volume());
        before=gape=head==1?1:0;
    }

    StormPacket.Pressure sample() { return new StormPacket.Pressure(head,before,gape); }

    private boolean present() {
        return level==level.getServer().overworld() && !level.noSave && operator.isCreative()
                && operator.hasPermissions(2) && operator.mayBuild() && operator.isAlive()
                && operator.serverLevel()==level && !operator.isRemoved() && !operator.hasDisconnected()
                && level.getServer().getPlayerList().getPlayer(operator.getUUID())==operator;
    }

    /** A new binding, even if undone in the same tick, spends the old order. */
    private boolean valid(Job order) {
        if (!present() || !StormStage.clamping(level,id,this)
                || StormStage.bondVersion(level,id)!=order.bond
                || operator.distanceToSqr(Vec3.atCenterOf(order.base))>128*128) return false;
        for (int i=0;i<order.cells.length;i++) {
            var p=order.base.above(i);
            if (!TendrilTrace.loaded(level,p) || !level.mayInteract(operator,p) || level.getBlockState(p)!=order.cells[i]
                    || level.getBlockEntity(p)!=null || StormStage.nearBond(level,id,p)) return false;
        }
        return order.field.unchanged(level);
    }

    private boolean intact(Job order) { return job==order && valid(order); }

    /** Explicit read request only. A distance-zero region ticket has level
     * 33 and does not turn either column into an entity-ticking column. */
    static Set<ChunkPos> columns(BlockPos top,BlockPos bottom) {
        var a=new ChunkPos(top);
        var b=new ChunkPos(bottom);
        return a.equals(b)?Set.of(a):Set.of(a,b);
    }

    private void renew(long now) {
        for (var p:held) body.getChunkSource().addRegionTicket(READ,p,0,ticket);
        refresh=now+10;
    }

    void close() {
        if (site==null) return;
        for (var p:held) body.getChunkSource().removeRegionTicket(READ,p,0,ticket);
        LogUtils.getLogger().info("STORM_CLAMP_READ head={} t={} held=0 released={}",head,level.getGameTime(),held.size());
        held=Set.of();
        body=null;
        site=null;
        verified=false;
    }

    String prime(ServerPlayer owner,BlockPos base,int height) {
        long now=level.getGameTime();
        checkOwner(owner);
        require(now>=nextRequest,"刚请求过核验，请稍后再试");
        var order=new Job(base,height,false);
        require(order.lower!=null,order.obstructed?"邻近试件先受力或同时受力，不能拆取":"没有相向牙格，无需请求");
        var original=level.getServer().getLevel(StormGenerator.KEY);
        require(original!=null,"缺少本体材料维度");
        close();
        site=order;
        body=original;
        held=columns(order.upper,order.lower);
        nextRequest=now+40;
        deadline=now+240;
        renew(now);
        LogUtils.getLogger().info("STORM_CLAMP_READ head={} t={} held={} upper={} lower={}",head,now,held.size(),
                order.upper.toShortString(),order.lower.toShortString());
        return status();
    }

    private void poll(long time) {
        if (site==null) return;
        if (time>=deadline || body!=level.getServer().getLevel(StormGenerator.KEY) || !valid(site)) {
            close();
            return;
        }
        if (time>=refresh) renew(time);
        boolean ready=site.teeth();
        if (ready!=verified) {
            verified=ready;
            LogUtils.getLogger().info("STORM_CLAMP_CHECK head={} t={} verified={} held={}",head,time,ready,held.size());
        }
    }

    /** Never infer the presence of a tooth from a static display mesh.
     * Both actual contact cells must still be available and unchanged. */
    private boolean real(BlockPos pos,int group) {
        var body=level.getServer().getLevel(StormGenerator.KEY);
        if (body==null || body.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4)==null) return false;
        var volume=rig.design().volume();
        int state=volume.stateAt(pos.getX(),pos.getY(),pos.getZ());
        return state>0 && volume.groupAt(pos.getX(),pos.getY(),pos.getZ())==group
                && body.getBlockState(pos)==palette[state] && body.getBlockEntity(pos)==null;
    }

    static int strokes(double hardness,double resistance,double lever) {
        if (!(hardness>=0 && resistance>=0 && lever>=0 && Double.isFinite(lever))) return 0;
        // Trial loads in arbitrary units. The posterior row has a shorter
        // moment arm. A second closure may finish a resistant post.
        double effort=Math.clamp(510/Math.max(1,lever),3.3,6.0);
        double cost=hardness+resistance*.5;
        return cost<=effort?1:cost<=effort*1.36?2:0;
    }

    /** Relax only within the arc that has already been swept. Two bearing
     * points unload together, pause, then clamp again against that exact stop.
     * A wall or beam that merely brushes the jaw does not request a retry. */
    static double drive(int age,double stop,boolean wedged) {
        if (age<APPROACH) return Math.max(stop,1-(1-stop)*smooth(age/(double)APPROACH));
        int retry=age-APPROACH-REST;
        if (retry<=0 || retry>=2*BACKOFF) return stop;
        int distance=Math.min(retry,2*BACKOFF-retry);
        double excursion=wedged?Math.min(.085,(1-stop)*.19):Math.min(.13,1-stop);
        double amount=smooth(distance/(wedged?BACKOFF-1.0:BACKOFF));
        return Math.min(1,stop+excursion*amount);
    }

    static double unload(int elapsed,double stop) {
        if (elapsed>=RETURN) return 1;
        return Math.min(1,stop+(1-stop)*smooth(elapsed/(double)RETURN));
    }

    private final class Job {
        final BlockPos base,upper,lower;
        final BlockState[] cells;
        final StormClampField field;
        final boolean obstructed,wedged;
        final long bond=StormStage.bondVersion(level,id);
        final StormBite.Stop stop;
        final int needed;
        final boolean authorized;
        int age,finished;
        double release=-1;
        int releaseTime;
        boolean spent;

        Job(BlockPos pos,int length,boolean commit) {
            base=pos.immutable();
            require(length>=1 && length<=32 && bond>=0 && operator.distanceToSqr(Vec3.atCenterOf(base))<=128*128,
                    "仅限近处 1 至 32 格高的连续实柱");
            cells=new BlockState[length];
            for (int i=0;i<length;i++) {
                var p=base.above(i);
                require(TendrilTrace.loaded(level,p) && level.mayInteract(operator,p),"试件在载入区外或受保护");
                var s=level.getBlockState(p);
                require(s.isCollisionShapeFullBlock(level,p) && s.getFluidState().isEmpty() && !s.hasBlockEntity()
                        && level.getBlockEntity(p)==null && !StormStage.nearBond(level,id,p),"试件必须是无设备、无流体的连续实方块，且不与配对者重叠");
                cells[i]=s;
            }
            var p=base.subtract(origin);
            var selected=tooth.close(p.getX(),p.getY(),p.getZ(),length);
            field=new StormClampField(level,id,origin,base,length);
            var limit=field.resolve(tooth,selected);
            stop=limit.stop();
            obstructed=limit.part()>=0;
            wedged=limit.wedged();
            if (obstructed) LogUtils.getLogger().info("STORM_CLAMP_LIMIT head={} requested={} stop={} kind={} bearings={}",
                    head,selected.gape(),stop.gape(),stop.kind(),limit.bearings());
            require(stop.kind()!=StormBite.Kind.INITIAL && stop.kind()!=StormBite.Kind.UNCERTAIN,
                    "已有穿插或无法排除连接区接触");
            var contact=stop.touch();
            upper=p.above(length);
            lower=contact==null?null:new BlockPos(contact.x(),contact.y(),contact.z());
            // An off-target stop has no material authority, even when
            // requested with press. Do not recover unrelated receipts,
            // extend a read ticket or open a transaction on its behalf.
            authorized=commit && !obstructed && lower!=null;
            var mount=rig.head(head);
            // Length projected perpendicular to the hinge. A sideways offset
            // along the row never increases a tooth's mechanical advantage.
            double lever=contact==null?0:new org.joml.Vector3d(contact.px(),p.getY(),contact.pz())
                    .sub(mount.hinge()).cross(mount.basis().transform(new org.joml.Vector3d(1,0,0))).length();
            needed=contact==null || !StormLift.material(cells[0]) ? 0
                    : strokes(cells[0].getDestroySpeed(level,pos),cells[0].getBlock().getExplosionResistance(),lever);
            if (authorized) require(teeth(),"上、下牙对应原格未加载或已经损坏，请先用 clamp prime 核验");
        }

        private boolean teeth() {
            return lower!=null && real(upper,10+head*2) && real(lower,11+head*2);
        }

        private boolean opposed() {
            return authorized && release<0 && intact(this) && teeth() && gape==stop.gape();
        }

        private void back(String why) {
            if (release>=0) return;
            result=why;
            release=gape;releaseTime=age;
            LogUtils.getLogger().info("STORM_CLAMP_END head={} target={} age={} stop={} gape={} result={}",
                    head,base.toShortString(),age,stop.kind(),gape,why);
        }

        private boolean advance() {
            age++;
            if (release<0 && (!intact(this) || authorized && !teeth())) back("REVOKED");
            if (release>=0) {
                gape=unload(age-releaseTime,release);
                return age-releaseTime<RETURN;
            }
            gape=drive(age,stop.gape(),wedged);
            return true;
        }

        private void finishFrame(StormWork work) {
            if (release>=0 || age==finished) return;
            finished=age;
            if (!intact(this)) { back("REVOKED");return; }
            if (!work.outsideMouth(level,base,cells.length)) {
                back("OBSTRUCTION");
                return;
            }
            int held=age-APPROACH;
            if (held!=REST && held!=REST+2*BACKOFF+SEAT) return;
            if (lower==null) {
                if (wedged && held==REST) {
                    result="多处相向受力，回弹后再试";
                    LogUtils.getLogger().info("STORM_CLAMP_BRACE head={} at={} age={} stop={}",
                            head,base.toShortString(),age,gape);
                    return;
                }
                back(wedged?"多处受阻，松口":obstructed?"邻近试件受力，松口":stop.kind().name());
                return;
            }
            if (held==REST && needed!=1) {
                result="受阻，卸力后再咬";
                LogUtils.getLogger().info("STORM_CLAMP_RETRY head={} at={} required={}",head,base.toShortString(),needed);
                return;
            }
            if (needed==0) { back("HARD");return; }
            if (!authorized) { back("PREVIEW");return; }
            if (spent || !opposed()) { back("REVOKED");return; }
            spent=true;
            boolean done=work.pinch(operator,head,base,cells.length,stop,this::opposed);
            back(done?"CUT":"DENIED");
        }
    }

    static double smooth(double u) {
        double v=Math.clamp(u,0,1);
        return v*v*v*(10+v*(-15+6*v));
    }

    private void checkOwner(ServerPlayer owner) {
        require(operator==owner && present(),"请由同一位创造管理员操作");
        require(job==null && last-opened>=OPEN && level.getGameTime()-opened<=600,"请等待张口就绪，或重新开启试验");
    }

    String start(ServerPlayer owner,BlockPos base,int height,boolean commit,Runnable prepare) {
        checkOwner(owner);
        var order=new Job(base,height,commit);
        if (order.authorized) prepare.run();
        job=order;
        if (order.authorized && site!=null && site.base.equals(order.base) && site.cells.length==height)
            deadline=Math.max(deadline,level.getGameTime()+80);
        result=order.wedged?"多处相向支撑，只试力":order.obstructed?"邻近试件受力，只停颌":commit?"实咬":"排练";
        LogUtils.getLogger().info("STORM_CLAMP_START head={} at={} height={} trial={} mode={} upper={} lower={} stop={} needed={}",
                head,base.toShortString(),height,result,job.stop.kind(),job.upper.toShortString(),
                job.lower==null?"-":job.lower.toShortString(),job.stop.gape(),job.needed);
        return status();
    }

    boolean advance(long time) {
        if (time<last || time>last+1 || !present()) return false;
        if (time==last) return true;
        last=time;
        poll(time);
        before=gape;
        if (job!=null) {
            if (!job.advance()) job=null;
        } else {
            gape=head==1?1:smooth((time-opened)/(double)OPEN);
            if (time-opened==OPEN) result="就绪";
        }
        return true;
    }

    void finishFrame(StormWork work) {
        if (job!=null) job.finishFrame(work);
    }

    String status() {
        String state=site==null?"":" · "+site.base.toShortString()+" · 原格 "+held.size()+" 列"
                +(verified?"已核验":"等待或缺牙");
        return String.format(Locale.ROOT,"夹咬 %d 号头 · %s · 开度 %.4f",head,result,gape)+state;
    }
}
