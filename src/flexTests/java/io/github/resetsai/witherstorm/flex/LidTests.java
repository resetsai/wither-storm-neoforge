package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;
import org.joml.Quaterniond;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class LidTests {
    private static final BlockPos SINGLE = new BlockPos(8, 1, 4), LEFT = new BlockPos(5, 1, 2), RIGHT = LEFT.east();

    @GameTest(template = "joint")
    public static void lidHinges(GameTestHelper h) {
        var map = Lattice.workshop(new PoseSample(new Vec3(20, 100, 8), new Quaterniond(),
                new Quaterniond().rotationY(.18), new Quaterniond().rotationY(.36), 1));
        var half = new LidPacket.Step(4, 5);
        var full = new LidPacket.Step(9, 10);
        h.assertTrue(Math.abs(half.radians(1) - Math.PI * 7 / 16) < 1e-10
                && half.radians(0) < half.radians(.5) && half.radians(.5) < half.radians(1)
                && half.radians(.5) == new LidPacket.Step(5, 4).radians(.5), "Non-reversible lid angle");
        for (var face : Direction.Plane.HORIZONTAL) {
            var next = face.getClockWise();
            var front = Vec3.atLowerCornerOf(face.getNormal());
            var axis = Vec3.atLowerCornerOf(next.getNormal());
            var pivot = Vec3.atBottomCenterOf(LEFT).add(0, .5625, 0).add(front.scale(-.4375));
            var lock = pivot.add(front.scale(.9375)).add(axis.scale(.5));
            var a = new LidHinge(LEFT, face, 9, 1);
            var b = new LidHinge(LEFT.relative(next), face, 9, 1);
            var lifted = a.turn(full, 1).apply(lock);
            h.assertTrue(lifted.distanceTo(pivot.add(0, .9375, 0).add(axis.scale(.5))) < 1e-8
                    && a.turn(full, 1).apply(pivot).distanceTo(pivot) < 1e-8, "Offset hinge " + face);
            for (double t : new double[]{0, .5, 1}) {
                var one = a.turn(half, t).apply(lock);
                var other = b.turn(half, t).apply(lock);
                h.assertTrue(map.project(one).distanceTo(map.project(other)) < 1e-8, "Split double lid " + face);
            }
        }
        try {
            new LidPacket.Step(0, 10);
            h.fail("Impossible opening speed accepted");
        } catch (DecoderException expected) { }
        h.succeed();
    }

    @GameTest(template = "joint", timeoutTicks = 520)
    public static void lidUsers(GameTestHelper h) {
        new RigFixture(h, 74) {
            final LidBroadcast lids = new LidBroadcast();
            final ServerPlayer first = PlayerFixture.make(world, "LidLeft");
            final ServerPlayer second = PlayerFixture.make(world, "LidRight");
            final Set<ServerPlayer> users = Set.of(first, second);
            int tick;
            long sequence;

            void open(ServerPlayer user, BlockPos p) {
                var scene = rig.projected();
                var target = Vec3.atCenterOf(p);
                var eye = target.add(0, 1.12, p.equals(SINGLE) ? -2 : 2);
                PlayerFixture.look(user, scene.map.project(eye), scene.map.project(target));
                var hit = Aim.pick(user, scene);
                h.assertTrue(hit != null && hit.pos().equals(p) && rig.actions.handle(access(user),
                        new ActionPacket(rig.id(), rig.version(), rig.revision(), ++sequence,
                                ActionPacket.Kind.USE, InteractionHand.MAIN_HAND, p, hit.face()))
                        && user.containerMenu instanceof ChestMenu && user.containerMenu.stillValid(user),
                        "Cannot open " + p + " at tick " + tick + " hit=" + hit);
            }

            void check(Map<BlockPos, LidPacket.Step> expected) {
                var frame = lids.capture(rig, grid, users);
                if (expected.isEmpty()) {
                    h.assertTrue(frame == null, "Ghost lid at tick " + tick + " " + frame);
                    return;
                }
                h.assertTrue(frame != null && expected.equals(frame.steps()), "Wrong lid at tick " + tick + " " + frame);
                var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), grid.registryAccess(), ConnectionType.NEOFORGE);
                try {
                    LidPacket.CODEC.encode(buf, frame);
                    h.assertTrue(buf.readableBytes() <= 36 + expected.size() * 9, "Extraneous lid data");
                    var decoded = LidPacket.CODEC.decode(buf);
                    var cells = rig.projected().cells;
                    h.assertTrue(decoded.equals(frame) && !buf.isReadable()
                            && decoded.matches(rig.id(), rig.version(), rig.revision(), cells)
                            && !decoded.matches(UUID.randomUUID(), rig.version(), rig.revision(), cells)
                            && !decoded.matches(rig.id(), rig.version() + 1, rig.revision(), cells)
                            && !decoded.matches(rig.id(), rig.version(), rig.revision() + 1, cells), "Stale lid frame");
                } finally { buf.release(); }
            }

            @Override boolean sample() {
                switch (++tick) {
                    case 1 -> {
                        ((ChestBlockEntity)grid.getBlockEntity(origin.offset(SINGLE))).setItem(0, new ItemStack(Items.DIAMOND, 3));
                        open(first, SINGLE);
                        rig.setTarget("bend", 15);
                    }
                    case 4 -> open(second, SINGLE);
                    case 7 -> first.closeContainer();
                    case 13 -> {
                        grid.setBlockAndUpdate(origin.offset(SINGLE.above()), Blocks.STONE.defaultBlockState());
                        h.assertTrue(!second.containerMenu.stillValid(second), "Blocked chest remained usable");
                    }
                    case 14 -> second.closeContainer();
                    case 23 -> {
                        h.assertTrue(((ChestBlockEntity)grid.getBlockEntity(origin.offset(SINGLE))).countItem(Items.DIAMOND) == 3,
                                "Opening modified contents");
                        var box = Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, Direction.NORTH);
                        grid.setBlock(origin.offset(LEFT), box.setValue(ChestBlock.TYPE, ChestType.LEFT), 18);
                        grid.setBlock(origin.offset(RIGHT), box.setValue(ChestBlock.TYPE, ChestType.RIGHT), 18);
                    }
                    case 24 -> open(first, RIGHT);
                    case 25 -> open(second, LEFT);
                    case 26 -> first.closeContainer();
                    case 28 -> {
                        var at = origin.offset(RIGHT);
                        var state = grid.getBlockState(at);
                        grid.removeBlockEntity(at);
                        grid.setBlockEntity(new ChestBlockEntity(at, state));
                    }
                    case 29 -> second.closeContainer();
                    case 30 -> open(first, LEFT);
                }
                if (tick <= 12) {
                    check(Map.of(SINGLE, new LidPacket.Step(Math.min(10, tick - 1), Math.min(10, tick))));
                } else if (tick <= 22) {
                    check(Map.of(SINGLE, new LidPacket.Step(23 - tick, 22 - tick)));
                } else if (tick >= 24 && tick < 28 || tick == 30) {
                    int value = tick == 30 ? 1 : tick - 23;
                    var step = new LidPacket.Step(value - 1, value);
                    check(Map.of(LEFT, step, RIGHT, step));
                    h.assertTrue(!new LidPacket(rig.id(), rig.version(), rig.revision(), Map.of(LEFT, step))
                            .matches(rig.id(), rig.version(), rig.revision(), rig.projected().cells), "Half-open pair");
                } else check(Map.of());
                if (tick < 30) return false;
                lids.reset();
                first.closeContainer();
                check(Map.of());
                LogUtils.getLogger().info("FLEX_LIDS viewers=2 single=0..10..0 occlusion=ok pair=sync "
                        + "replacement=reset inventory=3 yaw={}", rig.pose().yaw());
                return true;
            }

            @Override void cleanup() {
                if (first.containerMenu != first.inventoryMenu) first.closeContainer();
                if (second.containerMenu != second.inventoryMenu) second.closeContainer();
                lids.reset();
            }
        }.run(480);
    }
}
