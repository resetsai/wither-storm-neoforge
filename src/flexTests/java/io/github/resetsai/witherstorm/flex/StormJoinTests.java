package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.motion.StormScore;
import io.github.resetsai.witherstorm.flex.skin.StormPatch;
import io.github.resetsai.witherstorm.flex.volume.StormEdits;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class StormJoinTests {
    private static StormFixtures read(StormEdits edits,BlockPos p) {
        return StormFixtures.read(edits.window(StormPatch.halo(StormSupport.area(p))),new long[0],p);
    }

    private static ContactGrid<StormChart> grid(StormSupport source) {
        var cells=StormFloor.material(source);
        return new ContactGrid<>(cells,new StormChart(source,cells));
    }

    @GameTest(template="joint",timeoutTicks=300)
    public static void sameTickOffer(GameTestHelper h) {
        var rig=StormAssets.load().join();
        var cells=read(new StormEdits(rig.design().volume()),new BlockPos(-949,-334,241));
        long t=h.getLevel().getGameTime();
        var animal=net.minecraft.world.entity.EntityType.COW.create(h.getLevel());
        var id=UUID.randomUUID();
        var old=new StormSupport(id,t-1,9,BlockPos.ZERO,rig.frame(StormScore.sample(t-1,StormScore.idle())),cells);
        var next=new StormSupport(id,t,9,BlockPos.ZERO,rig.frame(StormScore.sample(t,StormScore.idle())),cells);
        animal.setOnGround(true);
        var visitors=new StormWorkset.Visitors();
        visitors.submit(animal,old);
        animal.setOnGround(false);
        var visit=visitors.take();
        h.assertTrue(visit.unchanged(animal,next),"Lost same-box observation");
        h.assertTrue(!StormWorkset.Visit.capture(animal,old).unchanged(animal,next),"Airborne request");
        h.assertTrue(!visit.unchanged(animal,old) && !visit.unchanged(animal,null)
                && !visit.unchanged(animal,new StormSupport(id,t,10,BlockPos.ZERO,next.frame(),cells))
                && !visit.unchanged(animal,new StormSupport(id,t+1,9,BlockPos.ZERO,next.frame(),cells))
                && !visit.unchanged(animal,new StormSupport(UUID.randomUUID(),t,9,BlockPos.ZERO,next.frame(),cells)),
                "Stale visit survived");
        animal.setDeltaMovement(0,.01,0);
        h.assertTrue(!visit.unchanged(animal,next),"Jumping");
        animal.setDeltaMovement(Vec3.ZERO);
        animal.setPos(animal.position().add(.001,0,0));
        h.assertTrue(!visit.unchanged(animal,next),"Moved box");
        LogUtils.getLogger().info("PATCH_VISIT sameTick=true changed=refused jump=refused expired=refused");
        h.succeed();
    }

    @GameTest(template="joint",timeoutTicks=300)
    public static void firstPacketAfterSwitch(GameTestHelper h) {
        var a=new BlockPos(-949,-334,240);
        crossing(h,2447,2389,a,a.north(4),
                new Vec3(34.98473940386177,156.88424194163323,338.43405591015124),
                new Vec3(.2714790471032913,.2512261033893992,1.203858604500681));
        crossing(h,2474,2390,a,a.east(4),
                new Vec3(44.74972478111155,172.56494006029834,366.5286843015709),
                new Vec3(1.2205901082830906,2.27460764910424,2.3650879820123123));
        h.succeed();
    }

    // The packet begins on the verified outgoing pose at (endpoint - 2).
    // Test both arrival at age 3 and the very same step one tick late.
    private static void crossing(GameTestHelper h,int endpoint,int opened,BlockPos a,BlockPos b,
                                 Vec3 body,Vec3 delta) {
        var rig=StormAssets.load().join();
        var edits=new StormEdits(rig.design().volume());
        var old=read(edits,a);
        var next=read(edits,b);
        var id=UUID.randomUUID();
        var p=FakePlayerFactory.get(h.getLevel(),new com.mojang.authlib.GameProfile(UUID.randomUUID(),"PatchOwner"));
        var shift=h.absolutePos(new BlockPos(8,7,10)).subtract(BlockPos.containing(body));
        var origin=new BlockPos(1000,480,160).offset(shift);
        var at=body.add(Vec3.atLowerCornerOf(shift));
        var box=AABB.ofSize(at.add(0,.9f,0),.6f,1.8f,.6f);
        var outgoing=new StormFloor.History(h.getLevel());
        var incoming=new StormFloor.History(h.getLevel());
        StormFloor.Endpoint crossing=null;
        for (int t=endpoint-2;t<=endpoint+1;t++) {
            var frame=rig.frame(StormScore.sample(t,StormScore.idle()));
            outgoing.accept(new StormSupport(id,t,opened,origin,frame,old));
            if (t>=endpoint) incoming.accept(new StormSupport(id,t,endpoint,origin,frame,next));
            if (t==endpoint) crossing=new StormFloor.Endpoint(outgoing.source,incoming.source,box);
        }
        var current=incoming.source;
        h.assertTrue(!incoming.matches(p,box,delta),"Guessed old pose from new chart");
        h.assertTrue(crossing.matches(outgoing,p,box,delta,current,outgoing.source),"Lost real crossing at "+endpoint);
        for (var bad:java.util.List.of(delta.add(0,.01,0),delta.add(0,-.01,0),delta.add(1,0,0),
                new Vec3(0,0,0),new Vec3(0,-3,0)))
            h.assertTrue(!crossing.matches(outgoing,p,box,bad,current,outgoing.source),"Accepted unproven transfer");
        h.assertTrue(!crossing.matches(outgoing,p,box.move(.001,0,0),delta,current,outgoing.source)
                && !crossing.matches(outgoing,p,box,delta,current,null)
                && !crossing.matches(outgoing,p,box,delta,current,crossing.old()),
                "Reused stale or lost contact");
        p.getAbilities().flying=true;
        h.assertTrue(!crossing.matches(outgoing,p,box,delta,current,outgoing.source),"Applied while flying");
        p.getAbilities().flying=false;
        var replaced=new StormSupport(id,endpoint+1,endpoint+1,origin,current.frame(),next);
        h.assertTrue(!crossing.matches(outgoing,p,box,delta,replaced,outgoing.source),"New revision used old pairing");
        var later=rig.frame(StormScore.sample(endpoint+2,StormScore.idle()));
        outgoing.accept(new StormSupport(id,endpoint+2,opened,origin,later,old));
        incoming.accept(new StormSupport(id,endpoint+2,endpoint,origin,later,next));
        h.assertTrue(!crossing.matches(outgoing,p,box,delta,incoming.source,outgoing.source),
                "Extended history beyond three ticks");
        LogUtils.getLogger().info("PATCH_OWNER start={} endpoint={} accepted={} stale{}=refused delta={}",
                endpoint-2,endpoint,endpoint+1,endpoint+2,delta);
    }

    @GameTest(template="joint",timeoutTicks=300)
    public static void confirmedPoseBeforeRisingSwitch(GameTestHelper h) {
        var rig=StormAssets.load().join();
        var edits=new StormEdits(rig.design().volume());
        var site=new BlockPos(-949,-334,240);
        var left=read(edits,site);
        var right=read(edits,site.east(4));
        var id=UUID.randomUUID();
        var p=FakePlayerFactory.get(h.getLevel(),new com.mojang.authlib.GameProfile(UUID.randomUUID(),"StepOwner"));
        var start=new Vec3(44.74972478111155,172.56494006029834,366.5286843015709);
        var wanted=new Vec3(1.2205901082830906,2.27460764910424,2.3650879820123123);
        var shift=h.absolutePos(new BlockPos(8,6,10)).subtract(BlockPos.containing(start));
        var origin=new BlockPos(1000,480,160).offset(shift);
        var box=AABB.ofSize(start.add(Vec3.atLowerCornerOf(shift)).add(0,.9f,0),.6f,1.8f,.6f);
        var samples=new java.util.ArrayList<StormSupport>();
        var old=new StormFloor.History(h.getLevel());
        var next=new StormFloor.History(h.getLevel());
        // The seventh live trial already had sample 2473 on the client before
        // switching, but it was still standing on pose 2472 at the next tick.
        for (int t=2471;t<=2473;t++) {
            var frame=rig.frame(StormScore.sample(t,StormScore.idle()));
            var s=new StormSupport(id,t,2390,origin,frame,left);
            samples.add(s);
            old.accept(s);
        }
        var late=samples.get(0);
        var at=samples.get(1);
        var newer=samples.get(2);
        var choice=StormSupport.confirmedStep(samples,late,at,newer);
        h.assertTrue(choice==newer && StormSupport.confirmedStep(samples,at,at,newer)==newer,
                "Did not use the received movement");
        var gap=java.util.List.of(late,newer);
        h.assertTrue(StormSupport.confirmedStep(gap,late,at,newer)==at
                && StormSupport.confirmedStep(samples.subList(0,2),late,at,newer)==at,
                "Inferred a missing sample");
        var revised=new StormSupport(id,2473,2391,origin,newer.frame(),left);
        h.assertTrue(StormSupport.confirmedStep(java.util.List.of(late,at,revised),late,at,revised)==at
                && StormSupport.confirmedStep(samples,newer,at,newer)==at,"Changed or rewound a stream");
        var replacement=new StormSupport(id,2473,2390,origin,newer.frame(),right);
        var shifted=new StormSupport(id,2473,2390,origin.east(),newer.frame(),left);
        var nextEpoch=new StormSupport(id,2473,2390,origin,newer.frame(),left,1,StormPacket.Mode.LIVE);
        for (var other:java.util.List.of(replacement,shifted,nextEpoch))
            h.assertTrue(StormSupport.confirmedStep(java.util.List.of(late,at,other),late,at,other)==at,
                    "Mismatched chart qualified");
        var queue=old.recent.descendingIterator();
        var end=queue.next();
        var from=queue.next();
        var carry=old.travel(p,from,box,end);
        h.assertTrue(carry!=null && carry.y>0 && old.matches(p,box,carry),"No verified approach");
        var arrived=box.move(carry);
        var remaining=wanted.subtract(carry);
        StormFloor.Endpoint pair=null;
        for (int t=2474;t<=2477;t++) {
            var frame=rig.frame(StormScore.sample(t,StormScore.idle()));
            old.accept(new StormSupport(id,t,2390,origin,frame,left));
            next.accept(new StormSupport(id,t,2474,origin,frame,right));
            samples.add(old.source);
            if (t==2474) pair=new StormFloor.Endpoint(old.source,next.source,arrived);
            if (t==2475) h.assertTrue(StormSupport.confirmedStep(samples,late,at,old.source)==at,
                    "Used a chain longer than three ticks");
            if (t==2476) h.assertTrue(pair.matches(old,p,arrived,remaining,next.source,old.source)
                    && !pair.matches(old,p,arrived,remaining.add(0,.01,0),next.source,old.source)
                    && !pair.matches(old,p,box,wanted,next.source,old.source),"Lost verified next step or accepted a spoof");
        }
        h.assertTrue(!pair.matches(old,p,arrived,remaining,next.source,old.source),"Kept expired crossing");
        LogUtils.getLogger().info("PATCH_AHEAD available=2473 carry={} endpoint=2474 accepted=2476 stale2477=refused",carry);
        h.succeed();
    }

    @GameTest(template="joint",timeoutTicks=300)
    public static void nominalBehindConfirmedFoot(GameTestHelper h) {
        var rig=StormAssets.load().join();
        var edits=new StormEdits(rig.design().volume());
        var a=read(edits,new BlockPos(-949,-334,240));
        var id=UUID.randomUUID();
        var p=FakePlayerFactory.get(h.getLevel(),new com.mojang.authlib.GameProfile(UUID.randomUUID(),"BurstOwner"));
        // Tenth run. Local tick 2442 wanted pose 2442, but the last
        // grounded movement had already been applied on pose 2443.
        var position=new Vec3(37.16946148604404,156.4591643490076,340.9434945489274);
        var offset=h.absolutePos(new BlockPos(6,7,5)).subtract(BlockPos.containing(position));
        var origin=new BlockPos(1000,480,160).offset(offset);
        var from=p.getDimensions(p.getPose()).makeBoundingBox(position.add(Vec3.atLowerCornerOf(offset)));
        var history=new StormFloor.History(h.getLevel());
        var poses=new java.util.ArrayList<StormSupport>();
        for (int t=2442;t<=2447;t++) {
            var s=new StormSupport(id,t,2383,origin,rig.frame(StormScore.sample(t,StormScore.idle())),a);
            poses.add(s);
            history.accept(s);
        }
        var nominal=poses.get(0);
        var old=poses.get(1);
        var latest=poses.get(4);
        var arrived=poses.subList(0,5);
        h.assertTrue(StormSupport.confirmedStep(arrived,old,nominal,latest)==latest,
                "Wasted a known step on an obsolete nominal pose");
        for (int i=0;i<arrived.size();i++) {
            var missing=new java.util.ArrayList<>(arrived);
            missing.remove(i);
            h.assertTrue(StormSupport.confirmedStep(missing,old,nominal,latest)==nominal,"Guessed sample "+i);
        }
        h.assertTrue(StormSupport.confirmedStep(poses,old,nominal,poses.getLast())==nominal
                && StormSupport.confirmedStep(poses,old,nominal,old)==nominal
                && StormSupport.confirmedStep(poses,poses.get(2),nominal,latest)==nominal,
                "Extended a step or failed to reject rewind");
        var stale=new Vec3(.21570473224235087,-.011507772063168886,.005127673027288893);
        h.assertTrue(!history.matches(p,from,stale),"Replayed the original expired endpoint");
        var steps=history.transitions.iterator();
        steps.next(); // 2442 -> 2443
        var initial=steps.next().from;
        var end=history.recent.stream().toList().get(2); // 2444..2447
        var movement=history.travel(p,initial,from,end);
        h.assertTrue(movement!=null && history.matches(p,from,movement)
                && !history.matches(p,from,movement.add(0,.01,0)),"Unverified three-step rise");
        LogUtils.getLogger().info("PATCH_NOMINAL local=2442 from=2443 received=2446 carry={} old2443=refused",movement);
        h.succeed();
    }

    @GameTest(template="joint",timeoutTicks=300)
    public static void centralButNearEdge(GameTestHelper h) {
        var rig=StormAssets.load().join();
        var edits=new StormEdits(rig.design().volume());
        var site=new BlockPos(-949,-334,240);
        var a=read(edits,site);
        var id=UUID.randomUUID();
        var origin=new BlockPos(1000,480,160);
        var history=new StormFloor.History(h.getLevel());
        var at=new Vec3(42.23833471588163,168.51338623246536,362.57900591105454);
        var box=AABB.ofSize(at.add(0,.9f,0),.6f,1.8f,.6f);
        for(int tick=2468;tick<=2470;tick++) {
            var frame=rig.frame(StormScore.sample(tick,StormScore.idle()));
            var s=new StormSupport(id,tick,2388,origin,frame,a);
            history.accept(s);
            var foot=StormFloor.recentFoot(box,s,history);
            double gap=at.distanceTo(s.center());
            LogUtils.getLogger().info("PATCH_FRONT t={} distance={} foot={}",tick,gap,foot);
            h.assertTrue(site.east(4).equals(foot) && StormWorkset.frontier(s,foot)
                    && !StormWorkset.frontier(s,site.east(3)) && !StormWorkset.frontier(s,null)
                    && !StormWorkset.frontier(s,foot.above()) && !StormWorkset.frontier(s,site.east(8)),
                    "Wrong scheduling witness");
            if (tick==2469) h.assertTrue(gap<4,"Expected a central case");
        }
        h.succeed();
    }

    @GameTest(template="joint",timeoutTicks=300)
    public static void recreatedActor(GameTestHelper h) {
        var world=h.getLevel();
        var idle=StormScore.idle();
        var rig=StormAssets.load().join();
        var packet=new StormPacket(UUID.randomUUID(),world.getGameTime(),BlockPos.ZERO,1,
                StormPacket.Mode.BIND,5,idle,idle);
        var chart=new StormSupport.Source(world,world,packet,rig.rest(),new BlockPos(-949,-334,240));
        var profile=new com.mojang.authlib.GameProfile(UUID.randomUUID(),"SameNetworkId");
        var old=new net.neoforged.neoforge.common.util.FakePlayer(world,profile);
        var replacement=new net.neoforged.neoforge.common.util.FakePlayer(world,profile);
        // PlayerList.respawn gives the replacement the same network ID.
        // Neither fixture joins a world or reuses a real connection.
        replacement.setId(old.getId());
        h.assertTrue(old!=replacement && old.equals(replacement)
                && old.getUUID().equals(replacement.getUUID()),"Expected equal but distinct players");
        var legacy=new java.util.WeakHashMap<net.minecraft.server.level.ServerPlayer,Long>();
        legacy.put(old,7L);
        chart.sent.put(old,7L);
        h.assertTrue(legacy.getOrDefault(replacement,-1L)==7L
                && chart.sent.getOrDefault(replacement,-1L)==-1L,
                "Receipt leaked to a new player instance");
        chart.sent.put(replacement,9L);
        h.assertTrue(chart.sent.remove(old)==7L && chart.sent.getOrDefault(replacement,-1L)==9L,
                "Old cleanup removed the new receipt");
        var creature=net.minecraft.world.entity.EntityType.COW.create(world);
        var newBody=net.minecraft.world.entity.EntityType.COW.create(world);
        newBody.setId(creature.getId());
        java.util.Map<net.minecraft.world.entity.Entity,Boolean> feet=StormSupport.actorMap();
        feet.put(creature,true);
        h.assertTrue(creature.equals(newBody) && !feet.containsKey(newBody),"Lost actor identity");
        LogUtils.getLogger().info("PATCH_RESPAWN sameId=true sameUUID=true legacy=shared receipt=isolated foot=isolated");
        h.succeed();
    }

    @GameTest(template="joint",timeoutTicks=300)
    public static void packetsAheadOfJoin(GameTestHelper h) {
        var rig=StormAssets.load().join();
        var edits=new StormEdits(rig.design().volume());
        var site=new BlockPos(-949,-334,240);
        var a=read(edits,site);
        var b=read(edits,site.east(4).south());
        var id=UUID.randomUUID();
        var p=FakePlayerFactory.get(h.getLevel(),new com.mojang.authlib.GameProfile(UUID.randomUUID(),"LastBefore"));
        // Two real movements predicted on the old surface reached the
        // server after its offer. The second reused pose 2471.
        var body=new Vec3(43.40643101225715,170.4203702122856,366.0500353723487);
        var offset=h.absolutePos(new BlockPos(7,7,6)).subtract(BlockPos.containing(body));
        var origin=new BlockPos(1000,480,160).offset(offset);
        var move=Vec3.atLowerCornerOf(offset);
        var x=body.add(move);
        var first=new Vec3(44.07930168849202,171.44397940036902,367.1950807967315).add(move);
        var second=new Vec3(44.29486396777039,171.41030927636655,367.20020846975876).add(move);
        var end=new Vec3(44.98758025912869,172.4717517601746,368.36092189384556).add(move);
        var shape=p.getDimensions(p.getPose());
        var box=shape.makeBoundingBox(x);
        var old=new StormFloor.History(h.getLevel());
        var missing=new StormFloor.History(h.getLevel());
        var next=new StormFloor.History(h.getLevel());
        for (int t=2470;t<=2472;t++) {
            var frame=rig.frame(StormScore.sample(t,StormScore.idle()));
            var left=new StormSupport(id,t,2391,origin,frame,a);
            old.accept(left);
            if (t!=2471) missing.accept(left);
            if (t==2472) next.accept(new StormSupport(id,t,2472,origin,frame,b));
        }
        var offer=new StormFloor.Endpoint(old.source,next.source,box);
        var delta=first.subtract(x);
        h.assertTrue(old.matches(p,box,delta) && !next.matches(p,box,delta)
                && !offer.matches(old,p,box,delta,next.source,old.source),
                "Old-only packet mistaken for an arriving motion");
        var once=offer.preceding(old,p,box,first,next.source,old.source);
        h.assertTrue(once!=null && once.start().equals(shape.makeBoundingBox(first)) && once.steps()==1,
                "Lost the verified last outgoing pose");
        var twice=once.preceding(old,p,once.start(),second,next.source,old.source);
        h.assertTrue(twice!=null && twice.start().equals(shape.makeBoundingBox(second)) && twice.steps()==2,
                "Lost a single, independently verified walk on that pose");
        var last=end.subtract(second);
        h.assertTrue(twice.matches(old,p,twice.start(),last,next.source,old.source),
                "Could not finish the original handoff");
        for (var falseEnd:java.util.List.of(x,end,first.add(0,.01,0),first.add(0,-.01,0),first.add(1,0,0)))
            h.assertTrue(offer.preceding(old,p,box,falseEnd,next.source,old.source)==null,"Wrong outgoing target");
        h.assertTrue(offer.preceding(old,p,box.move(.001,0,0),first,next.source,old.source)==null
                && offer.preceding(old,p,box,first,next.source,null)==null
                && offer.preceding(missing,p,box,first,next.source,old.source)==null
                && once.preceding(old,p,box,first,next.source,old.source)==null
                && once.preceding(old,p,once.start(),first,next.source,old.source)==null
                && twice.preceding(old,p,twice.start(),first,next.source,old.source)==null
                && !twice.matches(old,p,box,last,next.source,old.source)
                && !twice.matches(old,p,twice.start(),last.add(0,.01,0),next.source,old.source),
                "Reused offer, moved a starting point or inferred a missing pose");
        p.getAbilities().flying=true;
        h.assertTrue(offer.preceding(old,p,box,first,next.source,old.source)==null,"Allowed flight");
        p.getAbilities().flying=false;
        var headroom=BlockPos.containing(first.add(0,1.7,0));
        var level=h.getLevel();
        var air=level.getBlockState(headroom);
        h.assertTrue(air.isAir(),"Expected unobstructed test space");
        try {
            level.setBlock(headroom,net.minecraft.world.level.block.Blocks.BARRIER.defaultBlockState(),2);
            h.assertTrue(level.noCollision(p,box) && !level.noCollision(p,once.start())
                    && offer.preceding(old,p,box,first,next.source,old.source)==null,
                    "Crossed a real ceiling before transfer");
        } finally {
            level.setBlock(headroom,air,2);
        }
        var replacement=new StormSupport(id,2472,2473,origin,next.source.frame(),b);
        h.assertTrue(offer.preceding(old,p,box,first,replacement,old.source)==null,
                "Reused after a material edit");
        h.assertTrue(edits.dig(-945,-334,241).changed(),"Missing floor at the crossing");
        var hole=new StormSupport(id,2472,2472,origin,next.source.frame(),read(edits,b.site));
        h.assertTrue(offer.preceding(old,p,box,first,hole,old.source)==null
                && new StormFloor.Endpoint(old.source,hole,box)
                    .preceding(old,p,box,first,hole,old.source)==null,
                "Reused a proof after an overlapping cell changed");
        for (int t=2473;t<=2475;t++) {
            var frame=rig.frame(StormScore.sample(t,StormScore.idle()));
            old.accept(new StormSupport(id,t,2391,origin,frame,a));
            next.accept(new StormSupport(id,t,2472,origin,frame,b));
            h.assertTrue((offer.preceding(old,p,box,first,next.source,old.source)!=null)==(t<=2473),
                    "First leg expiry "+t);
            h.assertTrue(twice.matches(old,p,twice.start(),last,next.source,old.source)==(t<=2474),
                    "Original endpoint expiry "+t);
        }
        LogUtils.getLogger().info("PATCH_BEFORE from=2470 old=2471 repeat=2471 end=2472 last=2474 stale2475=refused ceiling=refused hole=refused");
        h.succeed();
    }

    @GameTest(template="joint",timeoutTicks=300)
    public static void latePositionBetweenCentres(GameTestHelper h) {
        var rig=StormAssets.load().join();
        var edits=new StormEdits(rig.design().volume());
        var a=read(edits,new BlockPos(-949,-334,240));
        var b=read(edits,new BlockPos(-945,-334,241));
        var id=UUID.randomUUID();
        var origin=new BlockPos(1000,480,160);
        // The eighth walk. A -> B was proven on both ends. A four-tick frame
        // burst then put the last position just 0.167 closer to A, for one tick.
        var first=new Vec3(44.23173305147444,172.61572587077453,367.57580264527695);
        var delayed=new Vec3(46.858828104313844,175.9673020003023,371.164660643159);
        var updated=new Vec3(49.87052797962151,181.127077607507,376.1223366908245);
        for (int t:new int[]{2473,2480,2481,2485}) {
            var frame=rig.frame(StormScore.sample(t,StormScore.idle()));
            var left=new StormSupport(id,t,2404,origin,frame,a);
            var right=new StormSupport(id,t,2473,origin,frame,b);
            var p=t==2473?first:t==2480?delayed:updated;
            double da=left.center().distanceTo(p),db=right.center().distanceTo(p);
            boolean hold=StormWorkset.retain(right,left,p);
            LogUtils.getLogger().info("PATCH_TIE t={} da={} db={} retainB={}",t,da,db,hold);
            if (t==2480) {
                h.assertTrue(da<db && db-da<.17 && hold,"Unstable near-tie");
                var mismatch=new StormSupport(id,t,2473,origin,frame,b,1,StormPacket.Mode.LIVE);
                var moved=new StormSupport(id,t,2473,origin.east(),frame,b);
                h.assertTrue(!StormWorkset.retain(mismatch,left,p) && !StormWorkset.retain(moved,left,p)
                        && !StormWorkset.retain(right,null,p) && !StormWorkset.retain(null,left,p),
                        "Held a stale or absent candidate");
                h.assertTrue(edits.dig(-945,-334,241).changed(),"Missing test material");
                var cut=new StormSupport(id,t,2480,origin,frame,read(edits,b.site));
                h.assertTrue(!StormWorkset.retain(cut,left,p),"Ignored material mismatch");
            } else if (t==2485) {
                h.assertTrue(db>=12 && Math.abs(da-db)<.5 && !hold,"Outside retained near region");
            } else {
                h.assertTrue(db+2<da && !StormWorkset.retain(left,right,p),"Blocked genuine switch");
            }
        }
        h.succeed();
    }

    @GameTest(template="joint",timeoutTicks=300)
    public static void continueAfterLateBurst(GameTestHelper h) {
        var rig=StormAssets.load().join();
        var material=read(new StormEdits(rig.design().volume()),new BlockPos(-945,-334,241));
        var id=UUID.randomUUID();
        var p=FakePlayerFactory.get(h.getLevel(),new com.mojang.authlib.GameProfile(UUID.randomUUID(),"LateRider"));
        var start=new Vec3(46.858828104313844,175.9673020003023,371.164660643159);
        var shift=h.absolutePos(new BlockPos(6,6,5)).subtract(BlockPos.containing(start));
        var origin=new BlockPos(1000,480,160).offset(shift);
        var box=AABB.ofSize(start.add(Vec3.atLowerCornerOf(shift)).add(0,.9f,0),.6f,1.8f,.6f);
        var delta=new Vec3(2.58057528454799,5.239569664611537,4.947420701610952);
        var streamed=new StormFloor.History(h.getLevel());
        var rejected=new StormFloor.History(h.getLevel());
        for (int t=2473;t<=2480;t++) {
            var source=new StormSupport(id,t,2473,origin,rig.frame(StormScore.sample(t,StormScore.idle())),material);
            streamed.accept(source);
            if (t!=2477) rejected.accept(source);
        }
        h.assertTrue(streamed.matches(p,box,delta),"Lost four verified steps on B");
        h.assertTrue(!rejected.matches(p,box,delta),"Accepted a missing intermediate pose");
        for (var offset:java.util.List.of(new Vec3(.7,0,0),new Vec3(0,.01,0),new Vec3(0,-.01,0)))
            h.assertTrue(!streamed.matches(p,box,delta.add(offset)),"Accepted an incorrect target");
        LogUtils.getLogger().info("PATCH_BURST start=2475 end=2479 arrive=2480 steps=4 lost2477=refused");
        h.succeed();
    }

    @GameTest(template="joint",timeoutTicks=300)
    public static void stopOnRisingNeighbour(GameTestHelper h) {
        hold(h,true);
        hold(h,false);
        h.succeed();
    }

    private static void hold(GameTestHelper h,boolean underRoof) {
        var rig=StormAssets.load().join();
        var edits=new StormEdits(rig.design().volume());
        var id=UUID.randomUUID();
        var p=FakePlayerFactory.getMinecraft(h.getLevel());
        var a=read(edits,new BlockPos(-945,-334,239));
        var foot=new BlockPos(-942,-334,236); // beyond -949 + 6
        var first=rig.frame(StormScore.sample(2487,StormScore.idle()));
        var sample=new StormSupport(id,2487,1,BlockPos.ZERO,first,a);
        var start=sample.corner(foot,2).lerp(sample.corner(foot,7),.5);
        // The joint fixture has a real barrier ceiling at local height 22.
        // Keep both hulls in the same loaded columns, moving just the start Y.
        var origin=h.absolutePos(new BlockPos(6,underRoof?16:2,3)).subtract(BlockPos.containing(start));
        var before=grid(new StormSupport(id,2487,1,origin,first,a));
        var box=AABB.ofSize(start.add(Vec3.atLowerCornerOf(origin)).add(0,.9f,0),.6f,1.8f,.6f);
        var surface=new SurfaceMotion(before);
        var floor=surface.support(box,.25,.25);
        h.assertTrue(floor!=null && floor.cell().equals(foot),"Missing outer start");
        box=box.move(0,floor.point().y-box.minY,0);
        var material=surface.supportAtCentre(box,.18,.025);
        h.assertTrue(material!=null,"Missing underfoot centre");
        double y=box.minY,worst=0;
        for (int t=2488;t<=2495;t++) {
            var next=new StormSupport(id,t,1,origin,rig.frame(StormScore.sample(t,StormScore.idle())),a);
            var after=new ContactGrid<>(before.cells,new StormChart(next,before.cells));
            var step=new StormPassage(before,after).move(p,box);
            if (underRoof && t==2490) {
                var shift=after.map.project(material.local()).subtract(before.map.project(material.local()));
                var end=box.move(shift);
                var ceiling=BlockPos.containing(end.getCenter().x,end.maxY-1e-5,end.getCenter().z);
                h.assertTrue(step==null && h.getLevel().isPositionEntityTicking(ceiling)
                        && h.getLevel().getBlockState(ceiling).is(net.minecraft.world.level.block.Blocks.BARRIER)
                        && h.getLevel().noCollision(p,box) && !h.getLevel().noCollision(p,end),
                        "Did not veto the actual ceiling");
                LogUtils.getLogger().info("PATCH_STOP_VETO t={} ceiling=barrier startClear=true endClear=false",t);
                return;
            }
            h.assertTrue(step!=null && step.y>0,"Lost rising contact at "+t);
            box=box.move(step);
            var target=new SurfaceMotion(after);
            var hit=target.support(box,1e-5,1e-5);
            var center=target.supportAtCentre(box,.18,.025);
            h.assertTrue(hit!=null && hit.cell().equals(foot) && center!=null
                    && !target.intersects(box.deflate(1e-5)),"Displaced after stopping at "+t);
            worst=Math.max(worst,material.local().distanceTo(center.local()));
            before=after;
        }
        LogUtils.getLogger().info("PATCH_STOP cell={} steps=8 rise={} drift={}",foot,box.minY-y,worst);
        h.assertTrue(box.minY-y>10 && worst<.001,"Left the material underfoot");
    }

    @GameTest(template="joint",timeoutTicks=300)
    public static void risingFootIsOnlyAHint(GameTestHelper h) {
        var rig=StormAssets.load().join();
        var edits=new StormEdits(rig.design().volume());
        var site=new BlockPos(-949,-334,240);
        var source=read(edits,site);
        var id=UUID.randomUUID();
        var origin=new BlockPos(1000,480,160);
        var history=new StormFloor.History(h.getLevel());
        // Real 1:1 arm, delayed client foot observed by the server at t=2501.
        var feet=new Vec3(67.09348071903143,214.32315702310606,396.57443661575576);
        var box=AABB.ofSize(feet.add(0,.9f,0),.6f,1.8f,.6f);
        for (int t=2498;t<=2501;t++)
            history.accept(new StormSupport(id,t,2391,origin,rig.frame(StormScore.sample(t,StormScore.idle())),source));
        var current=history.source;
        var local=feet.subtract(Vec3.atLowerCornerOf(origin));
        var ray=io.github.resetsai.witherstorm.flex.motion.StormSpatial.ray(current.frame(),
                new org.joml.Vector3d(local.x,local.y+.8,local.z),new org.joml.Vector3d(local.x,local.y-8,local.z));
        var hint=StormFloor.recentFoot(box,current,history);
        LogUtils.getLogger().info("PATCH_HINT seen=2501 emitted=2498 hint={} ray={} hit={}",
                hint,ray.status(),ray.hit());
        h.assertTrue(ray.hit()==null || ray.hit().inside() || ray.hit().point().y()>local.y+1e-5
                || ray.hit().normal().y()<=0,"New discovery already possible");
        h.assertTrue(new BlockPos(-943,-334,236).equals(hint),"No historical support");
        h.assertTrue(StormFloor.recentFoot(box.move(0,.01,0),current,history)==null
                && StormFloor.recentFoot(box.move(0,-.01,0),current,history)==null,"Unproved contact");
        h.assertTrue(edits.dig(hint.getX(),hint.getY(),hint.getZ()).changed(),"Bad test cell");
        for (var stale:java.util.List.of(
                new StormSupport(id,2502,2391,origin,rig.frame(StormScore.sample(2502,StormScore.idle())),source),
                new StormSupport(id,2501,2392,origin,current.frame(),source),
                new StormSupport(id,2501,2391,origin,current.frame(),read(edits,site)),
                new StormSupport(UUID.randomUUID(),2501,2391,origin,current.frame(),source),
                new StormSupport(id,2501,2391,origin,current.frame(),source,0,StormPacket.Mode.BIND)))
            h.assertTrue(StormFloor.recentFoot(box,stale,history)==null,"Stale support rediscovered");
        h.succeed();
    }

    @GameTest(template="joint",timeoutTicks=300)
    public static void twoAcceptedSources(GameTestHelper h) {
        var rig=StormAssets.load().join();
        var edits=new StormEdits(rig.design().volume());
        var player=FakePlayerFactory.getMinecraft(h.getLevel());
        var arm=new BlockPos(-949,-334,245);
        var other=arm.east(4);
        var foot=arm.east(3);
        var a=read(edits,arm);
        var b=read(edits,other);
        var start=rig.frame(StormScore.sample(2443,StormScore.idle()));
        var stop=rig.frame(StormScore.sample(2444,StormScore.idle()));
        var id=UUID.randomUUID();
        var preview=new StormSupport(id,2443,7,BlockPos.ZERO,start,a);
        var center=preview.corner(foot,2).lerp(preview.corner(foot,7),.5);
        var origin=h.absolutePos(new BlockPos(10,8,10)).subtract(BlockPos.containing(center));
        var first=grid(new StormSupport(id,2443,7,origin,start,a));
        var old=new StormSupport(id,2444,7,origin,stop,a);
        var incoming=new StormSupport(id,2444,9,origin,stop,b);
        // The production passage refuses distinct material objects even if
        // identical. Share only the verified old grid, not the arriving one.
        var last=new ContactGrid<>(first.cells,new StormChart(old,first.cells));
        h.assertTrue(!new StormPassage(first,grid(incoming)).safe(),"Inferred a mixed-grid motion");
        h.assertTrue(StormJoin.paired(old,incoming),"Shared source refused");
        var box=AABB.ofSize(center.add(Vec3.atLowerCornerOf(origin)).add(0,.9f,0),.6f,1.8f,.6f);
        var hit=new SurfaceMotion(first).support(box,.25,.25);
        h.assertTrue(hit!=null && hit.cell().equals(foot),"Foot outside supported material");
        box=box.move(0,hit.point().y-box.minY,0);
        var delta=new StormPassage(first,last).move(player,box);
        var raw=SurfaceMotion.carry(first,last,box);
        LogUtils.getLogger().info("PATCH_DIRECT raw={} delta={} cell={} sweep={} ready={} tick={} terrain={} end={}",
                raw,delta,hit.cell(),SweepGuard.hits(first,last,box.deflate(1e-5),raw,12),
                h.getLevel().hasChunkAt(BlockPos.containing(box.getCenter())),
                h.getLevel().isPositionEntityTicking(BlockPos.containing(box.getCenter())),
                h.getLevel().noCollision(player,box.move(raw)),new SurfaceMotion(last).support(box.move(raw),1e-5,1e-5));
        h.assertTrue(delta!=null && delta.length()>.02,"Missing motion");
        var end=box.move(delta);
        var landing=new StormJoin.Landing();
        h.assertTrue(landing.test(old,last,incoming,end),"Lost verified endpoint");
        h.assertTrue(!landing.test(old,last,incoming,end.move(0,.01,0)),"Air carry");
        h.assertTrue(!landing.test(old,last,incoming,end.move(0,-.01,0)),"Through floor");
        var prior=new StormSupport(id,2443,7,origin,start,a);
        var older=new StormSupport(id,2442,7,origin,
                rig.frame(StormScore.sample(2442,StormScore.idle())),a);
        var waiting=new StormJoin.Pending(java.util.List.of(prior,old),incoming);
        h.assertTrue(waiting.available(older,incoming) && waiting.available(prior,incoming),
                "Lost confirmed contiguous sequence");
        h.assertTrue(!new StormJoin.Pending(java.util.List.of(old),incoming).available(older,incoming),
                "Accepted missing preceding endpoint");
        h.assertTrue(!waiting.available(prior,old) && !waiting.available(old,incoming),
                "Replayed same endpoint twice");
        var remote=read(edits,arm.east(7));
        h.assertTrue(!StormJoin.paired(old,new StormSupport(id,2444,9,origin,stop,remote)),
                "Accepted an overlong switch");
        h.assertTrue(!landing.test(old,null,incoming,end),"Missing endpoints");
        h.assertTrue(!StormJoin.paired(old,old),"Switched to self");
        h.assertTrue(edits.dig(foot.getX(),foot.getY(),foot.getZ()).changed(),"Missing source");
        var wound=read(edits,other);
        for (var changed:java.util.List.of(
                new StormSupport(id,2444,9,origin,stop,wound),
                new StormSupport(UUID.randomUUID(),2444,9,origin,stop,b),
                new StormSupport(id,2443,9,origin,stop,b),
                new StormSupport(id,2444,9,origin,stop,b,7,StormPacket.Mode.LIVE),
                new StormSupport(id,2444,9,origin.east(),stop,b),
                new StormSupport(id,2444,9,origin,start,b),
                new StormSupport(id,2444,9,origin,stop,b,0,StormPacket.Mode.DEMO)))
            h.assertTrue(!StormJoin.paired(old,changed) && !landing.test(old,last,changed,end),
                    "Accepted a different pose or material");
        LogUtils.getLogger().info("PATCH_HANDOFF samePose=2444 contact={} delta={} stale=blocked",foot,delta);
        h.succeed();
    }
}
