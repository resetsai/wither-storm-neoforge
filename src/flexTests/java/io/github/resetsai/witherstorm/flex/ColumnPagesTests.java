package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class ColumnPagesTests {
    private static final ColumnPages LAYOUT = new ColumnPages(3000,-1,1,-1,1);
    private static final BlockState AIR = Blocks.AIR.defaultBlockState();

    private static final class Sample implements Function<BlockPos,BlockState> {
        int calls, cut = -1;
        @Override public BlockState apply(BlockPos pos) {
            calls++;
            int x = pos.getX(), y = pos.getY(), z = pos.getZ();
            if (x < 0 || x >= 3000 || Math.abs(y) > 1 || Math.abs(z) > 1)
                throw new AssertionError("Out-of-range read "+pos);
            if (y == 0 && (z == 0 || x == cut && z == 1)) return AIR;
            if (x == 1535 && y == -1 && z == 1) return Blocks.SEA_LANTERN.defaultBlockState();
            return Blocks.STONE.defaultBlockState();
        }
    }

    private static RegistryFriendlyByteBuf buffer(GameTestHelper h) {
        return new RegistryFriendlyByteBuf(Unpooled.buffer(),h.getLevel().registryAccess(),ConnectionType.NEOFORGE);
    }

    private static ColumnPages.Frame wire(GameTestHelper h, ColumnPages.Frame frame, List<Integer> sizes) {
        var b = buffer(h);
        try {
            LAYOUT.write(b,frame);
            sizes.add(b.readableBytes());
            var copy = LAYOUT.read(b);
            h.assertTrue(!b.isReadable(),"Trailing page data");
            return copy;
        } finally { b.release(); }
    }

    @GameTest(template = "joint")
    public static void pagingReuse(GameTestHelper h) {
        var source = new Sample();
        var tx = LAYOUT.new Writer();
        var rx = LAYOUT.new Reader(tx.id());
        var bytes = new ArrayList<Integer>();
        var frame = tx.capture(1,1408,1535,false,source);
        h.assertTrue(frame.count() == 10 && source.calls == 1440 && rx.accept(wire(h,frame,bytes)),
                "Initial pages were not bounded");
        var first = rx.pages();
        source.calls = 0;
        frame = tx.capture(1,1408,1535,false,source);
        h.assertTrue(frame.count() == 0 && source.calls == 0 && rx.accept(wire(h,frame,bytes))
                && rx.pages().getFirst() == first.getFirst(),"Stationary window rebaked");
        frame = tx.capture(1,1472,1599,false,source);
        h.assertTrue(frame.count() == 4 && source.calls == 576 && rx.accept(wire(h,frame,bytes))
                && rx.pages().getFirst() == first.getLast() && tx.resident() == 10 && rx.resident() == 10,
                "Scrolling lost the overlap");
        var before = rx.pages();
        source.calls = 0;
        source.cut = 1500;
        frame = tx.capture(2,1472,1599,false,source);
        h.assertTrue(frame.count() == 1 && source.calls == 1440 && rx.accept(wire(h,frame,bytes))
                && rx.pages().getFirst() != before.getFirst() && rx.pages().getLast() == before.getLast(),
                "Interior edit disturbed the next page");
        var old = before.getFirst().cells();
        var changed = new BlockPos(1500,0,1);
        h.assertTrue(!old.getBlockState(changed).isAir() && rx.pages().getFirst().cells().getBlockState(changed).isAir(),
                "Aliased a live array");
        before = rx.pages();
        source.calls = 0;
        frame = tx.capture(3,1472,1599,true,source);
        h.assertTrue(frame.count() == 10 && rx.accept(wire(h,frame,bytes))
                && before.getFirst() == rx.pages().getFirst() && before.getLast() == rx.pages().getLast(),
                "Same-content baseline rebaked");
        frame = tx.capture(3,1473,1598,false,source);
        h.assertTrue(frame.count() == 0 && rx.accept(wire(h,frame,bytes))
                && rx.pages().getFirst().cells() == before.getFirst().cells()
                && rx.pages().getLast().cells() == before.getLast().cells()
                && !rx.pages().getFirst().contains(new BlockPos(1472,0,1))
                && !rx.pages().getLast().contains(new BlockPos(1599,0,1)),"Clipped ownership");
        // Revisions outside the window preserve all local slice and page identities.
        before = rx.pages();
        frame = tx.capture(4,1473,1598,false,source);
        h.assertTrue(frame.count() == 0 && rx.accept(wire(h,frame,bytes))
                && rx.pages().getFirst() == before.getFirst() && rx.pages().getLast() == before.getLast(),
                "Unchanged material recreated");
        source.calls = 0;
        frame = tx.capture(4,1499,1626,false,source);
        h.assertTrue(rx.accept(wire(h,frame,bytes)) && frame.count() == 4 && source.calls == 576
                && rx.pages().size() == 3 && rx.resident() == 14 && tx.resident() == 14,
                "Unaligned 128-wide window");
        for (int x = 1498; x <= 1627; x++) {
            int owners = 0;
            for (var page : rx.pages()) if (page.contains(new BlockPos(x,1,1))) owners++;
            h.assertTrue(owners == (x >= 1499 && x <= 1626 ? 1 : 0),"Duplicate or missing page owner "+x);
        }
        LogUtils.getLogger().info("FLEX_PAGES_REUSE rings=3000 reads=1440/0/576/1440 parts=10/0/4/1 bytes={} unaligned=14",
                bytes);
        h.succeed();
    }

    /** Compare visible surfaces and every exposed corner light against one unsplit reference. */
    private static int check(GameTestHelper h, Sample sample, List<ColumnPages.Page> pages) {
        var plain = CellGrid.of(new BlockPos(1408,-1,-1),new BlockPos(1663,1,1),sample);
        var light = new FlexLighting(plain);
        int faces = 0;
        for (var page : pages) {
            var cells = page.cells();
            var local = new FlexLighting(cells);
            for (var cell : cells.occupied()) {
                var p = cell.pos();
                if (!page.contains(p)) continue;
                h.assertTrue(cell.state() == plain.getBlockState(p),"Wrong state at "+p);
                for (var side : Direction.values()) {
                    var q = p.relative(side);
                    boolean visible = Block.shouldRenderFace(cell.state(),cells,p,side,q);
                    h.assertTrue(visible == Block.shouldRenderFace(cell.state(),plain,p,side,q),"False seam "+p+"/"+side);
                    if (!visible) continue;
                    faces++;
                    for (int v = 0; v < 8; v++) {
                        int dx = v&1, dy = v>>1&1, dz = v>>2;
                        if (side.getAxis().choose(dx,dy,dz) !=
                                (side.getAxisDirection() == Direction.AxisDirection.POSITIVE ? 1 : 0)) continue;
                        var point = Vec3.atLowerCornerOf(p).add(dx,dy,dz);
                        h.assertTrue(local.sample(p,side,point).equals(light.sample(p,side,point)),
                                "Lighting seam "+p+"/"+side+"/"+v);
                    }
                }
            }
        }
        return faces;
    }

    @GameTest(template = "joint")
    public static void pagingSeams(GameTestHelper h) {
        var sample = new Sample();
        var tx = LAYOUT.new Writer();
        var rx = LAYOUT.new Reader(tx.id());
        var sizes = new ArrayList<Integer>();
        int rev = 0, total = 0;
        for (int cut : new int[]{-1,1535,-1,1536,-1}) {
            var previous = rx.pages();
            sample.cut = cut;
            var frame = tx.capture(++rev,1472,1599,false,sample);
            h.assertTrue(rx.accept(wire(h,frame,sizes)) && rx.pages().size() == 2,"Missing page");
            if (!previous.isEmpty()) h.assertTrue(frame.count() == 1
                    && rx.pages().getFirst().cells() != previous.getFirst().cells()
                    && rx.pages().getLast().cells() != previous.getLast().cells(),"Cross-border invalidation");
            int faces = check(h,sample,rx.pages());
            h.assertTrue(faces == 128*16+(cut == -1 ? 0 : 2),"Missing hole or extra cap "+faces);
            total += faces;
        }
        for (int x : new int[]{0,2999,127,2986,43}) {
            int start = Math.max(0,x-64), end = Math.min(2999,x+63);
            var frame = tx.capture(rev,start,end,false,sample);
            h.assertTrue(rx.accept(wire(h,frame,sizes)) && rx.pages().getFirst().first() == start
                    && rx.pages().getLast().last() == end && rx.resident() <= 14, "Boundary load "+x);
            var p = new BlockPos(x,0,1);
            var owner = rx.pages().stream().filter(page -> page.contains(p)).findFirst().orElseThrow();
            for (var side : new Direction[]{Direction.EAST,Direction.WEST}) {
                int next = p.relative(side).getX();
                h.assertTrue(owner.cells().getBlockState(p.relative(side)).isAir() == (next < 0 || next >= 3000),
                        "False terminal cap "+x);
            }
        }
        LogUtils.getLogger().info("FLEX_PAGES_SEAM cuts=1535,1536 restored=2 faces={} litCorners={} bounds=0..2999",
                total,total*4);
        h.succeed();
    }

    @GameTest(template = "joint",timeoutTicks = 400)
    public static void pagingRealArm(GameTestHelper h) {
        new RigFixture(h,112,true) {
            @Override boolean sample() {
                // Place the *address* of the existing workshop across a page boundary. No block moves.
                var layout = new ColumnPages(3000,-2,8,0,5);
                var tx = layout.new Writer();
                var rx = layout.new Reader(tx.id());
                var inventory = origin.offset(8,1,4);
                var chest = (Container) grid.getBlockEntity(inventory);
                chest.setItem(0,new ItemStack(Items.DIAMOND,3));
                var floor = origin.offset(16,0,2);
                var saved = grid.getBlockState(floor);
                var border = new BlockPos(1536,0,2);
                Function<BlockPos,BlockState> read = p -> {
                    var local = p.offset(-1520,0,0);
                    if (!Workshop.contains(local,true)) return AIR;
                    var address = origin.offset(local);
                    return grid.hasChunkAt(address) ? grid.getBlockState(address) : null;
                };
                for (int step = 0; step < 3; step++) {
                    if (step == 1) h.assertTrue(grid.removeBlock(floor,false),"Missing floor");
                    if (step == 2) h.assertTrue(grid.setBlockAndUpdate(floor,saved),"Patch denied");
                    var change = tx.capture(step,1520,1563,false,read);
                    var b = buffer(h);
                    try {
                        layout.write(b,change);
                        h.assertTrue(rx.accept(layout.read(b)) && !b.isReadable(),"Invalid real window");
                    } finally { b.release(); }
                    var near = rx.pages().getFirst().cells();
                    var far = rx.pages().getLast().cells();
                    h.assertTrue(change.count() == (step == 0 ? 10 : 1)
                            && near.getBlockState(border) == far.getBlockState(border)
                            && near.getBlockState(border).isAir() == (step == 1)
                            && Block.shouldRenderFace(near.getBlockState(border.west()),near,border.west(),
                                    Direction.EAST,border) == (step == 1),"Wrong shared face at "+step);
                    h.assertTrue(grid.getBlockEntity(inventory) == chest && chest.countItem(Items.DIAMOND) == 3
                            && near.getBlockEntity(new BlockPos(1528,1,4)) == null,"Inventory escaped workspace");
                }
                LogUtils.getLogger().info("FLEX_PAGES_REAL local=16,0,2 chart=1536,0,2 parts=10/1/1 "
                        + "face=hidden/exposed/hidden chest=3");
                return true;
            }
        }.run(350);
    }

    @GameTest(template = "joint")
    public static void pagingOrdering(GameTestHelper h) {
        var sample = new Sample();
        var tx = LAYOUT.new Writer();
        var other = LAYOUT.new Writer();
        var rx = LAYOUT.new Reader(tx.id());
        var sizes = new ArrayList<Integer>();
        var start = wire(h,tx.capture(1,1472,1599,false,sample),sizes);
        var foreign = other.capture(1,0,63,false,sample);
        h.assertTrue(rx.accept(start) && !rx.accept(foreign) && !rx.accept(start),"Accepted duplicate or wrong stream");
        sample.cut = 1535;
        var delayed = wire(h,tx.capture(2,1472,1599,false,sample),sizes);
        var gap = wire(h,tx.capture(2,1472,1599,false,sample),sizes);
        h.assertTrue(!rx.accept(gap) && rx.needsBaseline() && rx.pages().isEmpty() && !rx.accept(delayed),
                "Missing base exposed stale material");
        var restored = wire(h,tx.capture(2,1472,1599,rx.needsBaseline(),sample),sizes);
        h.assertTrue(rx.accept(restored) && !rx.needsBaseline() && !rx.accept(gap)
                && rx.pages().getLast().cells().getBlockState(new BlockPos(1535,0,1)).isAir(),"Resync failed");
        try {
            tx.capture(1,1472,1599,false,sample);
            h.fail("Old material revision accepted");
        } catch (IllegalArgumentException expected) { }
        try {
            tx.capture(3,0,2999,false,sample);
            h.fail("Unbounded read");
        } catch (IllegalArgumentException expected) { }
        try {
            tx.capture(3,1472,1599,false,p -> null);
            h.fail("Unavailable source read as air");
        } catch (IllegalStateException expected) { }
        try {
            tx.capture(3,1472,1599,false,p -> Blocks.MOVING_PISTON.defaultBlockState());
            h.fail("Moving state accepted without progress");
        } catch (IllegalStateException expected) { }
        var stable = tx.capture(2,1472,1599,false,sample);
        h.assertTrue(stable.count() == 0 && rx.accept(stable),"Source failure advanced sender cursor");
        var pending = wire(h,tx.capture(3,1472,1599,true,sample),sizes);
        var hide = wire(h,tx.leave(),sizes);
        h.assertTrue(rx.accept(hide) && rx.pages().isEmpty() && rx.resident() == 0 && tx.resident() == 0
                && !rx.accept(pending) && !rx.accept(hide),"Resurrected a released observer");
        var next = LAYOUT.new Reader(other.id());
        h.assertTrue(next.accept(foreign) && !next.accept(hide) && next.resident() > 0,"Observer isolation");
        var b = buffer(h);
        try {
            LAYOUT.write(b,pending);
            try {
                new ColumnPages(3000,-2,2,-1,1).read(b);
                h.fail("Wrong layout accepted");
            } catch (DecoderException expected) { }
            b.readerIndex(0);
            b.writerIndex(b.writerIndex()-1);
            try {
                LAYOUT.read(b);
                h.fail("Truncated page accepted");
            } catch (DecoderException | IndexOutOfBoundsException expected) { }
        } finally { b.release(); }
        h.assertTrue(next.resident() == 5,"Decode changed a live window");
        LogUtils.getLogger().info("FLEX_PAGES_ORDER late=ignored dropped=hidden full=restored leave=0 other=5");
        h.succeed();
    }
}
