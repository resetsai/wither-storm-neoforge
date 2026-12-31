package io.github.resetsai.witherstorm.flex;

import static io.github.resetsai.witherstorm.flex.GrowthRules.require;

import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import io.github.resetsai.witherstorm.flex.motion.StormRig;
import io.github.resetsai.witherstorm.flex.motion.StormSpatial;
import io.github.resetsai.witherstorm.flex.motion.StormScore;
import io.github.resetsai.witherstorm.flex.skin.StormPatch;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;

/** Explicit short-lived material prefetch. Never grants a collision shape, edit or gameplay tick. */
final class StormLandingLease {
    static final TicketType<UUID> TICKET=TicketType.create("witherstorm_local",UUID::compareTo,30);
    private static final int CAP=4;
    private static final int DURATION=1200;
    private record Visit(ServerPlayer who,BlockPos site,int group,Set<ChunkPos> footprint,long end,Watch watch) {}
    private final HashMap<UUID,Visit> visits=new HashMap<>();
    private final Set<UUID> descended=new HashSet<>();
    private final Set<ChunkPos> held=new HashSet<>();
    private final UUID key=UUID.randomUUID();
    private UUID stage;
    private ServerLevel body;
    private long next, nextNew;

    static Set<ChunkPos> columns(BlockPos site) {
        var b=StormPatch.halo(StormSupport.area(site));
        Set<ChunkPos> out=new HashSet<>();
        for(int x=b.x0()>>4;x<=(b.x1()-1)>>4;x++)
            for(int z=b.z0()>>4;z<=(b.z1()-1)>>4;z++) out.add(new ChunkPos(x,z));
        return Set.copyOf(out);
    }

    private static boolean present(ServerLevel world,ServerPlayer p) {
        return world==p.serverLevel() && world.getPlayerByUUID(p.getUUID())==p && p.isAlive() && !p.isRemoved() && !p.hasDisconnected()
                && p.isCreative() && p.hasPermissions(2) && !p.isPassenger();
    }

    String request(ServerPlayer p,ServerLevel original,StormPacket current,StormFrame frame) {
        require(original!=null && current.divisor()==1 && current.mode()!=StormPacket.Mode.STOP
                && original==p.getServer().getLevel(StormGenerator.KEY),"真实原格尚不可用");
        require(present(original.getServer().overworld(),p) && p.getAbilities().flying,"请先保持创造飞行");
        require(body==null || original==body && current.id().equals(stage),"场景已改变");
        var id=p.getUUID();
        require(!visits.containsKey(id) && visits.size()<CAP,"请先离开已申请位置或等待空位");
        var local=p.position().subtract(Vec3.atLowerCornerOf(current.origin()));
        var result=StormSpatial.ray(frame,new Vector3d(local.x,local.y+.8,local.z),
                new Vector3d(local.x,local.y-8,local.z));
        require(result.status()==StormSpatial.Status.HIT,"脚下八格内没有可确定的原稿面");
        var hit=result.hit();
        require(!hit.inside() && hit.normal().y()>0 && hit.point().y()<=local.y+1e-5,
                "请移到朝上的原稿面上方");
        var site=new BlockPos(hit.x(),hit.y(),hit.z());
        var columns=columns(site);
        require(held.isEmpty() || held.containsAll(columns),"已有其他原格在核验，当前只共享同一区域");
        require(!columns.isEmpty() && columns.size()<=CAP,"原格区域超限");
        long now=p.serverLevel().getGameTime();
        if (held.isEmpty()) {
            require(now>=nextNew,"刚申请过附近原格，请稍候再试");
            nextNew=now+40;
        }
        stage=current.id();
        body=original;
        visits.put(id,new Visit(p,site,hit.group(),columns,now+DURATION,
                new Watch(site,hit.group(),current.mode()==StormPacket.Mode.LIVE?current.epoch():-1)));
        refresh(now,true);
        return "已申请原格 "+site.toShortString()+" 的 "+columns.size()+" 列，最长 1200 刻，请保持飞行等待 ready";
    }

    private Visit owned(ServerPlayer p) {
        var v=visits.get(p.getUUID());
        require(v!=null && v.who==p,"没有当前会话申请");
        return v;
    }

    String status(ServerPlayer p) {
        var v=owned(p);
        var s=StormSupport.at(p.serverLevel(),p.position());
        boolean ready=s!=null && s.state(v.site)>0 && s.group(v.site)==v.group;
        LogUtils.getLogger().info("STORM_LEASE_CHECK t={} site={} verified={} active={}",
                p.serverLevel().getGameTime(),v.site.toShortString(),ready,held.size());
        return ready?"已核验此处真实材料，离场、超时或姿态改变后失效":"原格未核验或为空，请保持飞行";
    }

    String land(ServerPlayer p) {
        var v=owned(p);
        var world=p.serverLevel();
        var box=p.getBoundingBox();
        var s=StormSupport.at(world,p.position());
        require(present(body.getServer().overworld(),p) && p.getAbilities().flying && !p.isSleeping()
                && s!=null && s.id().equals(stage) && s.mode()==StormPacket.Mode.BIND
                && world.getGameTime()-s.revision()>=20 && v.end-world.getGameTime()>=80
                && s.state(v.site)>0 && s.group(v.site)==v.group,
                "仅在 BIND 静止、实格稳定且还有充足时间时可降落，请保持飞行");
        var material=StormFloor.material(s);
        require(material!=null,"跨组或未核实的表面");
        var chart=new StormChart(s,material);
        require(chart.positive(material,chart),"未核实的局部变形");
        var surface=new SurfaceMotion(new ContactGrid<>(material,chart));
        var support=surface.support(box,6,.00001);
        require(support!=null && support.cell().equals(v.site) && !surface.intersects(box.deflate(1.e-6))
                && p.getDeltaMovement().lengthSqr()<.001,"请在同一落脚格上方六格内悬停");
        var sweep=box.expandTowards(0,support.point().y-box.minY,0).inflate(1.e-5);
        require(StormShotSweep.loaded(world,sweep.inflate(1)) && world.noCollision(p,sweep)
                && world.getWorldBorder().isWithinBounds(sweep),"降落路径受阻");
        return begin(p);
    }

    private String begin(ServerPlayer p) {
        descended.add(p.getUUID());
        p.getAbilities().flying=false;
        p.onUpdateAbilities();
        LogUtils.getLogger().info("STORM_LEASE_LAND t={} y={}",p.serverLevel().getGameTime(),p.getY());
        return "已允许自然降落，申请结束时恢复创造飞行";
    }

    private void restore(ServerPlayer p) {
        if (!descended.remove(p.getUUID()) || p.serverLevel()!=body.getServer().overworld()
                || p.isRemoved() || p.hasDisconnected() || !p.isCreative() || !p.isAlive()
                || !p.getAbilities().mayfly || p.getAbilities().flying || p.isPassenger()) return;
        // LocalPlayer.aiStep turns flight off on a grounded frame. Send a small
        // genuine lift before returning the flight the visitor surrendered, so
        // both sides take the normal collision path instead of dropping a step.
        if (p.onGround() && p.getDeltaMovement().y<=0) {
            var velocity=p.getDeltaMovement();
            p.setDeltaMovement(velocity.x,.1,velocity.z);
            p.connection.send(new ClientboundSetEntityMotionPacket(p));
        }
        p.getAbilities().flying=true;
        p.onUpdateAbilities();
        LogUtils.getLogger().info("STORM_LEASE_RESUME t={} y={}",p.serverLevel().getGameTime(),p.getY());
    }

    String leave(ServerPlayer p) {
        owned(p);
        restore(p);
        visits.remove(p.getUUID());
        refresh(p.serverLevel().getGameTime(),true);
        return "已撤回此次原格申请";
    }

    /** Only an observation ticket follows a verified seam. Keep the original
     * request, set of columns and absolute deadline for the entire session. */
    record Watch(BlockPos anchor,int group,long epoch) {
        Watch(BlockPos anchor,long epoch) { this(anchor,-1,epoch); }

        int owner(int fallback) { return group>=0 ? group : fallback; }

        boolean valid(long now,long end,BlockPos requested,StormPacket current,StormFrame frame,Vec3 position,int fallback) {
            return now<end && (anchor.equals(requested)
                    || current.mode()==StormPacket.Mode.LIVE && current.epoch()==epoch)
                    && distanceSq(position,anchor,owner(fallback),current,frame)<=24*24;
        }

        Watch next(StormPacket current,StormFrame frame,Vec3 position,int fallback,Set<ChunkPos> footprint,
                   long requested,StormFloor.Arrival proof) {
            if (proof==null || epoch<0 || current.mode()!=StormPacket.Mode.LIVE || current.epoch()!=epoch
                    || current.divisor()!=1 || current.liveUpdates() || current.pressure()!=null
                    || current.cue().beat()!=StormScore.Beat.IDLE) return this;
            var old=proof.crossing().old();
            var next=proof.sent();
            var site=next.cells().site;
            int currentGroup=owner(fallback);
            if (site==null || site.equals(anchor) || next.tick()+1!=current.serverTime()
                    || old.tick()<=requested || next.mode()!=StormPacket.Mode.LIVE || next.epoch()!=epoch
                    || !next.id().equals(current.id()) || !next.origin().equals(current.origin())
                    || next.frame().rig()!=frame.rig() || !proof.crossing().arrival().sameStream(next)
                    || !StormJoin.paired(old,proof.crossing().arrival())
                    || old.group(anchor)!=currentGroup || old.state(anchor)<=0
                    || next.group(anchor)!=currentGroup || next.state(anchor)<=0) return this;
            int nextGroup=next.group(site);
            if (nextGroup<0 || old.group(site)!=nextGroup || next.state(site)<=0 || next.state(site.above())!=0
                    || nextGroup!=currentGroup && !StormRig.joinedMask(1<<currentGroup,nextGroup)
                    || !footprint.containsAll(columns(site))) return this;
            // The endpoint proves the handoff, never the range. Measure both
            // centres on the live frame, before the prior request expires.
            double from=distanceSq(position,anchor,currentGroup,current,frame);
            double to=distanceSq(position,site,nextGroup,current,frame);
            return from<=24*24 && to<=6*6 && to<from ? new Watch(site,nextGroup,epoch) : this;
        }
    }

    static double distanceSq(Vec3 position,BlockPos site,int group,StormPacket current,StormFrame frame) {
        double x=site.getX()+.5,y=site.getY()+.5,z=site.getZ()+.5;
        var pos=frame.project(frame.rig().bind(group,x,y,z),new Vector3d(x,y,z));
        return position.subtract(Vec3.atLowerCornerOf(current.origin())).distanceToSqr(pos.x(),pos.y(),pos.z());
    }

    private static Visit follow(Visit v,StormPacket current,StormFrame frame) {
        if (v.watch.epoch<0 || v.who.getAbilities().flying || v.who.isSleeping()) return v;
        var handoff=StormFloor.takeArrival(v.who);
        var next=v.watch.next(current,frame,v.who.position(),v.group,v.footprint,v.end-DURATION,handoff);
        if (next==v.watch) return v;
        LogUtils.getLogger().info("STORM_LEASE_MOVE t={} actor={} joint={} checked={} from={} to={} old={} new={} cols={} end={}",
                current.serverTime(),v.who.getId(),handoff.crossing().arrival().tick(),handoff.sent().tick(),
                v.watch.anchor.toShortString(),next.anchor.toShortString(),
                Math.sqrt(distanceSq(v.who.position(),v.watch.anchor,v.watch.owner(v.group),current,frame)),
                Math.sqrt(distanceSq(v.who.position(),next.anchor,next.owner(v.group),current,frame)),v.footprint.size(),v.end);
        return new Visit(v.who,v.site,v.group,v.footprint,v.end,next);
    }

    void tick(ServerLevel world,ServerLevel original,StormPacket current,StormFrame frame) {
        if (visits.isEmpty()) return;
        if(original!=body || !stage.equals(current.id()) || current.mode()==StormPacket.Mode.STOP
                || current.divisor()!=1) { close(); return; }
        long now=world.getGameTime();
        boolean changed=visits.entrySet().removeIf(entry->{
            var v=entry.getValue();
            if (present(world,v.who) && v.watch.valid(now,v.end,v.site,current,frame,v.who.position(),v.group)) {
                if (descended.contains(v.who.getUUID())) {
                    var s=StormSupport.at(world,v.who.position());
                    // Restore the flight ability voluntarily surrendered by land before
                    // a normal walk runs out of verified chart. Never fill a real hole.
                    if (current.mode()!=StormPacket.Mode.BIND || s==null || s.mode()!=StormPacket.Mode.BIND
                            || !s.id().equals(stage) || s.epoch()!=current.epoch() || atEdge(v.who,s)) restore(v.who);
                } else entry.setValue(follow(v,current,frame));
                return false;
            }
            restore(v.who);
            return true;
        });
        if (changed || now>=next) refresh(now,changed);
    }

    private static boolean atEdge(ServerPlayer player,StormSupport sample) {
        double x=player.getX()-sample.origin().getX();
        double z=player.getZ()-sample.origin().getZ();
        return x<sample.min().getX()+1 || x>sample.max().getX()
                || z<sample.min().getZ()+1 || z>sample.max().getZ();
    }

    void close() {
        for (var v:visits.values()) restore(v.who);
        visits.clear();
        if(body!=null) refresh(body.getGameTime(),true);
    }

    private void refresh(long now,boolean report) {
        var proposed=new HashSet<ChunkPos>();
        for(var v:visits.values()) proposed.addAll(v.footprint);
        var source=body.getChunkSource();
        for(ChunkPos p:held) if(!proposed.contains(p)) source.removeRegionTicket(TICKET,p,0,key);
        for(ChunkPos p:proposed) source.addRegionTicket(TICKET,p,0,key);
        if(report) LogUtils.getLogger().info("STORM_LEASE t={} cols={} users={} tickets={}",
                now,proposed.size(),visits.size(),proposed);
        held.clear();
        held.addAll(proposed);
        next=now+10;
        if(held.isEmpty()){body=null;stage=null;}
    }
}
