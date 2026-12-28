package io.github.resetsai.witherstorm.lab;

import com.mojang.logging.LogUtils;
import dev.ryanhcode.sable.api.physics.constraint.ConstraintJointAxis;
import dev.ryanhcode.sable.api.physics.constraint.FixedConstraintConfiguration;
import dev.ryanhcode.sable.api.physics.constraint.GenericConstraintConfiguration;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import java.util.ArrayList;
import java.util.EnumSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DispenserBlock;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.RedstoneLampBlock;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/** Surface and cabin share a moving plot. Only the support at the west face belongs to another plot. */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public class HollowMachineTests {
    private static ServerSubLevel solid(ServerLevel level, BlockPos root, int length) {
        var cells = new ArrayList<BlockPos>();
        for (int x = 0; x < length; x++) for (int y = -3; y <= 3; y++) for (int z = -3; z <= 3; z++) {
            var cell = root.offset(x, y, z);
            level.setBlockAndUpdate(cell, Blocks.STONE.defaultBlockState());
            cells.add(cell);
        }
        return MotionTests.assemble(level, root, cells);
    }

    private static Vector3d pivot(BlockPos pos) {
        return new Vector3d(pos.getX(), pos.getY() + .5, pos.getZ() + .5);
    }

    // The test chooses the player's stance. Placement still requires a real hit on the correct moving face.
    private static void place(GameTestHelper h, ServerSubLevel body, ServerPlayer player, BlockPos feet,
                              BlockPos support, Direction face, Block part, int seq) {
        player.setPos(body.logicalPose().transformPosition(Vec3.atBottomCenterOf(feet)));
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(part.asItem()));
        var hit = MotionTests.pick(h, body, player, support);
        h.assertTrue(hit.getDirection() == face, "Wrong face for " + part + ": " + hit.getDirection());
        MotionTests.use(player, hit, seq);
        h.assertTrue(h.getLevel().getBlockState(support.relative(face)).is(part)
                && player.getMainHandItem().isEmpty(), "Failed placement inside cabin: " + part);
    }

    @GameTest(template = "joint", timeoutTicks = 210)
    public static void surfaceToInterior(GameTestHelper h) {
        var level = h.getLevel();
        h.assertTrue(level.getServer() instanceof GameTestServer, "Dedicated GameTest only");
        var forced = new ArrayList<ChunkPos>();
        for (int x = 56; x <= 58; x++) {
            if (level.setChunkForced(x, 2, true)) forced.add(new ChunkPos(x, 2));
        }
        var root = new BlockPos(918, 110, 40);
        var base = solid(level, root.west(3), 3);
        var cabin = solid(level, root, 7);
        var a = base.getPlot().getCenterBlock();
        var b = cabin.getPlot().getCenterBlock();
        var id = cabin.getUniqueId();
        var container = SubLevelContainer.getContainer(level);
        var physics = container.physicsSystem().getPipeline();
        var anchor = physics.addConstraint(null, base, new FixedConstraintConfiguration(
                pivot(root), pivot(a.east(3)), new Quaterniond()));
        var hinge = physics.addConstraint(base, cabin, new GenericConstraintConfiguration(
                pivot(a.east(3)), pivot(b), new Quaterniond(), new Quaterniond(),
                EnumSet.allOf(ConstraintJointAxis.class)));
        hinge.setContactsEnabled(false);

        // Excavate AFTER assembly. The solid shell stays connected around the cavity.
        int removed = 0;
        for (int x = 1; x <= 5; x++) for (int y = -2; y <= 2; y++) for (int z = -2; z <= 2; z++) {
            var cell = b.offset(x, y, z);
            if (level.getBlockState(cell).is(Blocks.STONE) && level.removeBlock(cell, false)) removed++;
        }
        h.assertTrue(removed == 125, "Incomplete excavation " + removed);
        var chest = b.east(4);
        var hatch = chest.north(3);
        var hopper = chest.above();
        var barrel = chest.above(2);
        var dropper = chest.above(3);
        var support = dropper.west();
        var lever = support.above();
        var lamp = support.below();
        // Fixture supplies the surface dropper and a stone plinth. Build the receiver from inside.
        level.setBlockAndUpdate(chest.below(2), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(chest.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(dropper, Blocks.DROPPER.defaultBlockState().setValue(DispenserBlock.FACING, Direction.DOWN));
        var player = MotionTests.player(level);

        class Run {
            double minYaw, maxYaw, travel;
            int opened;
            Container src, buffer, funnel, dst;
            Vec3 start;

            void build() {
                player.setShiftKeyDown(true);
                var stance = chest.above().north();
                place(h, cabin, player, stance, chest.below(), Direction.UP, Blocks.CHEST, 1);
                place(h, cabin, player, stance, chest, Direction.UP, Blocks.HOPPER, 2);
                place(h, cabin, player, chest.north(), dropper, Direction.DOWN, Blocks.BARREL, 3);
                place(h, cabin, player, support.below(5), support, Direction.DOWN, Blocks.REDSTONE_LAMP, 4);
                player.setShiftKeyDown(false);
                LogUtils.getLogger().info("HOLLOW_BUILD player=survival placed=chest,hopper,barrel,lamp shellDropper=fixture");
                src = (Container) level.getBlockEntity(dropper);
                buffer = (Container) level.getBlockEntity(barrel);
                funnel = (Container) level.getBlockEntity(hopper);
                dst = (Container) level.getBlockEntity(chest);
                src.setItem(0, new ItemStack(Items.DIAMOND, 3));
                start = cabin.logicalPose().transformPosition(Vec3.atCenterOf(chest));
            }

            void tick(int tick) {
                double target = 18 * Math.sin(2 * Math.PI * Math.clamp((tick - 12) / 152.0, 0, 1));
                hinge.setFrame1(pivot(a.east(3)), new Quaterniond().rotationY(Math.toRadians(target)));
                physics.wakeUp(cabin);
                var pose = cabin.logicalPose();
                var center = pose.transformPosition(Vec3.atCenterOf(chest));
                var direction = center.subtract(pose.transformPosition(Vec3.atCenterOf(b)));
                double yaw = Math.toDegrees(Math.atan2(-direction.z, direction.x));
                minYaw = Math.min(minYaw, yaw);
                maxYaw = Math.max(maxYaw, yaw);
                travel = Math.max(travel, center.distanceTo(start));
                h.assertTrue(hinge.isValid() && anchor.isValid() && container.getSubLevel(id) == cabin,
                        "Cabin detached at " + tick);
                h.assertTrue(level.getBlockEntity(chest) == dst && level.getBlockEntity(dropper) == src
                        && level.getBlockEntity(barrel) == buffer && level.getBlockEntity(hopper) == funnel,
                        "Machine replaced at " + tick);
                if (tick == 10 || tick % 22 == 0 && tick <= 132) {
                    // Reposition a simulated survival player above the roof. Require actual ray hit and use packet.
                    player.setPos(pose.transformPosition(Vec3.atBottomCenterOf(lever.above())));
                    if (tick == 10) {
                        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.LEVER));
                        MotionTests.use(player, MotionTests.pick(h, cabin, player, support), tick);
                        h.assertTrue(level.getBlockState(lever).is(Blocks.LEVER) && player.getMainHandItem().isEmpty(),
                                "Surface lever placement failed");
                    } else {
                        MotionTests.use(player, MotionTests.pick(h, cabin, player, lever), tick);
                        h.assertTrue(level.getBlockState(lever).getValue(LeverBlock.POWERED) == (tick % 44 == 22),
                                "Lever toggle failed at " + tick);
                    }
                }
                int left = src.countItem(Items.DIAMOND), right = dst.countItem(Items.DIAMOND);
                int transit = buffer.countItem(Items.DIAMOND) + funnel.countItem(Items.DIAMOND);
                h.assertTrue(left + transit + right == 3, "Items lost or duplicated at " + tick);
                if (tick % 22 == 21 && tick <= 153) {
                    boolean on = level.getBlockState(lamp).getValue(RedstoneLampBlock.LIT);
                    LogUtils.getLogger().info("HOLLOW_CIRCUIT tick={} yaw={} lamp={} roof={} transit={} inside={}",
                            tick, yaw, on, left, transit, right);
                    h.assertTrue(on == (tick % 44 == 43) && right == (tick + 1) / 44 && transit == 0,
                            "Incorrect response at " + tick);
                }
                if (tick == 48 || tick == 121 || tick == 155) {
                    // Aim through the centre of one side-wall block from OUTSIDE the cabin.
                    var eye = pose.transformPosition(Vec3.atCenterOf(chest).add(0, 0, -4.25));
                    player.setPos(eye.add(0, -player.getEyeHeight(), 0));
                    if (tick == 48) {
                        var wall = MotionTests.pick(h, cabin, player, hatch);
                        h.assertTrue(player.gameMode.destroyBlock(wall.getBlockPos()) && level.isEmptyBlock(hatch),
                                "Hatch excavation failed");
                    }
                    var hit = MotionTests.pick(h, cabin, player, chest);
                    MotionTests.use(player, hit, tick);
                    h.assertTrue(player.containerMenu instanceof ChestMenu menu && menu.getContainer() == dst
                            && menu.stillValid(player) && menu.getSlot(0).getItem().getCount() == right,
                            "Cannot open the original chest through the hatch at " + tick);
                    player.closeContainer();
                    opened++;
                    LogUtils.getLogger().info("HOLLOW_ACCESS tick={} yaw={} sameChest=true items={}", tick, yaw, right);
                    if (tick == 155) {
                        level.setBlockAndUpdate(hatch, Blocks.STONE.defaultBlockState());
                        MotionTests.pick(h, cabin, player, hatch);
                    }
                }
                if (tick == 180) {
                    LogUtils.getLogger().info("HOLLOW_RESULT removed=125 yawMin={} yawMax={} maxTravel={} opened={} roof={} inside={}",
                            minYaw, maxYaw, travel, opened, left, right);
                    h.assertTrue(minYaw < -16 && maxYaw > 16 && travel > 1 && Math.abs(yaw) < 1,
                            "Incomplete sweep or return");
                    h.assertTrue(opened == 3 && left == 0 && right == 3 && level.getBlockState(hatch).is(Blocks.STONE),
                            "Access, transfer or closure failed");
                }
            }

            void close() {
                if (player.containerMenu != player.inventoryMenu) player.closeContainer();
                if (hinge.isValid()) hinge.remove();
                if (anchor.isValid()) anchor.remove();
                if (!cabin.isRemoved()) MotionTests.release(cabin);
                if (!base.isRemoved()) MotionTests.release(base);
                for (var c : forced) level.setChunkForced(c.x, c.z, false);
            }
        }
        var run = new Run();
        for (int i = 1; i <= 180; i++) {
            int tick = i;
            // Allow world-space ray queries to see the newly assembled cabin.
            h.runAfterDelay(6 + tick, () -> {
                try {
                    if (tick == 1) run.build();
                    run.tick(tick);
                } catch (RuntimeException e) {
                    run.close();
                    throw e;
                }
                if (tick == 180) {
                    run.close();
                    h.succeed();
                }
            });
        }
    }
}
