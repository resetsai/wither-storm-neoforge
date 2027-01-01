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
                new Vec3(17.521268286313045,123.71676866566152,344.54122713750950),
                new Vec3(-0.40106462382527040,-0.90761017518123310,0.98404344396647050));
        crossing(h,2474,2390,a,a.east(4),
                new Vec3(21.194779881078490,124.79936381184466,364.79937073487844),
                new Vec3(0.41644999670752370,1.2140218035020070,1.8787843412400207));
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
        var start=new Vec3(21.194779881078490,124.79936381184466,364.79937073487844);
        var wanted=new Vec3(0.41644999670752370,1.2140218035020070,1.8787843412400207);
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
        var position=new Vec3(22.252413657067080,124.91288958871499,349.78094065607400);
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
        var stale=new Vec3(-0.22735202575614720,-0.57818079114917960,0.42618534540548580);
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
    public static void followAcceptedHandoff(GameTestHelper h) {
        // Trial 13. Two old-chart packets, the common endpoint, then
        // two more walk inputs before the next server-level sample.
        var rig=StormAssets.load().join();
        var edits=new StormEdits(rig.design().volume());
        var site=new BlockPos(-949,-334,240);
        var initial=site.south(2);
        var overlap=site.east(4);
        var left=read(edits,site);
        var right=read(edits,overlap);
        var id=UUID.randomUUID();
        var p=FakePlayerFactory.get(h.getLevel(),new com.mojang.authlib.GameProfile(UUID.randomUUID(),"LeaseStep"));
        var start=new Vec3(23.050710000188870,122.191952636646260,363.078432861066860);
        var shift=h.absolutePos(new BlockPos(6,5,4)).subtract(BlockPos.containing(start));
        var offset=Vec3.atLowerCornerOf(shift);
        var origin=new BlockPos(1000,480,160).offset(shift);
        var first=new Vec3(23.151773471517394,122.529601979513980,363.921588219466600).add(offset);
        var second=new Vec3(23.301773471517393,122.540131849827970,363.951588219466600).add(offset);
        var delta=new Vec3(0.11755443070637739,0.37809989148296097,0.85761629337531530);
        var end=second.add(delta);
        var finalPosition=new Vec3(23.419327902223770,122.918231741310930,364.809204512841900).add(offset);
        var history=new StormFloor.History(h.getLevel());
        var size=p.getDimensions(p.getPose());
        var visitor=size.makeBoundingBox(start.add(offset));
        for (int t=2465;t<=2468;t++) {
            var chart=rig.frame(StormScore.sample(t,StormScore.idle()));
            history.accept(new StormSupport(id,t,2388,origin,chart,left));
        }
        var next=new StormSupport(id,2468,2468,origin,history.source.frame(),right);
        var a=new StormFloor.Endpoint(history.source,next,visitor);
        var b=a.preceding(history,p,visitor,first,next,history.source);
        h.assertTrue(b!=null,"Old step not verified");
        var later=rig.frame(StormScore.sample(2469,StormScore.idle()));
        history.accept(new StormSupport(id,2469,2388,origin,later,left));
        var sent=new StormSupport(id,2469,2468,origin,later,right);
        var c=b.preceding(history,p,size.makeBoundingBox(first),second,sent,history.source);
        h.assertTrue(c!=null && c.matches(history,p,size.makeBoundingBox(second),delta,sent,history.source),
                "No accepted joint packet");
        var receipt=new StormFloor.Arrival(c,sent,end);
        p.setPos(finalPosition);
        h.assertTrue(receipt.confirmed(p,history,sent,history.source),"Did not retain the actual walking endpoint");
        p.setPos(finalPosition.add(0,.001,0));
        h.assertTrue(!receipt.confirmed(p,history,sent,history.source),"Accepted a forged foot");
        p.setPos(finalPosition);
        h.assertTrue(!receipt.confirmed(p,history,next,history.source)
                && !receipt.confirmed(p,history,sent,null),"Used a superseded or missing source");
        p.getAbilities().flying=true;
        h.assertTrue(!receipt.confirmed(p,history,sent,history.source),"Accepted in flight");
        p.getAbilities().flying=false;
        var idle=StormScore.idle();
        var clock=new StormPacket(id,2470,origin,1,StormPacket.Mode.LIVE,0,idle,idle);
        var frame=rig.frame(StormScore.sample(2470,idle));
        var ticket=new StormLandingLease.Watch(initial,0);
        var columns=StormLandingLease.columns(initial);
        var moved=ticket.next(clock,frame,p.position(),2,columns,2327,receipt);
        h.assertTrue(moved.anchor().equals(overlap) && columns.size()==4
                && columns.containsAll(StormLandingLease.columns(overlap)),"Added a column or lost the transfer");
        var late=new StormPacket(id,2471,origin,1,StormPacket.Mode.LIVE,0,idle,idle);
        h.assertTrue(ticket.next(late,frame,p.position(),2,columns,2327,receipt)==ticket
                && ticket.next(clock,frame,p.position(),2,columns,2469,receipt)==ticket
                && ticket.next(clock,frame,p.position(),2,columns,2327,null)==ticket
                && ticket.next(clock,frame,p.position(),3,columns,2327,receipt)==ticket
                && ticket.next(clock,frame,p.position(),2,java.util.Set.of(),2327,receipt)==ticket
                && ticket.next(clock,frame,p.position().add(24,0,0),2,columns,2327,receipt)==ticket,
                "Late, re-entered, absent, foreign, unapproved or too far");
        var revoked=new StormLandingLease.Watch(initial,1);
        h.assertTrue(revoked.next(clock,frame,p.position(),2,columns,2327,receipt)==revoked,"Reused a former epoch");
        // Reverse direction towards the centre already in use.
        var byOld=history.source.center();
        h.assertTrue(ticket.next(clock,frame,byOld,2,columns,2327,receipt)==ticket,"Moved away from a returning visitor");
        var opposite=new StormFloor.Arrival(new StormFloor.Endpoint(next,a.old(),visitor),history.source,end);
        var returned=moved.next(clock,frame,byOld,2,columns,2327,opposite);
        h.assertTrue(returned.anchor().equals(site)
                && moved.next(clock,frame,sent.center(),2,columns,2327,opposite)==moved,
                "Reversal failed or recentered away from the visitor");
        var otherEpoch=new StormPacket(id,2470,origin,1,StormPacket.Mode.LIVE,1,idle,idle);
        var bind=new StormPacket(id,2470,origin,1,StormPacket.Mode.BIND,0,idle,idle);
        h.assertTrue(moved.valid(2470,2471,initial,clock,frame,p.position(),2)
                && !moved.valid(2470,2470,initial,clock,frame,p.position(),2)
                && !moved.valid(2470,2471,initial,otherEpoch,frame,p.position(),2)
                && !moved.valid(2470,2471,initial,bind,rig.rest(),p.position(),2)
                && !moved.valid(2470,2471,initial,clock,frame,p.position().add(0,32,0),2),
                "Visit outlived its authorised duration, pose or live range");
        // Actual 1:1 attachment in the authored SVOL, member in group 2,
        // neighbouring parent in group 0. Continuous arm-root junctions now stay
        // physically joined and paired; only split side-jaw hinges are rejected.
        var member=new BlockPos(-438,-181,122);
        var parent=member.above();
        var arm=new StormSupport(id,2468,2388,origin,next.frame(),read(edits,member));
        var shell=new StormSupport(id,2468,2468,origin,next.frame(),read(edits,parent));
        var rootMat=StormFloor.material(arm);
        var rootChart=rootMat==null?null:new StormChart(arm,rootMat);
        h.assertTrue(arm.group(member)==2 && arm.group(parent)==0 && StormJoin.paired(arm,shell)
                && rootMat!=null && rootChart.positive(rootMat,rootChart),
                "Rejected a continuous cross-owner seam at the arm root");
        // Re-entering on the same tick cannot consume a previous receipt.
        h.assertTrue(ticket.next(clock,frame,p.position(),2,columns,2468,receipt)==ticket,
                "Replayed previous session after re-entry on the same tick");
        // Receipt qualification is not inferred from a rejected packet.
        p.setPos(end.add(1,0,0));
        h.assertTrue(!receipt.confirmed(p,history,sent,history.source),"Retained an unrelated endpoint");
        p.setPos(end);
        h.assertTrue(receipt.confirmed(p,history,sent,history.source),"Did not retain the original endpoint");
        p.setPos(finalPosition);
        var release=new StormPacket(id,2494,origin,1,StormPacket.Mode.LIVE,0,idle,idle);
        var high=rig.frame(StormScore.sample(2494,idle));
        var stopped=new Vec3(55.702132376038250,147.77767820664957,387.00840977475220).add(offset);
        double fixed=Math.sqrt(StormLandingLease.distanceSq(stopped,initial,2,release,high));
        double advanced=Math.sqrt(StormLandingLease.distanceSq(stopped,moved.anchor(),2,release,high));
        h.assertTrue(fixed>24 && advanced<24 && ticket.next(release,high,stopped,2,columns,2327,receipt)==ticket,
                "Reused an expired handoff or missed the real radius exit");
        LogUtils.getLogger().info("PATCH_LEASE accepted=2470 fixed={} handed={} columns={} ageLimit=true",fixed,advanced,columns.size());
        h.succeed();
    }

    @GameTest(template="joint",timeoutTicks=300)
    public static void repeatOnTransferFrame(GameTestHelper h) {
        // Trial 14. A successful landing followed by a second packet at
        // exactly 2478, before the first new-chart transition exists.
        var rig=StormAssets.load().join();
        var edits=new StormEdits(rig.design().volume());
        var site=new BlockPos(-949,-334,240);
        var first=read(edits,site);
        var second=read(edits,site.east(5));
        var p=FakePlayerFactory.get(h.getLevel(),new com.mojang.authlib.GameProfile(UUID.randomUUID(),"SeamWalk"));
        var from=new Vec3(22.910348469826545,126.74875733828578,367.83899795198660);
        var shift=h.absolutePos(new BlockPos(7,6,6)).subtract(BlockPos.containing(from));
        var origin=new BlockPos(1000,480,160).offset(shift);
        var start=from.add(Vec3.atLowerCornerOf(shift));
        var move=new Vec3(0.81636373904682460,2.2622401076021106,2.9400282256567040);
        var end=start.add(move);
        var stride=new Vec3(-0.45000000000000000,-0.03661550694243942,0.14999999999999994);
        var box=p.getDimensions(p.getPose()).makeBoundingBox(start);
        var arrived=p.getDimensions(p.getPose()).makeBoundingBox(end);
        var id=UUID.randomUUID();
        var a=new StormFloor.History(h.getLevel());
        var b=new StormFloor.History(h.getLevel());
        for (int tick=2475;tick<=2478;tick++) {
            var frame=rig.frame(StormScore.sample(tick,StormScore.idle()));
            a.accept(new StormSupport(id,tick,2387,origin,frame,first));
            if (tick==2478) b.accept(new StormSupport(id,tick,2478,origin,frame,second));
        }
        var landing=new StormFloor.Endpoint(a.source,b.source,box);
        h.assertTrue(landing.matches(a,p,box,move,b.source,a.source),"Missing physical joint");
        var proof=new StormFloor.Arrival(landing,b.source,end);
        h.assertTrue(a.overlap.test(a.source,a.grid,b.source,arrived.move(stride)),
                "Not on the same real cell in both charts");
        h.assertTrue(!b.matches(p,arrived,stride) && FlexBodies.crossed(p,arrived,stride,b.grid,b.recent,b.rides,2478),
                "The unauthenticated first-pose rejection was not reproduced");
        h.assertTrue(proof.repeat(p,arrived,stride,b,a,a.source),"Rejected verified first-pose follow-up");
        for (var delta:java.util.List.of(stride.add(0,.001,0),stride.add(0,-.001,0),
                new Vec3(0,-.01,0),new Vec3(.501,0,0),new Vec3(0,.5,0)))
            h.assertTrue(!proof.repeat(p,arrived,delta,b,a,a.source),"Permitted a non-walk movement "+delta);
        h.assertTrue(!proof.repeat(p,arrived.move(.001,0,0),stride,b,a,a.source)
                && !proof.repeat(p,arrived,stride,b,a,null)
                && !proof.repeat(p,arrived,stride,b,null,a.source)
                && !proof.repeat(p,arrived,stride,a,b,b.source),"Lost endpoint or forged start");
        p.getAbilities().flying=true;
        h.assertTrue(!proof.repeat(p,arrived,stride,b,a,a.source),"Flight used a support step");
        p.getAbilities().flying=false;
        var later=rig.frame(StormScore.sample(2479,StormScore.idle()));
        b.accept(new StormSupport(id,2479,2478,origin,later,second));
        h.assertTrue(!proof.repeat(p,arrived,stride,b,a,a.source),"Reused after the first pose");
        LogUtils.getLogger().info("PATCH_RESTEP t=2478 rawReject=true both=true accepted=true stride={}",stride);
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
        var at=new Vec3(24.371875139727923,122.89082715701937,366.91302024694560);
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
        var body=new Vec3(24.851380855689590,123.713105446449350,370.140094041339200);
        var offset=h.absolutePos(new BlockPos(7,7,6)).subtract(BlockPos.containing(body));
        var origin=new BlockPos(1000,480,160).offset(offset);
        var move=Vec3.atLowerCornerOf(offset);
        var x=body.add(move);
        var first=new Vec3(25.025824090980525,124.214746677862000,371.038224915834300).add(move);
        var second=new Vec3(25.145824090980526,124.223751839605880,371.038224915834300).add(move);
        var end=new Vec3(25.337812463562600,124.766791752679810,371.949724026707500).add(move);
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
        var first=new Vec3(25.763710774247556,124.83859068695693,372.59719045774550);
        var delayed=new Vec3(25.634352877895150,130.02178526504450,378.51515644137150);
        var updated=new Vec3(32.104532744776390,125.76839633294071,377.38888815119714);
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
        var start=new Vec3(26.248592351029630,126.67514363854339,374.50980078424107);
        var shift=h.absolutePos(new BlockPos(6,6,5)).subtract(BlockPos.containing(start));
        var origin=new BlockPos(1000,480,160).offset(shift);
        var box=AABB.ofSize(start.add(Vec3.atLowerCornerOf(shift)).add(0,.9f,0),.6f,1.8f,.6f);
        var delta=new Vec3(1.1672947973268820,3.1001107380522230,3.9153034107578150);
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
        var origin=h.absolutePos(new BlockPos(6,underRoof?18:2,3)).subtract(BlockPos.containing(start));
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
        var feet=new Vec3(39.850646919198400,153.23863639695708,393.92410788092195);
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

    @GameTest(template="joint",timeoutTicks=300)
    public static void sameSurfaceDifferentCadence(GameTestHelper h) {
        // Trial 15. When the next available tick has latest=2489,
        // 2486 is the oldest valid goal. Replay the same anchored foot.
        var rig=StormAssets.load().join();
        var cells=read(new StormEdits(rig.design().volume()),new BlockPos(-945,-334,240));
        var id=UUID.randomUUID();
        var p=FakePlayerFactory.get(h.getLevel(),new com.mojang.authlib.GameProfile(UUID.randomUUID(),"StepCadence"));
        var start=new Vec3(39.122740698568830,150.12231514383006,395.86468833341576);
        var shift=h.absolutePos(new BlockPos(4,6,4)).subtract(BlockPos.containing(start));
        var origin=new BlockPos(1000,480,160).offset(shift);
        var body=p.getDimensions(p.getPose()).makeBoundingBox(start.add(Vec3.atLowerCornerOf(shift)));
        var history=new StormFloor.History(h.getLevel());
        var pose=new StormSupport[9];
        var charts=new ContactGrid<?>[9];
        for (int i=0;i<pose.length;i++) {
            var frame=rig.frame(StormScore.sample(2496+i,StormScore.idle()));
            pose[i]=new StormSupport(id,2496+i,2474,origin,frame,cells);
            history.accept(pose[i]);
            charts[i]=history.grid;
        }
        var contact=new SurfaceMotion(charts[0]).support(body,1.e-5,1.e-5);
        h.assertTrue(contact!=null && contact.cell().equals(new BlockPos(-942,-334,240))
                && pose[0].realState(contact.cell()).is(net.minecraft.world.level.block.Blocks.OBSIDIAN),
                "Trial 15 foot must rest on the actual obsidian");
        var poses=java.util.Arrays.asList(pose);
        h.assertTrue(StormSupport.chain(poses,pose[0],pose[8],s->{}),"Missing accepted frame");
        var partial=new java.util.ArrayList<>(poses);
        partial.remove(2);
        h.assertTrue(!StormSupport.chain(partial,pose[0],pose[8],s->{}),"Invented a dropped frame");
        var sum=Vec3.ZERO;
        double four=0,five=0;
        for (int i=1;i<pose.length;i++) {
            var step=history.travel(p,charts[i-1],body.move(sum),charts[i]);
            h.assertTrue(step!=null,"No adjacent support at "+(2481+i));
            sum=sum.add(step);
            var batch=history.travel(p,charts[0],body,charts[i]);
            if (i<=4) h.assertTrue(batch!=null && batch.distanceToSqr(sum)<1.e-10,"Ordinary carry lost");
            else h.assertTrue(sum.length()>10 && batch==null,"Accepted an overlong carry");
            if (i==4) four=sum.length();
            if (i==5) five=sum.length();
        }
        h.assertTrue(StormSupport.latestReachable(poses,pose[0],pose[5],pose[8])==null,
                "Used stale pose or extended real distance");
        LogUtils.getLogger().info("PATCH_CADENCE from=2481 first=2486 latest=2489 single=8 four={} five={} eight={}",
                four,five,sum.length());
        h.succeed();
    }

    @GameTest(template="joint",timeoutTicks=300)
    public static void movementAfterTransfer(GameTestHelper h) {
        // Trial 16. Both packets following the preceding short walk
        // reached the server before it refreshed the observation ticket.
        var rig=StormAssets.load().join();
        var edits=new StormEdits(rig.design().volume());
        var leftSite=new BlockPos(-949,-334,240);
        var anchor=leftSite.south(2);
        var left=read(edits,leftSite);
        var right=read(edits,leftSite.east(5));
        var id=UUID.randomUUID();
        var p=FakePlayerFactory.get(h.getLevel(),new com.mojang.authlib.GameProfile(UUID.randomUUID(),"StepAfter"));
        var before=new Vec3(28.012592043539655,128.25798711234347,375.66582021347200);
        var shift=h.absolutePos(new BlockPos(5,6,6)).subtract(BlockPos.containing(before));
        var offset=Vec3.atLowerCornerOf(shift);
        var origin=new BlockPos(1000,480,160).offset(shift);
        var start=before.add(offset);
        var delta=new Vec3(0.29908446887631970,0.79455347275694520,0.98214127070690440);
        var joint=start.add(delta);
        var actual=new Vec3(28.629532732597777,129.88916715777680,377.64062026449430).add(offset);
        var a=new StormFloor.History(h.getLevel());
        var b=new StormFloor.History(h.getLevel());
        var idle=StormScore.idle();
        var box=p.getDimensions(p.getPose());
        var base=box.makeBoundingBox(start);
        StormFloor.Endpoint offer=null;
        for (int tick=2477;tick<=2480;tick++) {
            var frame=rig.frame(StormScore.sample(tick,idle));
            a.accept(new StormSupport(id,tick,2405,origin,frame,left));
            if (tick>=2478) b.accept(new StormSupport(id,tick,2478,origin,frame,right));
            if (tick==2478) offer=new StormFloor.Endpoint(a.source,b.source,base);
        }
        h.assertTrue(offer!=null && offer.matches(a,p,base,delta,b.source,a.source),"No actual handoff");
        var transfer=new StormFloor.Arrival(offer,b.source,joint);
        p.setPos(joint);
        h.assertTrue(transfer.confirmed(p,a,b.source,a.source),"Lost the exact endpoint");
        var carried=actual.subtract(joint);
        p.setPos(actual);
        h.assertTrue(b.matches(p,box.makeBoundingBox(joint),carried),"Post-transfer step was not live");
        h.assertTrue(!transfer.confirmed(p,a,b.source,a.source),"New pose treated as old endpoint");
        var observed=transfer.observe(p,b,box.makeBoundingBox(joint),actual);
        h.assertTrue(observed!=null && observed.confirmed(p,a,b.source,a.source,b),"Lost verified adjacent movement");
        h.assertTrue(transfer.observe(p,b,box.makeBoundingBox(joint.add(.001,0,0)),actual)==null
                && observed.observe(p,b,box.makeBoundingBox(actual),actual)==null
                && !observed.confirmed(p,a,b.source,a.source)
                && !observed.confirmed(p,a,b.source,a.source,a),"Repeated, missing or foreign continuation");
        p.setPos(actual.add(0,.001,0));
        h.assertTrue(!observed.confirmed(p,a,b.source,a.source,b),"Kept a rejected end position");
        var shifted=transfer.observe(p,b,box.makeBoundingBox(joint),p.position());
        h.assertTrue(!shifted.confirmed(p,a,b.source,a.source,b),"Accepted a forged foot");
        p.setPos(actual);
        var old=b.source;
        var recovered=read(edits,leftSite.east(5));
        var reload=new StormSupport(id,2480,2478,origin,old.frame(),recovered);
        var feet=new BlockPos(-943,-334,240);
        h.assertTrue(edits.dig(feet.getX(),feet.getY(),feet.getZ()).changed(),"Missing real blackstone");
        var changed=new StormSupport(id,2480,2479,origin,old.frame(),read(edits,leftSite.east(5)));
        h.assertTrue(changed.realState(feet).isAir(),"Changed cell was not read");
        var history=new StormFloor.History(h.getLevel());
        history.accept(old);
        h.assertTrue(!observed.confirmed(p,a,old,a.source,history)
                && !observed.confirmed(p,a,reload,a.source,b)
                && !observed.confirmed(p,a,changed,a.source,b)
                && !observed.confirmed(p,a,null,a.source,b)
                && !observed.confirmed(p,a,old,null,b),"Restored a stale material or missed history");
        var current=new StormPacket(id,2481,origin,1,StormPacket.Mode.LIVE,0,idle,idle);
        var frame=rig.frame(StormScore.sample(2481,idle));
        double oldDistance=Math.sqrt(StormLandingLease.distanceSq(actual,anchor,2,current,frame));
        double newDistance=Math.sqrt(StormLandingLease.distanceSq(actual,right.site,2,current,frame));
        var visit=new StormLandingLease.Watch(anchor,0);
        var columns=StormLandingLease.columns(anchor);
        var result=visit.next(current,frame,p.position(),2,columns,2334,observed);
        var late=new StormPacket(id,2482,origin,1,StormPacket.Mode.LIVE,0,idle,idle);
        h.assertTrue(result.anchor().equals(right.site) && columns.containsAll(StormLandingLease.columns(result.anchor()))
                && visit.next(current,frame,p.position(),2,java.util.Set.of(),2334,observed)==visit
                && visit.next(late,frame,p.position(),2,columns,2334,observed)==visit,
                "Expanded footprint or reused an expired receipt");
        LogUtils.getLogger().info("PATCH_AFTER joint=2478 received=2480 on=2479 now=2481 old={} next={} travel={}",
                oldDistance,newDistance,carried);
        h.succeed();
    }

    @GameTest(template="joint",timeoutTicks=300)
    public static void observationColumnIdentity(GameTestHelper h) {
        // A private source in the already loaded game-test area, never
        // installed in the running stage. Feed only existing column objects.
        var level=h.getLevel();
        var site=h.absolutePos(new BlockPos(7,6,7));
        var rig=StormAssets.load().join();
        var frame=rig.frame(StormScore.sample(2480,StormScore.idle()));
        var stage=new StormPacket(UUID.randomUUID(),2480,BlockPos.ZERO,1,StormPacket.Mode.LIVE,0,
                StormScore.idle(),StormScore.idle());
        var prior=new StormSupport.Source(level,level,stage,frame,site);
        var fresh=new StormSupport.Source(level,level,stage,frame,site);
        for (var s:java.util.List.of(prior,fresh)) {
            s.valid=read(s.base,site);
            s.revision=2478;
            s.accepted=new StormSupport(s.id,2480,s.revision,stage.origin(),frame,s.valid);
            s.dirty=false;
            for (int i=0;i<s.chunks.length;i++) {
                var c=s.halo;
                s.chunks[i]=level.getChunkSource().getChunkNow((c.x0()>>4)+i%s.countX,(c.z0()>>4)+i/s.countX);
            }
            h.assertTrue(StormFloor.resident(s,s.accepted),"Missing test chunk");
        }
        var pose=prior.accepted;
        var column=prior.chunks[0];
        prior.chunks[0]=null;
        h.assertTrue(!StormFloor.resident(prior,pose),"Unloaded identity retained");
        prior.chunks[0]=column;
        prior.unloaded(column);
        h.assertTrue(!StormFloor.resident(prior,pose) && !StormFloor.resident(fresh,pose),
                "Recreated a receipt on storage replacement");
        var after=fresh.accepted;
        fresh.invalidate(site);
        h.assertTrue(!StormFloor.resident(fresh,after),"Reused a receipt across a block change");
        LogUtils.getLogger().info("PATCH_OWNER loaded=true missing=false unload=false reopen=false changed=false");
        h.succeed();
    }

    @GameTest(template="joint",timeoutTicks=300)
    public static void actualSoleAfterMergedFrame(GameTestHelper h) {
        // Trial 17. A normal three-step carry landed on 2444 before
        // local 2442. Without using the precise earlier foot, the first
        // walk packet reached 2449 still moving on the expired 2444 pose.
        var rig=StormAssets.load().join();
        var edits=new StormEdits(rig.design().volume());
        var site=new BlockPos(-949,-334,240);
        var cells=read(edits,site);
        var p=FakePlayerFactory.get(h.getLevel(),new com.mojang.authlib.GameProfile(UUID.randomUUID(),"SoleClock"));
        var start=new Vec3(20.756218088926744,124.18933950713179,350.92456824624503);
        var shift=h.absolutePos(new BlockPos(6,6,6)).subtract(BlockPos.containing(start));
        var origin=new BlockPos(1000,480,160).offset(shift);
        var box=p.getDimensions(p.getPose()).makeBoundingBox(start.add(Vec3.atLowerCornerOf(shift)));
        var history=new StormFloor.History(h.getLevel());
        var id=UUID.randomUUID();
        var poses=new java.util.ArrayList<StormSupport>();
        var charts=new ContactGrid<?>[9];
        for (int i=0;i<charts.length;i++) {
            var frame=rig.frame(StormScore.sample(2441+i,StormScore.idle()));
            poses.add(new StormSupport(id,2441+i,2387,origin,frame,cells));
            history.accept(poses.getLast());
            charts[i]=history.grid;
        }
        var recent=poses.subList(0,6);
        var old=poses.get(3);
        var nominal=poses.get(1);
        var next=poses.get(5);
        var contact=new SurfaceMotion(charts[3]).support(box,1.e-5,1.e-5);
        h.assertTrue(contact!=null && contact.cell().equals(new BlockPos(-950,-334,241)),
                "Recorded sole not on the original arm");
        var stale=new Vec3(0.097865268970863900,0.010509103513600168,0.0051276730272888930);
        h.assertTrue(StormSupport.confirmedStep(recent,old,nominal,next)==nominal
                && !history.matches(p,box,stale),"Granted authority to expired 2444");
        h.assertTrue(StormSupport.nextFromSole(recent,old,nominal,next,2442,2441)==next,
                "Ignored complete sequence and previous sole");
        var carry=history.travel(p,charts[3],box,charts[5]);
        h.assertTrue(carry!=null && history.matches(p,box,carry),"Two verified legs not traversable");
        var active=box.move(carry);
        var walk=new SurfaceMotion(charts[5]).collide(active,new Vec3(stale.x,-.08,stale.z),.08,true);
        h.assertTrue(Math.abs(walk.x-stale.x)<1.e-5 && Math.abs(walk.z-stale.z)<1.e-5
                && history.matches(p,active,walk) && !history.matches(p,active,walk.add(0,.001,0)),
                "Expected a verified ordinary walk only");
        for (int i=0;i<recent.size();i++) {
            var missing=new java.util.ArrayList<>(recent);
            missing.remove(i);
            h.assertTrue(StormSupport.nextFromSole(missing,old,nominal,next,2442,2441)==nominal,
                    "Invented frame "+i);
        }
        var changed=new java.util.ArrayList<>(recent);
        changed.set(4,new StormSupport(id,2445,2387,origin,poses.get(4).frame(),read(edits,site)));
        h.assertTrue(StormSupport.nextFromSole(changed,old,nominal,next,2442,2441)==nominal
                && StormSupport.nextFromSole(recent,old,nominal,next,2442,Long.MIN_VALUE)==nominal
                && StormSupport.nextFromSole(recent,old,nominal,next,2442,2440)==nominal
                && StormSupport.nextFromSole(recent,old,nominal,next,2443,2442)==nominal
                && StormSupport.nextFromSole(poses,old,nominal,poses.get(6),2442,2441)==nominal
                && StormSupport.nextFromSole(recent,poses.get(2),nominal,next,2442,2441)==nominal,
                "Missed expiry, missing sole, revision change or travel horizon");
        LogUtils.getLogger().info("PATCH_SOLE previous=2441 local=2442 sole=2444 chosen=2446 server=2449 " +
                "stale=false carry={} walk={} missing=6",carry,walk);
        h.succeed();
    }

    @GameTest(template="joint",timeoutTicks=300)
    public static void lastReachableBeforeDelivery(GameTestHelper h) {
        // Trial 18. Both histories are continuous. A packet ending at
        // 2480 still matches server tick 2483, but not its actual 2484 arrival.
        var rig=StormAssets.load().join();
        var cells=read(new StormEdits(rig.design().volume()),new BlockPos(-944,-334,240));
        var id=UUID.randomUUID();
        var p=FakePlayerFactory.get(h.getLevel(),new com.mojang.authlib.GameProfile(UUID.randomUUID(),"StepArrival"));
        var start=new Vec3(9.7692175285419300,66.827241566622180,342.33477758317850);
        var shift=h.absolutePos(new BlockPos(4,6,4)).subtract(BlockPos.containing(start));
        var origin=new BlockPos(1000,480,160).offset(shift);
        var box=p.getDimensions(p.getPose()).makeBoundingBox(start.add(Vec3.atLowerCornerOf(shift)));
        var history=new StormFloor.History(h.getLevel());
        var poses=new java.util.ArrayList<StormSupport>();
        var charts=new ContactGrid<?>[8];
        for (int i=0;i<charts.length;i++) {
            var frame=rig.frame(StormScore.sample(3108+i,StormScore.idle()));
            poses.add(new StormSupport(id,3108+i,2475,origin,frame,cells));
            history.accept(poses.getLast());
            charts[i]=history.grid;
        }
        var startPose=poses.getFirst();
        var desired=poses.get(2);
        var latest=poses.get(6);
        var arrived=poses.subList(0,7);
        var oldStep=new Vec3(1.6854828710873235,5.4724380747503720,-1.3305439346640924);
        var early=new StormFloor.History(h.getLevel());
        arrived.forEach(early::accept);
        h.assertTrue(early.matches(p,box,oldStep) && !history.matches(p,box,oldStep)
                && FlexBodies.crossed(p,box,oldStep,history.grid,history.recent,history.rides,history.source.tick()),
                "The expired 2480 packet must remain invalid at 2484");
        var movement=history.travel(p,charts[0],box,charts[4]);
        h.assertTrue(movement!=null,"Could not follow four individual legs");
        var step=new SurfaceMotion(charts[4]).collide(box.move(movement),
                new Vec3(.215562296565, -.08, .005127673027288893),.08,true);
        var full=movement.add(step);
        var choice=StormSupport.latestReachable(arrived,startPose,desired,latest);
        double four=startPose.center().distanceTo(poses.get(4).center());
        LogUtils.getLogger().info("PATCH_DELIVERY chosen={} real=2484 four={} movement={} step={}",
                choice==null?-1:choice.tick(),four,movement,step);
        h.assertTrue(choice==poses.get(4) && four<=9 && history.matches(p,box,full)
                && !history.matches(p,box,full.add(0,.001,0)),"Missed the fresher in-budget endpoint");
        var gap=new java.util.ArrayList<>(arrived);
        gap.remove(5);
        h.assertTrue(StormSupport.latestReachable(gap,startPose,desired,latest)==null,"Skipped a missing pose");
        var after=box.move(full);
        var end=history.travel(p,charts[4],after,charts[6]);
        h.assertTrue(end!=null && history.matches(p,after,end),"No second verified displacement");
        // Shift the same foot by one material tick. Crossing eight
        // blocks is not the limit for a fully swept carry. Over ten
        // blocks must still be refused even with all poses supplied.
        var one=history.travel(p,charts[0],box,charts[1]);
        h.assertTrue(one!=null,"Lost first leg");
        var shifted=box.move(one);
        var overEight=history.travel(p,charts[1],shifted,charts[5]);
        h.assertTrue(overEight!=null && overEight.length()>8 && overEight.length()<=10
                && history.matches(p,shifted,overEight),"Valid move above eight was lost");
        var last=history.travel(p,charts[5],shifted.move(overEight),charts[6]);
        h.assertTrue(last!=null,"Lost fifth leg");
        var tooFar=overEight.add(last);
        h.assertTrue(tooFar.length()>10 && history.travel(p,charts[1],shifted,charts[6])==null
                && !history.matches(p,shifted,tooFar),"Composed an overlong displacement");
        h.assertTrue(history.travel(p,charts[0],box,charts[3]).length()<8 && movement.length()<8,
                "Missed the lower control");
        double below=0,above=Double.POSITIVE_INFINITY;
        int advanced=0,shorter=0;
        for (int t=3108;t<=3122;t++) {
            var span=new java.util.ArrayList<StormSupport>();
            for (int j=t;j<=t+6;j++) span.add(new StormSupport(id,j,2475,origin,
                    rig.frame(StormScore.sample(j,StormScore.idle())),cells));
            var a=span.getFirst();
            var selected=StormSupport.latestReachable(span,a,span.get(2),span.getLast());
            double d=a.center().distanceTo(span.get(4).center());
            if (d<=9) {
                below=Math.max(below,d);
                advanced++;
            } else {
                above=Math.min(above,d);
                shorter++;
            }
            h.assertTrue(selected==span.get(d<=9?4:3) && selected.center().distanceToSqr(a.center())<=81,
                    "Changed the distance cap at "+t);
        }
        h.assertTrue(advanced>0 && shorter>0,"Missing controls across nine");
        LogUtils.getLogger().info("PATCH_DELIVERY_LIMIT centreFour={}/{} distances={}/{} feet={}/{}/{}",
                advanced,shorter,below,above,movement.length(),overEight.length(),tooFar.length());
        h.succeed();
    }

    @GameTest(template="joint",timeoutTicks=300)
    public static void jointAlreadyUnderfoot(GameTestHelper h) {
        // Trial 19. Client update 2480, last pair received at 2476.
        // All four preceding nominal requests used the actual t2478 pair.
        var rig=StormAssets.load().join();
        var base=new StormEdits(rig.design().volume());
        var first=read(base,new BlockPos(-949,-334,241));
        var second=read(base,new BlockPos(-944,-334,240));
        var id=UUID.randomUUID();
        var p=FakePlayerFactory.get(h.getLevel(),new com.mojang.authlib.GameProfile(UUID.randomUUID(),"FootReread"));
        var start=new Vec3(25.177545085750765,129.06347962573784,371.75696391425050);
        var shift=h.absolutePos(new BlockPos(4,6,4)).subtract(BlockPos.containing(start));
        var origin=new BlockPos(1000,480,160).offset(shift);
        var box=p.getDimensions(p.getPose()).makeBoundingBox(start.add(Vec3.atLowerCornerOf(shift)));
        var old=new StormFloor.History(h.getLevel());
        var now=new StormFloor.History(h.getLevel());
        var outgoing=new java.util.ArrayList<StormSupport>();
        for (int t=2476;t<=2478;t++) {
            var frame=rig.frame(StormScore.sample(t,StormScore.idle()));
            old.accept(new StormSupport(id,t,2391,origin,frame,first));
            outgoing.add(old.source);
            if (t==2478) now.accept(new StormSupport(id,t,2478,origin,frame,second));
        }
        var given=now.source;
        var pair=new StormJoin.Pending(outgoing,given);
        var startFoot=new Vec3(23.284991297886762,128.15993200493511,370.76526455016364);
        var before=p.getDimensions(p.getPose()).makeBoundingBox(startFoot.add(Vec3.atLowerCornerOf(shift)));
        var carry=old.travel(p,old.transitions.getLast().from,before,old.grid);
        h.assertTrue(carry!=null,"No physical sweep to the joint");
        var joint=before.move(carry);
        var foot=new StormFloor.JointFoot(old.source,given,joint,joint,2475);
        var path=new Vec3[]{
                new Vec3(23.977545085750770,128.98375863784503,371.75696391425050),
                new Vec3(24.377545085750768,129.01033495008590,371.75696391425050),
                new Vec3(24.777545085750766,129.03691323591767,371.75696391425050),start};
        h.assertTrue(old.overlap.test(old.source,old.grid,given,joint)
                && !old.overlap.test(old.source,old.grid,given,box),"Original joint and later edge must differ");
        for (int i=0;i<path.length;i++) {
            var end=p.getDimensions(p.getPose()).makeBoundingBox(path[i].add(Vec3.atLowerCornerOf(shift)));
            long local=2476+i;
            h.assertTrue(foot.follow(now,p,local+1,end)==null && foot.follow(now,p,local,end.move(0,.001,0))==null,
                    "Gap or foreign height on step "+i);
            foot=foot.follow(now,p,local,end);
            h.assertTrue(foot!=null,"Failed to validate actual follow-up step "+i);
        }
        var raw=new Vec3(.13727008052518386,-.07840000152589255,.0010255345672476324);
        var move=new SurfaceMotion(now.grid).collide(box,raw,.08,true);
        var a=new SurfaceMotion(old.grid).support(box,1e-5,1e-5);
        var b=new SurfaceMotion(now.grid).support(box,1e-5,1e-5);
        LogUtils.getLogger().info("PATCH_SEAM_CLOCK t=2480 at=2478 first={} second={} overlap={} move={}",
                a==null?null:a.cell(),b==null?null:b.cell(),foot.confirms(pair,old,now,box,2480),move);
        h.assertTrue(StormSupport.recheck(pair,given,2480,2476,76_000_000)==pair
                && foot.confirms(pair,old,now,box,2480) && foot.follow(now,p,2480,box.move(move))!=null,
                "Lost the active surface right after the joint");
        var copy=new StormSupport(id,2478,2479,origin,given.frame(),second);
        var missing=new StormJoin.Pending(java.util.List.of(outgoing.getFirst(),old.source),given);
        h.assertTrue(StormSupport.recheck(null,given,2480,2476,76_000_000)==null
                && StormSupport.recheck(pair,copy,2480,2476,76_000_000)==null
                && StormSupport.recheck(missing,given,2480,2476,76_000_000)==null
                && StormSupport.recheck(pair,given,2480,2476,150_000_001)==null
                && StormSupport.recheck(pair,given,2480,2476,-1)==null
                && StormSupport.recheck(pair,given,2482,2478,76_000_000)==null
                && StormSupport.recheck(pair,given,2481,2476,76_000_000)==null
                && StormSupport.recheck(pair,given,2477,2473,76_000_000)==null,
                "Old, future or unpaired material gave fresh ground");
        h.assertTrue(foot.follow(now,p,2480,box.move(raw))==null && !foot.confirms(pair,old,now,box.move(0,.001,0),2480)
                && !foot.confirms(pair,old,now,box.inflate(.01),2480) && !foot.confirms(pair,null,now,box,2480)
                && !foot.confirms(pair,old,old,box,2480) && !foot.confirms(pair,old,now,box,2481),"No exact joint under this body");
        var jointGrid=now.grid;
        for (int t=2479;t<=2480;t++) {
            now.accept(new StormSupport(id,t,2478,origin,rig.frame(StormScore.sample(t,StormScore.idle())),second));
        }
        h.assertTrue(now.matches(p,box,move) && !now.matches(p,box,raw)
                && !foot.confirms(pair,old,now,box,2480),"Missed normal server collision validation");
        var onFloor=box.move(move);
        var lift=now.travel(p,jointGrid,onFloor,now.grid);
        h.assertTrue(lift!=null && lift.y>0 && now.matches(p,onFloor,lift)
                && !now.matches(p,onFloor,lift.add(0,.001,0)),"Failed to ride the next two verified poses");
        var movedFoot=foot.follow(old,p,2480,box);
        h.assertTrue(movedFoot==null,"Reused poses from the outgoing chart");
        LogUtils.getLogger().info("PATCH_SEAM_LIFT joint=2478 poses=2 lift={} changedHeight=false",lift);
        h.succeed();
    }

    @GameTest(template="joint",timeoutTicks=300)
    public static void repeatedLocalClock(GameTestHelper h) {
        // Trial 20. Logic time 2459 repeated after the four adjacent
        // server frames had arrived. The old walk expired at t2463.
        var rig=StormAssets.load().join();
        var cells=read(new StormEdits(rig.design().volume()),new BlockPos(-949,-334,240));
        var id=UUID.randomUUID();
        var p=FakePlayerFactory.get(h.getLevel(),new com.mojang.authlib.GameProfile(UUID.randomUUID(),"SameClock"));
        var start=new Vec3(20.275907778396800,120.64612043862670,359.07504506074590);
        var shift=h.absolutePos(new BlockPos(4,6,4)).subtract(BlockPos.containing(start));
        var origin=new BlockPos(1000,480,160).offset(shift);
        var box=p.getDimensions(p.getPose()).makeBoundingBox(start.add(Vec3.atLowerCornerOf(shift)));
        var history=new StormFloor.History(h.getLevel());
        var poses=new java.util.ArrayList<StormSupport>();
        var charts=new ContactGrid<?>[5];
        for (int i=0;i<charts.length;i++) {
            var frame=rig.frame(StormScore.sample(2459+i,StormScore.idle()));
            poses.add(new StormSupport(id,2459+i,2390,origin,frame,cells));
            history.accept(poses.getLast());
            charts[i]=history.grid;
        }
        var first=poses.getFirst();
        var last=poses.getLast();
        var stale=new Vec3(0.21553766663636510,0.019221746522690640,0.0051276730272888930);
        var ordinary=new SurfaceMotion(charts[0]).collide(box,new Vec3(stale.x,-.08,stale.z),.08,true);
        h.assertTrue(ordinary.distanceTo(stale)<1e-5 && !history.matches(p,box,stale),
                "A valid old footstep has to expire");
        var carry=history.travel(p,charts[0],box,charts[4]);
        h.assertTrue(carry!=null,"Lost physical motion inside a four-pose burst");
        var walk=new SurfaceMotion(charts[4]).collide(box.move(carry),new Vec3(stale.x,-.08,stale.z),.08,true);
        var actual=carry.add(walk);
        var chosen=StormSupport.nextFromSole(poses,first,first,last,2459,2459);
        LogUtils.getLogger().info("PATCH_REPEATED local=2459 received=2463 chosen={} carry={} walk={}",
                chosen.tick(),carry,walk);
        h.assertTrue(chosen==last && history.matches(p,box,actual)
                && !history.matches(p,box,actual.add(0,.001,0)),"Repeated time lost a confirmed leg");
        for (int i=0;i<poses.size();i++) {
            var fewer=new java.util.ArrayList<>(poses);
            fewer.remove(i);
            h.assertTrue(StormSupport.nextFromSole(fewer,first,first,last,2459,2459)==first,
                    "Skipped frame "+i);
        }
        var copy=new StormSupport(id,2459,2391,origin,first.frame(),cells);
        var later=new StormSupport(id,2464,2390,origin,rig.frame(StormScore.sample(2464,StormScore.idle())),cells);
        poses.add(later);
        h.assertTrue(StormSupport.nextFromSole(poses,first,first,last,2459,2458)==first
                && StormSupport.nextFromSole(poses,first,first,last,2459,Long.MIN_VALUE)==first
                && StormSupport.nextFromSole(poses,first,first,last,2460,2459)==first
                && StormSupport.nextFromSole(poses,first,copy,last,2459,2459)==copy
                && StormSupport.nextFromSole(poses,first,first,later,2459,2459)==first,
                "Used a stale, unheld, replaced or overlong repeat");
        h.succeed();
    }

    @GameTest(template="joint",timeoutTicks=300)
    public static void twoInputsNearRelease(GameTestHelper h) {
        // Trial 21. Both inputs are emitted before the release. Updating
        // only when the nominal clock is ahead of the actual sole is late.
        var rig=StormAssets.load().join();
        var cells=read(new StormEdits(rig.design().volume()),new BlockPos(-944,-334,240));
        var id=UUID.randomUUID();
        var p=FakePlayerFactory.get(h.getLevel(),new com.mojang.authlib.GameProfile(UUID.randomUUID(),"BeforeRelease"));
        var start=new Vec3(13.956933692664563,80.238394057529530,339.48152896630280);
        var shift=h.absolutePos(new BlockPos(4,6,4)).subtract(BlockPos.containing(start));
        var origin=new BlockPos(1000,480,160).offset(shift);
        var box=p.getDimensions(p.getPose()).makeBoundingBox(start.add(Vec3.atLowerCornerOf(shift)));
        var history=new StormFloor.History(h.getLevel());
        var poses=new java.util.ArrayList<StormSupport>();
        var charts=new ContactGrid<?>[7];
        for (int i=0;i<charts.length;i++) {
            var frame=rig.frame(StormScore.sample(3114+i,StormScore.idle()));
            poses.add(new StormSupport(id,3114+i,2476,origin,frame,cells));
            history.accept(poses.getLast());
            charts[i]=history.grid;
        }
        var stride=new Vec3(0.19394328105612324,0.079523541021034140,0.0051276730272888930);
        var stale=new Vec3(0.66839319859050230,2.0912236573250170,-0.33049101895466040);
        h.assertTrue(!history.matches(p,box.move(stride),stale),"Allowed t2491 at 2495");
        var old=poses.get(1);
        var newest=poses.get(5);
        var arrived=poses.subList(0,6);
        var selected=StormSupport.nextFromSole(arrived,old,old,newest,3115,3114);
        var three=poses.get(4);
        double d=old.center().distanceTo(newest.center());
        LogUtils.getLogger().info("PATCH_EDGE t=2490 received=2494 chosen={} third={} fourth={}",
                selected.tick(),old.center().distanceTo(three.center()),d);
        h.assertTrue(d>9 && selected==three && old.center().distanceToSqr(three.center())<=81,
                "Missed the intermediate pose inside nine blocks");
        var next=StormSupport.nextFromSole(arrived,three,poses.get(2),newest,3116,3115);
        h.assertTrue(next==newest,"Did not use the remaining confirmed leg");
        for (int i=0;i<6;i++) {
            var fewer=new java.util.ArrayList<>(arrived);
            fewer.remove(i);
            h.assertTrue(StormSupport.nextFromSole(fewer,old,old,newest,3115,3114)==old,
                    "Lost one of the six required samples");
        }
        var input=new Vec3(stride.x,-.08,stride.z);
        for (int i=4;i<=5;i++) {
            var step=history.travel(p,charts[i==4?1:4],box,charts[i]);
            h.assertTrue(step!=null,"No verified displacement before release");
            var delta=step.add(new SurfaceMotion(charts[i]).collide(box.move(step),input,.08,true));
            h.assertTrue(history.matches(p,box,delta) && !history.matches(p,box,delta.add(0,.001,0)),
                    "Failed to replay the walking input on t"+(2489+i));
            box=box.move(delta);
        }
        var release=history.travel(p,charts[5],box,charts[6]);
        h.assertTrue(release!=null && release.y>0 && history.matches(p,box,release),
                "Lost the first input-free rise");
        LogUtils.getLogger().info("PATCH_EDGE release=2495 carry={}",release);
        h.succeed();
    }

    @GameTest(template="joint",timeoutTicks=300)
    public static void frontierRiderNotStarvedByPendingMobs(GameTestHelper h) {
        // Real RTX 4070 20-TPS failure: 50+ coarse-footprint Overworld mobs saturated
        // Visitors(MAX_PROBES=4) and evicted cooldown(16), starving a rider past dx=4.
        var world=h.getLevel();
        var rig=StormAssets.load().join();
        var volume=rig.design().volume();
        var oldSite=new BlockPos(-950,-334,241);
        var innerSite=new BlockPos(-947,-334,240);
        var footSite=new BlockPos(-946,-334,240);
        var outerSite=new BlockPos(-944,-334,240);
        long t=world.getGameTime();
        var id=UUID.randomUUID();
        var fInner=rig.frame(StormScore.sample(2462,StormScore.idle()));
        var frame=rig.frame(StormScore.sample(2465,StormScore.idle()));
        var origin=new BlockPos(1000,480,160);
        var stage=new StormPacket(id,t,origin,1,StormPacket.Mode.LIVE,0,StormScore.idle(),StormScore.idle());
        var oldCells=read(new StormEdits(volume),oldSite);
        var innerSample=new StormSupport(id,t-1,t-1,origin,fInner,oldCells,0,StormPacket.Mode.LIVE);
        var oldSample=new StormSupport(id,t,t,origin,frame,oldCells,0,StormPacket.Mode.LIVE);
        var innerPos=new Vec3(22.450417837839240,121.11446654392925,361.80165618070710);
        var footPos=new Vec3(23.689825034910257,121.84677554983223,364.42044325775780);
        // Use exact player-sized FakePlayer at recorded RTX 4070 timestamps (t=2462 inner, t=2465 frontier).
        var rider=FakePlayerFactory.get(world,new com.mojang.authlib.GameProfile(UUID.randomUUID(),"EdgeRider"));
        rider.setPos(innerPos);
        h.assertTrue(innerSite.equals(new SurfaceMotion(grid(innerSample)).support(rider.getBoundingBox(),1e-5,1e-5).cell())
                && !new SurfaceMotion(grid(innerSample)).intersects(rider.getBoundingBox().deflate(1e-5)),
                "Inner recorded position mismatch");
        rider.setPos(footPos);
        h.assertTrue(footSite.equals(new SurfaceMotion(grid(oldSample)).support(rider.getBoundingBox(),1e-5,1e-5).cell())
                && !new SurfaceMotion(grid(oldSample)).intersects(rider.getBoundingBox().deflate(1e-5)),
                "Frontier recorded position mismatch");
        var work=new StormWorkset(new StormSupport.Source(world,world,stage,frame,null));
        var oldSrc=new StormSupport.Source(world,world,stage,frame,oldSite);
        oldSrc.accepted=innerSample;
        oldSrc.center=innerSample.center();
        oldSrc.touched=t-1;
        work.nearby.put(oldSite,oldSrc);
        work.origin=origin;
        work.pose=frame;
        work.joinable=true;
        var prevActive=StormSupport.active;
        var prevSource=StormSupport.source;
        try {
            StormSupport.active=work;
            StormSupport.source=work.get(null);
            // Seed StormFloor history directly (FakePlayer is not ownsMotion on server).
            rider.setPos(innerPos);
            var hist=StormFloor.history(rider,rider.getBoundingBox());
            hist.accept(innerSample);
            rider.setOnGround(true);
            h.assertTrue(innerSite.equals(StormFloor.recentFoot(rider,innerSample,null)),
                    "Fixture failed to witness inner foot at "+innerSite);
            // Negative control 1: interior foot (<=3 from site) does not consume either queue or cooldown.
            work.note(rider);
            h.assertTrue(work.queued()==0 && work.edge.size()==0 && !work.edgeCooldown.containsKey(rider.getUUID()),
                    "Interior foot consumed probe queue or cooldown");
            // Flood and drain 24 missing background mobs (> old cap of 16) to verify COOLDOWN_CAP & MISS_COOLDOWN.
            var crowd=new java.util.ArrayList<net.minecraft.world.entity.Entity>();
            for (int i=0;i<24;i++) {
                var mob=net.minecraft.world.entity.EntityType.COW.create(world);
                mob.setPos(footPos.add(0,30,0));
                crowd.add(mob);
            }
            for (int pass=0;pass<6;pass++) {
                for (var mob:crowd) work.note(mob);
                h.assertTrue(work.pending.size()<=4,"Pending queue exceeded MAX_PROBES");
                work.drain(work.pending,work.cooldown,stage,frame,t);
            }
            h.assertTrue(work.cooldown.size()==24,"Cooldown table evicted background mobs below COOLDOWN_CAP");
            for (var mob:crowd) {
                h.assertTrue(work.cooldown.getOrDefault(mob.getUUID(),Long.MIN_VALUE)==t+StormWorkset.MISS_COOLDOWN,
                        "Missing background mob did not receive MISS_COOLDOWN backoff");
                work.note(mob);
            }
            h.assertTrue(work.pending.size()==0,"Backed-off background mobs re-entered pending queue");
            // Re-fill pending directly with a fresh batch to verify frontier rider isolation even during a flood.
            for (int i=0;i<16;i++) {
                var mob=net.minecraft.world.entity.EntityType.COW.create(world);
                mob.setPos(footPos.add(0,30,0));
                work.note(mob);
            }
            h.assertTrue(work.pending.size()==4 && work.edge.size()==0,"Pending flood did not saturate MAX_PROBES");
            // Advance active sample to t=2465 and seed history at footPos.
            oldSrc.accepted=oldSample;
            oldSrc.center=oldSample.center();
            oldSrc.touched=t;
            hist.accept(oldSample);
            // Negative control 2: airborne rider on frontier does not enter edge queue.
            rider.setPos(footPos);
            rider.setOnGround(false);
            work.note(rider);
            h.assertTrue(work.edge.size()==0 && work.queued()==4,"Airborne rider entered edge queue");
            // Positive control: grounded rider on frontier (dx=+4) enters isolated edge queue despite crowd.
            rider.setOnGround(true);
            h.assertTrue(footSite.equals(StormFloor.recentFoot(rider,oldSample,null)),
                    "Fixture failed to witness frontier foot at "+footSite);
            work.note(rider);
            h.assertTrue(work.edge.size()==1 && work.queued()==5,"Frontier rider was dropped by crowded pending queue");
            // Negative control 3: outer column (-944 vs -950) remains rejected by inner().
            var realNew=new StormSupport(id,t,t,origin,frame,read(new StormEdits(volume),outerSite),0,StormPacket.Mode.LIVE);
            var outerTop=oldSample.corner(outerSite,2).lerp(oldSample.corner(outerSite,7),.5);
            var outerBox=rider.getDimensions(rider.getPose()).makeBoundingBox(outerTop);
            h.assertTrue(StormWorkset.frontier(oldSample,outerSite)
                    && !new StormJoin.Landing().test(oldSample,grid(oldSample),realNew,outerBox),
                    "Outer column unexpectedly bypassed inner() check");
            // Negative control 4: already-opened frontier cell does not re-queue.
            var opened=new StormSupport.Source(world,world,stage,frame,footSite);
            work.nearby.put(footSite,opened);
            work.edge.finish(null);
            work.note(rider);
            h.assertTrue(work.edge.size()==0,"Already-opened frontier cell re-queued");
            // Negative control 5: drain uses edgeCooldown separately from pending cooldown, and cooled rider is skipped early.
            work.nearby.remove(footSite);
            work.note(rider);
            h.assertTrue(work.edge.size()==1,"Edge rider failed to queue after removing slice");
            work.drain(work.edge,work.edgeCooldown,stage,frame,t);
            h.assertTrue(work.edgeCooldown.containsKey(rider.getUUID()) && !work.cooldown.containsKey(rider.getUUID()),
                    "Edge drain polluted pending cooldown");
            work.note(rider);
            h.assertTrue(work.edge.size()==0,"Cooled frontier rider re-entered edge queue");
        } finally {
            StormSupport.active=prevActive;
            StormSupport.source=prevSource;
        }
        h.succeed();
    }

    @GameTest(template="joint",timeoutTicks=300)
    public static void armRootLadderHoleRefillAndJumpOff(GameTestHelper h) {
        // 核验 1:1 触手根-躯干连贯区（whip_1 group 4 <-> torso group 0）的梯子攀爬、运动中脚下开孔与补回、以及跳离回主世界空气。
        var world=h.getLevel();
        var rig=StormAssets.load().join();
        var volume=rig.design().volume();
        var edits=new StormEdits(volume);
        var site=new BlockPos(-115,-601,237);
        var area=StormSupport.area(site);
        // 1) 在真实 1:1 触手根窗内找一个水平紧贴实心格的空气格挂载梯子，并以 site 作为上方留空的实心承托格。
        BlockPos ladderCell=null;
        net.minecraft.core.Direction ladderFacing=null;
        var horiz=new net.minecraft.core.Direction[]{
                net.minecraft.core.Direction.NORTH,net.minecraft.core.Direction.SOUTH,
                net.minecraft.core.Direction.EAST,net.minecraft.core.Direction.WEST};
        for (int y=area.y0()+1;y<=area.y1()-2 && ladderCell==null;y++) {
            for (int z=area.z0()+1;z<=area.z1()-1 && ladderCell==null;z++) {
                for (int x=area.x0()+1;x<=area.x1()-1 && ladderCell==null;x++) {
                    if (volume.stateAt(x,y,z)!=0) continue;
                    for (var d:horiz) {
                        int wx=x-d.getStepX(),wz=z-d.getStepZ();
                        if (volume.stateAt(wx,y,wz)>0 && volume.groupAt(wx,y,wz)>=0) {
                            ladderCell=new BlockPos(x,y,z);
                            ladderFacing=d;
                            break;
                        }
                    }
                }
            }
        }
        var floorCell=site;
        h.assertTrue(ladderCell!=null && ladderFacing!=null
                        && volume.stateAt(floorCell.getX(),floorCell.getY(),floorCell.getZ())>0
                        && volume.stateAt(floorCell.getX(),floorCell.getY()+1,floorCell.getZ())==0
                        && volume.stateAt(floorCell.getX(),floorCell.getY()+2,floorCell.getZ())==0
                        && volume.stateAt(floorCell.getX(),floorCell.getY()+3,floorCell.getZ())==0,
                "1:1 触手根窗内缺少可供梯子挂载或站立开孔测试的真实体素格");
        var ladderState=net.minecraft.world.level.block.Blocks.LADDER.defaultBlockState()
                .setValue(net.minecraft.world.level.block.LadderBlock.FACING,ladderFacing);
        var encoded=new long[]{StormFixtures.encode(ladderCell,ladderState,area)};
        var withLadder=StormFixtures.read(edits.window(StormPatch.halo(area)),encoded,site);
        h.assertTrue(withLadder!=null && withLadder.parts.containsKey(ladderCell),
                "1:1 触手根窗拒绝了合法挂载的梯子方块");
        var id=UUID.randomUUID();
        long t=world.getGameTime();
        var origin=new BlockPos(1000,480,160);
        var frame0=rig.frame(StormScore.sample(2468,StormScore.idle()));
        var stage=new StormPacket(id,t,origin,1,StormPacket.Mode.LIVE,0,StormScore.idle(),StormScore.idle());
        var ladderSample=new StormSupport(id,t,t,origin,frame0,withLadder,0,StormPacket.Mode.LIVE);
        var plainSample=new StormSupport(id,t+1,t+1,origin,frame0,read(edits,site),0,StormPacket.Mode.LIVE);
        var player=FakePlayerFactory.get(world,new com.mojang.authlib.GameProfile(UUID.randomUUID(),"ArmRootClimber"));
        // 计算梯子格中心与承托格顶面世界坐标。
        var ladderCenter=ladderSample.corner(ladderCell,0).lerp(ladderSample.corner(ladderCell,7),.5);
        var floorTop=plainSample.corner(floorCell,2).lerp(plainSample.corner(floorCell,7),.5);
        var work=new StormWorkset(new StormSupport.Source(world,world,stage,frame0,null));
        var src=new StormSupport.Source(world,world,stage,frame0,site);
        src.accepted=ladderSample;
        src.center=ladderSample.center();
        src.touched=t;
        work.nearby.put(site,src);
        work.origin=origin;
        work.pose=frame0;
        work.joinable=true;
        var prevActive=StormSupport.active;
        var prevSource=StormSupport.source;
        try {
            StormSupport.active=work;
            StormSupport.source=work.get(null);
            // 正向：1:1 风暴挂载梯子必须同时通过 StormFloor.ladder 与 FlexBodies.ladder。
            player.setPos(ladderCenter);
            var hist=StormFloor.history(player,player.getBoundingBox());
            h.assertTrue(hist!=null,"未能获取 1:1 触手根窗的 StormFloor 历史");
            hist.accept(ladderSample);
            h.assertTrue(StormFloor.ladder(player) && FlexBodies.ladder(player),
                    "1:1 风暴梯子未被 StormFloor.ladder / FlexBodies.ladder 识别");
            var climb=new SurfaceMotion(hist.grid).collide(player.getBoundingBox(),new Vec3(0,.2,0),.2,false);
            h.assertTrue(climb.y>.05,"1:1 风暴梯子向上攀爬被阻挡: "+climb);
            // 反向 1：离开梯子位置不再触发梯子判定。
            player.setPos(ladderCenter.add(0,4,0));
            h.assertTrue(!StormFloor.ladder(player) && !FlexBodies.ladder(player),
                    "离开梯子位置后仍误报处于梯子上");
            // 反向 2：移除梯子切片后同位置不再触发梯子判定。
            src.accepted=plainSample;
            hist.accept(plainSample);
            player.setPos(ladderCenter);
            h.assertTrue(!StormFloor.ladder(player) && !FlexBodies.ladder(player),
                    "拆除梯子后的切片仍残留梯子攀爬判定");
            // 2) 运动中脚下开孔与补回：实心承托 -> dig 开孔坠落 -> place 补回重新挡路。
            var startBox=player.getDimensions(player.getPose()).makeBoundingBox(floorTop.add(0,.5,0));
            var solidGrid=grid(plainSample);
            var settle=new SurfaceMotion(solidGrid).collide(startBox,new Vec3(0,-1.0,0),1.0,false);
            var floorBox=startBox.move(settle);
            var solidSupport=new SurfaceMotion(solidGrid).support(floorBox,1e-5,1e-5);
            var solidDown=new SurfaceMotion(solidGrid).collide(floorBox,new Vec3(0,-.5,0),.5,false);
            h.assertTrue(solidSupport!=null && solidSupport.cell().equals(floorCell) && Math.abs(solidDown.y)<.05,
                    "开孔前实心体素格未能承托并挡住下落: support="+solidSupport+" down="+solidDown);
            int origState=volume.stateAt(floorCell.getX(),floorCell.getY(),floorCell.getZ());
            int origGroup=volume.groupAt(floorCell.getX(),floorCell.getY(),floorCell.getZ());
            var frame1=rig.frame(StormScore.sample(2469,StormScore.idle()));
            var movingSolid=new StormSupport(id,t+2,t+2,origin,frame1,read(edits,site),0,StormPacket.Mode.LIVE);
            var holeTop=movingSolid.corner(floorCell,2).lerp(movingSolid.corner(floorCell,7),.5);
            h.assertTrue(edits.dig(floorCell.getX(),floorCell.getY(),floorCell.getZ()).changed(),
                    "脚下开孔未能修改体素格");
            var holeSample=new StormSupport(id,t+2,t+2,origin,frame1,read(edits,site),0,StormPacket.Mode.LIVE);
            var holeStart=player.getDimensions(player.getPose()).makeBoundingBox(holeTop.add(0,.5,0));
            var holeGrid=grid(holeSample);
            var holeSupport=new SurfaceMotion(holeGrid).support(holeStart.move(settle),1e-5,1e-5);
            var holeFall=new SurfaceMotion(holeGrid).collide(holeStart,new Vec3(0,-1.5,0),1.5,false);
            h.assertTrue((holeSupport==null || !holeSupport.cell().equals(floorCell)) && holeFall.y<settle.y-.35,
                    "脚下开孔后仍残留旧承托或未能下落: settle="+settle.y+" fall="+holeFall.y);
            h.assertTrue(edits.place(floorCell.getX(),floorCell.getY(),floorCell.getZ(),origState,origGroup).changed(),
                    "补回脚下体素格失败");
            var frame2=rig.frame(StormScore.sample(2470,StormScore.idle()));
            var refilledSample=new StormSupport(id,t+3,t+3,origin,frame2,read(edits,site),0,StormPacket.Mode.LIVE);
            var refillTop=refilledSample.corner(floorCell,2).lerp(refilledSample.corner(floorCell,7),.5);
            var refillStart=player.getDimensions(player.getPose()).makeBoundingBox(refillTop.add(0,.5,0));
            var refillGrid=grid(refilledSample);
            var refillSettle=new SurfaceMotion(refillGrid).collide(refillStart,new Vec3(0,-1.0,0),1.0,false);
            var refillBox=refillStart.move(refillSettle);
            var refillSupport=new SurfaceMotion(refillGrid).support(refillBox,1e-5,1e-5);
            var refillDown=new SurfaceMotion(refillGrid).collide(refillBox,new Vec3(0,-.5,0),.5,false);
            h.assertTrue(refillSupport!=null && refillSupport.cell().equals(floorCell) && Math.abs(refillDown.y)<.05,
                    "补回体素格后未能重新承托挡路: support="+refillSupport+" down="+refillDown);
            // 3) 跳离回主世界空气：越出风暴接触盒后不再承托也不再判定梯子。
            player.setPos(refillTop.add(0,64,0));
            h.assertTrue(!StormFloor.supported(player,0,0,.5) && !FlexBodies.ladder(player),
                    "跳离至主世界空气后仍错误保留风暴承托或梯子状态");
            LogUtils.getLogger().info("M65B1_ARMROOT_LADDER ladder={} floor={} climbY={} holeFallY={} refillY={}",
                    ladderCell.toShortString(),floorCell.toShortString(),climb.y,holeFall.y,refillDown.y);
        } finally {
            StormSupport.active=prevActive;
            StormSupport.source=prevSource;
        }
        h.succeed();
    }

    @GameTest(template="joint",timeoutTicks=300)
    public static void armRootLeaseHandoffAndHingeReject(GameTestHelper h) {
        // 核验跨臂根观察票据（whip_1 group 4 -> torso group 0）在同列集合、距离阈值与原始 1200 刻时限内可顺延，
        // 同时拒绝分裂侧颌铰链（10<->11、14<->15）、缺列扩张、超距与超时。
        var rig=StormAssets.load().join();
        var volume=rig.design().volume();
        var edits=new StormEdits(volume);
        var armAnchor=new BlockPos(-115,-601,237);
        var torsoSite=new BlockPos(-114,-605,236);
        var columns=StormLandingLease.columns(armAnchor);
        h.assertTrue(volume.groupAt(armAnchor.getX(),armAnchor.getY(),armAnchor.getZ())==4
                        && volume.groupAt(torsoSite.getX(),torsoSite.getY(),torsoSite.getZ())==0
                        && volume.stateAt(armAnchor.getX(),armAnchor.getY()+1,armAnchor.getZ())==0
                        && volume.stateAt(torsoSite.getX(),torsoSite.getY()+1,torsoSite.getZ())==0
                        && columns.containsAll(StormLandingLease.columns(torsoSite)),
                "1:1 触手根-躯干真实格对不满足跨组顺延前置条件");
        var id=UUID.randomUUID();
        var idle=StormScore.idle();
        var origin=new BlockPos(1000,480,160);
        var frame2468=rig.frame(StormScore.sample(2468,idle));
        var frame2469=rig.frame(StormScore.sample(2469,idle));
        var oldSupport=new StormSupport(id,2468,2400,origin,frame2468,read(edits,armAnchor),0,StormPacket.Mode.LIVE);
        var nextSupport=new StormSupport(id,2468,2468,origin,frame2468,read(edits,torsoSite),0,StormPacket.Mode.LIVE);
        h.assertTrue(StormJoin.paired(oldSupport,nextSupport),
                "触手根连续跨组接缝 (4 -> 0) 未能通过 StormJoin.paired 核验");
        var current=new StormPacket(id,2469,origin,1,StormPacket.Mode.LIVE,0,idle,idle);
        // 将玩家放在更靠近 torsoSite（<=6 格内）且距 armAnchor 更远（to < from <= 24）的真实世界位置。
        var torsoWorld=nextSupport.corner(torsoSite,0).lerp(nextSupport.corner(torsoSite,7),.5);
        var playerPos=torsoWorld.add(0,1.0,0);
        var proof=new StormFloor.Arrival(new StormFloor.Endpoint(oldSupport,nextSupport,AABB.ofSize(playerPos,.6,1.8,.6)),
                nextSupport,playerPos);
        var watch=new StormLandingLease.Watch(armAnchor,4,0);
        var compatWatch=new StormLandingLease.Watch(armAnchor,0);
        var moved=watch.next(current,frame2469,playerPos,4,columns,2334,proof);
        var compatMoved=compatWatch.next(current,frame2469,playerPos,4,columns,2334,proof);
        h.assertTrue(moved.anchor().equals(torsoSite) && moved.owner(4)==0
                && compatMoved.anchor().equals(torsoSite) && compatMoved.owner(4)==0,
                "跨触手根观察票据未能顺延至躯干目标格并记录新属主组 0");
        h.assertTrue(moved.valid(2469,2469+1200,armAnchor,current,frame2469,playerPos,4),
                "顺延后的躯干观察票据在有效期内未能通过 valid 校验");
        // 强负向 1：分裂侧颌铰链（10<->11、14<->15）必须保持硬拒绝。
        h.assertTrue(!io.github.resetsai.witherstorm.flex.motion.StormRig.joinedMask(1<<10,11)
                && !io.github.resetsai.witherstorm.flex.motion.StormRig.joinedMask(1<<11,10)
                && !io.github.resetsai.witherstorm.flex.motion.StormRig.joinedMask(1<<14,15)
                && !io.github.resetsai.witherstorm.flex.motion.StormRig.joinedMask(1<<15,14),
                "分裂侧颌铰链 (10<->11, 14<->15) 被错误放开");
        // 强负向 2：缺列扩张、超距 (>6 / >24)、过时截断 (now >= end) 全部必须拒绝。
        h.assertTrue(watch.next(current,frame2469,playerPos,4,java.util.Set.of(),2334,proof)==watch,
                "缺列时仍放行了观察票据顺延");
        h.assertTrue(watch.next(current,frame2469,playerPos.add(0,8,0),4,columns,2334,proof)==watch,
                "距离新锚点超过 6 格时仍放行了观察票据顺延");
        h.assertTrue(!moved.valid(2469+1200,2469+1200,armAnchor,current,frame2469,playerPos,4),
                "超过原始 1200 刻时限后观察票据仍然有效");
        h.assertTrue(!moved.valid(2469,2469+1200,armAnchor,current,frame2469,playerPos.add(0,30,0),4),
                "距离顺延锚点超过 24 格后观察票据仍然有效");
        LogUtils.getLogger().info("M65B1_ARMROOT_LEASE from={} to={} cols={} owner={}",
                armAnchor.toShortString(),torsoSite.toShortString(),columns.size(),moved.owner(4));
        h.succeed();
    }
}
