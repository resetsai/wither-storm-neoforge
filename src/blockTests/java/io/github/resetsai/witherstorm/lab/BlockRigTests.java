package io.github.resetsai.witherstorm.lab;

import com.mojang.logging.LogUtils;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.ticket.SubLevelLoadingTicketType;
import io.github.resetsai.witherstorm.BlockRig;
import java.util.ArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.util.Unit;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RedstoneLampBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public class BlockRigTests {
    @GameTest(template = "joint", timeoutTicks = 230)
    public static void loadedArmWithMachine(GameTestHelper h) {
        var level = h.getLevel();
        h.assertTrue(level.getServer() instanceof GameTestServer, "Dedicated GameTest only");
        var loaded = new ArrayList<ChunkPos>();
        for (int x = 23; x <= 25; x++) for (int z = 2; z <= 3; z++) {
            if (level.setChunkForced(x, z, true)) loaded.add(new ChunkPos(x, z));
        }
        var root = new BlockPos(380, 110, 40);
        // GameTestServer reuses its dimension directory. Give this run a fresh registry.
        level.getDataStorage().set("witherstorm_blockrig", new BlockRig());
        var rig = BlockRig.get(level, true);
        var container = SubLevelContainer.getContainer(level);
        rig.build(level, root);
        for (var body : new dev.ryanhcode.sable.sublevel.ServerSubLevel[]{rig.platform(), rig.wing()})
            container.addForceLoadTicket(body, SubLevelLoadingTicketType.COMMAND_FORCED, Unit.INSTANCE);
        var base = rig.platform().getPlot().getCenterBlock();
        var axis = rig.wing().getPlot().getCenterBlock();
        var supply = base.offset(4, 1, 2);
        var lamp = base.offset(5, 1, -2);
        var power = lamp.west(2);
        var chest = (ChestBlockEntity) level.getBlockEntity(supply);
        chest.setItem(0, new ItemStack(Items.DIAMOND, 3));
        chest.setItem(1, new ItemStack(Items.COBBLESTONE, 12));
        var player = h.makeMockPlayer(net.minecraft.world.level.GameType.SURVIVAL);
        var marker = axis.offset(5, 1, 0);
        level.setBlockAndUpdate(marker, Blocks.GOLD_BLOCK.defaultBlockState());
        h.runAfterDelay(20, () -> {
            h.assertTrue(level.getBlockState(lamp).getValue(RedstoneLampBlock.LIT), "Control lamp dark");
            rig.target("shift", 3);
            rig.target("bend", 18);
            rig.target("pitch", 12);
            level.removeBlock(power, false);
        });
        h.runAfterDelay(41, () -> {
            h.assertTrue(!level.getBlockState(lamp).getValue(RedstoneLampBlock.LIT), "Lamp stuck on");
            level.setBlockAndUpdate(power, Blocks.REDSTONE_BLOCK.defaultBlockState());
            // A foreign mechanism below blocks all nine sockets even though most contain air.
            var obstruction = base.offset(3, -3, 0);
            level.setBlockAndUpdate(obstruction, Blocks.PISTON.defaultBlockState());
            boolean rejected = false;
            try { rig.feed(level); } catch (IllegalStateException expected) { rejected = true; }
            h.assertTrue(rejected && chest.getItem(1).getCount() == 12, "Blocked insertion consumed material");
            level.removeBlock(obstruction, false);
            var pos = rig.feed(level);
            h.assertTrue(pos.getY() == -2 && level.getBlockState(base.offset(pos)).is(Blocks.COBBLESTONE),
                "Material did not attach to underside");
        });
        for (int tick : new int[]{52, 69, 92, 130, 180}) {
            h.runAfterDelay(tick, () -> {
                var pose = rig.wing().logicalPose();
                Vec3 target = pose.transformPosition(Vec3.atCenterOf(marker));
                Vec3 back = pose.transformPositionInverse(target);
                double error = back.distanceTo(Vec3.atCenterOf(marker));
                Vec3 eye = pose.transformPosition(Vec3.atCenterOf(marker.above(3)));
                var clip = level.clip(new ClipContext(eye, target, ClipContext.Block.OUTLINE,
                    ClipContext.Fluid.NONE, player));
                h.assertTrue(clip.getType() == HitResult.Type.BLOCK && clip.getBlockPos().equals(marker)
                    && clip.getDirection() == net.minecraft.core.Direction.UP, "Wrong plot, address or face at " + tick);
                h.assertTrue(error < 1E-5, "Pose roundtrip drift " + error);
                h.assertTrue(chest == level.getBlockEntity(supply) && chest.getItem(0).getCount() == 3,
                    "Machine or inventory replaced");
                h.assertTrue(level.getBlockState(lamp).getValue(RedstoneLampBlock.LIT), "Power lost on moving machine");
                LogUtils.getLogger().info("RIG_POSE tick={} {} inverseError={} face={}", tick, rig.status(level),
                    error, clip.getDirection());
            });
        }
        h.runAfterDelay(85, () -> {
            for (int i = 0; i < 8; i++) rig.feed(level);
            boolean full = false;
            try { rig.feed(level); } catch (IllegalStateException expected) { full = true; }
            h.assertTrue(full && chest.getItem(1).getCount() == 3, "Duplicate or missing material");
            LogUtils.getLogger().info("RIG_FEED nine attached, 12 -> 3. Piston guard and full surface rejected");
        });
        h.runAfterDelay(190, () -> {
            Vec3 v = rig.wing().logicalPose().transformPosition(Vec3.atCenterOf(axis.east(7)))
                .subtract(rig.wing().logicalPose().transformPosition(Vec3.atCenterOf(axis))).normalize();
            var center = rig.platform().logicalPose().transformPosition(Vec3.atCenterOf(base));
            h.assertTrue(Math.abs(center.z - (root.getZ() + 3.5)) < 0.1, "Rail missed " + center);
            h.assertTrue(Math.abs(Math.toDegrees(Math.atan2(-v.z, v.x)) - 18) < 1.5
                && Math.abs(Math.toDegrees(Math.asin(v.y)) - 12) < 1.5, "Angle mismatch " + v);
            h.assertTrue(level.getBlockState(base.offset(1, 7, 0)).is(Blocks.LADDER), "Ladder lost");
            for (var body : new dev.ryanhcode.sable.sublevel.ServerSubLevel[]{rig.wing(), rig.platform()})
                MotionTests.release(body);
            var empty = new BlockRig();
            empty.setDirty();
            level.getDataStorage().set("witherstorm_blockrig", empty);
            h.succeed();
        });
    }
}
