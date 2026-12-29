package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.UUID;
import io.github.resetsai.witherstorm.flex.motion.StormScore;
import io.github.resetsai.witherstorm.flex.skin.StormPatch;
import io.github.resetsai.witherstorm.flex.volume.StormEdits;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class StormPatchTests {
    private static final BlockPos MARK=new BlockPos(-949,-334,245);

    @GameTest(template="joint")
    public static void boundedColumns(GameTestHelper h) {
        int single=0,pairs=0,four=0;
        for(int x=-24;x< -8;x++) for(int z=-8;z<8;z++) {
            var site=new BlockPos(x,-334,z);
            var expected=new java.util.HashSet<net.minecraft.world.level.ChunkPos>();
            for(int i=-7;i<=7;i++) for(int j=-7;j<=7;j++)
                expected.add(new net.minecraft.world.level.ChunkPos(site.offset(i,0,j)));
            var columns=StormLandingLease.columns(site);
            h.assertTrue(columns.equals(expected),"Wrong negative boundary "+site);
            switch (columns.size()) {
                case 1 -> single++;
                case 2 -> pairs++;
                case 4 -> four++;
                default -> h.fail("Unexpected ticket count");
            }
        }
        h.assertTrue(single==4 && pairs==56 && four==196,"Column distribution");
        h.succeed();
    }

    @GameTest(template="joint",timeoutTicks=300)
    public static void cyclicEntityAdmission(GameTestHelper h) {
        var visitors=new StormWorkset.Visitors();
        var actors=new ArrayList<net.minecraft.world.entity.Entity>();
        for (int i=0;i<257;i++) {
            var actor=EntityType.ITEM.create(h.getLevel());
            actor.setUUID(new UUID(i-128L,i));
            actors.add(actor);
        }
        var reached=new java.util.HashSet<UUID>();
        for (int i=0;i<65;i++) {
            for (var e:actors) visitors.submit(e);
            h.assertTrue(visitors.size()==4,"Unbounded pending queue");
            UUID last=null;
            while (visitors.size()>0) {
                last=visitors.poll().getUUID();
                reached.add(last);
            }
            visitors.finish(last);
        }
        h.assertTrue(reached.size()==257,"Fixed visitation order starved a candidate");
        LogUtils.getLogger().info("PATCH_FAIR reached={} probesPerTick=4 batches=65",reached.size());
        h.succeed();
    }

    @GameTest(template="joint",timeoutTicks=300)
    public static void largeCoordinatesMovingArm(GameTestHelper h) {
        var rig=StormAssets.load().join();
        var material=new StormEdits(rig.design().volume());
        var bounds=StormSupport.area(MARK);
        var base=material.window(StormPatch.halo(bounds));
        var entry=StormFixtures.encode(MARK.above(),Blocks.STONE_SLAB.defaultBlockState(),bounds);
        var added=StormFixtures.read(base,new long[]{entry});
        h.assertTrue(added!=null && MARK.equals(added.site) && added.group(MARK.above())==2,"Attachment");
        var cells=StormFixtures.read(base,new long[0]);
        UUID id=UUID.randomUUID();
        var root=new BlockPos(1000,480,160);
        var frame=rig.frame(StormScore.sample(2371,StormScore.idle()));
        var first=new StormSupport(id,2371,1,root,frame,cells);
        var actual=StormFloor.material(first);
        h.assertTrue(actual!=null,"Missing arm");
        // A 4-to-6 packet burst may be replayed as adjacent poses without changing the
        // server's acceptance horizon. No inferred leg if a packet or material is missing.
        var chain=new ArrayList<StormSupport>();
        for (int tick=2466;tick<=2471;tick++) chain.add(new StormSupport(id,tick,1,root,
                rig.frame(StormScore.sample(tick,StormScore.idle())),cells));
        h.assertTrue(StormSupport.catchUp(chain,chain.getFirst(),chain.get(4),chain.getLast()),"Batch gap");
        chain.remove(3);
        h.assertTrue(!StormSupport.catchUp(chain,chain.getFirst(),chain.get(3),chain.getLast()),"Missing leg");
        var extended=new StormSupport(id,2371,2,root,frame,added);
        var corner=extended.corner(MARK.above(),7);
        h.assertTrue(extended.attachmentBounds().contains(corner)
                && first.attachmentBounds()==null,"Moving attachment frame");
        double worst=0;

        var inside=Vec3.atLowerCornerOf(MARK).add(.29,.77,.53);
        for (int delta:new int[]{0,1_000_000,-1_000_000,29_990_000,-29_990_000}) {
            var shifted=root.offset(delta,0,-delta);
            StormChart prev=null;
            for (int tick=2371;tick<=2375;tick++) {
                var f=rig.frame(StormScore.sample(tick,StormScore.idle()));
                var s=new StormSupport(id,tick,1,shifted,f,cells);
                var chart=new StormChart(s,actual);
                if (prev!=null) h.assertTrue(prev.positive(actual,chart),"Fold at "+tick);
                var mapped=chart.project(inside.x,inside.y,inside.z);
                var back=chart.inverseInCell(mapped,MARK);
                h.assertTrue(back!=null,"Missing inverse");
                worst=Math.max(worst,inside.distanceTo(back));
                prev=chart;
            }
        }
        h.assertTrue(worst<1e-6,"Roundtrip error "+worst);
        LogUtils.getLogger().info("PATCH_PRECISION group=2 testPts=25 maxError={}",worst);
        h.succeed();
    }

    /** GT omits data-pack dimensions. Reproduce the exact same authored volume in an isolated
     * flat-world envelope at a legal build height. No fixture chunk is loaded by the query. */
    @GameTest(template="joint",timeoutTicks=300)
    public static void autonomousArmSource(GameTestHelper h) {
        var world=h.getLevel();
        if (!(world.getServer() instanceof GameTestServer)) throw new IllegalStateException("GT only");
        var rig=StormAssets.load().join();
        var volume=rig.design().volume();
        var stage=new StormPacket(UUID.randomUUID(),world.getGameTime(),BlockPos.ZERO,1,
                StormPacket.Mode.BIND,0,StormScore.idle(),StormScore.idle());
        var work=new StormWorkset(new StormSupport.Source(world,world,stage,rig.rest(),null));
        var palette=StormGenerator.states(volume);
        var far=StormSupport.area(new BlockPos(25_000_000,104,25_000_000));
        var manager=world.getChunkSource();
        int loaded=manager.getLoadedChunksCount();
        h.assertTrue(!StormSupport.Source.ready(world,far) && loaded==manager.getLoadedChunksCount(),
                "Probing forced a missing source");
        var edits=new ArrayList<BlockPos>();
        var a=new BlockPos(-1926,109,138);
        var b=new BlockPos(-2096,169,159);
        try {
            for (var site:new BlockPos[]{a,b}) {
                h.assertTrue(volume.groupAt(site.getX(),site.getY(),site.getZ())==2,"Group of "+site);
                var halo=StormPatch.halo(StormSupport.area(site));
                for (int z=halo.z0();z<halo.z1();z++) for (int x=halo.x0();x<halo.x1();x++)
                    for (int y=halo.y0();y<halo.y1();y++) {
                        var pos=new BlockPos(x,y,z);
                        var state=palette[volume.stateAt(x,y,z)];
                        h.assertTrue(world.isEmptyBlock(pos),"Fixture not empty");
                        if (!state.isAir()) {
                            edits.add(pos);
                            h.assertTrue(world.setBlock(pos,state,18),"Write arm");
                        }
                    }

                // Fixed update order with more distant items than the old queue could fit.
                work.update(stage,rig.rest());
                for (int i=0;i<257;i++) {
                    var remote=EntityType.ITEM.create(world);
                    remote.setPos(-5900+i,50,-5770);
                    work.note(remote);
                }
                h.assertTrue(work.queued()==0,"Remote entities consumed the local probe budget");
                var actor=EntityType.PIG.create(world);
                var buried=EntityType.COW.create(world);
                buried.setPos(Vec3.atCenterOf(site).add(0,-1,0));
                work.note(buried);
                work.update(stage,rig.rest());
                h.assertTrue(work.nearest(buried.position())==null,"Inside activation");
                actor.setPos(Vec3.atCenterOf(site).add(0,1.3,0));
                actor.noPhysics=true;
                work.note(actor);
                work.update(stage,rig.rest());
                h.assertTrue(work.get(site)==null,"noPhysics acquired a chart");
                actor.noPhysics=false;
                work.note(actor);
                work.update(stage,rig.rest());
                var visible=work.nearest(actor.position());
                h.assertTrue(visible!=null && visible==work.get(site),"No source at "+site);
                h.assertTrue(visible.accepted.state(site)>0,"Missing actual arm");
            }
            work.invalidate(a);
            world.setBlock(a,Blocks.AIR.defaultBlockState(),18);
            h.assertTrue(work.get(a).accepted==null && work.get(b).accepted!=null,"Non-local invalidation");
            work.update(stage,rig.rest());
            h.assertTrue(work.get(a).accepted.state(a)==0,"Retained phantom support");
            work.invalidate(a);
            world.setBlock(a,palette[volume.stateAt(a.getX(),a.getY(),a.getZ())],18);
            work.update(stage,rig.rest());
            h.assertTrue(work.get(a).accepted.state(a)>0,"Restore not seen");
            var head=a.above();
            var reach=new net.minecraft.world.phys.AABB(head);
            h.assertTrue(!work.attachmentsIn(reach),"Phantom fixture");
            work.invalidate(head);
            world.setBlock(head,Blocks.PISTON.defaultBlockState(),18);
            edits.add(head);
            work.update(stage,rig.rest());
            h.assertTrue(work.attachmentsIn(reach)
                    && !work.attachmentsIn(reach.move(8,0,0)),"Temporary machine footprint");
            work.invalidate(head);
            world.setBlock(head,Blocks.AIR.defaultBlockState(),18);
            work.update(stage,rig.rest());
            h.assertTrue(!work.attachmentsIn(reach),"Stale machine footprint");
            work.invalidate(head);
            world.setBlock(head,Blocks.BARREL.defaultBlockState(),18);
            work.update(stage,rig.rest());
            var patch=work.get(a).accepted;
            h.assertTrue(patch.realState(head).is(Blocks.BARREL) && patch.group(head)==2
                    && patch.cells().getBlockEntity(head)==null && world.getBlockEntity(head)!=null,
                    "Server lost native storage or published an inventory");
            var eye=Vec3.atCenterOf(head).add(0,3,0);
            var hit=StormNativeAim.geometry(patch,eye,Vec3.atCenterOf(a));
            h.assertTrue(hit!=null && hit.pos().equals(head) && hit.face()==net.minecraft.core.Direction.UP,
                    "Container not ahead of authored skin");
            var press=new StormNativePress(patch.id(),patch.epoch(),patch.tick(),patch.revision(),a,
                    head,hit.face(),0,1);
            h.assertTrue(press.matches(patch),"Local hit");
            work.invalidate(head);
            world.setBlock(head,Blocks.AIR.defaultBlockState(),18);
            work.update(stage,rig.rest());
            var renewed=work.get(a).accepted;
            var through=StormNativeAim.geometry(renewed,eye,Vec3.atCenterOf(a));
            h.assertTrue(!press.matches(renewed) && through!=null && through.pos().equals(a),
                    "Stale click or phantom storage");
            var chest=Blocks.CHEST.defaultBlockState();
            work.invalidate(head);
            world.setBlock(head,chest,18);
            work.update(stage,rig.rest());
            var attached=work.get(a).accepted;
            h.assertTrue(StormStorage.isolated(world,head,chest)
                    && StormStorage.matches(chest,world.getBlockEntity(head))
                    && !StormStorage.matches(chest,null)
                    && !StormStorage.matches(Blocks.BARREL.defaultBlockState(),world.getBlockEntity(head)),
                    "Real single storage ownership");
            var single=StormNativeAim.geometry(attached,eye,Vec3.atCenterOf(a));
            h.assertTrue(single!=null && single.pos().equals(head)
                    && single.face()==net.minecraft.core.Direction.UP
                    && Math.abs(single.world().y-head.getY()-.875)<1.e-6
                    && attached.cells().getBlockEntity(head)==null,"Chest outline, raw contents or identity");
            h.assertTrue(!StormFixtures.supported(chest.setValue(
                    net.minecraft.world.level.block.ChestBlock.TYPE,net.minecraft.world.level.block.state.properties.ChestType.LEFT))
                    && !StormFixtures.supported(chest.setValue(net.minecraft.world.level.block.ChestBlock.WATERLOGGED,true))
                    && !StormFixtures.supported(Blocks.TRAPPED_CHEST.defaultBlockState()),"Unsafe chest state");
            h.assertTrue(world.isEmptyBlock(head.above()),"Occupied test chamber");
            edits.add(head.above());
            world.setBlock(head.above(),Blocks.STONE.defaultBlockState(),18);
            h.assertTrue(!StormStorage.isolated(world,head,chest),"Blocked lid accepted");
            world.setBlock(head.above(),Blocks.AIR.defaultBlockState(),18);
            var adjacent=java.util.stream.Stream.of(head.east(),head.west(),head.north(),head.south())
                    .filter(world::isEmptyBlock).findFirst().orElseThrow();
            edits.add(adjacent);
            world.setBlock(adjacent,chest,18);
            h.assertTrue(!StormStorage.isolated(world,head,chest),"Adjacent chest accepted");
            world.setBlock(adjacent,Blocks.AIR.defaultBlockState(),18);
            world.setBlock(head,Blocks.AIR.defaultBlockState(),18);
            work.invalidate(head);
            work.update(stage,rig.rest());
            LogUtils.getLogger().info("PATCH_CHEST single=true top=.875 isolated=true blocked=deny paired=deny");
            work.invalidate(a);
            world.setBlock(a,Blocks.BARREL.defaultBlockState(),18);
            work.update(stage,rig.rest());
            h.assertTrue(work.get(a)==null && world.getBlockEntity(a)!=null,
                    "Unknown block entity granted support or damaged");
            world.setBlock(a,palette[volume.stateAt(a.getX(),a.getY(),a.getZ())],18);
            var fresh=EntityType.COW.create(world);
            fresh.setPos(Vec3.atCenterOf(a).add(0,1.3,0));
            work.note(fresh);
            work.update(stage,rig.rest());
            h.assertTrue(work.get(a)!=null && work.get(a).accepted!=null,"Missing reacquisition");
            work.unloaded(world.getChunkAt(a));
            h.assertTrue(work.get(a).accepted==null && work.get(b).accepted!=null,"Unload");
            var expired=work.get(b);
            expired.touched=world.getGameTime()-StormWorkset.TTL-1;
            work.update(stage,rig.rest());
            h.assertTrue(work.get(b)==null && expired.accepted==null,"Idle source retained contacts");
            for (var c:expired.chunks) h.assertTrue(c==null,"Rated-out source held a chunk");
            // A single BIND patch ends 6.5 blocks past the initial centre. Offer
            // another real same-chart witness 4 cells away, entirely in loaded columns.
            var next=a.offset(-1,0,4);
            var prior=StormPatch.halo(StormSupport.area(a));
            var extra=StormPatch.halo(StormSupport.area(next));
            for(int z=extra.z0();z<extra.z1();z++) for(int x=extra.x0();x<extra.x1();x++)
                for(int y=extra.y0();y<extra.y1();y++) {
                    if (prior.contains(x,y,z)) continue;
                    var p=new BlockPos(x,y,z);
                    var state=palette[volume.stateAt(x,y,z)];
                    h.assertTrue(world.isEmptyBlock(p),"Occupied neighbouring fixture");
                    if (!state.isAir()) {
                        edits.add(p);
                        h.assertTrue(world.setBlock(p,state,18),"Write neighbour");
                    }
                }
            var visitor=EntityType.SHEEP.create(world);
            visitor.setPos(Vec3.atCenterOf(next).add(0,1.3,0));
            work.note(visitor);
            work.update(stage,rig.rest());
            h.assertTrue(work.get(next)!=null && work.nearest(visitor.position())==work.get(next)
                    && work.nearest(fresh.position())==work.get(a),"Non-destructive handover");
            work.invalidate(next);
            h.assertTrue(work.get(a).accepted==null && work.get(next).accepted==null,
                    "Changed shared surface retained a contact");
            work.update(stage,rig.rest());
            h.assertTrue(work.nearest(visitor.position())==work.get(next),"Failed overlap recovery");
            LogUtils.getLogger().info("PATCH_HANDOVER old={} next={} sharedInvalidation=true",
                    a.toShortString(),next.toShortString());
            LogUtils.getLogger().info("PATCH_AUTONOMOUS group=2 windows=2 invalidated=1 restored=1"
                    +" unknown=refused ttl=released machine=protected-then-cleared");
        } finally {
            for (var p:edits) world.setBlock(p,Blocks.AIR.defaultBlockState(),18);
        }
        h.succeed();
    }
}
