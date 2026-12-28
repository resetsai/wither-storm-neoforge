package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.Container;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.CommonHooks;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.level.BlockDropsEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class OrbitFieldTests {
    private abstract static class Site extends RigFixture {
        final List<ItemEntity> drops = new ArrayList<>();
        final List<BlockPos> blocks = new ArrayList<>();
        final Vec3 center;
        final OrbitIndex index = new OrbitIndex(world);
        final OrbitField field = new OrbitField(index);
        int elapsed;

        Site(GameTestHelper h,int index) {
            super(h,index);
            center = Vec3.atCenterOf(anchor.offset(4,16,3));
        }

        ItemEntity drop(Vec3 at,Item type) { return drop(at,type,7); }

        ItemEntity drop(Vec3 at,Item type,int count) {
            var item = new ItemEntity(world,at.x,at.y-.125,at.z,new ItemStack(type,count),0,0,0);
            h.assertTrue(world.addFreshEntity(item),"Did not add test item");
            drops.add(item);
            return item;
        }

        void stone(BlockPos pos) {
            h.assertTrue(world.isEmptyBlock(pos) && world.setBlockAndUpdate(pos,Blocks.STONE.defaultBlockState()),
                    "Obstruction at test site "+pos);
            blocks.add(pos);
        }

        @Override void cleanup() {
            field.clear();
            index.close();
            drops.forEach(ItemEntity::discard);
            blocks.forEach(p -> world.removeBlock(p,false));
        }
    }

    @GameTest(batch = "orbit",template = "joint",timeoutTicks = 600)
    public static void realOrbit(GameTestHelper h) {
        new Site(h,250) {
            ItemEntity cargo, donor;
            UUID id;
            int captured, release, transfer, units;
            double turn, start, min = Double.MAX_VALUE;
            Vec3 previous;

            @Override boolean sample() {
                int t = ++elapsed;
                if (t==1) {
                    cargo = drop(center.add(4.2,-1,0),Items.ANDESITE);
                    id = cargo.getUUID();
                }
                var item = donor==null ? cargo : donor;
                var before = item.position();
                var result = field.tick(world,List.of(center),candidate -> {
                    if (candidate!=donor) return false;
                    h.assertTrue(candidate.getBoundingBox().getCenter().distanceTo(center)<1.6,"Remote transfer");
                    // The caller, not the field, owns the single transfer.
                    candidate.getItem().shrink(1);
                    units++;
                    return true;
                });
                h.assertTrue(before.equals(item.position()),"Field moved entity outside vanilla tick");
                h.assertTrue(world.getEntity(id)==cargo && cargo.getItem().getCount()==7
                        && Math.abs(cargo.getAge()-t)<=2,"Original identity, count or age changed at "+t);
                if (t==1) h.assertTrue(result.active()==1 && field.controls(cargo),"No capture "+result);
                if (result.captured()>0) captured+=result.captured();
                var displacement = cargo.getBoundingBox().getCenter().subtract(center);
                if (t==1) start = displacement.length();
                if (release==0 && result.orbiting()==1) {
                    double distance = displacement.horizontalDistance();
                    h.assertTrue(distance>1.12 && distance<1.53 && Math.abs(displacement.y)<.33,"Lost orbit "+displacement);
                    min = Math.min(min,distance);
                    var radial = displacement.multiply(1,0,1);
                    if (previous!=null) turn+=Math.atan2(previous.x*radial.z-previous.z*radial.x,previous.dot(radial));
                    previous = radial;
                }
                if (result.released()>0) {
                    h.assertTrue(release==0 && !field.controls(cargo) && result.active()==0,"Second release");
                    var move = cargo.getDeltaMovement().multiply(1,0,1);
                    h.assertTrue(move.length()>.19 && Math.abs(displacement.dot(move))<1e-6,
                            "Release not tangential "+move);
                    release = t;
                }
                if (release==0) return false;
                h.assertTrue(!field.controls(cargo),"Immediate recapture");
                if (t==release+5) {
                    h.assertTrue(displacement.length()>min+.27 && displacement.length()<5,"No launch or cooldown control");
                    donor = drop(center.add(-3,0,0),Items.GRANITE);
                }
                if (result.healed()>0) {
                    h.assertTrue(!field.controls(donor) && units==1 && t>release+7,"Duplicate callback");
                    transfer = t;
                }
                if (transfer==0 || t<transfer+6) return false;
                h.assertTrue(start>4 && turn>Math.PI*2 && min<1.4 && captured==2 && field.active()==0
                        && donor.isAlive() && units==1 && donor.getItem().getCount()==6,"Bad conservation or turn "+turn);
                LogUtils.getLogger().info("ORBIT_REAL initial={} min={} radians={} release={} donor={} age={} stack=7+6+1",
                        start,min,turn,release,transfer,cargo.getAge());
                return true;
            }
        }.run(550);
    }

    @GameTest(batch = "orbit",template = "joint",timeoutTicks = 450)
    public static void protectedAndDeflected(GameTestHelper h) {
        new Site(h,251) {
            @Override boolean sample() {
                var out = center.add(2,0,0);
                var gem = drop(out,Items.DIAMOND);
                var custom = drop(out,Items.STONE);
                custom.getItem().set(DataComponents.CUSTOM_NAME,Component.literal("Keep"));
                var locked = drop(out,Items.COBBLESTONE);
                var owner = UUID.randomUUID();
                locked.setTarget(owner);
                var player = PlayerFixture.make(world,"DroppedBy");
                var tossed = drop(out,Items.DIRT);
                var saved = new CompoundTag();
                tossed.addAdditionalSaveData(saved);
                saved.putUUID("Thrower",player.getUUID());
                tossed.readAdditionalSaveData(saved);
                h.assertTrue(tossed.getOwner()==null,"Thrower unexpectedly resolved");
                drop(out,Items.ANDESITE).getPersistentData().putInt("protected",1);
                drop(out,Items.GRANITE).setDefaultPickUpDelay();
                var denied = drop(out,Items.DEEPSLATE);
                var normal = field.tick(world,List.of(center),p -> p!=denied,i -> { h.fail("Blocked item reached healing"); return false; });
                h.assertTrue(normal.active()==0 && normal.sampled()==7 && drops.stream().allMatch(p -> p.getDeltaMovement().equals(Vec3.ZERO)),
                        "Protected or non-block item moved "+normal);
                var deflect = new OrbitField(index,OrbitField.Config.deflectOnly());
                var result = deflect.tick(world,List.of(center),p -> p!=denied,i -> { h.fail("Blocked item reached healing"); return false; });
                h.assertTrue(result.active()==0 && result.released()==1 && gem.getDeltaMovement().z>.2,
                        "Non-block deflection failed "+result);
                drops.stream().filter(p -> p!=gem).forEach(item ->
                        h.assertTrue(item.getDeltaMovement().equals(Vec3.ZERO),"Protection bypass "+item));
                var after = new CompoundTag();
                tossed.addAdditionalSaveData(after);
                h.assertTrue(owner.equals(locked.getTarget()) && player.getUUID().equals(after.getUUID("Thrower")),
                        "Owner or thrower changed");
                LogUtils.getLogger().info("ORBIT_FILTER samples={} normal=0 deflected=1 protected=6 thrower=offline",normal.sampled());
                return true;
            }
        }.run(400);
    }

    @GameTest(batch = "orbit",template = "joint",timeoutTicks = 450)
    public static void wallsAndSand(GameTestHelper h) {
        new Site(h,252) {
            FallingBlockEntity sand;
            final BlockPos pad = BlockPos.containing(center).offset(-3,-3,0);
            final BlockPos start = pad.above(6);

            @Override boolean sample() {
                int t = ++elapsed;
                if (t==1) {
                    var cell = BlockPos.containing(center);
                    stone(cell.east());
                    stone(cell.west().south());
                    stone(pad);
                    blocks.add(pad.above());
                    drop(center.add(3,0,0),Items.STONE);
                    // Free line to the center, but the next tangent clips the side wall.
                    drop(center.add(-.30,0,1.3),Items.DIRT);
                    h.assertTrue(world.setBlockAndUpdate(start,Blocks.SAND.defaultBlockState()),"Missing falling fixture");
                    sand = FallingBlockEntity.fall(world,start,Blocks.SAND.defaultBlockState());
                    h.assertTrue(sand.isAlive(),"Missing sand entity");
                }
                var result = field.tick(world,List.of(center),item -> { h.fail("Blocked item reached healing"); return false; });
                if (t==1) h.assertTrue(result.blocked()==2 && result.active()==0
                        && drops.stream().allMatch(item -> item.getDeltaMovement().equals(Vec3.ZERO)),
                        "Ray or swept collision ignored "+result);
                if (t<30) return false;
                h.assertTrue(!sand.isAlive() && world.getBlockState(pad.above()).is(Blocks.SAND)
                        && world.isEmptyBlock(start),"Vanilla falling block did not land");
                LogUtils.getLogger().info("ORBIT_COLLISION centerRay=blocked tangentSweep=blocked fallingSand=landed");
                return true;
            }

            @Override void cleanup() {
                if (sand!=null && sand.isAlive()) sand.discard();
                super.cleanup();
            }
        }.run(400);
    }

    @GameTest(batch = "orbit",template = "joint",timeoutTicks = 450)
    public static void boundedSampling(GameTestHelper h) {
        new Site(h,253) {
            final OrbitField limited = new OrbitField(index,new OrbitField.Config(5,1.3,.24,48,80,2,1,3,false));
            final Vec3 distant = center.add(20000,0,10000);
            final List<Vec3> samples = List.of(distant,center,center.add(0,20,0));

            @Override boolean sample() {
                int t = ++elapsed;
                if (t==1) {
                    for (int i=0;i<16;i++) drop(center.add(3,0,0),Items.ANDESITE).setTarget(UUID.randomUUID());
                    drop(samples.getLast().add(3,0,0),Items.STONE);
                }
                h.assertTrue(!world.hasChunkAt(BlockPos.containing(distant)),"Unloaded control forced");
                var result = limited.tick(world,samples,i -> false);
                h.assertTrue(result.queries()<=1 && result.sampled()<=3 && limited.active()<=2,"Unbounded scan");
                h.assertTrue(limited.tick(world,samples,i -> false).queries()==0,"Processed a tick twice");
                if (t==1) h.assertTrue(result.queries()==0,"Unloaded search");
                if (t==2) h.assertTrue(result.sampled()==3 && result.active()==0,"No raw result bound "+result);
                if (t==3) {
                    var live = drops.getLast();
                    h.assertTrue(result.active()==1 && limited.controls(live),"Starved next center "+result);
                    live.setTarget(UUID.randomUUID());
                }
                if (t<4) return false;
                h.assertTrue(result.blocked()==1 && limited.active()==0,"Changed owner still controlled");
                LogUtils.getLogger().info("ORBIT_BOUND unavailable=skipped queries=1 examined=3 crowd=16 nextCenter=ok changedOwner=stop");
                return true;
            }
        }.run(400);
    }

    @GameTest(batch = "orbit",template = "joint",timeoutTicks = 600)
    public static void crowdedQueries(GameTestHelper h) {
        new Site(h,254) {
            final ArrayList<ItemEntity> hits = new ArrayList<>();
            final ThreadMXBean clock = ManagementFactory.getThreadMXBean();
            final boolean cpu = clock.isCurrentThreadCpuTimeSupported() && clock.isThreadCpuTimeEnabled();

            long time() { return cpu ? clock.getCurrentThreadCpuTime() : System.nanoTime(); }

            void compare(String name,Vec3 point,int expectedHits) {
                var bounds = new AABB(point,point).inflate(5);
                long[][] timings = new long[2][128];
                for (int i=-48;i<128;i++) for (int j=0;j<2;j++) {
                    int method = (i+j)&1;
                    hits.clear();
                    long before = time();
                    int charged = 8;
                    if (method==0) world.getEntities(EntityType.ITEM,bounds,p -> true,hits,8);
                    else charged = index.collect(bounds,8,hits,0);
                    long duration = time()-before;
                    h.assertTrue(charged==8 && hits.size()==expectedHits,"Bad query "+name+" "+method);
                    if (i>=0) timings[method][i] = duration;
                }
                for (var values : timings) Arrays.sort(values);
                LogUtils.getLogger().info("ORBIT_PERF crowd=2048 case={} hits={} clock={} samples=128 vanillaNsP50={} vanillaNsP95={} indexNsP50={} indexNsP95={}",
                        name,expectedHits,cpu ? "cpu" : "wall",timings[0][63],timings[0][121],timings[1][63],timings[1][121]);
            }

            @Override boolean sample() {
                var corner = center.add(7.5,6.5,7.5);
                var crowd = center.add(6.5,0,6.5);
                // Same 16^3 section. Even a vanilla 8-result query must skip every miss.
                for (int i=0;i<2048;i++) drop(crowd,Items.COBBLESTONE).setNeverPickUp();
                compare("inside-miss",center,0);
                compare("edge-miss",corner,0);
                compare("edge-hit",corner.add(0,-2,0),8);
                var report = field.tick(world,List.of(center,crowd),i -> false);
                h.assertTrue(report.queries()==2 && report.sampled()==16 && report.active()==0,"Over budget "+report);
                var target = drop(center.add(1.2,0,0),Items.STONE);
                int visits = 0;
                do {
                    visits++;
                    hits.clear();
                    h.assertTrue(index.collect(new AABB(center,center).inflate(5),8,hits,0)==8,"Unbounded cost");
                } while (!hits.contains(target) && visits<=257);
                h.assertTrue(visits==257 && hits.size()==1,"Bad late arrival fairness "+visits);
                LogUtils.getLogger().info("ORBIT_CROWD centers=2 queries={} examined={} active=0 arrivals=2049 visitsToLast={}",
                        report.queries(),report.sampled(),visits);
                return true;
            }
        }.run(550);
    }

    @GameTest(batch = "orbit",template = "joint",timeoutTicks = 550)
    public static void movingEdge(GameTestHelper h) {
        new Site(h,255) {
            final HashSet<Long> sections = new HashSet<>();
            final Vec3 corner = center.add(7.5,6.5,7.5);
            final ArrayList<ItemEntity> hits = new ArrayList<>();
            ItemEntity cargo;
            int queries, maximum;

            @Override boolean sample() {
                if (cargo==null && !world.isPositionEntityTicking(BlockPos.containing(corner.add(2,0,2)))) return false;
                int t = ++elapsed;
                var point = corner.add(-2+.07*t,-.5+.024*t,-1.2+.03*t);
                if (t==1) cargo = drop(point.add(-3.9,-.5,-.2),Items.COBBLESTONE);
                var points = List.of(point,center.add(0,-20,0),center.add(0,20,0),center.add(0,36,0));
                var report = field.tick(world,points,i -> false);
                h.assertTrue(report.queries()==2 && report.sampled()<=16 && report.blocked()==0,"Lost at edge "+report);
                queries+=report.queries();
                maximum = Math.max(maximum,report.sampled());
                hits.clear();
                var pos = cargo.position();
                index.collect(new AABB(pos,pos).inflate(.01),8,hits,0);
                h.assertTrue(hits.size()==1 && hits.getFirst()==cargo && cargo.getItem().getCount()==7,
                        "Stale section or changed stack at "+pos);
                sections.add(SectionPos.asLong(cargo.blockPosition()));
                if (report.released()==0) {
                    h.assertTrue(field.controls(cargo),"Stopped following a moving point");
                    return false;
                }
                h.assertTrue(sections.size()>=4 && t<110 && !field.controls(cargo),"Too few crossed sections "+sections);
                LogUtils.getLogger().info("ORBIT_EDGE centers=4 queries={} maximum={} sections={} release={}",
                        queries,maximum,sections.size(),t);
                return true;
            }
        }.run(500);
    }

    @GameTest(batch = "orbit",template = "joint",timeoutTicks = 450)
    public static void anonymousPlayerDrops(GameTestHelper h) {
        new Site(h,256) {
            @Override boolean sample() {
                var out = center.add(2,0,0);
                var player = PlayerFixture.make(world,"AnonymousDrop");
                PlayerFixture.look(player,out,center);
                var tossed = player.drop(new ItemStack(Items.DIRT),false);
                h.assertTrue(tossed!=null && world.getEntity(tossed.getUUID())==tossed,"Missing toss");
                drops.add(tossed);
                var captured = new ArrayList<ItemEntity>();
                player.captureDrops(captured);
                var death = player.drop(new ItemStack(Items.STONE),true,false);
                player.captureDrops(null);
                h.assertTrue(captured.size()==1 && captured.getFirst()==death
                        && !CommonHooks.onLivingDrops(player,player.damageSources().generic(),captured,false)
                        && world.addFreshEntity(death),"Missing anonymous inventory drop");
                drops.add(death);
                for (var item : drops) {
                    var nbt = new CompoundTag();
                    item.addAdditionalSaveData(nbt);
                    h.assertTrue(!nbt.hasUUID("Thrower") && item.getTarget()==null,"Unexpected explicit protection");
                    item.setNoPickUpDelay();
                    item.setDeltaMovement(Vec3.ZERO);
                }
                var mined = drop(out,Items.GRANITE);
                index.harvest(new BlockDropsEvent(world,BlockPos.containing(out),Blocks.GRANITE.defaultBlockState(),
                        null,List.of(mined),player,ItemStack.EMPTY));
                var loaded = drop(out,Items.DEEPSLATE);
                index.join(new EntityJoinLevelEvent(loaded,world,true));
                drop(out,Items.ANDESITE).getItem().grow(1);
                var result = field.tick(world,List.of(center),i -> false);
                h.assertTrue(result.sampled()==5 && result.captured()==0 &&
                        drops.stream().allMatch(item -> item.getDeltaMovement().equals(Vec3.ZERO)),
                        "Anonymous player, reloaded or mixed stack controlled "+result);
                LogUtils.getLogger().info("ORBIT_ORIGIN anonymousToss=skip anonymousDeath=skip harvest=skip reload=skip mixed=skip");
                return true;
            }
        }.run(400);
    }

    @GameTest(batch = "orbit",template = "joint",timeoutTicks = 650)
    public static void activeBudget(GameTestHelper h) {
        new Site(h,257) {
            final ThreadMXBean clock = ManagementFactory.getThreadMXBean();
            final boolean cpu = clock.isCurrentThreadCpuTimeSupported() && clock.isThreadCpuTimeEnabled();
            final OrbitField busy = new OrbitField(index,new OrbitField.Config(5,1.3,.24,140,80,12,2,8,false));
            final List<Vec3> points = List.of(center.add(-6,0,-6),center.add(6,0,-6),
                    center.add(6,0,6),center.add(-6,0,6));
            final long[] timings = new long[96];
            int maximum;

            long time() { return cpu ? clock.getCurrentThreadCpuTime() : System.nanoTime(); }

            @Override boolean sample() {
                int t = ++elapsed;
                if (t==1) {
                    for (int i=0;i<10;i++) {
                        double angle = (i/4)*2;
                        drop(points.get(i%4).add(2*Math.cos(angle),0,2*Math.sin(angle)),Items.STONE,64);
                    }
                }
                long before = time();
                var result = busy.tick(world,points,i -> false);
                long duration = time()-before;
                maximum = Math.max(maximum,result.sampled());
                h.assertTrue(result.queries()==2 && maximum<=16 && result.blocked()==0,"Over budget "+result);
                if (t<=16) return false;
                h.assertTrue(busy.active()==10 && result.orbiting()==10
                        && drops.stream().allMatch(item -> busy.controls(item) && item.getItem().getCount()==64),
                        "Lost cargo at "+t+" "+result);
                timings[t-17] = duration;
                if (t<112) return false;
                Arrays.sort(timings);
                LogUtils.getLogger().info("ORBIT_ACTIVE centers=4 queries=2 maximum={} active=10 samples=96 clock={} tickNsP50={} tickNsP95={}",
                        maximum,cpu ? "cpu" : "wall",timings[47],timings[91]);
                busy.clear();
                h.assertTrue(busy.active()==0 && drops.stream().allMatch(ItemEntity::isAlive),"Clear destroyed cargo");
                return true;
            }
        }.run(600);
    }

    @GameTest(batch = "orbit",template = "joint",timeoutTicks = 450)
    public static void projectedClearance(GameTestHelper h) {
        new Site(h,258) {
            int accepted;

            void probe(double x,boolean open) {
                var scene = rig.projected();
                var surface = new SurfaceMotion(scene);
                var guarded = new OrbitField(index,OrbitField.Config.defaults(),
                        (from,to,swept) -> scene.pick(from,to)==null && !surface.intersects(swept));
                var source = scene.map.project(x,3.5,-.21);
                var destination = scene.map.project(x,3.5,1.21);
                var cargo = drop(source,Items.STONE);
                h.assertTrue((scene.pick(source,destination)==null)==(x>7),"Check the window fixture");
                var report = guarded.tick(world,List.of(destination),item -> item==cargo,item -> {
                    accepted++;
                    item.getItem().shrink(1);
                    return true;
                });
                h.assertTrue(report.captured()==1 && (open ? report.healed()==1 : report.blocked()==1)
                        && cargo.getItem().getCount()==(open ? 6 : 7),"Bad projected transfer x="+x+" "+report);
            }

            @Override boolean sample() {
                probe(6.5,false);  // wall
                probe(7.5,true);   // window
                probe(7.75,false); // center visible, tangent would catch the rim
                h.assertTrue(accepted==1,"Multiple transfers");
                LogUtils.getLogger().info("ORBIT_PROJECTED wall=blocked window=accepted edge=blocked");
                return true;
            }
        }.run(400);
    }

    @GameTest(batch = "orbit",template = "joint",timeoutTicks = 450)
    public static void nativeLifetimeAndIntake(GameTestHelper h) {
        new Site(h,259) {
            final BlockPos hopper = BlockPos.containing(center).east(3).below();
            ItemEntity expiring, feed;

            @Override boolean sample() {
                int t = ++elapsed;
                if (t==1) {
                    h.assertTrue(world.isEmptyBlock(hopper) && world.setBlockAndUpdate(hopper,
                            Blocks.HOPPER.defaultBlockState()),"Missing intake fixture");
                    blocks.add(hopper);
                    feed = drop(center.add(3,0,0),Items.GRANITE);
                    expiring = drop(center.add(-3,0,0),Items.STONE);
                    var saved = new CompoundTag();
                    expiring.addAdditionalSaveData(saved);
                    saved.putShort("Age",(short)5995);
                    expiring.readAdditionalSaveData(saved);
                }
                field.tick(world,List.of(center),i -> false);
                if (t==1) h.assertTrue(field.controls(expiring) && !field.controls(feed)
                        && feed.getDeltaMovement().equals(Vec3.ZERO),"Intake or lifetime protection failed");
                if (t<20) return false;
                h.assertTrue(!feed.isAlive() && !expiring.isAlive() && expiring.getAge()==6000 && field.active()==0
                        && world.getBlockEntity(hopper) instanceof Container c && c.countItem(Items.GRANITE)==7,
                        "Vanilla intake or expiry interfered with");
                LogUtils.getLogger().info("ORBIT_NATIVE age=5995..6000 expired=true hopper=7");
                return true;
            }

            @Override void cleanup() {
                if (blocks.contains(hopper) && world.getBlockEntity(hopper) instanceof Container c) c.clearContent();
                super.cleanup();
            }
        }.run(400);
    }

    @GameTest(batch = "orbit",template = "joint",timeoutTicks = 450)
    public static void overlappingCenters(GameTestHelper h) {
        new Site(h,260) {
            final OrbitField tiny = new OrbitField(index,new OrbitField.Config(5,1.3,.24,48,80,2,2,1,false));
            final Vec3 edge = center.add(7.5,0,0);
            final List<Vec3> points = List.of(edge.add(-.5,0,0),edge.add(4.5,0,0));
            ItemEntity cargo;

            @Override boolean sample() {
                if (!world.isPositionEntityTicking(BlockPos.containing(edge.add(2,0,0)))) return false;
                int t = ++elapsed;
                if (t==1) {
                    drop(edge.add(-.2,0,0),Items.DIRT).setNeverPickUp();
                    cargo = drop(edge.add(.2,0,4),Items.STONE);
                }
                var result = tiny.tick(world,points,i -> false);
                h.assertTrue(result.queries()==2 && result.sampled()==2,"Missing shared seam "+result);
                if (t==1) {
                    h.assertTrue(result.active()==0,"First section was not protected");
                    return false;
                }
                h.assertTrue(tiny.controls(cargo),"Fixed-order queries starved the opposite section");
                LogUtils.getLogger().info("ORBIT_SEAM centers=2 limit=1 sections=2 captureTick={}",t);
                return true;
            }
        }.run(400);
    }
}
