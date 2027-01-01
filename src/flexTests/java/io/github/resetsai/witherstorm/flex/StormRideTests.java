package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.motion.StormRig;
import io.github.resetsai.witherstorm.flex.motion.StormScore;
import io.github.resetsai.witherstorm.flex.skin.StormPatch;
import io.github.resetsai.witherstorm.flex.volume.StormEdits;
import java.util.LinkedHashSet;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class StormRideTests {
    private static StormFixtures cells(StormRig rig) {
        return StormFixtures.read(new StormEdits(rig.design().volume()).window(StormPatch.halo(StormSupport.GRID)),new long[0]);
    }

    @GameTest(template="joint",timeoutTicks=300)
    public static void repeatedPoseSlopeDescent(GameTestHelper h) {
        var rig=StormAssets.load().join();
        var material=cells(rig);
        var id=UUID.randomUUID();
        var player=FakePlayerFactory.getMinecraft(h.getLevel());
        var mark=new BlockPos(2,-579,993);
        // The idle score can change. Select a genuine downhill walk on an
        // accepted pose, without tuning to previous world coordinates.
        for (int tick:new int[]{4563,4439,4502,4449,3220,3900,137,721,2019,4150}) {
            var frame=rig.frame(StormScore.sample(tick,StormScore.idle()));
            var sample=new StormSupport(id,tick,1,BlockPos.ZERO,frame,material);
            var center=sample.corner(mark,2).lerp(sample.corner(mark,7),.5);
            var origin=h.absolutePos(new BlockPos(10,8,10)).subtract(BlockPos.containing(center));
            var server=new StormFloor.History(h.getLevel());
            for (int i=-1;i<=3;i++) server.accept(new StormSupport(id,tick+i,1,origin,
                    rig.frame(StormScore.sample(tick+i,StormScore.idle())),material));
            var pose=new SurfaceMotion(server.recent.getFirst());
            var box=AABB.ofSize(center.add(Vec3.atLowerCornerOf(origin)).add(0,.9f,0),.6f,1.8f,.6f);
            var floor=pose.support(box,.5,.5);
            if (floor==null) continue;
            box=box.move(0,floor.point().y-box.minY,0);
            for (int i=0;i<48;i++) {
                double d=.18+.115*(i/16);
                double a=(i%16)*Math.PI/8;
                var delta=pose.collide(box,new Vec3(d*Math.sin(a),-.0784,d*Math.cos(a)),.08,true);
                if (delta.y>=-.035 || delta.y<=-.07839 || delta.horizontalDistanceSqr()<.01) continue;
                if (!FlexBodies.crossed(player,box,delta,server.grid,server.recent,server.rides,tick+3)) continue;
                if (pose.support(box.move(delta),.00001,.00001)==null) continue;
                LogUtils.getLogger().info("SLOPE_REPEAT tick={} box={} walk={} direct={}",tick,box,delta,pose.collide(box,delta,.6,true));
                h.assertTrue(server.matches(player,box,delta),"Rejected valid descent on the same accepted pose");
                h.assertTrue(!server.matches(player,box,delta.add(0,-.01,0)),"Through surface");
                h.assertTrue(!server.matches(player,box.move(0,.01,0),delta),"Floating start");
                h.assertTrue(!server.matches(player,box,new Vec3(0,0,10.01)),"Over speed");
                h.assertTrue(!server.matches(player,box,new Vec3(0,-.4,0)),"Vertical intrusion");
                h.succeed();
                return;
            }
        }
        h.fail("Didn't find a genuine rejected slope descent");
    }

    @GameTest(template="joint",timeoutTicks=300)
    public static void acceptedFramesOnly(GameTestHelper h) {
        var rig=StormAssets.load().join();
        var material=cells(rig);
        var id=UUID.randomUUID();
        var origin=new BlockPos(80,720,160);
        var all=new java.util.ArrayList<StormSupport>();
        for (int tick=4500;tick<=4511;tick++) all.add(new StormSupport(id,tick,1,origin,
                rig.frame(StormScore.sample(tick,StormScore.idle())),material));
        var got=new java.util.ArrayList<StormSupport>();
        var first=all.getFirst();
        var last=all.get(10);
        h.assertTrue(StormSupport.chain(all,first,last,got::add)
                && got.equals(all.subList(1,10)),"Dropped accepted intermediate poses");
        got.clear();
        h.assertTrue(!StormSupport.chain(all,first,all.getLast(),got::add),"Outside batch limit");
        for(int i=1;i<=10;i++) {
            var reached=StormSupport.advance(all,first,all.get(i));
            var expected=all.get(i>3 && i<=6 ? 3 : i);
            h.assertTrue(reached==expected,"Client used an unsupported intermediate frame");
        }
        var m=all.get(4);
        var t=m.tick();
        var f=m.frame();
        for (var changed:java.util.List.of(
                new StormSupport(UUID.randomUUID(),t,1,origin,f,material),
                new StormSupport(id,t,1,origin.east(),f,material),
                new StormSupport(id,t,2,origin,f,material),
                new StormSupport(id,t,1,origin,f,cells(rig)),
                new StormSupport(id,t,1,origin,f,material,1,m.mode()),
                new StormSupport(id,t,1,origin,f,material,0,StormPacket.Mode.DEMO),
                all.get(3),all.get(5))) {
            all.set(4,changed);
            h.assertTrue(!StormSupport.chain(all,first,last,got::add),"Crossed a source discontinuity");
        }
        all.remove(4);
        h.assertTrue(StormSupport.advance(all,first,all.get(5))==all.get(5),"Inferred missing frame");
        h.assertTrue(!StormSupport.chain(all,first,last,got::add) && got.isEmpty(),"A missing sample cannot permit partial replay");
        h.succeed();
    }

    /** Actual early jump over the six-cell trench beside group 2. Recover the first
     * rejected upward contact from a free-foot sample, translated to the GT arena. */
    @GameTest(template="joint",timeoutTicks=300)
    public static void risingArm(GameTestHelper h) {
        var rig=StormAssets.load().join();
        var material=new StormEdits(rig.design().volume());
        var site=new BlockPos(-949,-334,243);
        for (int x=-950;x<=-948;x++) for (int z=242;z<=243;z++)
            h.assertTrue(material.dig(x,-334,z).changed(),"Missing original site");
        var cells=StormFixtures.read(material.window(StormPatch.halo(StormSupport.area(site))),new long[0]);
        var player=FakePlayerFactory.getMinecraft(h.getLevel());
        var offset=h.absolutePos(new BlockPos(10,8,10)).subtract(new BlockPos(18,121,356));
        var origin=new BlockPos(1000,480,160).offset(offset);
        var id=UUID.randomUUID();
        var hist=new StormFloor.History(h.getLevel());
        double[] y={120.63768972379671,120.97088971743094,121.21902571119247,121.38379898507878};
        for (int t=2459;t<=2463;t++) {
            var sample=new StormSupport(id,t,1,origin,rig.frame(StormScore.sample(t,StormScore.idle())),cells);
            hist.accept(sample);
            if (t==2459) continue;
            var leg=hist.transitions.getLast();
            var center=Vec3.atLowerCornerOf(offset).add(18.508116343147407,y[t-2460]+.9f,356.66185959664267);
            var box=AABB.ofSize(center,.6f,1.8f,.6f);
            var pre=new SurfaceMotion(leg.from);
            var post=new SurfaceMotion(leg.to);
            h.assertTrue(!pre.intersects(box.deflate(1e-5)),"Bad precondition at "+t);
            if (!post.intersects(box.deflate(1e-5))) continue;
            var old=pre.support(box,2,.001);
            var reached=post.support(box,.001,2);
            h.assertTrue(leg.move(player,box)==null,"Ordinary carry would follow an airborne visitor");
            var lift=leg.lift(player,box);
            LogUtils.getLogger().info("PATCH_ASCEND t={} old={} next={} step={}",t,old,reached,lift);
            h.assertTrue(old!=null && reached!=null && lift!=null && lift.y>0 && lift.horizontalDistanceSqr()==0,
                    "No strictly vertical lift available");
            var end=box.move(lift);
            h.assertTrue(post.support(end,1e-5,1e-5)!=null && !post.intersects(end.deflate(1e-5)),
                    "Not clear above floor");
            h.assertTrue(leg.lift(player,box.move(0,2,0))==null,"Attached airborne visitor");
            h.assertTrue(leg.lift(player,box.move(0,-1.2,0))==null,"Started inside surface");
            h.assertTrue(new StormPassage(leg.to,leg.from).lift(player,end)==null,"Attached to falling floor");
            // A top slab leaves ~.066 m headroom here. Carrying to the new
            // surface would put the actor's head inside a real world block.
            var blocked=BlockPos.containing(box.getCenter().x,box.maxY,box.getCenter().z);
            var ceiling=net.minecraft.world.level.block.Blocks.STONE_SLAB.defaultBlockState()
                    .setValue(net.minecraft.world.level.block.SlabBlock.TYPE,
                            net.minecraft.world.level.block.state.properties.SlabType.TOP);
            var before=h.getLevel().getBlockState(blocked);
            h.assertTrue(before.isAir(),"Ceiling fixture");
            try {
                h.assertTrue(h.getLevel().setBlockAndUpdate(blocked,ceiling)
                        && h.getLevel().noCollision(player,box) && !h.getLevel().noCollision(player,end),
                        "Not a real roof obstruction");
                h.assertTrue(leg.lift(player,box)==null,"Moved through roof");
            } finally {
                h.getLevel().setBlockAndUpdate(blocked,before);
            }
            LogUtils.getLogger().info("PATCH_ASCEND box={} ceiling={} blocked=true",box,blocked);
            h.succeed();
            return;
        }
        h.fail("Recorded rising-arm trajectory no longer intersects");
    }

    @GameTest(template="joint",timeoutTicks=300)
    public static void airborneHistory(GameTestHelper h) {
        var rig=StormAssets.load().join();
        var material=new StormEdits(rig.design().volume());
        var site=new BlockPos(-949,-334,243);
        for (int x=-950;x<=-948;x++) for (int z=242;z<=243;z++)
            h.assertTrue(material.dig(x,-334,z).changed(),"Missing original site");
        var cells=StormFixtures.read(material.window(StormPatch.halo(StormSupport.area(site))),new long[0]);
        var player=FakePlayerFactory.getMinecraft(h.getLevel());
        var offset=h.absolutePos(new BlockPos(10,8,10)).subtract(new BlockPos(14,120,355));
        var origin=new BlockPos(1000,480,160).offset(offset);
        var id=UUID.randomUUID();
        var hist=new StormFloor.History(h.getLevel());
        double[] y={120.08164434931707,120.41484434295130,120.66298033671283,120.82775361059915};
        for (int t=2459;t<=2463;t++) {
            var sample=new StormSupport(id,t,1,origin,rig.frame(StormScore.sample(t,StormScore.idle())),cells);
            hist.accept(sample);
            if (t==2459) continue;
            var leg=hist.transitions.getLast();
            var center=Vec3.atLowerCornerOf(offset).add(14.243525973006655,y[t-2460]+.9f,355.72352925534574);
            var box=AABB.ofSize(center,.6f,1.8f,.6f);
            var pre=new SurfaceMotion(leg.from);
            var post=new SurfaceMotion(leg.to);
            var old=pre.support(box,2,1);
            var reached=post.support(box,.001,2);
            var lift=leg.lift(player,box);
            LogUtils.getLogger().info("PATCH_LATE t={} pre={} post={} old={} next={} lift={}", t,
                    pre.intersects(box.deflate(1e-5)),post.intersects(box.deflate(1e-5)),old,reached,lift);
            if (t==2461) {
                h.assertTrue(lift!=null && lift.y>0 && lift.horizontalDistanceSqr()==0
                        && Math.abs(lift.y+box.minY-reached.point().y)<1e-5,"Missed changing contact");
                var begin=hist.transitions.getFirst().from;
                var aggregate=hist.travel(player,begin,box,hist.grid,false);
                h.assertTrue(aggregate!=null && aggregate.distanceToSqr(lift)<1e-10,
                        "Failed to bridge preceding clear interval");
            } else h.assertTrue(lift==null,"Lift from empty or occupied foot rectangle");
        }
        h.succeed();
    }

    @GameTest(template="joint",timeoutTicks=300)
    public static void landingReplay(GameTestHelper h) {
        // Same two recorded takeoffs. An upstream chart ends before landing;
        // a neighbouring one observes the whole ascent and the next foothold.
        for (int center:new int[]{246,240}) for (int flight:new int[]{0,1}) runReplay(h,center,flight);
        h.succeed();
    }

    private static void runReplay(GameTestHelper h,int center,int flight) {
        var rig=StormAssets.load().join();
        var material=new StormEdits(rig.design().volume());
        var site=new BlockPos(-949,-334,center);
        for (int x=-950;x<=-948;x++) for (int z=242;z<=243;z++)
            h.assertTrue(material.dig(x,-334,z).changed(),"Missing original site");
        var cells=StormFixtures.read(material.window(StormPatch.halo(StormSupport.area(site))),new long[0]);
        var player=FakePlayerFactory.getMinecraft(h.getLevel());
        var offset=h.absolutePos(new BlockPos(10,8,10)).subtract(new BlockPos(36,150,397));
        var origin=new BlockPos(1000,480,160).offset(offset);
        var id=UUID.randomUUID();
        var hist=new StormFloor.History(h.getLevel());
        var takeoff=flight==0 ? new Vec3(36.484175124499530,150.701919755864050,397.459289791591500)
                : new Vec3(37.548223193199650,150.742757370472730,397.613809777311400);
        var box=AABB.ofSize(Vec3.atLowerCornerOf(offset).add(takeoff).add(0,.9f,0),.6f,1.8f,.6f);
        double speed=.33319999363422365;
        for (int t=2496;t<=2502;t++) {
            var sample=new StormSupport(id,t,1,origin,rig.frame(StormScore.sample(t,StormScore.idle())),cells);
            hist.accept(sample);
            if (t==2496) continue;
            var leg=hist.transitions.getLast();
            var lift=leg.lift(player,box);
            var post=new SurfaceMotion(leg.to);
            if (center==246 && t>=2499) {
                h.assertTrue(lift==null && post.support(box,1,1)==null,"Extrapolated beyond sampled surface");
            } else {
                h.assertTrue(lift!=null && lift.y>0 && lift.horizontalDistanceSqr()==0,
                        "Lost vertical witness at "+t);
                box=box.move(lift);
                h.assertTrue(post.support(box,1e-5,1e-5)!=null,"Unproven foot at "+t);
            }
            h.assertTrue(!post.intersects(box.deflate(1e-5)),"Occupied landing at "+t);
            var drift=post.collide(box,new Vec3(0,speed,0),.6,false);
            box=box.move(drift);
            boolean landed=t==2502 && center==240;
            h.assertTrue(Math.abs(drift.y-(landed?0:speed))<1e-5,"Changed ballistic phase at "+t);
            if (landed) {
                var contact=post.support(box,1e-5,1e-5);
                h.assertTrue(contact!=null && contact.cell().equals(new BlockPos(flight==0?-949:-948,-334,236)),
                        "No genuine landing at "+t);
            }
            LogUtils.getLogger().info("PATCH_REPLAY center={} flight={} t={} lift={} speed={} dy={} landed={}",
                    center,flight,t,lift,speed,drift.y,landed);
            speed=(speed-.08)*.98;
        }
    }

    private static final int WALKING_PAST_DAMAGE_TIMEOUT=300;
    private static final int WALKING_PAST_DAMAGE_READY_LIMIT=WALKING_PAST_DAMAGE_TIMEOUT-5;

    /** Deterministic contact probe on the real group-2 pose sequence. Test input
     * is prescribed here. The separate client run supplies actual key timing. */
    @GameTest(template="joint",timeoutTicks=WALKING_PAST_DAMAGE_TIMEOUT)
    public static void walkingPastDamage(GameTestHelper h) {
        var level=h.getLevel();
        var anchor=h.absolutePos(new BlockPos(10,36,10));
        var center=new ChunkPos(anchor);
        var targets=new LinkedHashSet<ChunkPos>();
        for (int dx=-1;dx<=1;dx++) for (int dz=-1;dz<=1;dz++)
            targets.add(new ChunkPos(center.x+dx,center.z+dz));
        var forced=new LinkedHashSet<ChunkPos>();
        var released=new boolean[]{false};
        Runnable release=()->{
            if (released[0]) return;
            released[0]=true;
            try {
                for (var pos:forced) level.setChunkForced(pos.x,pos.z,false);
            } finally {
                forced.clear();
            }
        };
        try {
            for (var pos:targets) {
                if (level.setChunkForced(pos.x,pos.z,true)) forced.add(pos);
            }
            for (var pos:targets) level.getChunk(pos.x,pos.z);
        } catch (RuntimeException | Error e) {
            release.run();
            throw e;
        }
        var done=new boolean[]{false};
        h.onEachTick(()->{
            if (done[0] || released[0]) return;
            boolean ready=true;
            for (var pos:targets) {
                if (!level.isPositionEntityTicking(pos.getMiddleBlockPosition(anchor.getY()))) {
                    ready=false;
                    break;
                }
            }
            if (!ready) {
                if (h.getTick()>=WALKING_PAST_DAMAGE_READY_LIMIT) {
                    done[0]=true;
                    release.run();
                    h.fail("Timed out waiting for entity-ticking chunks around "+anchor);
                }
                return;
            }
            done[0]=true;
            try {
                runWalkingPastDamage(h,anchor);
            } finally {
                release.run();
            }
            h.succeed();
        });
    }

    private static void runWalkingPastDamage(GameTestHelper h,BlockPos anchor) {
        var rig=StormAssets.load().join();
        var player=FakePlayerFactory.getMinecraft(h.getLevel());
        var offset=anchor.subtract(new BlockPos(50,183,373));
        var origin=new BlockPos(1000,480,160).offset(offset);
        var site=new BlockPos(-949,-334,242);
        var mark=new BlockPos(-949,-334,245);
        for (int depth=0;depth<=1;depth++) {
            var id=UUID.randomUUID();
            var edits=new StormEdits(rig.design().volume());
            for (int x=-951;x<=-947;x++) for (int z=238;z<=243;z++) {
                if (depth==1) h.assertTrue(edits.dig(x,-334,z).changed(),"Missing original plate");
                h.assertTrue(rig.design().volume().stateAt(x,-335,z)!=0,"Missing bottom");
            }
            var cells=StormFixtures.read(edits.window(StormPatch.halo(StormSupport.area(site))),new long[0]);
            var hist=new StormFloor.History(h.getLevel());
            var v=Vec3.ZERO;
            boolean ground=false;
            int above=0,lower=0;
            AABB box=null;
            for (int t=2720;t<=2784;t++) {
                var s=new StormSupport(id,t,1,origin,rig.frame(StormScore.sample(t,StormScore.idle())),cells);
                hist.accept(s);
                if (t==2720) {
                    var top=s.corner(mark,2).lerp(s.corner(mark,7),.5);
                    box=AABB.ofSize(top.add(0,1.60,0),.6f,1.8f,.6f);
                    continue;
                }
                h.assertTrue(!hist.transitions.isEmpty(),"No accepted transition");
                var leg=hist.transitions.getLast();
                var delta=ground?leg.move(player,box):leg.lift(player,box);
                if (delta!=null) box=box.move(delta);
                var post=new SurfaceMotion(leg.to);
                h.assertTrue(!post.intersects(box.deflate(1e-5)),"Sweep ended in material at "+t);
                if (t>=2740 && t<2752) v=v.add(Vec3.directionFromRotation(0,-180).scale(ground?.098:.0196));
                var drift=post.collide(box,v,.6,ground);
                double friction=ground?.546:.91;
                ground=v.y<0 && drift.y>v.y+1e-5;
                box=box.move(drift);
                h.assertTrue(!post.intersects(box.deflate(1e-5)),"Input entered material at "+t);
                v=new Vec3(drift.x*friction,((ground?0:v.y)-.08)*.98,drift.z*friction);
                var foot=post.support(box,.001,.001);
                if (foot==null || !ground) continue;
                if (foot.cell().getY()==-334) above++;
                if (foot.cell().getY()==-335) {
                    h.assertTrue(foot.cell().getX()>=-951 && foot.cell().getX()<=-947
                            && foot.cell().getZ()>=238 && foot.cell().getZ()<=243,"Outside excavation");
                    lower++;
                }
            }
            LogUtils.getLogger().info("PATCH_WALK removed={} above={} bottom={}",30*depth,above,lower);
            h.assertTrue(above>0 && (depth==0 ? lower==0 : lower>=20),"Missing bottom control");
        }
    }

    @GameTest(template="joint",timeoutTicks=300)
    public static void coalescedRise(GameTestHelper h) {
        var rig=StormAssets.load().join();
        var id=UUID.randomUUID();
        var edits=new StormEdits(rig.design().volume());
        var player=FakePlayerFactory.getMinecraft(h.getLevel());
        for (int x=-951;x<=-947;x++) for (int z=238;z<=243;z++)
            h.assertTrue(edits.dig(x,-334,z).changed(),"Missing original plate");
        var site=new BlockPos(-949,-334,241);
        var cells=StormFixtures.read(edits.window(StormPatch.halo(StormSupport.area(site))),new long[0],site);
        var offset=h.absolutePos(new BlockPos(8,8,8)).subtract(new BlockPos(13,77,343));
        var origin=new BlockPos(1000,480,160).offset(offset);
        var from=AABB.ofSize(Vec3.atLowerCornerOf(offset).add(13.379233719241200,77.834221717824860+.9f,
                343.956476737096200),.6f,1.8f,.6f);
        var requested=new Vec3(1.2937433429719310,4.1329114031823480,-0.6831534642782344);
        var hist=new StormFloor.History(h.getLevel());
        var history=new java.util.ArrayList<StormSupport>();
        ContactGrid<?> first=null,last=null,median=null;
        for (int t=3114;t<=3120;t++) {
            var sample=new StormSupport(id,t,1,origin,rig.frame(StormScore.sample(t,StormScore.idle())),cells);
            history.add(sample);
            hist.accept(sample);
            if (t==3114) first=hist.grid;
            if (t==3116) last=hist.grid;
            if (t==3117) median=hist.grid;
        }
        // A real two-frame displacement whose endpoint has just aged out.
        // The old packet must still fail. No change to server tolerances.
        var direct=hist.travel(player,first,from,last);
        h.assertTrue(direct!=null && direct.distanceToSqr(requested)<1.e-10
                && !hist.matches(player,from,requested)
                && FlexBodies.crossed(player,from,requested,hist.grid,hist.recent,hist.rides,hist.source.tick()),
                "Stale carry was accepted");
        var a=history.getFirst();
        var b=history.get(2);
        var end=history.getLast();
        h.assertTrue(!StormSupport.catchUp(history,a,b,end),"Would overtake the reach budget");
        var chosen=StormSupport.latestReachable(history,a,b,end);
        h.assertTrue(chosen==history.get(3),"Missing intermediate endpoint");
        var travel=hist.travel(player,first,from,median);
        h.assertTrue(travel!=null && hist.matches(player,from,travel)
                && !hist.matches(player,from,travel.add(0,.15,0)),"Invalid correction allowance");
        LogUtils.getLogger().info("PATCH_BURST old={} refused=true confirmed={} move={} checked={}",
                b.tick(),chosen.tick(),travel,end.tick());
        history.remove(4);
        h.assertTrue(StormSupport.latestReachable(history,a,b,end)==null,"Missing frame in active burst");
        h.succeed();
    }

    /** A client clock realignment can obscure intermediate poses. There is
     * no valid catch-up from 2408 straight to 2419 in this recording. */
    @GameTest(template="joint",timeoutTicks=300)
    public static void delayedArmBurst(GameTestHelper h) {
        var rig=StormAssets.load().join();
        var id=UUID.randomUUID();
        var edits=new StormEdits(rig.design().volume());
        var player=FakePlayerFactory.getMinecraft(h.getLevel());
        for (int x=-951;x<=-947;x++) for (int z=238;z<=243;z++)
            h.assertTrue(edits.dig(x,-334,z).changed(),"Missing original plate");
        var site=new BlockPos(-949,-334,241);
        var cells=StormFixtures.read(edits.window(StormPatch.halo(StormSupport.area(site))),new long[0],site);
        var offset=h.absolutePos(new BlockPos(8,15,8)).subtract(new BlockPos(24,153,332));
        var origin=new BlockPos(1000,480,160).offset(offset);
        var from=AABB.ofSize(Vec3.atLowerCornerOf(offset).add(24.775987823462486,153.33820755027534+.9f,
                332.22665236292040),.6f,1.8f,.6f);
        var hist=new StormFloor.History(h.getLevel());
        var history=new java.util.ArrayList<StormSupport>();
        ContactGrid<?> first=null,last=null;
        Vec3 prior=null;
        for (int t=2408;t<=2419;t++) {
            var sample=new StormSupport(id,t,1,origin,rig.frame(StormScore.sample(t,StormScore.idle())),cells);
            history.add(sample);
            hist.accept(sample);
            if (t==2408) first=hist.grid;
            if (t==2413) last=hist.grid;
            if (t!=2416) continue;
            var chosen=StormSupport.latestReachable(history,history.getFirst(),history.get(1),sample);
            h.assertTrue(chosen==history.get(5),"Missed a timely endpoint");
            prior=hist.travel(player,first,from,last);
            h.assertTrue(prior!=null && hist.matches(player,from,prior),"Unproven first hold");
            var gap=new java.util.ArrayList<>(history);
            gap.remove(7);
            h.assertTrue(StormSupport.latestReachable(gap,history.getFirst(),history.get(1),sample)==null,
                    "Used an incomplete sequence");
        }
        h.assertTrue(StormSupport.latestReachable(history,history.getFirst(),history.get(1),history.getLast())==null
                && hist.travel(player,first,from,hist.grid)==null,"Unbounded clock jump");
        var second=StormSupport.latestReachable(history,history.get(5),history.get(6),history.getLast());
        var next=hist.travel(player,last,from.move(prior),hist.grid);
        h.assertTrue(second==history.getLast() && next!=null && hist.matches(player,from.move(prior),next),
                "Unproven second hold");
        LogUtils.getLogger().info("PATCH_BURST first={} second={} 2408->2413->2419 fullJump=blocked",prior,next);
        h.succeed();
    }
}
