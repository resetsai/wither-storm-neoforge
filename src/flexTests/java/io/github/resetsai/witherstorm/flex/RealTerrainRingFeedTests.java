package io.github.resetsai.witherstorm.flex;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.motion.StormAim;
import io.github.resetsai.witherstorm.flex.motion.StormScore;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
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
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;

/** R2-B End-to-End GameTests: zero /ringv3 seed real-terrain feed, FeedThrottle, and 1:1 full-scale loop. */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class RealTerrainRingFeedTests {
    private static final int WORK_SCALE = 32;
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

    private final ArrayList<long[]> forcedChunks = new ArrayList<>();

    private void forceCorridor(BlockPos from, BlockPos to) {
        int minX = Math.min(from.getX(), to.getX()) >> 4, maxX = Math.max(from.getX(), to.getX()) >> 4;
        int minZ = Math.min(from.getZ(), to.getZ()) >> 4, maxZ = Math.max(from.getZ(), to.getZ()) >> 4;
        for (int cx = minX; cx <= maxX; cx++) {
            for (int cz = minZ; cz <= maxZ; cz++) {
                if (world.setChunkForced(cx, cz, true)) forcedChunks.add(new long[] {cx, cz});
                world.getChunk(cx, cz);
            }
        }
    }

    private void releaseCorridor() {
        for (var c : forcedChunks) world.setChunkForced((int) c[0], (int) c[1], false);
        forcedChunks.clear();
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

    private int publishAndSync(GameTestHelper h, FlowBroadcast broadcast, FlowReplica replica,
                               ArrayList<FlowPacket> sent, Vec3 center, double radius, StageSupply supply) {
        sent.clear();
        broadcast.publish(world, stage, center, radius, supply.time(), supply.units(), List.of(op));
        h.assertTrue(!sent.isEmpty(), "Expected FlowBroadcast to emit at least one FlowPacket");
        for (var pkt : sent) h.assertTrue(replica.accept(pkt, supply.time()), "FlowReplica rejected packet");
        sent.clear();
        var shown = new HashMap<UUID, Vec3>();
        return replica.draw(supply.time(), 1.0, shown::put);
    }

    /** Single top-level onEachTick driver (avoids nested h.onEachTick fastutil concurrent-modification NPE). */
    private void runFixture(GameTestHelper h, int divisor, Supplier<BooleanSupplier> setup) {
        h.assertTrue(world.getServer() instanceof GameTestServer, "Dedicated GameTest only");
        int cx = site.getX() >> 4, cz = site.getZ() >> 4;
        h.assertTrue(world.setChunkForced(cx, cz, true), "Failed to force chunk for " + site);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) world.getChunk(cx + dx, cz + dz);
        }
        var driver = new Object() {
            boolean started, done, cleaned;
            BooleanSupplier stepper;
            Runnable cleanup;
        };
        h.onEachTick(() -> {
            if (driver.done) return;
            if (!driver.started) {
                if (!TendrilTrace.loaded(world, site)) return;
                driver.started = true;
                var storage = world.getDataStorage();
                var previous = storage.get(StormStage.FACTORY, StormStage.FILE);
                op = new FakePlayer(world, new GameProfile(UUID.randomUUID(), "R2BPilot")) {
                    @Override protected int getPermissionLevel() { return 2; }
                };
                op.setPos(Vec3.atCenterOf(site).add(-8, 1, 0));
                op.setGameMode(GameType.CREATIVE);
                world.addNewPlayer(op);
                driver.cleanup = () -> {
                    if (driver.cleaned) return;
                    driver.cleaned = true;
                    clearSite();
                    if (!op.isRemoved()) world.removePlayerImmediately(op, Entity.RemovalReason.DISCARDED);
                    storage.set(StormStage.FILE, previous);
                    releaseCorridor();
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
                    driver.stepper = setup.get();
                    if (driver.stepper == null) {
                        driver.done = true;
                        driver.cleanup.run();
                        h.succeed();
                    }
                } catch (Throwable ex) {
                    driver.done = true;
                    driver.cleanup.run();
                    throw ex;
                }
                return;
            }
            try {
                if (driver.stepper.getAsBoolean()) {
                    driver.done = true;
                    driver.cleanup.run();
                    h.succeed();
                }
            } catch (Throwable ex) {
                driver.done = true;
                driver.cleanup.run();
                throw ex;
            }
        });
    }

    /** 1. Full zero-seed R2-B real-terrain closed loop driving real StormWork.tick / StormBeam.strikeHead. */
    @GameTest(template = "joint", batch = "r2bEndToEnd", timeoutTicks = 450)
    public static void r2bEndToEnd(GameTestHelper h) {
        var t = new RealTerrainRingFeedTests(SITE_E2E);
        t.world = h.getLevel();
        t.runFixture(h, WORK_SCALE, () -> {
            var model = StormAssets.load().join();
            var hub = t.site.offset(-4, 15, -71);
            var center = Vec3.atLowerCornerOf(hub);
            double radius = 3000.0 / WORK_SCALE;
            t.forceCorridor(hub, t.site);
            t.place(t.site, Blocks.STONE);

            var work = new StormWork(t.stage, (w, id) -> id.equals(t.op.getUUID()) ? t.op : null);
            long start = t.world.getGameTime();
            var idle = StormScore.idle();
            work.tick(t.world, new StormPacket(t.stage, start, hub, WORK_SCALE, StormPacket.Mode.LIVE,
                    start, idle, idle), model);
            var plan = StormAim.plan(work.frame(), 1, StormPacket.target(t.site, hub, WORK_SCALE), start, 2874);
            h.assertTrue(plan.reachable(), "Real StormWork target unreachable: " + plan.reason());
            var pull = plan.cue();
            work.ready(t.world);
            work.beam.arm(t.op, t.site, pull);

            var replica = new FlowReplica();
            var sent = new ArrayList<FlowPacket>();
            var broadcast = new FlowBroadcast((p, pkt) -> sent.add(t.wireRoundTrip(h, pkt)));
            var st = new Object() { int phase, age, shredTicks; StageSupply supply; };

            return () -> {
                if (st.phase == 0) {
                    long now = t.world.getGameTime();
                    var state = new StormPacket(t.stage, now, hub, WORK_SCALE, StormPacket.Mode.LIVE,
                            start, idle, pull, t.site, StormPaths.EMPTY, null);
                    work.tick(t.world, state, model);
                    st.age++;
                    if (!work.hasFlights()) {
                        h.assertTrue(st.age <= 140, "StormWork.tick never struck target via StormBeam.strikeHead");
                        return false;
                    }
                    h.assertTrue(work.beam.light() != null && work.beam.light().contact() && !work.beam.armed(),
                            "Real StormBeam.strikeHead debit missing contact or leaked armed state");
                    work.reset();

                    st.supply = new StageSupply(t.stage);
                    st.supply.load(t.world);
                    h.assertTrue(st.supply.credited() == 1, "Expected 1 credited block from StormWork.tick");
                    RingCapacity.sync(st.supply, WORK_SCALE, radius);
                    h.assertTrue(st.supply.ringCapacity() == RingCapacity.target(WORK_SCALE, radius)
                            && st.supply.ringCapacity() > 0, "RingCapacity.sync failed");

                    // Cut 2 additional real STONE blocks (skipping already-cleared center) for 3 total.
                    var seenIds = new ArrayList<UUID>();
                    seenIds.add(st.supply.units().getFirst().id());
                    for (var cell : new BlockPos[] {t.site.offset(-1, 0, 0), t.site.offset(1, 0, 0)}) {
                        t.place(cell, Blocks.STONE);
                        var lift = new StormLift(t.op, t.stage, cell, Direction.NORTH, 1);
                        var beam = t.newBeam();
                        beam.arm(t.op, cell, t.pullCue(0), lift);
                        var paid = t.debitHead(0, lift, st.supply, beam);
                        h.assertTrue(paid.size() == 1, "Extra debit failed at " + cell);
                        lift.acknowledge(paid.getFirst(), t.world.getGameTime());
                        h.assertTrue(st.supply.receive(t.world, paid.getFirst(), center, radius), "receive rejected");
                        seenIds.add(paid.getFirst().id());
                        beam.reset();
                    }

                    // [P0 #1] Strict < 0.60 boundary eliminates IEEE-754 drift across all 5 bands {0..4}.
                    var u0 = st.supply.units().getFirst();
                    int free = u0.separation();
                    int enter = FlowPath.ingress(u0, center, radius);
                    double t60 = u0.born() + free + 0.599 * Math.max(1, enter - free);
                    double t84 = u0.born() + free + 0.84 * Math.max(1, enter - free);
                    h.assertTrue(FlowPath.tumble(u0, center, radius, u0.born() + free) == 0.0
                            && FlowPath.tumble(u0, center, radius, t60) == 0.0,
                            "Expected zero tumble during TERRAIN_PRY and first 60% of ascent");
                    h.assertTrue(FlowPath.tumble(u0, center, radius, t84) > 0.0,
                            "Expected non-zero tumble after 60% ascent threshold");

                    t.op.setPos(center);
                    h.assertTrue(t.publishAndSync(h, broadcast, replica, sent, center, radius, st.supply) == 3,
                            "Replica draw count mismatch before knockdown (expected 3)");

                    // [P2 #5] Knockdown 1 unit, verify FallingBlockEntity protection tag + replica 3 -> 2.
                    var kd = st.supply.knockdown(t.world, seenIds.getFirst(),
                            StageSupply.DEFAULT_KNOCKDOWN_PROTECT_TICKS);
                    h.assertTrue(kd != null && kd.entitySpawned()
                            && st.supply.isProtectedFromSuction(BlockPos.containing(kd.position())),
                            "Real knockdown or anti-re-suction protection failed");
                    var spawned = t.world.getEntitiesOfClass(FallingBlockEntity.class,
                            AABB.ofSize(kd.position(), 4, 4, 4));
                    h.assertTrue(!spawned.isEmpty()
                            && StageSupply.isEntityProtectedFromSuction(spawned.getFirst(), t.world.getGameTime()),
                            "Spawned FallingBlockEntity missing knockdown protection tag");
                    h.assertTrue(t.publishAndSync(h, broadcast, replica, sent, center, radius, st.supply) == 2,
                            "Replica draw count mismatch after knockdown (expected 2)");

                    st.supply.setRingCapacity(1);
                    st.phase = 1;
                    return false;
                }

                st.supply.tick(t.world, center, radius);
                st.shredTicks++;
                if (st.shredTicks == 1) {
                    long shred = st.supply.units().stream()
                            .filter(u -> FlowPath.visualPhase(u.visual()) == FlowPath.PHASE_OVERCAP_SHRED).count();
                    h.assertTrue(shred == 1 && st.supply.activeNonShredCount() == 1,
                            "Expected 1 unit in PHASE_OVERCAP_SHRED after cap shrink");
                    t.publishAndSync(h, broadcast, replica, sent, center, radius, st.supply);
                    return false;
                }
                if (st.shredTicks < 1 + StageSupply.OVERCAP_SHRED_TICKS) return false;
                // [P2 #5] Verify replica 2 -> 1 after overcap shred sink.
                h.assertTrue(t.publishAndSync(h, broadcast, replica, sent, center, radius, st.supply) == 1,
                        "Replica draw count mismatch after shred sink (expected 1)");
                var reopened = new StageSupply(t.stage);
                reopened.load(t.world);
                t.assertConserved(h, reopened, 3);
                h.assertTrue(reopened.placed() == 1 && reopened.stored() == 1 && reopened.units().size() == 1,
                        "Post-reload split mismatch: " + reopened.status());
                LogUtils.getLogger().info("R2B_E2E_OK credited=3 flights=1 placed=1 stored=1 delta=0");
                return true;
            };
        });
    }

    /** 2. FeedThrottle spike/non-poisoning + TendrilCut/StormLift deferThrottle + active PULL allowDebit=false. */
    @GameTest(template = "joint", batch = "r2bThrottle", timeoutTicks = 300)
    public static void r2bThrottle(GameTestHelper h) {
        var t = new RealTerrainRingFeedTests(SITE_THROTTLE);
        t.world = h.getLevel();
        t.runFixture(h, WORK_SCALE, () -> {
            var model = StormAssets.load().join();
            var hub = t.site.offset(-4, 15, -71);
            var center = Vec3.atLowerCornerOf(hub);
            double radius = 3000.0 / WORK_SCALE;
            t.forceCorridor(hub, t.site);
            var supply = new StageSupply(t.stage);
            supply.load(t.world);
            RingCapacity.sync(supply, WORK_SCALE, radius);

            // Deterministic FeedThrottle verification with injectable nanosecond clock.
            var fakeClock = new AtomicLong(1_000_000_000L);
            var throttle = new FeedThrottle(20_000_000L, 4, 12, fakeClock::get);
            long tick0 = t.world.getGameTime();
            h.assertTrue(throttle.allowDebit(tick0), "Initial allowDebit must be true");
            for (int i = 0; i < 4; i++) {
                long startNs = throttle.begin();
                fakeClock.addAndGet(10_000_000L);
                int cd = throttle.record(tick0 + i, throttle.elapsed(startNs));
                h.assertTrue(cd == 0 && throttle.allowDebit(tick0 + i + 1), "In-budget burst armed cooldown");
            }
            int oneCd = throttle.record(tick0 + 4, 30_000_000L);
            h.assertTrue(oneCd == 1 && !throttle.allowDebit(tick0 + 5) && throttle.allowDebit(tick0 + 6),
                    "Expected 1 skipped tick after 30 ms commit, got " + oneCd);
            int spikeCd = throttle.record(tick0 + 6, 200_000_000L);
            h.assertTrue(spikeCd == 9 && !throttle.allowDebit(tick0 + 15) && throttle.allowDebit(tick0 + 16),
                    "Expected 9 skipped ticks after 200 ms spike, got " + spikeCd);
            // [P2 #3] Fast commit (5 ms <= 10 ms half-budget) after 200 ms spike must not re-arm cooldown.
            int fastCd = throttle.record(tick0 + 16, 5_000_000L);
            h.assertTrue(fastCd == 0 && throttle.allowDebit(tick0 + 17),
                    "Fast commit after 200 ms spike must not poison cooldown, got " + fastCd);
            int clampedCd = throttle.record(tick0 + 17, Long.MAX_VALUE);
            h.assertTrue(clampedCd == 12 && throttle.averageNs() > 0L, "Long.MAX_VALUE overflow check failed");
            h.assertTrue(throttle.allowDebit(tick0) && throttle.averageNs() == 0L, "Clock regression reset failed");

            // [P1 #1] TendrilCut.deferThrottle keeps an active tentacle permit alive across cooldown ticks.
            t.buildSlabRow(t.site, Blocks.OAK_LOG);
            var permitCut = new TendrilCut(t.stage, (w, id) -> id.equals(t.op.getUUID()) ? t.op : null, (w, g, p) -> true);
            int armGroup = 2;
            permitCut.start(t.op, armGroup, t.site, t.site);
            var miss = Vec3.atCenterOf(t.site.above(2));
            permitCut.tickPaths(t.world, armGroup, List.of(List.of(new TendrilCut.Sweep(miss, miss))));
            for (int dt = 1; dt <= 12; dt++) permitCut.deferThrottle(armGroup, tick0 + dt);
            h.assertTrue(permitCut.active(armGroup), "TendrilCut.deferThrottle dropped active permit");
            permitCut.stop(armGroup);

            // [P1 #4] Active PULL beat: real StormBeam.update(..., false) keeps light(1) != null, armed(1), 0 receipts.
            var work = new StormWork(t.stage, (w, id) -> id.equals(t.op.getUUID()) ? t.op : null);
            var idle = StormScore.idle();
            long pullStart = t.world.getGameTime();
            work.tick(t.world, new StormPacket(t.stage, pullStart, hub, WORK_SCALE, StormPacket.Mode.LIVE,
                    pullStart, idle, idle), model);
            var plan = StormAim.plan(work.frame(), 1, StormPacket.target(t.site, hub, WORK_SCALE), pullStart, 2874);
            h.assertTrue(plan.reachable(), "Throttle test head 1 target unreachable: " + plan.reason());
            var lift = t.planSlab(t.site);
            var beam = t.newBeam();
            beam.arm(t.op, t.site, plan.cue(), lift);
            var cut = new TendrilCut(t.stage, (w, id) -> id.equals(t.op.getUUID()) ? t.op : null, (w, g, p) -> true);
            var ids = new HashSet<UUID>();
            var st = new Object() { int phase, age, deferTicks; };

            return () -> {
                long now = t.world.getGameTime();
                if (st.phase == 0) {
                    var pkt = new StormPacket(t.stage, now, hub, WORK_SCALE, StormPacket.Mode.LIVE,
                            pullStart, idle, plan.cue(), t.site, StormPaths.EMPTY, null);
                    work.tick(t.world, pkt, model);
                    st.age++;
                    if (work.frame().action().head(1).power() <= 0.0) {
                        h.assertTrue(st.age < 80, "PULL beat never powered head 1");
                        return false;
                    }
                    var throttled = beam.update(t.world, work.frame(), pkt, cut, work.window, false);
                    h.assertTrue(throttled.isEmpty() && beam.armed(1) && beam.light(1) != null,
                            "allowDebit=false must keep beam armed with light(1) != null and 0 receipts");
                    work.reset();
                    var paid = t.debitHead(1, lift, supply, beam);
                    h.assertTrue(paid.size() == 1 && ids.add(paid.getFirst().id()), "First debit failed");
                    lift.acknowledge(paid.getFirst(), now);
                    h.assertTrue(supply.receive(t.world, paid.getFirst(), center, radius), "receive rejected");
                    st.phase = 1;
                    return false;
                }
                // [P1 #2, P1 #4] Advance real server ticks: survive 24 deferThrottle ticks, expire after 32 + 4.
                st.deferTicks++;
                lift.deferThrottle(now);
                if (st.deferTicks == 24) {
                    h.assertTrue(lift.safe(t.world, t.op),
                            "StormLift must survive 24 real deferThrottle ticks (> GRACE_TICKS + MAX_DEFER_TICKS)");
                    return false;
                }
                if (st.deferTicks < StormLift.MAX_THROTTLE_DEFER_TICKS + StormLift.GRACE_TICKS + 1) return false;
                h.assertTrue(!lift.safe(t.world, t.op),
                        "StormLift must expire cleanly after MAX_THROTTLE_DEFER_TICKS + GRACE_TICKS");
                beam.reset();
                t.assertConserved(h, supply, 1);
                LogUtils.getLogger().info("R2B_THROTTLE_OK credited=1 deferSurvived=24 expiredAt={} delta=0",
                        st.deferTicks);
                return true;
            };
        });
    }

    /** 3. 1:1 full-scale (divisor == 1) multi-eye real feed with ringCapacity == 8064. */
    @GameTest(template = "joint", batch = "r2bFullScale", timeoutTicks = 400)
    public static void r2bFullScale(GameTestHelper h) {
        var t = new RealTerrainRingFeedTests(SITE_FULL_SCALE);
        t.world = h.getLevel();
        t.runFixture(h, 1, () -> {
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
            h.assertTrue(t.publishAndSync(h, broadcast, replica, sent, center, radius, supply) == 3,
                    "Full-scale FlowBroadcast -> FlowReplica delivery failed");

            var reloaded = new StageSupply(t.stage);
            reloaded.load(t.world);
            t.assertConserved(h, reloaded, 3);
            h.assertTrue(reloaded.ringCapacity() == 8064, "Full-scale ringCapacity lost on reload");
            LogUtils.getLogger().info("R2B_FULL_SCALE_OK cap=8064 heads=3 credited=3 delta=0");
            return null;
        });
    }
}
