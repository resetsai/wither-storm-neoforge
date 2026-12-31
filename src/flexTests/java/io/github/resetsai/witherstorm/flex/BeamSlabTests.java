package io.github.resetsai.witherstorm.flex;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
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

/** Dedicated server GameTests for M6.2-A slab peel, grace window, bonded pet veto, reload and suction protection. */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class BeamSlabTests {
    private static final BlockPos SITE_PEEL = new BlockPos(56600, 288, 136);
    private static final BlockPos SITE_GRACE = new BlockPos(56664, 288, 136);
    private static final BlockPos SITE_PET = new BlockPos(56728, 288, 136);
    private static final BlockPos SITE_RELOAD = new BlockPos(56792, 288, 136);
    private static final BlockPos SITE_PROTECT = new BlockPos(56856, 288, 136);

    private final UUID stage = UUID.randomUUID();
    private final BlockPos site;
    private ServerLevel world;
    private ServerPlayer op;

    private BeamSlabTests(BlockPos site) {
        this.site = site;
    }

    private void place(BlockPos at, Block block) {
        world.setBlock(at, block.defaultBlockState(), 18);
    }

    private void clearSite() {
        var min = site.offset(-4, -2, -2);
        var max = site.offset(4, 2, 2);
        for (var p : BlockPos.betweenClosed(min, max)) {
            if (!world.isEmptyBlock(p)) place(p, Blocks.AIR);
        }
    }

    /** 3-cell horizontal OAK_LOG slab (radius=1, exposed on NORTH face, budget=27, resistance=20 < 27). */
    private void buildSlabRow() {
        for (int x = -1; x <= 1; x++) place(site.offset(x, 0, 0), Blocks.OAK_LOG);
    }

    private StormLift planSlab() {
        return new StormLift(op, stage, site, Direction.NORTH, 1);
    }

    private List<TendrilCut.Receipt> debitNext(StormLift lift, StageSupply supply) {
        TendrilCut.Protection guard = (w, group, pos) -> supply == null || !supply.isProtectedFromSuction(pos);
        var cut = new TendrilCut(stage, (w, id) -> id.equals(op.getUUID()) ? op : null, guard);
        var source = lift.next();
        var point = Vec3.atCenterOf(source);
        cut.aperture(op, 1, source, () -> lift.safe(world, op), lift);
        try {
            return cut.tick(world, 12, List.of(new TendrilCut.Sweep(point.add(0, 0, -1), point)));
        } finally {
            cut.stop();
        }
    }

    private Vec3 origin() {
        return Vec3.atCenterOf(site).add(0, 50, -100);
    }

    private void receiveAll(StageSupply supply, List<TendrilCut.Receipt> receipts, GameTestHelper h) {
        var center = origin();
        for (var r : receipts) {
            h.assertTrue(supply.receive(world, r, center, 3000), "StageSupply rejected receipt " + r.id());
        }
    }

    private void assertConserved(GameTestHelper h, StageSupply supply, int expectedCredited) {
        var delta = (long) supply.credited() - supply.units().size() - supply.stored() - supply.placed();
        h.assertTrue(supply.credited() == expectedCredited && delta == 0L,
                "Conservation broken: credited=" + supply.credited()
                        + " flights=" + supply.units().size()
                        + " stored=" + supply.stored()
                        + " placed=" + supply.placed()
                        + " delta=" + delta);
    }

    private void withFixture(GameTestHelper h, int delayAfterSetup, Runnable body) {
        withAsyncFixture(h, delayAfterSetup, cleanup -> {
            try {
                body.run();
            } finally {
                cleanup.run();
            }
        });
    }

    private void withAsyncFixture(GameTestHelper h, int delayAfterSetup, Consumer<Runnable> body) {
        h.assertTrue(world.getServer() instanceof GameTestServer, "Dedicated GameTest only");
        int cx = site.getX() >> 4;
        int cz = site.getZ() >> 4;
        h.assertTrue(world.setChunkForced(cx, cz, true), "Failed to force chunk for " + site);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                world.getChunk(cx + dx, cz + dz);
            }
        }
        var started = new boolean[] {false};
        h.onEachTick(() -> {
            if (started[0] || !TendrilTrace.loaded(world, site)) return;
            started[0] = true;
            var storage = world.getDataStorage();
            var previous = storage.get(StormStage.FACTORY, StormStage.FILE);
            op = new FakePlayer(world, new GameProfile(UUID.randomUUID(), "SlabPilot")) {
                @Override protected int getPermissionLevel() { return 2; }
            };
            op.setPos(Vec3.atCenterOf(site).add(5, 0, 0));
            op.setGameMode(GameType.CREATIVE);
            world.addNewPlayer(op);
            Runnable cleanup = () -> {
                clearSite();
                if (!op.isRemoved()) world.removePlayerImmediately(op, Entity.RemovalReason.DISCARDED);
                storage.set(StormStage.FILE, previous);
                world.setChunkForced(cx, cz, false);
            };
            try {
                h.assertTrue(TendrilTrace.loaded(world, site), "Unloaded site " + site);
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
                for (var p : BlockPos.betweenClosed(site.offset(-4, -2, -2), site.offset(4, 2, 2))) {
                    h.assertTrue(world.isEmptyBlock(p), "Occupied site at " + p);
                }
                body.accept(cleanup);
            } catch (Throwable ex) {
                cleanup.run();
                throw ex;
            }
        });
    }

    /** 1. Full multi-cell slab peel to lift.done() == true with exact StageSupply conservation (delta == 0). */
    @GameTest(template = "joint", batch = "beamSlabPeel", timeoutTicks = 300)
    public static void fullSlabPeelConservesReceipts(GameTestHelper h) {
        var t = new BeamSlabTests(SITE_PEEL);
        t.world = h.getLevel();
        t.withFixture(h, 30, () -> {
            t.buildSlabRow();
            var lift = t.planSlab();
            h.assertTrue(lift.size == 3 && !lift.done(), "Expected 3-cell slab, got " + lift.size);
            var supply = new StageSupply(t.stage);
            supply.load(t.world);
            var seen = new ArrayList<UUID>();
            for (int i = 0; i < lift.size; i++) {
                var target = lift.next();
                var receipts = t.debitNext(lift, supply);
                h.assertTrue(receipts.size() == 1, "Debit failed at cell " + i + " " + target);
                var r = receipts.getFirst();
                seen.add(r.id());
                lift.acknowledge(r, t.world.getGameTime());
                t.receiveAll(supply, receipts, h);
                h.assertTrue(t.world.isEmptyBlock(r.source()) && r.cargo().state().is(Blocks.OAK_LOG),
                        "Debited cell not cleared or wrong material at " + r.source());
            }
            h.assertTrue(lift.done() && lift.paid() == 3, "Lift did not finish cleanly: paid=" + lift.paid());
            h.assertTrue(seen.size() == 3 && seen.stream().distinct().count() == 3, "Duplicate receipt IDs");
            t.assertConserved(h, supply, 3);
            var reloaded = new StageSupply(t.stage);
            reloaded.load(t.world);
            t.assertConserved(h, reloaded, 3);
            LogUtils.getLogger().info("SLAB_PEEL_OK size={} paid={} credited={} delta=0",
                    lift.size, lift.paid(), reloaded.credited());
            h.succeed();
        });
    }

    /** 2. Transient stall within GRACE_TICKS recovers; exceeding GRACE_TICKS aborts cleanly and collapses Peel delay. */
    @GameTest(template = "joint", batch = "beamSlabGrace", timeoutTicks = 300)
    public static void graceWindowRecoveryAndAbort(GameTestHelper h) {
        var t = new BeamSlabTests(SITE_GRACE);
        t.world = h.getLevel();
        t.withAsyncFixture(h, 30, cleanup -> {
            t.buildSlabRow();
            var lift = t.planSlab();
            var supply = new StageSupply(t.stage);
            supply.load(t.world);

            var r0 = t.debitNext(lift, supply);
            h.assertTrue(r0.size() == 1, "First cell debit failed");
            var firstId = r0.getFirst().id();
            lift.acknowledge(r0.getFirst(), t.world.getGameTime());
            t.receiveAll(supply, r0, h);
            h.assertTrue(lift.absorbStall() && lift.absorbStall(), "Expected stall absorption inside grace budget");

            h.runAfterDelay(StormLift.GRACE_TICKS - 1, () -> {
                try {
                    supply.tick(t.world, t.origin(), 3000);
                    h.assertTrue(lift.safe(t.world, t.op), "Lift aborted prematurely inside grace window");
                    var r1 = t.debitNext(lift, supply);
                    h.assertTrue(r1.size() == 1, "Failed to resume after transient stall");
                    lift.acknowledge(r1.getFirst(), t.world.getGameTime());
                    t.receiveAll(supply, r1, h);

                    h.runAfterDelay(StormLift.GRACE_TICKS + 2, () -> {
                        try {
                            h.assertTrue(!lift.safe(t.world, t.op),
                                    "Lift remained safe after exceeding grace window");
                            var blocked = t.debitNext(lift, supply);
                            h.assertTrue(blocked.isEmpty(), "Debited cell after grace window expired");
                            h.assertTrue(!t.world.isEmptyBlock(lift.next()), "Remaining cell damaged after abort");

                            // Red-team P2: world.noSave == true must refuse mutation so memory never forks from disk.
                            t.world.noSave = true;
                            try {
                                h.assertTrue(!supply.releasePeel(lift.debitedIds()),
                                        "releasePeel must refuse mutation while world.noSave is true");
                                h.assertTrue(supply.units().stream().anyMatch(u -> u.peel() != null && u.peel().delay() == 2),
                                        "releasePeel mutated memory peel delay while world.noSave was true");
                            } finally {
                                t.world.noSave = false;
                            }
                            h.assertTrue(supply.releasePeel(lift.debitedIds()),
                                    "releasePeel must commit once world.noSave is false");
                            var reloaded = new StageSupply(t.stage);
                            reloaded.load(t.world);
                            for (var u : reloaded.units()) {
                                int expected = u.id().equals(firstId) ? 1 : 0;
                                h.assertTrue(u.peel() != null && u.peel().delay() == expected,
                                        "Expected persisted peel delay=" + expected + ", got "
                                                + (u.peel() == null ? "null" : u.peel().delay()));
                            }
                            t.assertConserved(h, reloaded, 2);
                            h.assertTrue(lift.paid() == 2 && !lift.done(), "Expected partial 2/3 paid state");
                            LogUtils.getLogger().info("SLAB_GRACE_OK recovered=true aborted=true paid={} credited={}",
                                    lift.paid(), reloaded.credited());
                            cleanup.run();
                            h.succeed();
                        } catch (Throwable ex) {
                            cleanup.run();
                            throw ex;
                        }
                    });
                } catch (Throwable ex) {
                    cleanup.run();
                    throw ex;
                }
            });
        });
    }

    /** 3. Bonded player's standalone Wolf on slab cell blocks excavation; wild Wolf does not. */
    @GameTest(template = "joint", batch = "beamSlabPet", timeoutTicks = 300)
    public static void bondedPetBlocksExcavationWildMobDoesNot(GameTestHelper h) {
        var t = new BeamSlabTests(SITE_PET);
        t.world = h.getLevel();
        t.withFixture(h, 30, () -> {
            t.buildSlabRow();
            var lift = t.planSlab();
            var pet = EntityType.WOLF.create(t.world);
            var wild = EntityType.WOLF.create(t.world);
            h.assertTrue(pet != null && wild != null, "Failed to create Wolf entities");
            try {
                wild.moveTo(Vec3.atBottomCenterOf(t.site.above()));
                t.world.addFreshEntity(wild);
                h.assertTrue(!StormWork.nearBondedPet(t.world, t.stage, t.site)
                        && lift.safe(t.world, t.op), "Wild wolf falsely blocked bonded-pet guard");
                wild.discard();

                pet.setOwnerUUID(t.op.getUUID());
                pet.setTame(true, false);
                pet.moveTo(Vec3.atBottomCenterOf(t.site.above()));
                t.world.addFreshEntity(pet);
                h.assertTrue(StormWork.nearBondedPet(t.world, t.stage, t.site)
                        && !lift.safe(t.world, t.op), "Bonded player's tamed wolf failed to block lift");
                var denied = t.debitNext(lift, null);
                h.assertTrue(denied.isEmpty() && t.world.getBlockState(lift.next()).is(Blocks.OAK_LOG),
                        "Excavated slab underneath bonded player's pet");
                // Verify offline owner still protects standalone pet.
                t.world.removePlayerImmediately(t.op, Entity.RemovalReason.DISCARDED);
                h.assertTrue(StormWork.nearBondedPet(t.world, t.stage, t.site),
                        "Offline bonded owner's pet was not protected");
                LogUtils.getLogger().info("SLAB_PET_VETO_OK wildAllowed=true tamedBlocked=true offlineProtected=true");
                h.succeed();
            } finally {
                if (!pet.isRemoved()) pet.discard();
                if (!wild.isRemoved()) wild.discard();
            }
        });
    }

    /** 4. Mid-lift partial peel + StageSupply reload preserves already-debited cells and leaves world intact. */
    @GameTest(template = "joint", batch = "beamSlabReload", timeoutTicks = 300)
    public static void midLiftReloadConservesPartialPeel(GameTestHelper h) {
        var t = new BeamSlabTests(SITE_RELOAD);
        t.world = h.getLevel();
        t.withFixture(h, 30, () -> {
            t.buildSlabRow();
            var lift = t.planSlab();
            var supply = new StageSupply(t.stage);
            supply.load(t.world);
            var r0 = t.debitNext(lift, supply);
            h.assertTrue(r0.size() == 1, "Initial debit failed");
            var first = r0.getFirst();
            lift.acknowledge(first, t.world.getGameTime());
            t.receiveAll(supply, r0, h);
            var remaining = lift.next();
            h.assertTrue(lift.paid() == 1 && !lift.done(), "Expected 1/3 mid-lift state");

            var reloaded = new StageSupply(t.stage);
            reloaded.load(t.world);
            t.assertConserved(h, reloaded, 1);
            var persisted = reloaded.units().getFirst();
            h.assertTrue(reloaded.units().size() == 1
                    && persisted.id().equals(first.id())
                    && persisted.peel() != null
                    && persisted.peel().face() == Direction.NORTH
                    && persisted.peel().delay() == 2
                    && t.world.isEmptyBlock(first.source())
                    && t.world.getBlockState(remaining).is(Blocks.OAK_LOG),
                    "Reload lost debited receipt, peel metadata, or altered remaining slab cell");
            LogUtils.getLogger().info("SLAB_RELOAD_OK paid=1 credited=1 remainingIntact=true");
            h.succeed();
        });
    }

    /** 5. StageSupply.isProtectedFromSuction(BlockPos) blocks re-excavating a recently knocked-down block. */
    @GameTest(template = "joint", batch = "beamSlabProtect", timeoutTicks = 300)
    public static void suctionProtectionBlocksLiftDebit(GameTestHelper h) {
        var t = new BeamSlabTests(SITE_PROTECT);
        t.world = h.getLevel();
        t.withFixture(h, 30, () -> {
            t.buildSlabRow();
            var lift = t.planSlab();
            var target = lift.next();
            var supply = new StageSupply(t.stage);
            supply.load(t.world);
            long protectUntil = t.world.getGameTime() + StageSupply.DEFAULT_KNOCKDOWN_PROTECT_TICKS;
            supply.protectBlock(t.world, target, protectUntil);
            h.assertTrue(supply.isProtectedFromSuction(target), "Knockdown protection was not active");

            var blocked = t.debitNext(lift, supply);
            h.assertTrue(blocked.isEmpty() && t.world.getBlockState(target).is(Blocks.OAK_LOG),
                    "Protected knocked-down block was re-excavated during slab lift");
            t.assertConserved(h, supply, 0);
            LogUtils.getLogger().info("SLAB_PROTECT_OK target={} blocked=true", target.toShortString());
            h.succeed();
        });
    }
}
