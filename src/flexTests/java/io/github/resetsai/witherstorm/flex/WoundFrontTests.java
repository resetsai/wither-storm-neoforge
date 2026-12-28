package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class WoundFrontTests {
    private static final BlockPos SITE = new BlockPos(3,2,2);
    private static final Predicate<BlockPos> NONE = p -> false;

    private static CellGrid snapshot(Map<BlockPos,Block> states) {
        return CellGrid.of(BlockPos.ZERO,new BlockPos(6,5,5),
                p -> states.getOrDefault(p,Blocks.AIR).defaultBlockState());
    }

    @GameTest(template = "joint")
    public static void independentFaces(GameTestHelper h) {
        var sides = Direction.values();
        int max = 0;
        for (int mask=0; mask<64; mask++) {
            var states = new HashMap<BlockPos,Block>();
            for (int i=0; i<6; i++)
                states.put(SITE.relative(sides[i]),(mask & (1<<i))==0 ? Blocks.GLASS : Blocks.STONE);
            var cells = snapshot(states);
            int[] calls = {0};
            Predicate<BlockPos> marked = p -> {
                h.assertTrue(p.distManhattan(SITE)<=1,"Non-local lookup "+p);
                calls[0]++;
                return true;
            };
            var result = WoundFront.inspect(cells,SITE,marked,SITE::equals,NONE);
            h.assertTrue(calls[0]<=7 && !result.reason().text().isBlank(),"Missing diagnostic or excessive work");
            max = Math.max(max,calls[0]);
            if (mask==0) {
                h.assertTrue(result.source().isEmpty() && result.reason()==WoundFront.Reason.GLASS_FACE,
                        "Grew through intact glass");
            } else {
                var wanted = sides[Integer.numberOfTrailingZeros(mask)];
                h.assertTrue(result.source().orElseThrow()==wanted,"Wrong direction "+result+" mask="+mask);
                h.assertTrue(result.equals(WoundFront.inspect(cells,SITE,marked,SITE::equals,NONE,p -> true)),
                        "Overloads disagree");
            }
        }
        LogUtils.getLogger().info("WOUND_FACES masks=64 maxTissueLookups={} sources=targetToNeighbor",max);
        h.succeed();
    }

    @GameTest(template = "joint")
    public static void linerBreach(GameTestHelper h) {
        // A 6³ shell, 4³ wound, 2³ empty pocket. The breach faces the root at (0,0,2).
        var states = new HashMap<BlockPos,Block>();
        var tissue = new HashSet<BlockPos>();
        var damage = new HashSet<BlockPos>();
        for (var p : BlockPos.betweenClosed(BlockPos.ZERO,new BlockPos(5,5,5))) {
            var cell = p.immutable();
            int low = Math.min(cell.getX(),Math.min(cell.getY(),cell.getZ()));
            int high = Math.max(cell.getX(),Math.max(cell.getY(),cell.getZ()));
            int depth = Math.min(low,5-high);
            tissue.add(cell);
            if (depth>0) damage.add(cell);
            if (depth<2) states.put(cell,depth==0 ? Blocks.STONE : Blocks.GLASS);
        }
        var breach = new BlockPos(1,2,2);
        h.assertTrue(front(states,tissue,damage).isEmpty(),"Sealed cavity seeded");
        states.remove(breach);
        h.assertTrue(front(states,tissue,damage).equals(Set.of(breach)),"Repair jumped past glass");
        states.put(breach,Blocks.GRANITE);
        h.assertTrue(front(states,tissue,damage).isEmpty(),"Temporary player cover became tissue");
        damage.remove(breach);
        var first = breach.east();
        h.assertTrue(front(states,tissue,damage).equals(Set.of(first)),"Unexpected diagonal spread");
        states.put(first,Blocks.DIRT);
        damage.remove(first);
        states.put(breach,Blocks.GLASS);
        damage.add(breach);
        h.assertTrue(front(states,tissue,damage).isEmpty(),"Detached island seeded after reseal");
        states.remove(first);
        damage.add(first);
        states.remove(breach);
        int[] counts = {1,1,3,3,1};
        for (int layer=0; layer<counts.length; layer++) {
            var found = front(states,tissue,damage);
            h.assertTrue(found.size()==counts[layer],"Wrong layer "+layer+" "+found);
            for (var p : found) {
                h.assertTrue(p.distManhattan(breach)==layer,"Skipped a cell "+p);
                states.put(p,Blocks.COBBLESTONE);
                damage.remove(p);
            }
        }
        h.assertTrue(damage.size()==55 && damage.stream().allMatch(p -> states.get(p)==Blocks.GLASS)
                && front(states,tissue,damage).isEmpty(),"Lining damaged");
        LogUtils.getLogger().info("WOUND_LINER sealed=0 layers=1,1,3,3,1 glassRemaining={} resealed=0",damage.size());
        h.succeed();
    }

    // Only the test enumerates the pending cells. Each decision sees the same immutable snapshot.
    private static Set<BlockPos> front(Map<BlockPos,Block> states,Set<BlockPos> tissue,Set<BlockPos> damage) {
        var cells = snapshot(states);
        var links = Connectivity.analyze(cells,false);
        var result = new HashSet<BlockPos>();
        for (var p : damage)
            if (WoundFront.inspect(cells,p,tissue::contains,damage::contains,NONE,links::rooted).source().isPresent())
                result.add(p);
        return result;
    }

    @GameTest(template = "joint")
    public static void excludePlayerAndMachine(GameTestHelper h) {
        var backing = SITE.east();
        var tissue = Set.of(SITE,backing,SITE.north().east());
        var cells = snapshot(Map.of(backing,Blocks.STONE,SITE.west(),Blocks.STONE,SITE.north().east(),Blocks.STONE));
        h.assertTrue(WoundFront.inspect(cells,SITE,tissue::contains,tissue::contains,NONE).source().isEmpty(),
                "Player stone or damaged cover seeded");
        h.assertTrue(WoundFront.inspect(cells,SITE,tissue::contains,SITE::equals,backing::equals).source().isEmpty(),
                "Protected backing or diagonal seeded");
        h.assertTrue(WoundFront.inspect(cells,SITE,tissue::contains,SITE::equals,SITE::equals).source().isEmpty(),
                "Protected damage repaired");
        h.assertTrue(WoundFront.inspect(cells,SITE,tissue::contains,NONE,NONE).source().isEmpty(),"Original air filled");
        h.assertTrue(WoundFront.inspect(cells,SITE,backing::equals,SITE::equals,NONE).source().isEmpty(),"Foreign gap filled");
        h.assertTrue(WoundFront.inspect(cells,SITE,tissue::contains,SITE::equals,NONE,NONE).reason()
                ==WoundFront.Reason.DISCONNECTED,"Unrooted neighbor seeded");
        for (var block : new Block[]{Blocks.CHEST,Blocks.HOPPER,Blocks.REDSTONE_LAMP,Blocks.PISTON,Blocks.LEVER,
                Blocks.GLASS,Blocks.TINTED_GLASS,Blocks.WATER,Blocks.LADDER,Blocks.OAK_DOOR}) {
            var covered = snapshot(Map.of(backing,Blocks.STONE,SITE,block));
            h.assertTrue(WoundFront.inspect(covered,SITE,tissue::contains,SITE::equals,NONE).source().isEmpty(),
                    "Occupied wound replaced "+block);
            var foreign = snapshot(Map.of(backing,block));
            h.assertTrue(WoundFront.inspect(foreign,SITE,tissue::contains,SITE::equals,NONE).source().isEmpty(),
                    "Invalid tissue seeded "+block);
        }
        for (var block : GrowthRules.MATERIALS) {
            var attached = snapshot(Map.of(backing,block));
            h.assertTrue(WoundFront.inspect(attached,SITE,tissue::contains,SITE::equals,NONE).source().orElseThrow()
                    ==Direction.EAST,"Absorbed material rejected "+block);
        }
        LogUtils.getLogger().info("WOUND_EXCLUDE protected=both nativeAir=ok foreign=ok devicesAndCovers=10 attached=5");
        h.succeed();
    }

    @GameTest(template = "joint", timeoutTicks = 900)
    public static void bentOuterWall(GameTestHelper h) {
        new RigFixture(h,200,true) {
            final BlockPos cover = new BlockPos(44,0,3);
            final BlockPos beyond = cover.east();
            final Set<BlockPos> tissue = Set.of(cover.west(),cover,beyond);
            final Set<BlockPos> damage = new HashSet<>(Set.of(cover,beyond));
            int ticks;
            double yaw;

            WoundFront inspect(BlockPos target) {
                return WoundFront.inspect(rig.projected().cells,target,tissue::contains,damage::contains,NONE,
                        rig.connectivity()::rooted);
            }

            void reload() {
                var tag = rig.save(new CompoundTag(),world.registryAccess());
                rig.release();
                rig = FlexRig.read(tag,world.registryAccess());
            }

            @Override boolean sample() {
                int t = ++ticks;
                var at = origin.offset(cover);
                if (t==1) {
                    h.assertTrue(inspect(cover).source().orElseThrow()==Direction.WEST,"No attached root");
                    h.assertTrue(grid.setBlockAndUpdate(at,Blocks.GLASS.defaultBlockState()),"Cannot cover");
                    rig.setTarget("bend",50);
                    return false;
                }
                yaw = Math.max(yaw,rig.pose().yaw());
                if (t<=145) {
                    h.assertTrue(inspect(cover).reason()==WoundFront.Reason.GLASS && inspect(beyond).source().isEmpty(),
                            "Bypassed glass during motion or reload "+t);
                    if (t==130) reload();
                    if (t==145) h.assertTrue(grid.removeBlock(at,false),"Cannot uncover");
                    return false;
                }
                if (t==146) {
                    h.assertTrue(inspect(cover).source().orElseThrow()==Direction.WEST && inspect(beyond).source().isEmpty(),
                            "Breach did not reopen locally");
                    h.assertTrue(grid.setBlockAndUpdate(at,Blocks.GRANITE.defaultBlockState()),"Cannot fill");
                    return false;
                }
                if (t==147) {
                    h.assertTrue(inspect(beyond).source().isEmpty(),"Ordinary placed stone acted as tissue");
                    damage.remove(cover);
                    return false;
                }
                h.assertTrue(inspect(beyond).source().orElseThrow()==Direction.WEST,"Attached granite did not seed");
                if (t==148) {
                    reload();
                    return false;
                }
                h.assertTrue(yaw>40 && grid.getBlockState(at).is(Blocks.GRANITE),"No bend or lost wall");
                LogUtils.getLogger().info("WOUND_BENT yaw={} coveredFrames=144 coldReads=2 local=43->44->45 glass=blocked",yaw);
                return true;
            }
        }.run(850);
    }
}
