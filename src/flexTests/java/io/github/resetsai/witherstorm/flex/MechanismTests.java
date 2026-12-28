package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.vehicle.MinecartChest;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.DetectorRailBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.RailBlock;
import net.minecraft.world.level.block.RedstoneLampBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.piston.PistonMovingBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.pattern.BlockInWorld;
import net.minecraft.world.level.block.state.pattern.BlockPattern;
import net.minecraft.world.level.block.state.pattern.BlockPatternBuilder;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.RailShape;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;

/** Dedicated-server checks. Install fixtures directly in the real grid; only use() sends player intent. */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class MechanismTests {
    private static final BlockPos CHEST = new BlockPos(8, 1, 4);

    @GameTest(template = "joint")
    public static void slidingBlockOutsideOwner(GameTestHelper h) {
        BlockPos at = new BlockPos(4,2,3);
        var pose = new PoseSample(new Vec3(0,.5,3), new org.joml.Quaterniond(),
                new org.joml.Quaterniond().rotateY(.18), new org.joml.Quaterniond().rotateY(.36),1);
        var id = java.util.UUID.randomUUID();
        var empty = CellGrid.of(Workshop.MIN,Workshop.MAX,p -> Blocks.AIR.defaultBlockState());
        var map = Lattice.workshop(pose);
        h.assertTrue(map.safe(),"Unsafe test pose");
        int count = 0;
        for (var dir : Direction.values()) {
            var axis = Vec3.atLowerCornerOf(dir.getNormal());
            var motion = new PistonSample(at,Blocks.STONE.defaultBlockState(),dir,true,false,.5f);
            var owner = Blocks.MOVING_PISTON.defaultBlockState().setValue(PistonBaseBlock.FACING,dir);
            var delta = new int[]{empty.index(at),Block.getId(owner)};
            var grid = new FramePacket(id,1,-1,1,false,pose,null,delta,java.util.List.of(motion)).apply(null);
            var scene = new ProjectedGrid(grid,map);
            var local = Vec3.atCenterOf(at).subtract(axis.scale(.75));
            var space = new SurfaceMotion(scene);
            var inside = AABB.ofSize(map.project(local),.04,.04,.04);
            h.assertTrue(space.intersects(inside),"Ignored overhanging solid " + dir);
            h.assertTrue(!space.intersects(AABB.ofSize(map.project(local.add(axis)),.04,.04,.04)),
                    "Invisible solid ahead of moving piston " + dir);
            // The moving piston is a collision-only part in vanilla.
            h.assertTrue(scene.pick(map.project(local.add(0,2,0)),map.project(local)) == null,
                    "Invented a selectable face " + dir);
            if (dir.getAxis() != Direction.Axis.Y) {
                var feet = map.project(local.add(0,.5,0));
                var body = AABB.ofSize(feet.add(0,.5,0),.12,1,.12);
                var contact = space.support(body,.02,.02);
                h.assertTrue(contact != null && contact.cell().equals(at) && contact.local().distanceTo(local.add(0,.5,0)) < .2,
                        "Lost overhanging contact " + dir);
                h.assertTrue(Math.abs(space.axis(body.move(0,.5,0),1,-1)+.5)<.001,"Fell through overhang " + dir);
            }
            var end = new PistonSample(at,Blocks.STONE.defaultBlockState(),dir,true,false,1);
            var moved = new FramePacket(id,2,1,2,false,pose,null,new int[0],java.util.List.of(end)).apply(grid);
            h.assertTrue(!new SurfaceMotion(new ProjectedGrid(moved,map)).intersects(inside),
                    "Progress-only delta lost " + dir);
            var gone = new FramePacket(id,3,2,3,false,pose,null,new int[0],java.util.List.of()).apply(moved);
            h.assertTrue(gone.getBlockEntity(at) == null && grid.getBlockEntity(at) != null,"Cleared original");
            count++;
        }
        LogUtils.getLogger().info("MECH_OVERHANG directions={} sweep=ok support=ok progressOnly=ok remove=ok",count);
        h.succeed();
    }

    private abstract static class Probe extends RigFixture {
        final ServerPlayer player = PlayerFixture.make(world, "Mechanism");
        int tick;
        long sequence;
        private CellGrid sent, received;
        private long revision = -1;
        ProjectedGrid replica;

        Probe(GameTestHelper h, int index) { super(h, index); }

        @Override final boolean sample() {
            tick++;
            h.assertTrue(rig.obstacle() == null && rig.projected().cells.current(grid, origin),
                    "Blocked motion or stale snapshot at " + tick);
            // Check the material and pose actually carried by the public packet format.
            var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), grid.registryAccess(), ConnectionType.NEOFORGE);
            try {
                FramePacket.CODEC.encode(buf, FramePacket.between(rig, sent, revision));
                var frame = FramePacket.CODEC.decode(buf);
                h.assertTrue(!buf.isReadable() && frame.baseRevision() == revision && frame.version() == rig.version(),
                        "Unexpected frame sequence");
                sent = rig.projected().cells;
                revision = frame.revision();
                received = frame.apply(received);
                h.assertTrue(received.current(grid, origin), "Stale replica at " + tick);
                replica = new ProjectedGrid(received, Lattice.workshop(frame.pose(), frame.arm()));
            } finally { buf.release(); }
            return step();
        }

        void reload() {
            var id = rig.id();
            var tag = rig.save(new CompoundTag(), world.registryAccess());
            rig.release();
            h.assertTrue(!rig.ownsResources(), "Retained control handles");
            rig = FlexRig.read(tag, world.registryAccess());
            h.assertTrue(id.equals(rig.id()) && rig.origin().equals(origin), "Changed rig address");
            sent = received = null;
            revision = -1;
        }

        abstract boolean step();
        BlockPos at(BlockPos p) { return origin.offset(p); }
        BlockState state(BlockPos p) { return grid.getBlockState(at(p)); }
        void set(BlockPos p, BlockState s) { grid.setBlockAndUpdate(at(p), s); }
        void power(BlockPos p, boolean on) { set(p, (on ? Blocks.REDSTONE_BLOCK : Blocks.AIR).defaultBlockState()); }

        boolean use(BlockPos p, Vec3 eye, Vec3 aim) {
            var scene = replica;
            PlayerFixture.look(player, scene.map.project(eye), scene.map.project(aim));
            var hit = Aim.pick(player, scene);
            h.assertTrue(hit != null && hit.pos().equals(p) && access(player).permits(p, VolumeActionEvent.Operation.USE)
                    && player.getMainHandItem().isEmpty() && player.containerMenu == player.inventoryMenu,
                    "Invalid use precondition at " + p + " hit=" + hit);
            return rig.actions.handle(access(player), new ActionPacket(rig.id(), rig.version(), rig.revision(),
                    ++sequence, ActionPacket.Kind.USE, InteractionHand.MAIN_HAND, p, hit.face()));
        }

        void single() {
            h.assertTrue(use(CHEST, new Vec3(10.8, 2.62, 4.5), new Vec3(8.5, 1.4, 4.5))
                    && player.containerMenu instanceof ChestMenu menu && menu.stillValid(player)
                    && menu.getContainer() == grid.getBlockEntity(at(CHEST)), "Failed single chest control");
        }

        boolean occupies(Vec3 local) {
            return new SurfaceMotion(replica).intersects(AABB.ofSize(replica.map.project(local), .03, .03, .03));
        }

        @Override void cleanup() {
            if (player.containerMenu != player.inventoryMenu) player.closeContainer();
        }
    }

    /** Repeat the exact same powered and unpowered sequence, first stationary, then during a turn. */
    private abstract static class Cycle extends Probe {
        double before;
        Cycle(GameTestHelper h, int index) { super(h, index); }
        abstract void install();
        abstract void check(boolean powered, boolean ending);
        void observe() {}
        abstract void report();

        @Override boolean step() {
            if (tick == 1) install();
            if (tick == 20) rig.setTarget("bend", 24);
            observe();
            if (tick == 6 || tick == 26) {
                before = rig.pose().yaw();
                check(false, false);
            }
            if (tick == 12 || tick == 32) check(true, false);
            if (tick == 18 || tick == 38) {
                check(false, true);
                double delta = rig.pose().yaw() - before;
                h.assertTrue(tick == 18 ? Math.abs(delta) < .1 : delta > 4, "Invalid motion control " + delta);
                if (tick == 38) {
                    report();
                    return true;
                }
                reload();
            }
            return false;
        }
    }

    @GameTest(template = "joint", timeoutTicks = 400)
    public static void pistonsAndLid(GameTestHelper h) {
        new Cycle(h, 50) {
            final BlockPos[] bases = {new BlockPos(2, 2, 3), new BlockPos(6, 2, 4)};
            int moving, mismatches;

            @Override void install() {
                for (var base : bases) {
                    set(base, Blocks.STICKY_PISTON.defaultBlockState().setValue(PistonBaseBlock.FACING, Direction.EAST));
                    set(base.east(), Blocks.STONE.defaultBlockState());
                }
            }

            @Override void observe() {
                for (var base : bases) for (int dx = 0; dx <= 2; dx++) {
                    var p = base.east(dx);
                    if (!(grid.getBlockEntity(at(p)) instanceof PistonMovingBlockEntity)) continue;
                    moving++;
                    var live = state(p).getCollisionShape(grid, at(p));
                    var snapshot = state(p).getCollisionShape(replica.cells, p);
                    if (Shapes.joinIsNotEmpty(live, snapshot, BooleanOp.NOT_SAME)) mismatches++;
                }
            }

            @Override void check(boolean on, boolean ending) {
                for (var base : bases) {
                    var dest = base.east(2);
                    h.assertTrue(state(base).getValue(PistonBaseBlock.EXTENDED) == on
                            && state(base.east()).is(on ? Blocks.PISTON_HEAD : Blocks.STONE)
                            && (on ? state(dest).is(Blocks.STONE) : state(dest).isAir()), "Piston failed at " + base);
                    var center = Vec3.atCenterOf(dest);
                    var scene = replica;
                    var hit = scene.pick(scene.map.project(center.add(0, 1, 0)), scene.map.project(center));
                    h.assertTrue((on ? hit != null && hit.pos().equals(dest) : hit == null) && occupies(center) == on,
                            "Incorrect piston endpoint projection " + dest);
                }
                h.assertTrue(ChestBlock.isChestBlockedAt(grid, at(CHEST)) == on, "Wrong lid clearance");
                if (on) {
                    h.assertTrue(!player.containerMenu.stillValid(player), "Covered menu stayed valid");
                    player.closeContainer();
                    h.assertTrue(!use(CHEST, new Vec3(10.8, 2.62, 4.5), new Vec3(8.5, 1.4, 4.5))
                            && player.containerMenu == player.inventoryMenu, "Opened under piston load");
                } else {
                    single();
                    if (ending) player.closeContainer();
                }
                if (!ending) for (var base : bases) power(base.above(), !on);
            }

            @Override void report() {
                h.assertTrue(moving > 0, "Never sampled a moving piston");
                h.assertTrue(mismatches == 0, "Transient piston collision mismatches " + mismatches + "/" + moving);
                LogUtils.getLogger().info("MECH_PISTON static+turn yaw={} lanes=3->4,7->8 lid=open/blocked/open "
                        + "endpoints=ok movingSamples={} collisionMismatches={}", rig.pose().yaw(), moving, mismatches);
            }
        }.run(380);
    }

    @GameTest(template = "joint", timeoutTicks = 400)
    public static void doorPair(GameTestHelper h) {
        new Cycle(h, 51) {
            final BlockPos[] doors = {new BlockPos(4, 1, 3), new BlockPos(8, 1, 3)};
            int checks;

            @Override void install() {
                for (var door : doors) {
                    var east = Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, Direction.EAST);
                    int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
                    grid.setBlock(at(door), east.setValue(DoorBlock.HALF, DoubleBlockHalf.LOWER), flags);
                    grid.setBlock(at(door.above()), east.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER), flags);
                }
            }

            @Override void observe() {
                if (tick != 2 && tick != 5 && tick != 22 && tick != 25) return;
                boolean opening = tick == 2 || tick == 22;
                var p = opening ? doors[0] : doors[0].above();
                var panel = state(p).getShape(grid, at(p)).bounds().getCenter();
                var eye = Vec3.atCenterOf(doors[0]).add(opening ? 1 : 0, 1.12, 0);
                h.assertTrue(use(p, eye, Vec3.atLowerCornerOf(p).add(panel)), "Empty hand failed on " + p);
                for (var half : new BlockPos[]{doors[0], doors[0].above()})
                    h.assertTrue(state(half).getValue(DoorBlock.OPEN) == opening && !state(half).getValue(DoorBlock.POWERED),
                            "Manual click desynchronised the door " + half);
                h.assertTrue(!state(doors[1]).getValue(DoorBlock.OPEN), "Unrelated door moved");
            }

            @Override void check(boolean on, boolean ending) {
                for (var door : doors) {
                    for (int dy = 0; dy < 2; dy++) {
                        var p = door.above(dy);
                        var s = state(p);
                        h.assertTrue(s.is(Blocks.OAK_DOOR) && s.getValue(DoorBlock.OPEN) == on
                                && s.getValue(DoorBlock.POWERED) == on && s.getValue(DoorBlock.HALF)
                                == (dy == 0 ? DoubleBlockHalf.LOWER : DoubleBlockHalf.UPPER), "Door lost a half " + p);
                        var panel = s.getCollisionShape(grid, at(p)).bounds();
                        var center = Vec3.atCenterOf(p);
                        var solid = Vec3.atLowerCornerOf(p).add(panel.getCenter());
                        var scene = replica;
                        var hit = scene.pick(scene.map.project(center), scene.map.project(solid));
                        h.assertTrue((panel.getXsize() > .8) == on && occupies(solid) && !occupies(center)
                                && hit != null && hit.pos().equals(p), "Incorrect panel orientation " + p);
                        checks++;
                    }
                }
                if (ending) {
                    single();
                    player.closeContainer();
                } else for (var door : doors) power(door.west(), !on);
            }

            @Override void report() {
                LogUtils.getLogger().info("MECH_DOOR static+turn yaw={} closed/open/closed halvesChecked={} manual=lower+upper",
                        rig.pose().yaw(), checks);
            }
        }.run(380);
    }

    @GameTest(template = "joint", timeoutTicks = 600)
    public static void detectorCart(GameTestHelper h) {
        new Probe(h, 52) {
            final BlockPos sensor = new BlockPos(8, 1, 3);
            final BlockPos lamp = sensor.north();
            MinecartChest cart;
            int launches, released, crossed, samples;
            boolean detected;
            double initialYaw, lastX;

            void launch() {
                var spawn = Vec3.atLowerCornerOf(origin).add(2.5, 1.07, 3.5);
                cart = new MinecartChest(grid, spawn.x, spawn.y, spawn.z);
                cart.setItem(0, new ItemStack(Items.IRON_INGOT, 7));
                cart.setDeltaMovement(.28, 0, 0);
                h.assertTrue(grid.addFreshEntity(cart), "Could not insert chest cart");
                launches++;
                crossed = samples = 0;
                initialYaw = rig.pose().yaw();
                lastX = 2.5;
                detected = false;
            }

            @Override boolean step() {
                if (tick == 1) {
                    for (int x = 2; x <= 11; x++) set(new BlockPos(x, 1, 3), x == 8
                            ? Blocks.DETECTOR_RAIL.defaultBlockState().setValue(DetectorRailBlock.SHAPE, RailShape.EAST_WEST)
                            : Blocks.RAIL.defaultBlockState().setValue(RailBlock.SHAPE, RailShape.EAST_WEST));
                    set(lamp, Blocks.REDSTONE_LAMP.defaultBlockState());
                    return false;
                }
                boolean powered = state(sensor).getValue(DetectorRailBlock.POWERED);
                boolean lit = state(lamp).getValue(RedstoneLampBlock.LIT);
                var scene = replica;
                for (int x : new int[]{3, 4, 7, 8}) {
                    var rail = new BlockPos(x, 1, 3);
                    Vec3 point = Vec3.atLowerCornerOf(rail).add(.5, .05, .5);
                    var hit = scene.pick(scene.map.project(point.add(0, .6, 0)), scene.map.project(point));
                    h.assertTrue(hit != null && hit.pos().equals(rail) && !occupies(point), "Wrong rail shape at " + rail);
                }
                if (tick == 5 || (tick == released + 35 && launches == 1 && cart == null)) {
                    h.assertTrue(!powered && !lit, "Detector already triggered");
                    launch();
                } else if (cart != null) {
                    var local = cart.position().subtract(Vec3.atLowerCornerOf(origin));
                    h.assertTrue(cart.isOnRails() && Math.abs(local.z - 3.5) < .02 && local.x > lastX
                            && local.x - lastX <= .41, "Cart stopped, skipped or derailed at " + local);
                    h.assertTrue(grid.getEntity(cart.getUUID()) == cart && world.getEntity(cart.getUUID()) == null
                            && cart.countItem(Items.IRON_INGOT) == 7, "Cart identity or cargo changed");
                    for (int edge : new int[]{4, 8}) if (lastX < edge && local.x >= edge) crossed++;
                    samples++;
                    lastX = local.x;
                    if (powered && lit && local.x >= 7.5 && local.x <= 9.5) detected = true;
                    if (lastX > 9.7) {
                        var delta = rig.pose().yaw() - initialYaw;
                        h.assertTrue(crossed == 2 && detected && (launches == 1 ? Math.abs(delta) < .1 : delta > 4),
                                "Boundary or detector failure " + crossed + " detected=" + detected + " yaw=" + delta);
                        LogUtils.getLogger().info("MECH_CART launch={} samples={} x=2.5->{} yawDelta={} crossings={} "
                                + "signal=on cargo=7 displayEntity=false", launches, samples, lastX, delta, crossed);
                        cleanup();
                        released = tick;
                    }
                } else if (launches > 0 && tick == released + 30) {
                    h.assertTrue(!powered && !lit, "Detector or lamp did not reset");
                    if (launches == 2) {
                        LogUtils.getLogger().info("MECH_CART_RESET launches=2 off=true");
                        return true;
                    }
                    reload();
                } else if (launches == 1 && tick == released + 31) {
                    rig.setTarget("bend", 28);
                }
                return false;
            }

            @Override void cleanup() {
                if (cart != null) {
                    cart.clearContent();
                    cart.discard();
                    cart = null;
                }
            }
        }.run(570);
    }

    @GameTest(template = "joint", timeoutTicks = 400)
    public static void pairedContainers(GameTestHelper h) {
        new Cycle(h, 53) {
            final BlockPos[] pairs = {new BlockPos(3, 1, 3), new BlockPos(7, 1, 3)};
            // A plain two-column clearance template. No entity construction or summoning callbacks.
            final BlockPattern rule = BlockPatternBuilder.start().aisle("..", "LR")
                    .where('.', BlockInWorld.hasState(BlockState::isAir))
                    .where('L', BlockInWorld.hasState(s -> s.is(Blocks.CHEST) && s.getValue(ChestBlock.TYPE) == ChestType.LEFT))
                    .where('R', BlockInWorld.hasState(s -> s.is(Blocks.CHEST) && s.getValue(ChestBlock.TYPE) == ChestType.RIGHT))
                    .build();

            ChestBlockEntity box(BlockPos p) { return (ChestBlockEntity) grid.getBlockEntity(at(p)); }

            @Override void install() {
                for (var left : pairs) {
                    var north = Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, Direction.NORTH);
                    int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
                    grid.setBlock(at(left), north.setValue(ChestBlock.TYPE, ChestType.LEFT), flags);
                    grid.setBlock(at(left.east()), north.setValue(ChestBlock.TYPE, ChestType.RIGHT), flags);
                    box(left).setItem(0, new ItemStack(Items.COPPER_INGOT, 2));
                    box(left.east()).setItem(0, new ItemStack(Items.COPPER_INGOT, 3));
                }
            }

            @Override void check(boolean covered, boolean ending) {
                for (var left : pairs) {
                    h.assertTrue(box(left).countItem(Items.COPPER_INGOT) == 2
                            && box(left.east()).countItem(Items.COPPER_INGOT) == 3, "Changed chest contents");
                    h.assertTrue((rule.matches(grid, at(left.above()), Direction.NORTH, Direction.UP) != null)
                            != covered, "Incorrect vanilla clearance template " + left);
                    for (int dx = 0; dx <= 1; dx++) {
                        var p = left.east(dx);
                        var combined = ChestBlock.getContainer((ChestBlock) Blocks.CHEST, state(p), grid, at(p), false);
                        h.assertTrue(covered ? combined == null : combined != null && combined.getContainerSize() == 54
                                && combined.countItem(Items.COPPER_INGOT) == 5, "Incorrect paired chest access " + p);
                        var center = Vec3.atCenterOf(p);
                        var scene = replica;
                        var hit = scene.pick(scene.map.project(center.add(0, 0, -.7)), scene.map.project(center));
                        h.assertTrue(hit != null && hit.pos().equals(p) && occupies(center), "Wrong chest half " + p);
                    }
                }
                if (!covered && !ending) {
                    var p = tick == 6 ? pairs[0] : pairs[1].east();
                    var center = Vec3.atCenterOf(p);
                    h.assertTrue(use(p, center.add(0, 1.12, -1.35), center.add(0, -.2, 0))
                            && player.containerMenu instanceof ChestMenu menu && menu.stillValid(player)
                            && menu.getContainer().getContainerSize() == 54
                            && menu.getContainer().countItem(Items.COPPER_INGOT) == 5, "Invalid double menu");
                } else if (covered) {
                    h.assertTrue(!player.containerMenu.stillValid(player), "Cover did not invalidate both halves");
                    player.closeContainer();
                }
                if (ending) {
                    single();
                    player.closeContainer();
                } else for (var left : pairs) set(left.east().above(), (covered ? Blocks.AIR : Blocks.STONE).defaultBlockState());
            }

            @Override void report() {
                LogUtils.getLogger().info("MECH_PAIR static+turn yaw={} lanes=3->4,7->8 combined=54 items=2+3 "
                        + "clearance=match/blocked/match menu=54 single=ok", rig.pose().yaw());
            }
        }.run(380);
    }
}
