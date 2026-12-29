package io.github.resetsai.witherstorm.flex;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.ProjectileImpactEvent;
import net.neoforged.neoforge.event.level.ExplosionEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class StormShotEdgeTests {
    private static final BlockPos SITE=new BlockPos(72712,280,-264);
    private static final Vec3 AIM=Vec3.atCenterOf(SITE);
    private static final Vec3 SOUTH=new Vec3(0,0,22);
    private static final Vec3 DIAGONAL=new Vec3(9,0,17);
    private static final Vec3 GRAZE=new Vec3(21,0,7);
    private static final BlockState STONE=Blocks.STONE.defaultBlockState();
    private static final BlockState SLAB=Blocks.STONE_SLAB.defaultBlockState();
    private static final BlockState AIR=Blocks.AIR.defaultBlockState();
    private final UUID stage=UUID.randomUUID();
    private ServerLevel level;
    private ServerPlayer op;
    private GameTestHelper h;
    private int starts,events;
    private BlockPos intrusive;

    @SubscribeEvent public void start(ExplosionEvent.Start e) {
        if (e.getExplosion().getIndirectSourceEntity()!=op) return;
        starts++;
        if (intrusive!=null) level.setBlock(intrusive,SLAB,18);
    }
    @SubscribeEvent public void impact(ProjectileImpactEvent e) {
        if (e.getProjectile().getOwner()==op) events++;
    }

    private void actual(String name,Vec3 aim,double dz,BlockPos obstacle,BlockState shape,
                        boolean delayed,boolean success) {
        starts=events=0;
        intrusive=delayed?obstacle:null;
        level.setBlock(SITE,STONE,18);
        if (!delayed) level.setBlock(obstacle,shape,18);
        try {
            var origin=AIM.subtract(aim).add(0,0,dz);
            var shot=StormShot.launch(op,stage,1,origin,aim.normalize(),SITE,true,false);
            h.assertTrue(shot!=null,"No shot "+name);
            var probe=StormShotSweep.scan(level,origin,shot.velocity(),8,SITE);
            h.assertTrue(!shot.tick(level,stage,1) && shot.age()==1,"Missed both objects "+name);
            LogUtils.getLogger().info("SHOT_EDGE {} scan={} fraction={} hit={} terminal={} events={} starts={} exploded={}",
                    name,probe.passive()?"passive":probe==StormShotSweep.UNKNOWN?"unknown":"regular",probe.fraction(),
                    shot.impact(),shot.state(),events,starts,shot.exploded());
            h.assertTrue(shot.state()==StormShot.State.HIT && shot.exploded()==success
                    && level.getBlockState(SITE)==(success?AIR:STONE),"Wrong terrain "+name);
            if (!success || shape!=STONE) h.assertTrue(level.getBlockState(obstacle)==shape,"Lost obstruction "+name);
            h.assertTrue(starts==(success||delayed?1:0),"Unexpected blast event "+name);
            h.assertTrue(events==(probe.passive()?0:1),"Callbacks "+name);
            if (!success && !delayed && !probe.passive()) {
                h.assertTrue(probe.hit() instanceof BlockHitResult b && b.getBlockPos().equals(obstacle),
                        "Passed the obstacle "+name);
            }
            if (name.startsWith("grazing")) h.assertTrue(probe.passive()
                    && probe.hit() instanceof BlockHitResult hit && hit.getBlockPos().equals(obstacle)
                    && Math.abs(shot.position().distanceTo(origin)-Math.sqrt(2.5))<1e-9,"Wrong rim "+name);
            int priorEvents=events;
            h.assertTrue(!shot.tick(level,stage,1) && events==priorEvents,"Hit replayed");
        } finally {
            level.setBlock(SITE,AIR,18);
            level.setBlock(obstacle,AIR,18);
            intrusive=null;
        }
    }

    private void flight() {
        var side=SITE.offset(4,8,-8);
        var lip=SITE.offset(-11,8,-15);
        // At exactly (dx,dz)=(1.5,.5), the entering X and exiting Z slabs
        // meet once. Normalizing 18:6 produces different last bits on Java 21.
        actual("grazing",new Vec3(18,0,6),0,SITE.offset(-8,8,-14),SLAB,false,false);
        actual("grazingFlipped",new Vec3(-18,0,6),0,SITE.offset(8,8,-14),SLAB,false,false);
        actual("corner",GRAZE,0,lip,SLAB,false,false);
        actual("nearer",GRAZE,-.00001,lip,SLAB,false,false);
        actual("farther",GRAZE,.00001,lip,SLAB,false,true);
        // The X-facing side and Z-facing target enter together: the
        // moving centre is four blocks west and eight north of SITE.
        actual("side",DIAGONAL,0,side,SLAB,false,false);
        actual("reverse",new Vec3(-9,0,17),0,SITE.offset(-4,8,-8),SLAB,false,false);
        actual("callback",DIAGONAL,0,side,SLAB,true,false);
        actual("pillar",DIAGONAL,0,side,STONE,false,false);
        actual("wall",SOUTH,0,SITE.east(4),STONE,false,true);
        actual("crossing-wall",DIAGONAL,0,SITE.east(3),STONE,false,true);
        actual("rear",DIAGONAL,0,side.east(),SLAB,false,true);
        actual("base",SOUTH,0,SITE.below(),Blocks.BEDROCK.defaultBlockState(),false,true);
        actual("glass",SOUTH,0,SITE.east(4),Blocks.GLASS.defaultBlockState(),false,true);
        actual("side-support",DIAGONAL,0,side,Blocks.OBSIDIAN.defaultBlockState(),false,false);
        actual("machine",SOUTH,0,SITE.east(4),Blocks.BARREL.defaultBlockState(),false,false);
        actual("slab",SOUTH,0,SITE.offset(5,8,0),SLAB,false,false);
    }

    private static final Vec3 CORNER=Vec3.atLowerCornerOf(SITE);

    private void surface(String name,BlockState block,double y,double face,double step) {
        level.setBlock(SITE,block,18);
        try {
            Vec3 from=CORNER.add(.5,y,step<=16?-15:-24);
            var probe=StormShotSweep.scan(level,from,new Vec3(0,0,step),8,SITE.north());
            if (Double.isNaN(face)) {
                h.assertTrue(probe==StormShotSweep.CLEAR,"Blocked empty part "+name);
                return;
            }
            double distance=face+SITE.getZ()-8-from.z;
            h.assertTrue(probe.hit() instanceof BlockHitResult b && b.getBlockPos().equals(SITE)
                    && b.getDirection()==Direction.NORTH && !probe.passive()
                    && b.getLocation().z==face+SITE.getZ()
                    && Math.abs(probe.fraction()*step-distance)<1e-9,"Skipped "+name+" "+probe);
        } finally {
            level.setBlock(SITE,AIR,18);
        }
    }

    private void sections() {
        var stair=Blocks.STONE_STAIRS.defaultBlockState();
        var upper=SLAB.setValue(SlabBlock.TYPE,SlabType.TOP);
        for (int speed:new int[]{16,48}) {
            surface("lower",SLAB,8.5,0,speed);
            surface("lower-gap",SLAB,8.50001,Double.NaN,speed);
            surface("upper",upper,-7.5,0,speed);
            surface("upper-gap",upper,-7.50001,Double.NaN,speed);
            surface("riser",stair.setValue(StairBlock.FACING,Direction.SOUTH),8.75,.5,speed);
            surface("reverse",stair.setValue(StairBlock.FACING,Direction.NORTH),8.75,0,speed);
            surface("carpet",Blocks.WHITE_CARPET.defaultBlockState(),8.0625,0,speed);
            surface("carpet-gap",Blocks.WHITE_CARPET.defaultBlockState(),8.06251,Double.NaN,speed);
            surface("bars",Blocks.IRON_BARS.defaultBlockState(),.5,.4375,speed);
            surface("fence",Blocks.OAK_FENCE.defaultBlockState(),9.375,.375,speed);
            surface("fence-gap",Blocks.OAK_FENCE.defaultBlockState(),9.50001,Double.NaN,speed);
        }
    }

    private void aperture() {
        // Seventeen clear cells across. The half-block lip and the roof
        // close exactly the remaining half block on opposite sides.
        var ring=new java.util.ArrayList<BlockPos>();
        try {
            for (int x=-9;x<=9;x++) for (int y=-9;y<=9;y++) {
                if (Math.max(Math.abs(x),Math.abs(y))!=9) continue;
                var at=SITE.offset(x,y,0);
                ring.add(at);
                level.setBlock(at,STONE,18);
            }
            var p=AIM.add(0,0,-15);
            var step=new Vec3(0,0,16);
            h.assertTrue(StormShotSweep.scan(level,p,step,8,SITE)==StormShotSweep.CLEAR,"Blocked open gate");
            var lip=SITE.below(8);
            ring.add(lip);
            level.setBlock(lip,SLAB,18);
            h.assertTrue(StormShotSweep.scan(level,p,step,8,SITE).hit() instanceof BlockHitResult hit
                    && hit.getBlockPos().equals(lip),"Missed lower lip");
            h.assertTrue(StormShotSweep.scan(level,p.add(0,.00001,0),step,8,SITE)==StormShotSweep.CLEAR,"No clearance");
            var roof=SITE.above(8);
            ring.add(roof);
            level.setBlock(roof,SLAB.setValue(SlabBlock.TYPE,SlabType.TOP),18);
            h.assertTrue(StormShotSweep.scan(level,p.add(0,.00001,0),step,8,SITE).hit() instanceof BlockHitResult hit
                    && hit.getBlockPos().equals(roof),"Missed overhang");
        } finally {
            for (var at:ring) level.setBlock(at,AIR,18);
        }
    }

    private void sample() {
        var random=new java.util.Random(712280L);
        int hits=0,clear=0;
        double largest=0;
        var stair=Blocks.STONE_STAIRS.defaultBlockState();
        for (var state:new BlockState[]{SLAB,SLAB.setValue(SlabBlock.TYPE,SlabType.TOP),stair,
                stair.setValue(StairBlock.FACING,Direction.SOUTH),Blocks.WHITE_CARPET.defaultBlockState(),
                Blocks.IRON_BARS.defaultBlockState(),Blocks.OAK_FENCE.defaultBlockState(),Blocks.CAULDRON.defaultBlockState()}) {
            level.setBlock(SITE,state,18);
            try {
                var shape=state.getCollisionShape(level,SITE).toAabbs();
                h.assertTrue(!shape.isEmpty(),"Missing native shape");
                for (int i=0;i<48;i++) {
                    // Always start outside, never depend on vanilla's boundary/inside convention.
                    var p=AIM.add(random.nextDouble(-12,12),random.nextDouble(-12,12),-14);
                    var v=new Vec3(random.nextDouble(-1,1),random.nextDouble(-.6,.6),1)
                            .normalize().scale(i%2==0?16:24);
                    double first=Double.POSITIVE_INFINITY;
                    for (var box:shape) {
                        var clip=box.move(SITE).inflate(8).clip(p,p.add(v));
                        if (clip.isPresent()) first=Math.min(first,clip.get().distanceTo(p));
                    }
                    var scan=StormShotSweep.scan(level,p,v,8,SITE);
                    if (!Double.isFinite(first)) {
                        h.assertTrue(scan==StormShotSweep.CLEAR,"Wrong side "+state+" "+i);
                        clear++;
                    } else {
                        h.assertTrue(scan.hit() instanceof BlockHitResult b && b.getBlockPos().equals(SITE)
                                && !scan.passive(),"Unconfirmed contact "+state+" "+i);
                        largest=Math.max(largest,Math.abs(first-scan.fraction()*v.length()));
                        hits++;
                    }
                }
            } finally {
                level.setBlock(SITE,AIR,18);
            }
        }
        h.assertTrue(hits>0 && clear>0 && largest<1e-8,"Shape reference error");
        LogUtils.getLogger().info("SHOT_SOLIDS hit={} clear={} maxError={}",hits,clear,largest);
    }

    private void run(GameTestHelper helper) {
        h=helper;
        level=h.getLevel();
        h.assertTrue(level.getServer() instanceof GameTestServer,"Disposable GameTest only");

        for (int x=-3;x<=2;x++) for (int z=-3;z<=2;z++)
            level.getChunk((SITE.getX()>>4)+x,(SITE.getZ()>>4)+z);
        for (var p:BlockPos.betweenClosed(SITE.offset(-15,-12,-18),SITE.offset(15,12,13)))
            h.assertTrue(level.getBlockState(p).is(Blocks.AIR),"Fixture occupied");
        var storage=level.getDataStorage();
        var previous=storage.get(StormStage.FACTORY,StormStage.FILE);
        var tag=new CompoundTag();
        tag.putInt("Format",1);
        tag.putUUID("Id",stage);
        tag.putLong("Origin",SITE.offset(-9000,-150,0).asLong());
        tag.putString("Mode","LIVE");
        tag.putInt("Divisor",1);
        tag.putLong("Epoch",1);
        tag.put("Targeting",new StormPolicy(stage,null).save());
        op=new FakePlayer(level,new GameProfile(UUID.randomUUID(),"EdgeTrial")) {
            @Override protected int getPermissionLevel() { return 2; }
        };
        op.setPos(Vec3.atCenterOf(SITE).add(35,0,0));
        op.setGameMode(GameType.CREATIVE);
        level.addNewPlayer(op);
        var rules=level.getGameRules();
        boolean grief=rules.getBoolean(GameRules.RULE_MOBGRIEFING);
        boolean drops=rules.getBoolean(GameRules.RULE_DOBLOCKDROPS);
        NeoForge.EVENT_BUS.register(this);
        try {
            storage.set(StormStage.FILE,StormStage.read(tag,level.registryAccess()));
            StormAssets.load().join();
            StormStage.update(level);
            // Every scenario runs synchronously and cleans up before the next world tick.
            rules.getRule(GameRules.RULE_DOBLOCKDROPS).set(false,level.getServer());
            rules.getRule(GameRules.RULE_MOBGRIEFING).set(true,level.getServer());
            flight();
            sections();
            aperture();
            sample();
        } finally {
            NeoForge.EVENT_BUS.unregister(this);
            rules.getRule(GameRules.RULE_DOBLOCKDROPS).set(drops,level.getServer());
            rules.getRule(GameRules.RULE_MOBGRIEFING).set(grief,level.getServer());
            level.removePlayerImmediately(op,Entity.RemovalReason.DISCARDED);
            storage.set(StormStage.FILE,previous);
        }
        h.succeed();
    }

    @GameTest(template="joint",batch="shotEdge",timeoutTicks=150)
    public static void cornerAndOverhang(GameTestHelper h) {
        new StormShotEdgeTests().run(h);
    }
}
