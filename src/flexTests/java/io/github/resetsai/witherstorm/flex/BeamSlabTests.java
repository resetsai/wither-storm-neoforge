package io.github.resetsai.witherstorm.flex;

import com.mojang.authlib.GameProfile;
import java.util.List;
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
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class BeamSlabTests {
    private static final BlockPos SITE = new BlockPos(56344, 288, 136);
    private final UUID stage = UUID.randomUUID();
    private ServerLevel world;
    private ServerPlayer op;

    private void place(BlockPos at, Block block) {
        world.setBlock(at, block.defaultBlockState(), 18);
    }

    private void clearSite() {
        for (var p : BlockPos.betweenClosed(SITE.offset(-4, -2, -2), SITE.offset(4, 2, 2))) {
            if (!world.isEmptyBlock(p)) {
                place(p, Blocks.AIR);
            }
        }
    }

    private void placeRow(Block block) {
        for (int x = -1; x <= 1; x++) {
            place(SITE.offset(x, 0, 0), block);
        }
    }

    private List<TendrilCut.Receipt> debitOne(StormLift lift) {
        var cut = new TendrilCut(stage, (w, id) -> id.equals(op.getUUID()) ? op : null);
        var source = lift.next();
        var point = Vec3.atCenterOf(source);
        cut.aperture(op, 1, source, () -> lift.safe(world, op), lift);
        try {
            return cut.tick(world, 12, List.of(new TendrilCut.Sweep(point.add(0, 0, -1), point)));
        } finally {
            cut.stop();
        }
    }

    private void testFullSlabPeelAndConservation(GameTestHelper h) {
        clearSite();
        placeRow(Blocks.DIRT);
        var lift = new StormLift(op, stage, SITE, Direction.NORTH, 1);
        int planned = lift.size;
        h.assertTrue(planned == 3, "Expected 3-cell dirt slab, got " + planned);
        for (int i = 0; i < planned; i++) {
            var receipts = debitOne(lift);
            h.assertTrue(receipts.size() == 1, "Expected 1 receipt at step " + i);
            lift.acknowledge(receipts.getFirst().source(), world.getGameTime());
            new TendrilCut(stage).ack(world, receipts.getFirst().id());
        }
        h.assertTrue(lift.done(), "Slab lift must finish done() == true");
        var batch = lift.batch();
        h.assertTrue(batch.paidCells() == planned && batch.remaining() == 0 && !batch.aborted(),
                "Batch metadata mismatch on complete peel");
    }

    private void testGraceWindowRecovery(GameTestHelper h) {
        clearSite();
        placeRow(Blocks.OAK_LOG);
        var lift = new StormLift(op, stage, SITE, Direction.NORTH, 1);
        var receipts = debitOne(lift);
        h.assertTrue(receipts.size() == 1, "Initial debit failed");
        long paidAt = world.getGameTime();
        lift.acknowledge(receipts.getFirst().source(), paidAt);
        new TendrilCut(stage).ack(world, receipts.getFirst().id());
        h.assertTrue(BeamSlab.withinGraceWindow(paidAt, paidAt + 2), "2-tick hiccup must stay inside grace window");
        h.assertTrue(BeamSlab.withinGraceWindow(paidAt, paidAt + BeamSlab.MAX_GRACE_TICKS),
                "Grace window boundary must be inclusive");
        h.assertTrue(!BeamSlab.withinGraceWindow(paidAt, paidAt + BeamSlab.MAX_GRACE_TICKS + 1),
                "Past grace window must fail closed");
        h.assertTrue(!BeamSlab.withinGraceWindow(paidAt, paidAt - 1),
                "Negative clock delta must fail closed");
        h.assertTrue(lift.safe(world, op), "Lift must remain safe immediately after ack");
    }

    private void testPartialAbortClampsPeelDelay(GameTestHelper h) {
        clearSite();
        placeRow(Blocks.OAK_LOG);
        var lift = new StormLift(op, stage, SITE, Direction.NORTH, 1);
        var receipts = debitOne(lift);
        h.assertTrue(receipts.size() == 1, "First debit failed");
        lift.acknowledge(receipts.getFirst().source(), world.getGameTime());
        new TendrilCut(stage).ack(world, receipts.getFirst().id());
        var raw = new FlowPath.Peel(Direction.NORTH, 22);
        var clamped = BeamSlab.clampPeel(raw, 3, 25, true);
        h.assertTrue(clamped.face() == Direction.NORTH && clamped.delay() == 2,
                "Aborted peel delay must clamp to paidCells - 1 (2), got " + clamped.delay());
        lift.abort();
        h.assertTrue(lift.aborted() && !lift.safe(world, op), "Aborted lift must fail closed");
        var batch = lift.batch();
        h.assertTrue(batch.aborted() && batch.paidCells() + batch.remaining() == batch.totalCells(),
                "Partial abort must conserve cell counts");
        h.assertTrue(lift.clampAbortedPeel(raw).delay() == 0,
                "1 paid cell on abort must clamp delay to 0");
    }

    private void testBondedPetProtection(GameTestHelper h) {
        clearSite();
        placeRow(Blocks.DIRT);
        var lift = new StormLift(op, stage, SITE, Direction.NORTH, 1);
        var wild = EntityType.WOLF.create(world);
        h.assertTrue(wild != null, "Failed to create Wolf");
        wild.setPos(Vec3.atBottomCenterOf(SITE.above()));
        world.addFreshEntity(wild);
        try {
            h.assertTrue(!BeamSlab.bondedPetOn(world, stage, SITE), "Wild wolf must not block bond check");
            wild.tame(op);
            h.assertTrue(BeamSlab.bondedPetOn(world, stage, SITE), "Tamed wolf must protect standing block");
            h.assertTrue(BeamSlab.nearBondOrPet(world, stage, SITE), "nearBondOrPet must trigger for bonded pet");
            h.assertTrue(!lift.safe(world, op), "Lift must abort when bonded pet stands on queued cell");
            h.assertTrue(!StormStage.permittedTarget(world, stage, SITE),
                    "StormWork.clearCell must deny suction under bonded pet");
        } finally {
            wild.discard();
        }
    }

    private void runAll(GameTestHelper h) {
        var storage = world.getDataStorage();
        var previous = storage.get(StormStage.FACTORY, StormStage.FILE);
        op = new FakePlayer(world, new GameProfile(UUID.randomUUID(), "SlabPilot")) {
            @Override protected int getPermissionLevel() { return 2; }
        };
        op.setPos(Vec3.atCenterOf(SITE).add(5, 0, 0));
        op.setGameMode(GameType.CREATIVE);
        world.addNewPlayer(op);
        try {
            var tag = new CompoundTag();
            tag.putInt("Format", 1);
            tag.putUUID("Id", stage);
            tag.putLong("Origin", BlockPos.ZERO.asLong());
            tag.putString("Mode", "LIVE");
            tag.putInt("Divisor", 1);
            tag.putLong("Epoch", 1);
            tag.put("Targeting", new StormPolicy(stage, op.getUUID()).save());
            storage.set(StormStage.FILE, StormStage.read(tag, world.registryAccess()));
            StormAssets.load().join();
            StormStage.update(world);
            h.assertTrue(StormStage.currentWork(world, stage, 1) != null, "No accepted pose");
            testFullSlabPeelAndConservation(h);
            testGraceWindowRecovery(h);
            testPartialAbortClampsPeelDelay(h);
            testBondedPetProtection(h);
        } finally {
            clearSite();
            world.removePlayerImmediately(op, Entity.RemovalReason.DISCARDED);
            storage.set(StormStage.FILE, previous);
        }
    }

    @GameTest(template = "joint", timeoutTicks = 300)
    public static void slabPeelAndPetGuard(GameTestHelper h) {
        var test = new BeamSlabTests();
        test.world = h.getLevel();
        h.assertTrue(test.world.getServer() instanceof GameTestServer, "Dedicated GameTest only");
        int x = SITE.getX() >> 4;
        int z = SITE.getZ() >> 4;
        h.assertTrue(test.world.setChunkForced(x, z, true), "Shared site");
        h.runAfterDelay(30, () -> {
            try {
                h.assertTrue(TendrilTrace.loaded(test.world, SITE), "Unloaded site");
                test.runAll(h);
            } finally {
                test.world.setChunkForced(x, z, false);
            }
            h.succeed();
        });
    }
}
