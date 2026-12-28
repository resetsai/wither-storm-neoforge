package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Random;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class TissueSectionsTests {
    private static final BlockState STONE = Blocks.STONE.defaultBlockState(), AIR = Blocks.AIR.defaultBlockState();
    private static final BlockState GRASS = Blocks.GRASS_BLOCK.defaultBlockState(), GLASS = Blocks.GLASS.defaultBlockState();

    @GameTest(template = "joint")
    public static void sectionCoordinates(GameTestHelper h) {
        int count = 0;
        for (int x : new int[]{-29999999,-33,-17,-16,-15,-1,0,1,15,16,17,29999999})
            for (int y : new int[]{-2048,-2032,-17,-16,-1,0,15,16,1499,2031,2047})
                for (int z : new int[]{-29999999,-32,-17,-16,-1,0,1,15,16,17,29999999}) {
                    var p = new BlockPos(x,y,z);
                    h.assertTrue(SectionPos.asLong(p)==TissueSections.key(x,y,z)
                            && SectionPos.sectionRelativePos(p)==TissueSections.slot(x,y,z),"Wrong section " + p);
                    count++;
                }
        var book = new TissueSections();
        book.fill(-1,-1500,-1,-1,1499,-1,1);
        h.assertTrue(book.size()==3000 && book.pages()==188,"Wrong sparse column");
        book.observe(-1,-1,-1,0,false,false);
        book.observe(-1,0,-1,0,false,false);
        h.assertTrue(book.readyCount()==2,"Vertical seam");
        book.reserve(-1,-2,-1,true);
        h.assertTrue(book.readyCount()==1,"Reservation crossed wrong seam");
        book.commit(-1,0,-1,2,true);
        h.assertTrue(book.ready(-1,-1,-1) && book.covered(-1,0,-1),"Repair did not relay");
        var restored = TissueSections.load(book.save(),(x,y,z) -> y==-1 ? 0 : y==0 ? 2 : 1);
        h.assertTrue(Arrays.equals(book.save(),restored.save()) && restored.readyCount()==1
                && restored.covered(-1,0,-1) && restored.reserved(-1,-2,-1),"Restart drift");
        LogUtils.getLogger().info("FLEX_SECTION_COORD samples={} column={} pages={} negativeY=true reload=ok",
                count,book.size(),book.pages());
        h.succeed();
    }

    @GameTest(template = "joint",timeoutTicks = 220)
    public static void matchesWoundFront(GameTestHelper h) {
        // Eight adjacent pages across negative X, zero Y, and positive Z. Real vanilla state and face order.
        var lo = new BlockPos(-18,-2,14);
        var hi = new BlockPos(-15,1,17);
        var positions = new ArrayList<BlockPos>();
        var levels = new HashMap<BlockPos,BlockState>();
        var wounds = new HashSet<BlockPos>();
        var covered = new HashSet<BlockPos>();
        var protectedCells = new HashSet<BlockPos>();
        var detached = new HashSet<BlockPos>();
        var book = new TissueSections();
        book.fill(lo.getX(),lo.getY(),lo.getZ(),hi.getX(),hi.getY(),hi.getZ(),1);
        for (var p : BlockPos.betweenClosed(lo,hi)) {
            positions.add(p.immutable());
            levels.put(p.immutable(),STONE);
        }
        var random = new Random(0x5EED147L);
        var observer = new TissueSections.Probe() {
            @Override public int material(int x,int y,int z) {
                var state = levels.get(new BlockPos(x,y,z));
                return state==AIR ? 0 : state==STONE ? 1 : state==GRASS ? 2 : 3;
            }
            @Override public boolean supported(int x,int y,int z) {
                return !detached.contains(new BlockPos(x,y,z));
            }
        };
        int repairs = 0, checks = 0, reloads = 0;
        for (int step=0;step<500;step++) {
            var p = positions.get(random.nextInt(positions.size()));
            int x = p.getX(), y = p.getY(), z = p.getZ();
            long before = book.checks();
            switch (random.nextInt(7)) {
                case 0,1,2 -> {
                    var state = switch (random.nextInt(4)) {
                        case 0 -> GLASS;
                        case 1 -> STONE; // the player can put the same material back, still foreign
                        default -> AIR;
                    };
                    levels.put(p,state);
                    covered.remove(p);
                    wounds.add(p);
                    book.observe(x,y,z,observer.material(x,y,z),observer.supported(x,y,z),true);
                }
                case 3 -> {
                    if (!protectedCells.remove(p)) protectedCells.add(p);
                    book.reserve(x,y,z,protectedCells.contains(p));
                }
                case 4 -> {
                    if (!detached.remove(p)) detached.add(p);
                    book.observe(x,y,z,observer.material(x,y,z),observer.supported(x,y,z),false);
                }
                default -> {
                    if (book.ready(x,y,z)) {
                        levels.put(p,GRASS);
                        wounds.remove(p);
                        covered.add(p);
                        detached.remove(p);
                        book.commit(x,y,z,2,true);
                        repairs++;
                    }
                }
            }
            h.assertTrue(book.checks()-before<=7,"One edit revisited unrelated cells");
            if (step%50==49) {
                byte[] saved = book.save();
                book = TissueSections.load(saved,observer);
                h.assertTrue(Arrays.equals(saved,book.save()),"Reload mismatch");
                reloads++;
            }
            var cells = CellGrid.of(lo,hi,levels::get);
            var expected = new ArrayList<BlockPos>();
            for (var q : positions) {
                var front = WoundFront.inspect(cells,q,levels::containsKey,wounds::contains,protectedCells::contains,
                        cell -> !detached.contains(cell));
                var source = front.source().orElse(null);
                int a=q.getX(), b=q.getY(), c=q.getZ();
                h.assertTrue((source==null ? -1 : source.ordinal())==book.source(a,b,c)
                        && book.ready(a,b,c)==(source!=null) && book.damaged(a,b,c)==wounds.contains(q)
                        && book.covered(a,b,c)==covered.contains(q),"Index diverged at step " + step + " " + q);
                if (source!=null) expected.add(q);
                checks++;
            }
            // Equal distances straddling a section boundary use vanilla order Y, Z, X.
            var eye = new TissueSections.Point(-16,0,16);
            expected.sort(Comparator.<BlockPos>comparingDouble(q -> eye.squared(q.getX(),q.getY(),q.getZ()))
                    .thenComparing(BlockPos::compareTo));
            var selected = book.nearest(eye);
            h.assertTrue(book.readyCount()==expected.size() && (expected.isEmpty() ? selected==null
                    : selected!=null && new BlockPos(selected.x(),selected.y(),selected.z()).equals(expected.getFirst())),
                    "Wrong nearest after update " + step);
        }
        h.assertTrue(repairs>0,"No actual repair");
        LogUtils.getLogger().info("FLEX_SECTION_FRONT cells={} pages={} decisions={} repairs={} reloads={} order={} maxAffected=7",
                positions.size(),book.pages(),checks,repairs,reloads,Direction.values().length);
        h.succeed();
    }
}
