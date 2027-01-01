package io.github.resetsai.witherstorm.flex;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.motion.StormScore;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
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
import net.neoforged.neoforge.network.connection.ConnectionType;

/** R2-B End-to-End GameTests: zero /ringv3 seed real-terrain feed, FeedThrottle, and 1:1 full-scale loop. */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class RealTerrainRingFeedTests {
    private static final BlockPos SITE_E2E = new BlockPos(57240, 288, 136);
    private static final BlockPos SITE_THROTTLE = new BlockPos(57304, 288, 136);
    private static final BlockPos SITE_FULL_SCALE = new BlockPos(57368, 288, 136);

    private final UUID stage = UUID.randomUUID();
    private final BlockPos site;
    private ServerLevel world;
    private ServerPlayer op;

    private RealTerrainRingFeedTests(BlockPos site) {
        this.site = site;
    }

    private void place(BlockPos at, Block block) {
        world.setBlock(at, block.defaultBlockState(), 18);
    }

    private void clearSite() {
        for (var p : BlockPos.betweenClosed(site.offset(-5, -2, -3), site.offset(5, 6, 3))) {
            if (!world.isEmptyBlock(p)) place(p, Blocks.AIR);
        }
    }

    private void buildSlabRow(BlockPos center, Block block) {
        for (int x = -1; x <= 1; x++) place(center.offset(x, 0, 0), block);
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

    private Vec3 origin(int divisor) {
        double dist = 3000.0 / divisor;
        return Vec3.atCenterOf(site).add(0, 12, -Math.min(dist, 100.0));
    }

    private List<TendrilCut.Receipt> debitHead(int head, StormLift lift, StageSupply supply, StormBeam beam) {
        int group = StormBeam.groupOf(head);
        TendrilCut.Protection guard = (w, g, pos) -> !supply.isProtectedFromSuction(pos)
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

    private FlowPacket wireRoundTrip(GameTestHelper h, FlowPacket packet) {
        var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), world.registryAccess(), ConnectionType.NEOFORGE);
        try {
            FlowPacket.CODEC.encode(buf, packet);
            var decoded = FlowPacket.CODEC.decode(buf);
            h.assertTrue(decoded.equals(packet) && !buf.isReadable(), "FlowPacket wire round-trip mismatch");
            return decoded;
        } finally {
            buf.release();
        }
    }

    private void assertConserved(GameTestHelper h, StageSupply supply, int expectedCredited) {
        long hands = supply.carrying(op.getUUID()) == null ? 0L : 1L;
        long delta = (long) supply.credited() - supply.units().size() - hands - supply.placed() - supply.stored();
        h.assertTrue(supply.credited() == expectedCredited && delta == 0L,
                "Conservation broken: " + supply.status() + " delta=" + delta);
    }

    private void withAsyncFixture(GameTestHelper h, int divisor, Consumer<Runnable> body) {
        h.assertTrue(world.getServer() instanceof GameTestServer, "Dedicated GameTest only");
        int cx = site.getX() >> 4, cz = site.getZ() >> 4;
        h.assertTrue(world.setChunkForced(cx, cz, true), "Failed to force chunk for " + site);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) world.getChunk(cx + dx, cz + dz);
        }
        var started = new boolean[] {false};
        h.onEachTick(() -> {
            if (started[0] || !TendrilTrace.loaded(world, site)) return;
            started[0] = true;
            var storage = world.getDataStorage();
            var previous = storage.get(StormStage.FACTORY, StormStage.FILE);
            op = new FakePlayer(world, new GameProfile(UUID.randomUUID(), "R2BPilot")) {
                @Override protected int getPermissionLevel() { return 2; }
            };
            op.setPos(Vec3.atCenterOf(site).add(5, 0, 0));
            op.setGameMode(GameType.CREATIVE);
            world.addNewPlayer(op);
            var cleaned = new boolean[] {false};
            Runnable cleanup = () -> {
                if (cleaned[0]) return;
                cleaned[0] = true;
                clearSite();
                if (!op.isRemoved()) world.removePlayerImmediately(op, Entity.RemovalReason.DISCARDED);
                storage.set(StormStage.FILE, previous);
                world.setChunkForced(cx, cz, false);
            };
            try {
                var tag = new CompoundTag();
                tag.putInt("Format", 1);
                tag.putUUID("Id", stage);
                tag.putLong("Origin", BlockPos.ZERO.asLong());
                tag.putString("Mode", "LIVE");
                tag.putInt("Divisor", divisor);
                tag.putLong("Epoch", 1);
                tag.put("Targeting", new StormPolicy(stage, op.getUUID()).save());
                storage.set(StormStage.FILE, StormStage.read(tag, world.registryAccess()));
                StormAssets.load().join();
                StormStage.update(world);
                h.assertTrue(StormStage.currentWork(world, stage, 1) != null, "No accepted pose");
                for (var p : BlockPos.betweenClosed(site.offset(-5, -2, -3), site.offset(5, 6, 3))) {
                    h.assertTrue(world.isEmptyBlock(p), "Occupied site at " + p);
                }
                body.accept(cleanup);
            } catch (Throwable ex) {
                cleanup.run();
                throw ex;
            }
        });
    }

    /** 1. Full zero-seed R2-B real-terrain closed loop. */
    @GameTest(template = "joint", batch = "r2bEndToEnd", timeoutTicks = 400)
    public static void r2bEndToEnd(GameTestHelper h) {
        var t = new RealTerrainRingFeedTests(SITE_E2E);
        t.world = h.getLevel();
        t.withAsyncFixture(h, 60, cleanup -> {
            var center = t.origin(60);
            double radius = 3000.0 / 60.0; // 50.0
            var supply = new StageSupply(t.stage);
            supply.load(t.world);
            RingCapacity.sync(supply, 60, radius);
            h.assertTrue(supply.ringCapacity() == RingCapacity.target(60, radius) && supply.ringCapacity() > 0,
                    "RingCapacity.sync failed to activate ringCapacity > 0, got " + supply.ringCapacity());

            // Cut 3 real STONE blocks via StormBeam + TendrilCut (zero /ringv3 seed).
            t.buildSlabRow(t.site, Blocks.STONE);
            var lift = t.planSlab(t.site);
            var beam = t.newBeam();
            beam.arm(t.op, t.site, t.pullCue(0), lift);
            var seenIds = new ArrayList<UUID>();
            for (int i = 0; i < 3; i++) {
                var paid = t.debitHead(0, lift, supply, beam);
                h.assertTrue(paid.size() == 1, "Debit failed step=" + i);
                var r = paid.getFirst();
                lift.acknowledge(r, t.world.getGameTime());
                h.assertTrue(supply.receive(t.world, r, center, radius), "receive rejected " + r.id());
                seenIds.add(r.id());
            }
            beam.reset();

            // Verify FlowPath first-60% zero-tumble lift on real received unit.
            var u0 = supply.units().getFirst();
            int free = u0.separation();
            int enter = FlowPath.ingress(u0, center, radius);
            double t60 = u0.born() + free + 0.60 * Math.max(1, enter - free);
            double t84 = u0.born() + free + 0.84 * Math.max(1, enter - free);
            h.assertTrue(FlowPath.tumble(u0, center, radius, u0.born() + free) == 0.0
                    && FlowPath.tumble(u0, center, radius, t60) == 0.0,
                    "Expected zero tumble during TERRAIN_PRY and first 60% of ascent");
            h.assertTrue(FlowPath.tumble(u0, center, radius, t84) > 0.0,
                    "Expected non-zero tumble after 60% ascent threshold");

            // Publish via FlowBroadcast -> wire round-trip -> FlowReplica (no /ringv3 seed).
            var replica = new FlowReplica();
            var sent = new ArrayList<FlowPacket>();
            var broadcast = new FlowBroadcast((p, pkt) -> sent.add(t.wireRoundTrip(h, pkt)));
            t.op.setPos(center);
            broadcast.publish(t.world, t.stage, center, radius, supply.time(), supply.units(), List.of(t.op));
            h.assertTrue(sent.size() == 1 && replica.accept(sent.removeFirst(), supply.time()),
                    "FlowReplica rejected real-terrain snapshot");
            var shown = new HashMap<UUID, Vec3>();
            h.assertTrue(replica.draw(supply.time(), 1.0, shown::put) == 3, "Replica draw count mismatch");

            // Knockdown 1 real unit and verify anti-re-suction protection.
            var kd = supply.knockdown(t.world, seenIds.getFirst(), StageSupply.DEFAULT_KNOCKDOWN_PROTECT_TICKS);
            h.assertTrue(kd != null && kd.entitySpawned()
                    && supply.isProtectedFromSuction(BlockPos.containing(kd.position())),
                    "Real knockdown or anti-re-suction protection failed");

            // Force cap = 1 to trigger proactive eviction of 1 remaining unit into PHASE_OVERCAP_SHRED.
            supply.setRingCapacity(1);
            var st = new Object() { int ticks; boolean done; };
            h.onEachTick(() -> {
                if (st.done) return;
                try {
                    supply.tick(t.world, center, radius);
                    st.ticks++;
                    if (st.ticks == 1) {
                        long shred = supply.units().stream()
                                .filter(u -> FlowPath.visualPhase(u.visual()) == FlowPath.PHASE_OVERCAP_SHRED).count();
                        h.assertTrue(shred == 1 && supply.activeNonShredCount() == 1,
                                "Expected 1 unit in PHASE_OVERCAP_SHRED after cap shrink");
                        broadcast.publish(t.world, t.stage, center, radius, supply.time(), supply.units(), List.of(t.op));
                        for (var pkt : sent) h.assertTrue(replica.accept(pkt, supply.time()), "Delta rejected");
                        sent.clear();
                        return;
                    }
                    if (st.ticks < 1 + StageSupply.OVERCAP_SHRED_TICKS) return;
                    var reopened = new StageSupply(t.stage);
                    reopened.load(t.world);
                    t.assertConserved(h, reopened, 3);
                    h.assertTrue(reopened.placed() == 1 && reopened.stored() == 1 && reopened.units().size() == 1,
                            "Post-reload split mismatch: " + reopened.status());
                    LogUtils.getLogger().info("R2B_E2E_OK credited=3 flights=1 placed=1 stored=1 delta=0");
                    st.done = true;
                    cleanup.run();
                    h.succeed();
                } catch (Throwable ex) {
                    st.done = true;
                    cleanup.run();
                    throw ex;
                }
            });
        });
    }

    /** 2. FeedThrottle budget/cooldown/overflow + StormBeam allowDebit=false lift survival + zero-drop debit check. */
    @GameTest(template = "joint", batch = "r2bThrottle", timeoutTicks = 300)
    public static void r2bThrottle(GameTestHelper h) {
        var t = new RealTerrainRingFeedTests(SITE_THROTTLE);
        t.world = h.getLevel();
        t.withAsyncFixture(h, 60, cleanup -> {
            try {
                var center = t.origin(60);
                double radius = 3000.0 / 60.0;
                var supply = new StageSupply(t.stage);
                supply.load(t.world);
                RingCapacity.sync(supply, 60, radius);

                // Deterministic FeedThrottle verification with injectable nanosecond clock.
                var fakeClock = new AtomicLong(1_000_000_000L);
                var throttle = new FeedThrottle(20_000_000L, 4, 12, fakeClock::get);
                long tick0 = t.world.getGameTime();
                h.assertTrue(throttle.allowDebit(tick0), "Initial allowDebit must be true");

                // In-budget burst (10 ms x 4) must never stall or arm cooldown.
                for (int i = 0; i < 4; i++) {
                    long start = throttle.begin();
                    fakeClock.addAndGet(10_000_000L);
                    int cd = throttle.record(tick0 + i, throttle.elapsed(start));
                    h.assertTrue(cd == 0 && throttle.allowDebit(tick0 + i + 1),
                            "In-budget commit armed unexpected cooldown step=" + i);
                }

                // Single 30 ms over-budget commit -> cooldown = 1 skipped tick (+5 blocked, +6 allowed).
                int oneCd = throttle.record(tick0 + 4, 30_000_000L);
                h.assertTrue(oneCd == 1 && !throttle.allowDebit(tick0 + 5) && throttle.allowDebit(tick0 + 6),
                        "Expected 1 skipped tick after 30 ms commit, got " + oneCd);

                // Single 45 ms spike (> 2x 20 ms budget) -> cooldown = 2 skipped ticks (+7,+8 blocked, +9 allowed).
                int spikeCd = throttle.record(tick0 + 6, 45_000_000L);
                h.assertTrue(spikeCd == 2
                        && !throttle.allowDebit(tick0 + 7)
                        && !throttle.allowDebit(tick0 + 8)
                        && throttle.allowDebit(tick0 + 9),
                        "Expected 2 skipped ticks after 45 ms spike, got " + spikeCd);

                // Extreme synthetic Long.MAX_VALUE spike must clamp without sumNs overflow.
                int maxCd = throttle.record(tick0 + 9, Long.MAX_VALUE);
                h.assertTrue(maxCd == 12 && throttle.averageNs() > 0L
                        && !throttle.allowDebit(tick0 + 21)
                        && throttle.allowDebit(tick0 + 22),
                        "Expected clamped 12 skipped ticks without overflow, got " + maxCd);

                // Clock regression resets cleanly without locking out future ticks.
                h.assertTrue(throttle.allowDebit(tick0), "Clock regression must reset throttle");
                h.assertTrue(throttle.averageNs() == 0L && throttle.cooldownRemaining(tick0) == 0L,
                        "Throttle state not cleared on clock regression");

                // StormBeam.update(..., allowDebit=false) + StormLift.deferThrottle survival check.
                t.buildSlabRow(t.site, Blocks.OAK_LOG);
                var lift = t.planSlab(t.site);
                var beam = t.newBeam();
                var cue = t.pullCue(0);
                beam.arm(t.op, t.site, cue, lift);
                var work = StormStage.currentWork(t.world, t.stage, 1);
                h.assertTrue(work != null && work.feedThrottle != null, "StormWork.feedThrottle missing");
                var cut = new TendrilCut(t.stage, (w, id) -> id.equals(t.op.getUUID()) ? t.op : null,
                        (w, g, pos) -> true);
                var packet = new StormPacket(t.stage, t.world.getGameTime(), BlockPos.ZERO, 60, StormPacket.Mode.LIVE,
                        1L, cue, cue, t.site, null, null, null);
                var throttledReceipts = beam.update(t.world, work.frame(), packet, cut, work.window, false);
                h.assertTrue(throttledReceipts.isEmpty() && beam.armed(0),
                        "allowDebit=false must suppress debit while keeping beam armed");

                // Real debit + 24 back-pressure deferThrottle ticks must not abort active lift.
                var ids = new HashSet<UUID>();
                var firstPaid = t.debitHead(0, lift, supply, beam);
                h.assertTrue(firstPaid.size() == 1 && ids.add(firstPaid.getFirst().id()), "First debit failed");
                long paidTick = t.world.getGameTime();
                lift.acknowledge(firstPaid.getFirst(), paidTick);
                h.assertTrue(supply.receive(t.world, firstPaid.getFirst(), center, radius), "receive rejected");
                for (int dt = 1; dt <= 24; dt++) lift.deferThrottle(paidTick + dt);
                h.assertTrue(lift.safe(t.world, t.op), "Back-pressure deferThrottle aborted valid StormLift");

                for (int i = 1; i < 3; i++) {
                    var paid = t.debitHead(0, lift, supply, beam);
                    h.assertTrue(paid.size() == 1 && ids.add(paid.getFirst().id()), "Drop or duplicate receipt");
                    lift.acknowledge(paid.getFirst(), t.world.getGameTime());
                    h.assertTrue(supply.receive(t.world, paid.getFirst(), center, radius), "receive rejected");
                }
                beam.reset();
                t.assertConserved(h, supply, 3);
                LogUtils.getLogger().info("R2B_THROTTLE_OK credited=3 duplicates=0 maxCd=12 deferSurvived=24 delta=0");
                h.succeed();
            } finally {
                cleanup.run();
            }
        });
    }

    /** 3. 1:1 full-scale (divisor == 1) multi-eye real feed with ringCapacity == 8064. */
    @GameTest(template = "joint", batch = "r2bFullScale", timeoutTicks = 400)
    public static void r2bFullScale(GameTestHelper h) {
        var t = new RealTerrainRingFeedTests(SITE_FULL_SCALE);
        t.world = h.getLevel();
        t.withAsyncFixture(h, 1, cleanup -> {
            try {
                var center = t.origin(1);
                double radius = 3000.0; // 3000.0 / divisor (1)
                var supply = new StageSupply(t.stage);
                supply.load(t.world);
                RingCapacity.sync(supply, 1, radius);
                h.assertTrue(supply.ringCapacity() == RingCapacity.MAX_CAPACITY
                        && supply.ringCapacity() == 8064,
                        "Expected divisor==1 ringCapacity == 8064, got " + supply.ringCapacity());

                var centers = new BlockPos[] {t.site, t.site.offset(0, 2, 0), t.site.offset(0, 4, 0)};
                var lifts = new StormLift[3];
                var beam = t.newBeam();
                for (int head = 0; head < 3; head++) {
                    t.buildSlabRow(centers[head], Blocks.OAK_LOG);
                    lifts[head] = t.planSlab(centers[head]);
                    beam.arm(t.op, centers[head], t.pullCue(head), lifts[head]);
                }
                for (int head = 0; head < 3; head++) {
                    var paid = t.debitHead(head, lifts[head], supply, beam);
                    h.assertTrue(paid.size() == 1, "Multi-eye debit failed head=" + head);
                    lifts[head].acknowledge(paid.getFirst(), t.world.getGameTime());
                    h.assertTrue(supply.receive(t.world, paid.getFirst(), center, radius), "receive rejected");
                }
                beam.reset();

                var replica = new FlowReplica();
                var sent = new ArrayList<FlowPacket>();
                var broadcast = new FlowBroadcast((p, pkt) -> sent.add(t.wireRoundTrip(h, pkt)));
                t.op.setPos(center);
                broadcast.publish(t.world, t.stage, center, radius, supply.time(), supply.units(), List.of(t.op));
                h.assertTrue(sent.size() == 1 && replica.accept(sent.getFirst(), supply.time())
                        && replica.draw(supply.time(), 1.0, (id, pos) -> {}) == 3,
                        "Full-scale FlowBroadcast -> FlowReplica delivery failed");

                var reloaded = new StageSupply(t.stage);
                reloaded.load(t.world);
                t.assertConserved(h, reloaded, 3);
                h.assertTrue(reloaded.ringCapacity() == 8064, "Full-scale ringCapacity lost on reload");
                LogUtils.getLogger().info("R2B_FULL_SCALE_OK cap=8064 heads=3 credited=3 delta=0");
                h.succeed();
            } finally {
                cleanup.run();
            }
        });
    }
}
