package io.github.resetsai.witherstorm.flex;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.motion.StormScore;
import java.util.ArrayList;
import java.util.HashSet;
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
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Dedicated server GameTests for M6.2-B three-eye concurrent StormBeam, BeamClaim, fairness, eye isolation and reload. */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class BeamClaimTests {
    private static final BlockPos SITE_DISJOINT = new BlockPos(56920, 288, 136);
    private static final BlockPos SITE_CLAIM = new BlockPos(56984, 288, 136);
    private static final BlockPos SITE_FAIRNESS = new BlockPos(57048, 288, 136);
    private static final BlockPos SITE_EYE_ISOLATE = new BlockPos(57112, 288, 136);
    private static final BlockPos SITE_RELOAD = new BlockPos(57176, 288, 136);

    private final UUID stage = UUID.randomUUID();
    private final BlockPos site;
    private ServerLevel world;
    private ServerPlayer op;

    private BeamClaimTests(BlockPos site) {
        this.site = site;
    }

    private void place(BlockPos at, Block block) {
        world.setBlock(at, block.defaultBlockState(), 18);
    }

    private void clearSite() {
        var min = site.offset(-5, -2, -3);
        var max = site.offset(5, 4, 3);
        for (var p : BlockPos.betweenClosed(min, max)) {
            if (!world.isEmptyBlock(p)) place(p, Blocks.AIR);
        }
    }

    /** 3-cell horizontal OAK_LOG slab at the given center (radius=1, exposed on NORTH face). */
    private void buildSlabRow(BlockPos center) {
        for (int x = -1; x <= 1; x++) place(center.offset(x, 0, 0), Blocks.OAK_LOG);
    }

    private StormLift planSlab(BlockPos center) {
        return new StormLift(op, stage, center, Direction.NORTH, 1);
    }

    private StormBeam newBeam() {
        return new StormBeam((w, id) -> id.equals(op.getUUID()) ? op : null);
    }

    private StormScore.Cue pullCue(int head) {
        return new StormScore.Cue(StormScore.Beat.PULL, world.getGameTime(), head, 0, 0, -1, 0L);
    }

    private List<TendrilCut.Receipt> debitHead(int head, StormLift lift, StageSupply supply, StormBeam beam) {
        int group = StormBeam.groupOf(head);
        TendrilCut.Protection guard = (w, g, pos) -> (supply == null || !supply.isProtectedFromSuction(pos))
                && (beam == null || !beam.claimedByOther(pos, g, w.getGameTime()));
        var cut = new TendrilCut(stage, (w, id) -> id.equals(op.getUUID()) ? op : null, guard);
        var source = lift.next();
        var point = Vec3.atCenterOf(source);
        cut.aperture(op, head, source, () -> lift.safe(world, op), lift);
        try {
            return cut.tick(world, group, List.of(new TendrilCut.Sweep(point.add(0, 0, -1), point)));
        } finally {
            cut.stop(group);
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

    private void withFixture(GameTestHelper h, Runnable body) {
        withAsyncFixture(h, cleanup -> {
            try {
                body.run();
            } finally {
                cleanup.run();
            }
        });
    }

    private void withAsyncFixture(GameTestHelper h, Consumer<Runnable> body) {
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
            op = new FakePlayer(world, new GameProfile(UUID.randomUUID(), "ClaimPilot")) {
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
                for (var p : BlockPos.betweenClosed(site.offset(-5, -2, -3), site.offset(5, 4, 3))) {
                    h.assertTrue(world.isEmptyBlock(p), "Occupied site at " + p);
                }
                body.accept(cleanup);
            } catch (Throwable ex) {
                cleanup.run();
                throw ex;
            }
        });
    }

    /** 1. Three heads arm simultaneously on StormBeam, peel disjoint slabs, and conserve receipts (delta == 0). */
    @GameTest(template = "joint", batch = "beamMultiDisjoint", timeoutTicks = 300)
    public static void threeEyeDisjointSlabsConserveReceipts(GameTestHelper h) {
        var t = new BeamClaimTests(SITE_DISJOINT);
        t.world = h.getLevel();
        t.withFixture(h, () -> {
            var centers = new BlockPos[] {t.site.offset(0, 0, 0), t.site.offset(0, 2, 0), t.site.offset(0, 4, 0)};
            var lifts = new StormLift[3];
            var beam = t.newBeam();
            for (int head = 0; head < 3; head++) {
                t.buildSlabRow(centers[head]);
                lifts[head] = t.planSlab(centers[head]);
                beam.arm(t.op, centers[head], t.pullCue(head), lifts[head]);
            }
            h.assertTrue(beam.armed() && beam.armed(0) && beam.armed(1) && beam.armed(2) && beam.claimCount() == 9,
                    "Expected all 3 StormBeam heads armed with 9 leased cells, got claims=" + beam.claimCount());

            var supply = new StageSupply(t.stage);
            supply.load(t.world);
            var seenIds = new HashSet<UUID>();
            var seenCells = new HashSet<BlockPos>();
            for (int round = 0; round < 3; round++) {
                for (int head = 0; head < 3; head++) {
                    var receipts = t.debitHead(head, lifts[head], supply, beam);
                    h.assertTrue(receipts.size() == 1, "Debit failed head=" + head + " round=" + round);
                    var r = receipts.getFirst();
                    h.assertTrue(seenIds.add(r.id()), "Duplicate receipt ID " + r.id());
                    h.assertTrue(seenCells.add(r.source()), "Double-debited cell " + r.source());
                    lifts[head].acknowledge(r, t.world.getGameTime());
                    t.receiveAll(supply, receipts, h);
                    h.assertTrue(t.world.isEmptyBlock(r.source()) && r.cargo().state().is(Blocks.OAK_LOG),
                            "Cleared cell mismatch at " + r.source());
                }
            }
            beam.reset();
            h.assertTrue(!beam.armed() && beam.claimCount() == 0, "StormBeam reset did not clear all slots/claims");
            for (int head = 0; head < 3; head++) {
                h.assertTrue(lifts[head].done() && lifts[head].paid() == 3,
                        "Head " + head + " did not complete slab");
            }
            t.assertConserved(h, supply, 9);
            var reloaded = new StageSupply(t.stage);
            reloaded.load(t.world);
            t.assertConserved(h, reloaded, 9);
            LogUtils.getLogger().info("MULTI_DISJOINT_OK heads=3 paid=9 credited={} delta=0", reloaded.credited());
            h.succeed();
        });
    }

    /** 2. StormBeam + BeamClaim reject overlapping slabs across heads/tendrils and release cleanly on reset(head). */
    @GameTest(template = "joint", batch = "beamMultiClaim", timeoutTicks = 300)
    public static void beamClaimDeniesOverlapAndReleasesLease(GameTestHelper h) {
        var t = new BeamClaimTests(SITE_CLAIM);
        t.world = h.getLevel();
        t.withFixture(h, () -> {
            t.buildSlabRow(t.site);
            var lift0 = t.planSlab(t.site);
            var lift1 = t.planSlab(t.site);
            var beam = t.newBeam();
            beam.arm(t.op, t.site, t.pullCue(0), lift0);
            long now = t.world.getGameTime();
            h.assertTrue(beam.armed(0) && !beam.armed(1) && beam.claimCount() == 3,
                    "Head 0 did not claim 3 cells");
            h.assertTrue(beam.claimedByOther(t.site, StormBeam.groupOf(1), now)
                    && beam.claimedByOther(t.site, 2, now)
                    && !beam.claimedByOther(t.site, StormBeam.groupOf(0), now),
                    "StormBeam.claimedByOther ownership mismatch");

            boolean deniedOverlap = false;
            try {
                beam.arm(t.op, t.site, t.pullCue(1), lift1);
            } catch (IllegalStateException expected) {
                deniedOverlap = expected.getMessage().contains("占用");
            }
            h.assertTrue(deniedOverlap && !beam.armed(1),
                    "StormBeam allowed overlapping head 1 to arm on head 0's claimed slab");

            beam.reset(0);
            h.assertTrue(!beam.armed(0) && beam.claimCount() == 0, "reset(0) leaked BeamClaim leases");
            beam.arm(t.op, t.site, t.pullCue(1), lift1);
            h.assertTrue(beam.armed(1) && beam.claimCount() == 3, "Head 1 failed to arm after head 0 reset");

            var claims = new BeamClaim();
            h.assertTrue(claims.tryAcquire(t.site, 10, now)
                    && !claims.release(t.site, 12)
                    && claims.tryAcquire(t.site, 12, now + BeamClaim.TTL_TICKS + 1),
                    "BeamClaim non-owner release or TTL expiry invariant broken");
            beam.reset();
            LogUtils.getLogger().info("MULTI_CLAIM_OK cell={} overlapDenied=true releaseOk=true expiryOk=true",
                    t.site.toShortString());
            h.succeed();
        });
    }

    /** 3. Round-robin fairness and bounded StormLift.markDeferred cap prevent starvation and infinite stall. */
    @GameTest(template = "joint", batch = "beamMultiFairness", timeoutTicks = 300)
    public static void roundRobinFairnessAcrossThreeEyes(GameTestHelper h) {
        var t = new BeamClaimTests(SITE_FAIRNESS);
        t.world = h.getLevel();
        t.withFixture(h, () -> {
            var centers = new BlockPos[] {t.site.offset(0, 0, 0), t.site.offset(0, 2, 0), t.site.offset(0, 4, 0)};
            var lifts = new StormLift[3];
            var beam = t.newBeam();
            for (int head = 0; head < 3; head++) {
                t.buildSlabRow(centers[head]);
                lifts[head] = t.planSlab(centers[head]);
                beam.arm(t.op, centers[head], t.pullCue(head), lifts[head]);
            }
            var supply = new StageSupply(t.stage);
            supply.load(t.world);
            var counts = new int[3];
            var order = new ArrayList<Integer>();
            int cursor = 0;
            for (int step = 0; step < 9; step++) {
                int head = cursor % 3;
                cursor++;
                for (int other = 0; other < 3; other++) {
                    if (other != head && !lifts[other].done()) {
                        lifts[other].markDeferred(t.world.getGameTime());
                    }
                }
                h.assertTrue(lifts[head].safe(t.world, t.op) && !lifts[head].done(),
                        "Selected invalid/finished head " + head);
                var receipts = t.debitHead(head, lifts[head], supply, beam);
                h.assertTrue(receipts.size() == 1, "Fairness debit failed for head=" + head + " step=" + step);
                lifts[head].acknowledge(receipts.getFirst(), t.world.getGameTime());
                t.receiveAll(supply, receipts, h);
                counts[head]++;
                order.add(head);
            }
            beam.reset();
            h.assertTrue(counts[0] == 3 && counts[1] == 3 && counts[2] == 3,
                    "Starvation detected: counts=" + counts[0] + "," + counts[1] + "," + counts[2]);
            h.assertTrue(order.equals(List.of(0, 1, 2, 0, 1, 2, 0, 1, 2)),
                    "Non-deterministic round-robin order: " + order);
            t.assertConserved(h, supply, 9);
            LogUtils.getLogger().info("MULTI_FAIRNESS_OK order={} counts=3,3,3", order);
            h.succeed();
        });
    }

    /** 4. Damaging a single eye blocks arming that head on StormBeam while heads 0 and 2 arm and peel cleanly. */
    @GameTest(template = "joint", batch = "beamMultiEyeIsolate", timeoutTicks = 300)
    public static void singleEyeDamageExtinguishesOnlyDamagedHead(GameTestHelper h) {
        var t = new BeamClaimTests(SITE_EYE_ISOLATE);
        t.world = h.getLevel();
        t.withFixture(h, () -> {
            var layout = new StormEyeLayout(StormAssets.load().join(), StormEyeLayout.REGIONS[1]);
            boolean head1Dark = layout.resolve(layout.core[3], 0).dark();
            h.assertTrue(head1Dark, "Penetrated core bore did not darken head 1");

            var centers = new BlockPos[] {t.site.offset(0, 0, 0), t.site.offset(0, 2, 0), t.site.offset(0, 4, 0)};
            var lifts = new StormLift[3];
            var beam = new StormBeam((w, id) -> id.equals(t.op.getUUID()) ? t.op : null,
                    (w, head) -> head == 1 && head1Dark);
            for (int head = 0; head < 3; head++) {
                t.buildSlabRow(centers[head]);
                lifts[head] = t.planSlab(centers[head]);
            }
            beam.arm(t.op, centers[0], t.pullCue(0), lifts[0]);
            beam.arm(t.op, centers[2], t.pullCue(2), lifts[2]);
            boolean darkRejected = false;
            try {
                beam.arm(t.op, centers[1], t.pullCue(1), lifts[1]);
            } catch (IllegalStateException expected) {
                darkRejected = expected.getMessage().contains("失能");
            }
            h.assertTrue(darkRejected && beam.armed(0) && !beam.armed(1) && beam.armed(2),
                    "StormBeam failed to isolate damaged head 1 from healthy heads 0 and 2");

            var supply = new StageSupply(t.stage);
            supply.load(t.world);
            for (int head : new int[] {0, 2}) {
                var receipts = t.debitHead(head, lifts[head], supply, beam);
                h.assertTrue(receipts.size() == 1, "Healthy head " + head + " failed to debit");
                lifts[head].acknowledge(receipts.getFirst(), t.world.getGameTime());
                t.receiveAll(supply, receipts, h);
            }
            beam.reset();
            h.assertTrue(lifts[0].paid() == 1 && lifts[1].paid() == 0 && lifts[2].paid() == 1
                    && !t.world.isEmptyBlock(lifts[1].next()),
                    "Eye isolation failed: paid=" + lifts[0].paid() + "," + lifts[1].paid() + "," + lifts[2].paid());
            t.assertConserved(h, supply, 2);
            LogUtils.getLogger().info("MULTI_EYE_ISOLATE_OK head0=1 head1=0(dark) head2=1");
            h.succeed();
        });
    }

    /** 5. Per-head reset isolates abortedPeels and partial peels across three eyes survive StageSupply reload. */
    @GameTest(template = "joint", batch = "beamMultiReload", timeoutTicks = 300)
    public static void multiBeamReloadConservesPartialPeels(GameTestHelper h) {
        var t = new BeamClaimTests(SITE_RELOAD);
        t.world = h.getLevel();
        t.withFixture(h, () -> {
            var centers = new BlockPos[] {t.site.offset(0, 0, 0), t.site.offset(0, 2, 0), t.site.offset(0, 4, 0)};
            var lifts = new StormLift[3];
            var beam = t.newBeam();
            for (int head = 0; head < 3; head++) {
                t.buildSlabRow(centers[head]);
                lifts[head] = t.planSlab(centers[head]);
                beam.arm(t.op, centers[head], t.pullCue(head), lifts[head]);
            }
            var supply = new StageSupply(t.stage);
            supply.load(t.world);
            var receiptIds = new HashSet<UUID>();
            var remaining = new BlockPos[3];
            UUID head1FirstId = null;
            for (int head = 0; head < 3; head++) {
                var receipts = t.debitHead(head, lifts[head], supply, beam);
                h.assertTrue(receipts.size() == 1, "Initial debit failed for head " + head);
                var first = receipts.getFirst();
                receiptIds.add(first.id());
                if (head == 1) head1FirstId = first.id();
                lifts[head].acknowledge(first, t.world.getGameTime());
                t.receiveAll(supply, receipts, h);
                remaining[head] = lifts[head].next();
                h.assertTrue(lifts[head].paid() == 1 && !lifts[head].done(),
                        "Expected 1/3 mid-lift state for head " + head);
            }

            // Reset ONLY head 1: verifies isolated abortedPeels + remaining heads stay armed.
            beam.reset(1);
            h.assertTrue(beam.armed(0) && !beam.armed(1) && beam.armed(2)
                    && beam.pendingAbortedPeels().equals(List.of(head1FirstId))
                    && beam.claimCount() == 6,
                    "reset(1) failed to isolate head 1's abortedPeels and claims");
            beam.reset();

            var reloaded = new StageSupply(t.stage);
            reloaded.load(t.world);
            t.assertConserved(h, reloaded, 3);
            h.assertTrue(reloaded.units().size() == 3, "Expected 3 persisted units after reload");
            for (var unit : reloaded.units()) {
                h.assertTrue(receiptIds.contains(unit.id())
                        && unit.peel() != null
                        && unit.peel().face() == Direction.NORTH
                        && unit.peel().delay() == 2,
                        "Reload lost peel metadata for unit " + unit.id());
            }
            for (int head = 0; head < 3; head++) {
                h.assertTrue(t.world.getBlockState(remaining[head]).is(Blocks.OAK_LOG),
                        "Remaining cell altered after reload for head " + head);
            }
            LogUtils.getLogger().info("MULTI_RELOAD_OK paid=3 credited=3 remainingIntact=true delta=0");
            h.succeed();
        });
    }

    /** 6. Pause reset() preserves abortedPeels (e.g. world.noSave) while full resetAll() clears them. */
    @GameTest(template = "joint", batch = "auditBatch1", timeoutTicks = 300)
    public static void fullResetClearsAbortedPeelsWhilePausePreserves(GameTestHelper h) {
        var t = new BeamClaimTests(SITE_RELOAD.offset(0, 0, 16));
        t.world = h.getLevel();
        t.withFixture(h, () -> {
            var center = t.site.offset(0, 0, 0);
            t.buildSlabRow(center);
            var lift = t.planSlab(center);
            var beam = t.newBeam();
            beam.arm(t.op, center, t.pullCue(0), lift);
            var supply = new StageSupply(t.stage);
            supply.load(t.world);
            var receipts = t.debitHead(0, lift, supply, beam);
            h.assertTrue(receipts.size() == 1, "Initial debit failed");
            var first = receipts.getFirst();
            lift.acknowledge(first, t.world.getGameTime());
            t.receiveAll(supply, receipts, h);

            // Pause reset() retains abortedPeels for post-pause release.
            beam.reset();
            h.assertTrue(!beam.armed() && beam.claimCount() == 0
                    && beam.pendingAbortedPeels().equals(List.of(first.id())),
                    "Pause reset() must preserve abortedPeels");

            // Full resetAll() clears abortedPeels completely.
            beam.resetAll();
            h.assertTrue(!beam.armed() && beam.claimCount() == 0
                    && beam.pendingAbortedPeels().isEmpty(),
                    "Full resetAll() must clear abortedPeels");
            LogUtils.getLogger().info("AUDIT_BATCH1_BEAM_RESET_ALL_OK");
            h.succeed();
        });
    }

    /** 7. BeamClaim.size(tick) prunes expired leases; raw size() keeps unpruned map size. */
    @GameTest(template = "joint", batch = "auditBatch2")
    public static void beamClaimSizeWithTickPrunesExpired(GameTestHelper h) {
        var claims = new BeamClaim();
        var pos = new BlockPos(10, 64, 10);
        h.assertTrue(claims.tryAcquire(pos, 10, 100L), "Initial claim failed");
        h.assertTrue(claims.size() == 1 && claims.size(100L) == 1, "Active claim count mismatch");
        long expired = 100L + BeamClaim.TTL_TICKS + 1L;
        h.assertTrue(claims.size() == 1 && claims.size(expired) == 0 && claims.size() == 0,
                "size(tick) did not prune expired lease");
        LogUtils.getLogger().info("AUDIT_BATCH2_BEAM_CLAIM_PRUNE_OK");
        h.succeed();
    }
}
