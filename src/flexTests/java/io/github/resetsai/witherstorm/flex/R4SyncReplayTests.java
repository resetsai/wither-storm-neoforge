package io.github.resetsai.witherstorm.flex;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.motion.StormRig;
import io.github.resetsai.witherstorm.flex.motion.StormScore;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;

/**
 * R4-2 multi-client flow4 sync hardening and high-latency knockdown anti-replay tests.
 */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class R4SyncReplayTests {
    private static final UUID STAGE_ID = new UUID(0x5234_3200L, 0x0001_0001L);
    private static final Vec3 CENTER = new Vec3(0.0, 120.0, 0.0);
    private static final double RADIUS = 50.0;
    private static final long BASE_TICK = 4_000L;

    private R4SyncReplayTests() {}

    private static FlowPath.Unit orbitUnit(int idx, short visual) {
        return new FlowPath.Unit(
                new UUID(0x5234_0000L, idx),
                BASE_TICK - 100L,
                new Vec3(10.0 + (idx % 37), 2.0 + (idx % 9), -12.0 + (idx % 29)),
                null,
                null,
                visual,
                null);
    }

    private static ServerPlayer fakePlayer(ServerLevel world, int idx, Vec3 pos) {
        var p = FakePlayerFactory.get(world, new GameProfile(new UUID(0xF420_0000L, idx), "r42_p" + idx));
        p.setPos(pos.x, pos.y, pos.z);
        return p;
    }

    private static ServerPlayer opPlayer(ServerLevel world, String name) {
        var cookie = CommonListenerCookie.createInitial(new GameProfile(UUID.randomUUID(), name), false);
        var p = new ServerPlayer(world.getServer(), world, cookie.gameProfile(), cookie.clientInformation()) {
            @Override
            protected int getPermissionLevel() {
                return 2;
            }
        };
        new ServerGamePacketListenerImpl(world.getServer(), new Connection(PacketFlow.SERVERBOUND), p, cookie) {
            @Override public void send(Packet<?> packet) {}
            @Override public void send(Packet<?> packet, PacketSendListener listener) {}
        };
        p.setGameMode(GameType.CREATIVE);
        return p;
    }

    private static int wireSize(ServerLevel world, FlowPacket pkt) {
        var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), world.registryAccess(), ConnectionType.NEOFORGE);
        try {
            FlowPacket.CODEC.encode(buf, pkt);
            int bytes = buf.readableBytes();
            var decoded = FlowPacket.CODEC.decode(buf);
            if (buf.isReadable() || !decoded.equals(pkt)) {
                throw new IllegalStateException("FlowPacket wire round-trip mismatch");
            }
            return bytes;
        } finally {
            buf.release();
        }
    }

    /** 1. Paged 8,192-unit cold join + no 100-tick herd burst + steady-state downlink <= 32,768 B/s. */
    @GameTest(batch = "r42SyncReplay", template = "joint")
    public static void pagedColdJoinAndResync8192(GameTestHelper h) {
        var world = h.getLevel();
        short vis = FlowPath.packVisual(FlowPath.PHASE_ORBIT, FlowPath.PALETTE_STONE, 0);
        var units = new ArrayList<FlowPath.Unit>(FlowPacket.LIMIT);
        for (int i = 0; i < FlowPacket.LIMIT; i++) units.add(orbitUnit(i + 1, vis));

        var p1 = fakePlayer(world, 1, CENTER);
        var sent = new ArrayList<FlowPacket>();
        var feed = new FlowBroadcast((player, pkt) -> sent.add(pkt));
        var replica = new FlowReplica();
        List<ServerPlayer> audience = List.of(p1);

        int expectedPages = FlowPacket.LIMIT / FlowBroadcast.PAGE_SIZE; // 8
        int totalReceived = 0;
        for (int page = 0; page < expectedPages; page++) {
            long t = BASE_TICK + page;
            feed.publish(world, STAGE_ID, CENTER, RADIUS, t, units, audience);
            h.assertTrue(!sent.isEmpty(), "Expected page packet at index " + page);
            var pkt = sent.removeFirst();
            h.assertTrue(pkt.isPaged() && pkt.base() < 0 && pkt.pageCount() == expectedPages
                            && pkt.pageIndex() == page && pkt.added().size() <= FlowBroadcast.PAGE_SIZE,
                    "Invalid page header at index " + page);
            wireSize(world, pkt);
            h.assertTrue(replica.accept(pkt, t), "Replica rejected page " + page);
            totalReceived += pkt.added().size();
            while (!sent.isEmpty()) {
                var extra = sent.removeFirst();
                wireSize(world, extra);
                h.assertTrue(replica.accept(extra, t), "Replica rejected trailing packet at page " + page);
            }
            if (page < expectedPages - 1) {
                h.assertTrue(!replica.visible(t), "Replica became visible before final page " + page);
            }
        }
        long doneTick = BASE_TICK + expectedPages - 1;
        h.assertTrue(totalReceived == FlowPacket.LIMIT && replica.visible(doneTick),
                "Cold join 8192 did not complete cleanly");
        var drawn = new AtomicInteger();
        h.assertTrue(replica.draw(doneTick, 1.0, (id, pos) -> drawn.incrementAndGet()) == FlowPacket.LIMIT
                        && drawn.get() == FlowPacket.LIMIT,
                "Expected 8192 drawn units after paged cold join, got " + drawn.get());

        // Advance 120 ticks with unchanged roster: zero herd full-snapshot bursts, steady-state <= 32,768 B/s.
        long steadyBytes = 0L;
        for (int i = 1; i <= 120; i++) {
            long t = doneTick + i;
            feed.publish(world, STAGE_ID, CENTER, RADIUS, t, units, audience);
            h.assertTrue(sent.size() == 1, "Expected 1 anchor packet at steady tick " + i);
            var pkt = sent.removeFirst();
            h.assertTrue(!pkt.isPaged() && pkt.base() == pkt.revision()
                            && pkt.added().isEmpty() && pkt.removed().isEmpty() && pkt.updated().isEmpty(),
                    "Unexpected full/paged burst at steady tick " + i);
            steadyBytes += wireSize(world, pkt);
            h.assertTrue(replica.accept(pkt, t), "Replica rejected steady anchor at tick " + i);
        }
        double bytesPerSec = steadyBytes / 6.0; // 120 ticks = 6.0 seconds
        h.assertTrue(bytesPerSec <= 32_768.0, "Steady-state downlink exceeded budget: " + bytesPerSec);
        LogUtils.getLogger().info("R4_2_PAGED_8192 pages={} steadyBytesPerSec={}", expectedPages, Math.round(bytesPerSec));
        h.succeed();
    }

    /** 2. Dynamic replace threshold: 256 vs 257 at roster=600, and 2048 vs 2049 at roster=8192. */
    @GameTest(batch = "r42SyncReplay", template = "joint")
    public static void dynamicReplaceThreshold600And8192(GameTestHelper h) {
        var world = h.getLevel();
        h.assertTrue(FlowBroadcast.dynamicReplaceThreshold(600) == 256
                        && FlowBroadcast.dynamicReplaceThreshold(8192) == 2048,
                "Unexpected dynamicReplaceThreshold values");
        short visA = FlowPath.packVisual(FlowPath.PHASE_ORBIT, FlowPath.PALETTE_STONE, 0);
        short visB = FlowPath.packVisual(FlowPath.PHASE_ORBIT, FlowPath.PALETTE_STORM, 0);
        var p1 = fakePlayer(world, 2, CENTER);
        var sent = new ArrayList<FlowPacket>();
        var feed = new FlowBroadcast((player, pkt) -> sent.add(pkt));
        List<ServerPlayer> audience = List.of(p1);

        // Roster = 600: 256 -> delta, 257 -> full snapshot
        var r600 = new ArrayList<FlowPath.Unit>(600);
        for (int i = 0; i < 600; i++) r600.add(orbitUnit(10_000 + i, visA));
        feed.publish(world, STAGE_ID, CENTER, RADIUS, BASE_TICK, r600, audience);
        sent.clear();
        for (int i = 0; i < 256; i++) r600.set(i, orbitUnit(10_000 + i, visB));
        feed.publish(world, STAGE_ID, CENTER, RADIUS, BASE_TICK + 1, r600, audience);
        h.assertTrue(sent.size() == 1 && sent.getFirst().base() >= 0 && sent.getFirst().updated().size() == 256,
                "Expected delta at 256 updates for roster=600");
        sent.clear();
        short visC = FlowPath.packVisual(FlowPath.PHASE_ORBIT, FlowPath.PALETTE_STONE, 1);
        for (int i = 0; i < 257; i++) r600.set(i, orbitUnit(10_000 + i, visC));
        feed.publish(world, STAGE_ID, CENTER, RADIUS, BASE_TICK + 2, r600, audience);
        h.assertTrue(sent.size() == 1 && sent.getFirst().base() < 0 && sent.getFirst().added().size() == 600,
                "Expected full replace at 257 updates for roster=600");
        sent.clear();

        // Roster = 8192: drain cold join, then 2048 -> delta, 2049 -> paged full replace
        var feed8k = new FlowBroadcast((player, pkt) -> sent.add(pkt));
        var r8k = new ArrayList<FlowPath.Unit>(8192);
        for (int i = 0; i < 8192; i++) r8k.add(orbitUnit(20_000 + i, visA));
        for (int pg = 0; pg < 8; pg++) {
            feed8k.publish(world, STAGE_ID, CENTER, RADIUS, BASE_TICK + 10 + pg, r8k, audience);
            sent.clear();
        }
        for (int i = 0; i < 2048; i++) r8k.set(i, orbitUnit(20_000 + i, visB));
        feed8k.publish(world, STAGE_ID, CENTER, RADIUS, BASE_TICK + 18, r8k, audience);
        h.assertTrue(sent.size() == 1 && !sent.getFirst().isPaged() && sent.getFirst().base() >= 0
                        && sent.getFirst().updated().size() == 2048,
                "Expected delta at 2048 updates for roster=8192");
        sent.clear();
        for (int i = 0; i < 2049; i++) r8k.set(i, orbitUnit(20_000 + i, visC));
        feed8k.publish(world, STAGE_ID, CENTER, RADIUS, BASE_TICK + 19, r8k, audience);
        h.assertTrue(sent.size() == 1 && sent.getFirst().isPaged() && sent.getFirst().base() < 0
                        && sent.getFirst().pageCount() == 8,
                "Expected paged full replace at 2049 updates for roster=8192");
        h.succeed();
    }

    /** 3. Mid-paging mutations (add/remove/update) converge to exact final roster with zero ghosts. */
    @GameTest(batch = "r42SyncReplay", template = "joint")
    public static void midPagingMutationConsistency(GameTestHelper h) {
        var world = h.getLevel();
        short visA = FlowPath.packVisual(FlowPath.PHASE_ORBIT, FlowPath.PALETTE_STONE, 0);
        short visB = FlowPath.packVisual(FlowPath.PHASE_ORBIT, FlowPath.PALETTE_STORM, 0);
        var units = new ArrayList<FlowPath.Unit>(4096);
        for (int i = 0; i < 4096; i++) units.add(orbitUnit(30_000 + i, visA));

        var p1 = fakePlayer(world, 3, CENTER);
        var sent = new ArrayList<FlowPacket>();
        var feed = new FlowBroadcast((player, pkt) -> sent.add(pkt));
        var replica = new FlowReplica();
        List<ServerPlayer> audience = List.of(p1);

        // Tick 0: page 0
        feed.publish(world, STAGE_ID, CENTER, RADIUS, BASE_TICK, units, audience);
        h.assertTrue(sent.size() == 1 && sent.getFirst().isPaged() && replica.accept(sent.removeFirst(), BASE_TICK),
                "Page 0 failed");

        // Tick 1: mutate while paging (remove 3, update 4, add 5)
        var removedIds = List.of(units.get(0).id(), units.get(1).id(), units.get(2).id());
        units.subList(0, 3).clear();
        var updatedIds = new HashSet<UUID>();
        for (int i = 0; i < 4; i++) {
            var u = orbitUnit(30_003 + i, visB);
            units.set(i, u);
            updatedIds.add(u.id());
        }
        var addedIds = new HashSet<UUID>();
        for (int i = 0; i < 5; i++) {
            var u = orbitUnit(40_000 + i, visB);
            units.add(u);
            addedIds.add(u.id());
        }

        // Drain remaining pages + queued pending deltas
        long t = BASE_TICK;
        for (int step = 1; step <= 6; step++) {
            t = BASE_TICK + step;
            feed.publish(world, STAGE_ID, CENTER, RADIUS, t, units, audience);
            while (!sent.isEmpty()) {
                h.assertTrue(replica.accept(sent.removeFirst(), t), "Replica rejected packet at step " + step);
            }
        }
        h.assertTrue(replica.visible(t), "Replica not visible after mid-paging flush");
        var seen = new HashMap<UUID, Short>();
        int count = replica.draw(t, 1.0, new FlowReplica.Sink() {
            @Override
            public void cube(UUID id, Vec3 center) {}

            @Override
            public void cube(FlowPath.Unit unit, Vec3 center, double tick, double radius, Vec3 ringCenter) {
                seen.put(unit.id(), unit.visual());
            }
        });
        h.assertTrue(count == 4098 && seen.size() == 4098, "Expected 4098 final units, got " + count);
        for (var id : removedIds) h.assertTrue(!seen.containsKey(id), "Ghost removed unit survived mid-paging");
        for (var id : addedIds) h.assertTrue(seen.containsKey(id), "Added unit missing after mid-paging");
        for (var id : updatedIds) h.assertTrue(Short.valueOf(visB).equals(seen.get(id)), "Updated visual lost");
        h.succeed();
    }

    /** 4. Far/near 96/112 hysteresis and cross-dimension watcher drop & re-sync. */
    @GameTest(batch = "r42SyncReplay", template = "joint")
    public static void farNearHysteresisAndCrossDimension(GameTestHelper h) {
        var world = h.getLevel();
        short vis = FlowPath.packVisual(FlowPath.PHASE_ORBIT, FlowPath.PALETTE_STONE, 0);
        var units = List.of(orbitUnit(50_001, vis), orbitUnit(50_002, vis));
        double extent = 1.36 * RADIUS + 5.0; // FlowBroadcast ring AABB half-extent (73.0 for R=50)
        var p1 = fakePlayer(world, 4, CENTER.add(extent + 90.0, 0.0, 0.0));
        var sent = new ArrayList<FlowPacket>();
        var feed = new FlowBroadcast((player, pkt) -> sent.add(pkt));
        var replica = new FlowReplica();
        List<ServerPlayer> audience = List.of(p1);

        // Inside enter radius (<= 96 from bounds) -> synced
        feed.publish(world, STAGE_ID, CENTER, RADIUS, BASE_TICK, units, audience);
        h.assertTrue(sent.size() == 1 && replica.accept(sent.removeFirst(), BASE_TICK) && replica.visible(BASE_TICK),
                "Failed initial near sync");

        // Move into hysteresis band (between 96 and 112 from bounds) -> stays synced
        p1.setPos(CENTER.x + extent + 104.0, CENTER.y, CENTER.z);
        feed.publish(world, STAGE_ID, CENTER, RADIUS, BASE_TICK + 1, units, audience);
        h.assertTrue(sent.size() == 1 && sent.getFirst().center() != null
                        && replica.accept(sent.removeFirst(), BASE_TICK + 1) && replica.visible(BASE_TICK + 1),
                "Hysteresis band prematurely dropped watcher");

        // Move beyond leave radius (> 112 from bounds) -> receives clear packet, hidden
        p1.setPos(CENTER.x + extent + 120.0, CENTER.y, CENTER.z);
        feed.publish(world, STAGE_ID, CENTER, RADIUS, BASE_TICK + 2, units, audience);
        h.assertTrue(sent.size() == 1 && sent.getFirst().center() == null
                        && replica.accept(sent.removeFirst(), BASE_TICK + 2) && !replica.visible(BASE_TICK + 2),
                "Far player did not receive clear packet");

        // Return to hysteresis band (still > 96 from bounds) -> stays hidden
        p1.setPos(CENTER.x + extent + 104.0, CENTER.y, CENTER.z);
        feed.publish(world, STAGE_ID, CENTER, RADIUS, BASE_TICK + 3, units, audience);
        h.assertTrue(sent.isEmpty() && !replica.visible(BASE_TICK + 3),
                "Player re-entered before crossing enter threshold");

        // Return inside enter radius (<= 96 from bounds) -> cold re-syncs
        p1.setPos(CENTER.x + extent + 80.0, CENTER.y, CENTER.z);
        feed.publish(world, STAGE_ID, CENTER, RADIUS, BASE_TICK + 4, units, audience);
        h.assertTrue(sent.size() == 1 && sent.getFirst().base() < 0
                        && replica.accept(sent.removeFirst(), BASE_TICK + 4) && replica.visible(BASE_TICK + 4),
                "Near re-entry did not cold re-sync");

        // Simulate cross-dimension drop (player leaves overworld audience list)
        feed.publish(world, STAGE_ID, CENTER, RADIUS, BASE_TICK + 5, units, List.of());
        h.assertTrue(feed.watcherCount() == 0, "Watcher not dropped when absent from dimension audience");
        sent.clear();
        feed.publish(world, STAGE_ID, CENTER, RADIUS, BASE_TICK + 6, units, audience);
        h.assertTrue(sent.size() == 1 && sent.getFirst().base() < 0
                        && replica.accept(sent.removeFirst(), BASE_TICK + 6) && replica.visible(BASE_TICK + 6),
                "Cross-dimension return did not re-sync");
        h.succeed();
    }

    /** 5. Packet-loss resync (1 RTT) + per-player flood cooldown + MAX_RESYNCS_PER_TICK=4 cap. */
    @GameTest(batch = "r42SyncReplay", template = "joint")
    public static void packetLossResyncAndFloodRateLimit(GameTestHelper h) {
        var world = h.getLevel();
        short vis = FlowPath.packVisual(FlowPath.PHASE_ORBIT, FlowPath.PALETTE_STONE, 0);
        var u1 = orbitUnit(60_001, vis);
        var u2 = orbitUnit(60_002, vis);
        var u3 = orbitUnit(60_003, vis);

        var p1 = fakePlayer(world, 5, CENTER);
        var p2 = fakePlayer(world, 6, CENTER);
        var sentByPlayer = new HashMap<ServerPlayer, List<FlowPacket>>();
        var feed = new FlowBroadcast((player, pkt) -> sentByPlayer.computeIfAbsent(player, k -> new ArrayList<>()).add(pkt));
        var replica1 = new FlowReplica();
        var lastResyncReason = new AtomicReference<Byte>();
        var resyncCalls = new AtomicInteger();
        replica1.setInstanceResyncSink((id, serial, rev, reason) -> {
            resyncCalls.incrementAndGet();
            lastResyncReason.set(reason);
        });

        // Initial sync
        feed.publish(world, STAGE_ID, CENTER, RADIUS, BASE_TICK, List.of(u1), List.of(p1, p2));
        h.assertTrue(replica1.accept(sentByPlayer.get(p1).removeFirst(), BASE_TICK), "p1 initial sync failed");
        sentByPlayer.clear();

        // Drop delta at BASE_TICK + 1 for p1, then deliver BASE_TICK + 2 -> base != revision triggers resync!
        feed.publish(world, STAGE_ID, CENTER, RADIUS, BASE_TICK + 1, List.of(u1, u2), List.of(p1, p2));
        sentByPlayer.clear(); // dropped!
        feed.publish(world, STAGE_ID, CENTER, RADIUS, BASE_TICK + 2, List.of(u1, u2, u3), List.of(p1, p2));
        var gapPkt = sentByPlayer.get(p1).removeFirst();
        h.assertTrue(!replica1.accept(gapPkt, BASE_TICK + 2), "Replica should reject base != revision gap");
        h.assertTrue(resyncCalls.get() == 1 && Byte.valueOf(FlowPacket.Resync.REASON_BASE_MISMATCH).equals(lastResyncReason.get()),
                "Replica did not emit FlowResync(REASON_GAP)");
        sentByPlayer.clear();

        // Wire round-trip check on FlowPacket.Resync
        var resyncPayload = new FlowPacket.Resync(STAGE_ID, 1L, 1L, FlowPacket.Resync.REASON_BASE_MISMATCH);
        var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), world.registryAccess(), ConnectionType.NEOFORGE);
        try {
            FlowPacket.Resync.CODEC.encode(buf, resyncPayload);
            var dec = FlowPacket.Resync.CODEC.decode(buf);
            h.assertTrue(dec.equals(resyncPayload) && !buf.isReadable(), "Resync CODEC mismatch");
        } finally {
            buf.release();
        }

        // Server accepts p1 resync -> next publish repairs p1 in 1 RTT
        h.assertTrue(feed.requestResync(p1, STAGE_ID, BASE_TICK + 2), "Server rejected valid p1 resync");
        // Immediate flood from p1 within RESYNC_COOLDOWN_TICKS is rejected, while p2 on same tick succeeds!
        h.assertTrue(!feed.requestResync(p1, STAGE_ID, BASE_TICK + 3), "Flood cooldown did not throttle p1");
        h.assertTrue(feed.requestResync(p2, STAGE_ID, BASE_TICK + 3), "p1 cooldown wrongly throttled p2");

        feed.publish(world, STAGE_ID, CENTER, RADIUS, BASE_TICK + 3, List.of(u1, u2, u3), List.of(p1, p2));
        var repair = sentByPlayer.get(p1).removeFirst();
        h.assertTrue(repair.base() < 0 && replica1.accept(repair, BASE_TICK + 3) && replica1.visible(BASE_TICK + 3),
                "1 RTT resync repair failed");

        // Verify MAX_RESYNCS_PER_TICK = 4 cap across 5 distinct players: 4 immediate, 5th queued to next tick
        var five = new ArrayList<ServerPlayer>(5);
        for (int i = 0; i < 5; i++) five.add(fakePlayer(world, 20 + i, CENTER));
        feed.publish(world, STAGE_ID, CENTER, RADIUS, BASE_TICK + 50, List.of(u1), five);
        sentByPlayer.clear();
        for (var p : five) h.assertTrue(feed.requestResync(p, STAGE_ID, BASE_TICK + 51), "requestResync failed");
        int immediateStarted = 0;
        for (var p : five) {
            var list = sentByPlayer.get(p);
            if (list != null && !list.isEmpty()) immediateStarted++;
        }
        h.assertTrue(immediateStarted == FlowBroadcast.MAX_RESYNCS_PER_TICK,
                "Expected MAX_RESYNCS_PER_TICK=4 immediate resyncs, got " + immediateStarted);
        sentByPlayer.clear();
        feed.publish(world, STAGE_ID, CENTER, RADIUS, BASE_TICK + 52, List.of(u1), five);
        var fifthPkts = sentByPlayer.get(five.get(4));
        h.assertTrue(fifthPkts != null && fifthPkts.stream().anyMatch(pkt -> pkt.base() < 0),
                "5th queued player did not receive deferred resync on next tick");
        h.succeed();
    }

    /** 6. Same-tick StormWork publish coalescing + single forward skipped tick preserves broadcast. */
    @GameTest(batch = "r42SyncReplay", template = "joint")
    public static void sameTickPublishCoalescingAndSingleSkippedTick(GameTestHelper h) {
        var world = h.getLevel();
        var rig = StormAssets.load().join();
        var stageId = new UUID(0x5234_6600L, 1L);
        var origin = new BlockPos(0, 120, 0);
        var work = new StormWork(stageId);
        try {
            long t0 = world.getGameTime();
            var pkt0 = new StormPacket(stageId, t0, origin, 60, StormPacket.Mode.LIVE, t0, StormScore.idle(), StormScore.idle());
            work.tick(world, pkt0, rig);
            int c0 = work.publishCount();
            h.assertTrue(c0 == 1, "Expected 1 publish on tick 0, got " + c0);

            // Calling knockdownExplosion + sweepProjectiles + duplicate tick on the SAME game tick must not publish again.
            work.knockdownExplosion(world, CENTER, 8.0, StageSupply.DEFAULT_KNOCKDOWN_PROTECT_TICKS);
            work.sweepProjectiles(world, StageSupply.DEFAULT_KNOCKDOWN_PROTECT_TICKS);
            work.tick(world, pkt0, rig);
            h.assertTrue(work.publishCount() == c0, "Same-tick calls caused duplicate broadcast.publish");

            int resetsBefore = work.resetCount();
            // Single forward skipped tick: t0 -> t0 + 2 must NOT call reset() (preserves broadcast & wake)
            h.runAfterDelay(2, () -> {
                try {
                    long t2 = world.getGameTime();
                    h.assertTrue(t2 == t0 + 2, "Expected t0+2, got delta " + (t2 - t0));
                    work.tick(world, new StormPacket(stageId, t2, origin, 60, StormPacket.Mode.LIVE, t0, StormScore.idle(), StormScore.idle()), rig);
                    h.assertTrue(work.resetCount() == resetsBefore,
                            "Single forward skipped tick triggered global reset()");
                    h.runAfterDelay(3, () -> {
                        try {
                            long t5 = world.getGameTime();
                            work.tick(world, new StormPacket(stageId, t5, origin, 60, StormPacket.Mode.LIVE, t0, StormScore.idle(), StormScore.idle()), rig);
                            h.assertTrue(work.resetCount() == resetsBefore + 1,
                                    "Multi-tick gap (3 ticks) should have called reset()");
                            h.succeed();
                        } finally {
                            work.reset();
                        }
                    });
                } catch (RuntimeException ex) {
                    work.reset();
                    throw ex;
                }
            });
        } catch (RuntimeException ex) {
            work.reset();
            throw ex;
        }
    }

    /** 7. High-latency melee knockdown (lag = 3, 5, 8 ticks) with active TentacleWake (post-ingress) and Delta == 0. */
    @GameTest(batch = "r42SyncReplay", template = "joint", timeoutTicks = 400)
    public static void highLatencyMeleeKnockdownWithWake(GameTestHelper h) {
        var world = h.getLevel();
        var anchorPos = h.absolutePos(new BlockPos(4, 24, 4));
        var center = Vec3.atCenterOf(anchorPos);
        var stageId = new UUID(0x5234_7700L, world.getGameTime());
        var forced = new ArrayList<ChunkPos>();
        int cx = anchorPos.getX() >> 4, cz = anchorPos.getZ() >> 4;
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                var cp = new ChunkPos(cx + dx, cz + dz);
                if (!world.getForcedChunks().contains(cp.toLong())) {
                    world.setChunkForced(cp.x, cp.z, true);
                    forced.add(cp);
                }
            }
        }
        var cleanup = new Runnable() {
            @Override
            public void run() {
                for (var cp : forced) world.setChunkForced(cp.x, cp.z, false);
            }
        };

        var supply = new StageSupply(stageId);
        var wake = new TentacleWake();
        double radius = 12.0;
        var playerRef = new AtomicReference<ServerPlayer>();
        var receipts = new ArrayList<UUID>(3);
        var targetReadyClock = new long[]{-1L};

        // Advance across real server ticks past FlowPath.ingress(...) + 10 so units are in PHASE_ORBIT and wake displaces them.
        h.succeedWhen(() -> {
            h.assertTrue(world.isPositionEntityTicking(anchorPos), "Waiting for chunk entity-ticking readiness");
            if (receipts.isEmpty()) {
                var player = opPlayer(world, "r42_op_40");
                playerRef.set(player);
                for (int i = 0; i < 3; i++) {
                    var cutter = new TendrilCut(stageId, (w, id) -> player);
                    var srcPos = anchorPos.offset(i * 2, -12, 0);
                    var pVec = Vec3.atCenterOf(srcPos);
                    for (int k = 1; k <= 4; k++) world.setBlockAndUpdate(srcPos.north(k), Blocks.AIR.defaultBlockState());
                    PlayerFixture.look(player, pVec.add(0, 0, -4), pVec);
                    world.setBlockAndUpdate(srcPos, Blocks.STONE.defaultBlockState());
                    cutter.start(player, 3, srcPos, srcPos);
                    var paid = cutter.tick(world, 3, List.of(new TendrilCut.Sweep(pVec.add(0, 0, -3), pVec)));
                    cutter.stop();
                    h.assertTrue(paid.size() == 1, "TendrilCut debit failed " + i);
                    var receipt = paid.getFirst();
                    h.assertTrue(supply.receive(world, receipt, center, radius), "Seed receive failed " + i);
                    receipts.add(receipt.id());
                }
                long maxIngress = 0L;
                for (var u : supply.units()) {
                    long ing = u.born() + (long) Math.ceil(FlowPath.ingress(u, center, radius));
                    if (ing > maxIngress) maxIngress = ing;
                }
                targetReadyClock[0] = maxIngress + 12L;
            }
            supply.tick(world, center, radius);
            long t = supply.time();
            // Place synthetic outer-arm capsules near each orbiting unit so TentacleWake produces real non-zero displacement.
            var snap = new TentacleCapsules();
            double capR = 2.0;
            for (var u : supply.units()) {
                var basePos = FlowPath.position(u, supply.laggedCenter(FlowPath.lagTicks(u.id())), radius, t);
                snap.addSynthetic(3, basePos.x - 4.0, basePos.y - (capR + 0.35), basePos.z,
                        basePos.x + 4.0, basePos.y - (capR + 0.35), basePos.z, capR, t);
            }
            wake.record(t, snap);
            h.assertTrue(t >= targetReadyClock[0], "Advancing StageSupply past ingress for active TentacleWake history");
            try {
                var player = playerRef.get();
                long clock = supply.time();
                int[] lags = {3, 5, 8};
                for (int idx = 0; idx < lags.length; idx++) {
                    int lag = lags[idx];
                    long sampleTick = clock - lag;
                    UUID targetId = receipts.get(idx);
                    var targetUnit = supply.units().stream()
                            .filter(u -> u.id().equals(targetId)).findFirst().orElseThrow();
                    var laggedCenter = supply.laggedCenter(FlowPath.lagTicks(targetId) + lag);
                    double laggedRadius = supply.laggedRadius(lag);
                    var laggedProj = supply.laggedProjector(lag);
                    var posWithoutWake = FlowPath.position(targetUnit, laggedCenter, laggedRadius, sampleTick, laggedProj, null);
                    var posWithWake = FlowPath.position(targetUnit, laggedCenter, laggedRadius, sampleTick, laggedProj, wake);
                    double wakeShift = posWithWake.distanceTo(posWithoutWake);
                    h.assertTrue(wakeShift > 0.25,
                            "TentacleWake did not displace orbiting unit at lag=" + lag + " (shift=" + wakeShift + ")");

                    var eyePos = posWithWake.add(0.0, 0.0, -3.0);
                    player.setPos(eyePos.x, eyePos.y - player.getEyeHeight(), eyePos.z);
                    var dir = posWithWake.subtract(eyePos).normalize();
                    var pkt = new RingKnockdownPacket(stageId, idx + 1L, targetId, sampleTick, eyePos, dir);
                    var res = RingKnockdown.tryMeleeKnockdown(supply, player, pkt,
                            StageSupply.DEFAULT_KNOCKDOWN_PROTECT_TICKS, (a, b) -> true, wake);
                    h.assertTrue(res != null && targetId.equals(res.id()),
                            "High-latency knockdown failed at lag=" + lag);
                }
                h.assertTrue(supply.credited() == 3 && supply.placed() == 3
                                && supply.units().isEmpty() && supply.stored() == 0,
                        "Conservation delta != 0 after high-latency knockdowns");
            } finally {
                cleanup.run();
            }
        });
    }

    /** 8. Anti-replay (true non-negative 8-tick vs 9-tick boundary) & immune-at-current-clock rejections, Delta == 0. */
    @GameTest(batch = "r42SyncReplay", template = "joint", timeoutTicks = 400)
    public static void antiReplayAndImmuneAtCurrentTick(GameTestHelper h) {
        var world = h.getLevel();
        var anchorPos = h.absolutePos(new BlockPos(6, 24, 6));
        var center = Vec3.atCenterOf(anchorPos);
        var stageId = new UUID(0x5234_8800L, world.getGameTime());
        var forced = new ArrayList<ChunkPos>();
        int cx = anchorPos.getX() >> 4, cz = anchorPos.getZ() >> 4;
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                var cp = new ChunkPos(cx + dx, cz + dz);
                if (!world.getForcedChunks().contains(cp.toLong())) {
                    world.setChunkForced(cp.x, cp.z, true);
                    forced.add(cp);
                }
            }
        }
        var cleanup = new Runnable() {
            @Override
            public void run() {
                for (var cp : forced) world.setChunkForced(cp.x, cp.z, false);
            }
        };

        var supply = new StageSupply(stageId);
        double radius = 12.0;
        var playerRef = new AtomicReference<ServerPlayer>();
        var seeded = new boolean[]{false};

        // Advance across >= 12 real server game ticks so supply.time() >= 12 and clock - 9 >= 3 (non-negative).
        h.succeedWhen(() -> {
            h.assertTrue(world.isPositionEntityTicking(anchorPos), "Waiting for chunk entity-ticking readiness");
            if (!seeded[0]) {
                var player = opPlayer(world, "r42_op_41");
                playerRef.set(player);
                var cutter = new TendrilCut(stageId, (w, id) -> player);
                var srcPos = anchorPos.offset(0, -12, 0);
                var pVec = Vec3.atCenterOf(srcPos);
                for (int k = 1; k <= 4; k++) world.setBlockAndUpdate(srcPos.north(k), Blocks.AIR.defaultBlockState());
                PlayerFixture.look(player, pVec.add(0, 0, -4), pVec);
                world.setBlockAndUpdate(srcPos, Blocks.STONE.defaultBlockState());
                cutter.start(player, 3, srcPos, srcPos);
                var paid = cutter.tick(world, 3, List.of(new TendrilCut.Sweep(pVec.add(0, 0, -3), pVec)));
                cutter.stop();
                h.assertTrue(paid.size() == 1, "TendrilCut debit failed");
                h.assertTrue(supply.receive(world, paid.getFirst(), center, radius), "Seed receive failed");
                seeded[0] = true;
            }
            supply.tick(world, center, radius);
            h.assertTrue(supply.time() >= 12L, "Advancing StageSupply across real ticks to clock >= 12");
            try {
                var player = playerRef.get();
                long clock = supply.time();
                h.assertTrue(clock >= 12L && clock - 9L >= 3L, "Clock did not advance across real ticks: " + clock);
                var unit = supply.units().getFirst();

                // Aim accurately at clock - 9 (non-negative) to prove rejection is due to MAX_REWIND_TICKS, not negative time.
                var posLag9 = FlowPath.position(unit, supply.laggedCenter(FlowPath.lagTicks(unit.id()) + 9),
                        supply.laggedRadius(9), clock - 9L);
                var eyeLag9 = posLag9.add(0.0, 0.0, -3.0);
                var dirLag9 = posLag9.subtract(eyeLag9).normalize();
                player.setPos(eyeLag9.x, eyeLag9.y - player.getEyeHeight(), eyeLag9.z);
                var lag9Pkt = new RingKnockdownPacket(stageId, 3L, unit.id(), clock - 9L, eyeLag9, dirLag9);
                h.assertTrue(RingKnockdown.tryMeleeKnockdown(supply, player, lag9Pkt,
                                StageSupply.DEFAULT_KNOCKDOWN_PROTECT_TICKS, (a, b) -> true, null) == null,
                        "Non-negative lag=9 packet was not rejected");

                // Aim at lag=8 boundary for remaining adversarial checks & final legitimate hit
                var posLag8 = FlowPath.position(unit, supply.laggedCenter(FlowPath.lagTicks(unit.id()) + 8),
                        supply.laggedRadius(8), clock - 8L);
                var eyePos = posLag8.add(0.0, 0.0, -3.0);
                var dir = posLag8.subtract(eyePos).normalize();
                player.setPos(eyePos.x, eyePos.y - player.getEyeHeight(), eyePos.z);

                List<RingKnockdownPacket> badPackets = List.of(
                        new RingKnockdownPacket(stageId, 1L, unit.id(), -1L, eyePos, dir), // negative sampleTick
                        new RingKnockdownPacket(stageId, 2L, unit.id(), clock + 1L, eyePos, dir), // future sampleTick
                        new RingKnockdownPacket(stageId, 4L, unit.id(), clock, eyePos.add(2.6, 0, 0), dir), // spoofed eye > 2.5
                        new RingKnockdownPacket(stageId, 5L, unit.id(), clock, 1.0F, Double.NaN, eyePos.y, eyePos.z, dir.x, dir.y, dir.z),
                        new RingKnockdownPacket(stageId, 6L, unit.id(), clock, eyePos, dir.scale(2.0)), // non-unit dir
                        new RingKnockdownPacket(stageId, 7L, unit.id(), clock, eyePos, Vec3.ZERO), // zero dir
                        new RingKnockdownPacket(stageId, 8L, unit.id(), clock, -0.1F, eyePos, dir), // negative samplePartial
                        new RingKnockdownPacket(stageId, 9L, unit.id(), clock, 1.1F, eyePos, dir), // samplePartial > 1
                        new RingKnockdownPacket(stageId, 10L, unit.id(), clock, Float.NaN, eyePos, dir), // NaN samplePartial
                        new RingKnockdownPacket(stageId, 11L, unit.id(), clock - 8L, 0.5F, eyePos, dir) // effectiveLag=8.5 > 8
                );
                for (int i = 0; i < badPackets.size(); i++) {
                    h.assertTrue(RingKnockdown.tryMeleeKnockdown(supply, player, badPackets.get(i),
                                    StageSupply.DEFAULT_KNOCKDOWN_PROTECT_TICKS, (a, b) -> true, null) == null,
                            "Adversarial packet #" + i + " was not rejected");
                }
                h.assertTrue(supply.units().size() == 1 && supply.placed() == 0,
                        "Rejected packets mutated supply");

                // Verify immune-at-current-clock: mark unit as PHASE_OVERCAP_SHRED at current clock -> rejected
                var shredFlight = supply.flightsMap().get(unit.id());
                var origUnit = shredFlight.unit();
                var shredUnit = new FlowPath.Unit(origUnit.id(), origUnit.born(), origUnit.source(),
                        origUnit.origin(), origUnit.peel(),
                        FlowPath.packVisual(FlowPath.PHASE_OVERCAP_SHRED, FlowPath.PALETTE_STONE, 0), null);
                supply.flightsMap().put(unit.id(), new StageSupply.Flight(shredUnit, shredFlight.source(), shredFlight.cargo()));
                var validLag8Pkt = new RingKnockdownPacket(stageId, 12L, unit.id(), clock - 8L, 1.0F, eyePos, dir);
                h.assertTrue(RingKnockdown.tryMeleeKnockdown(supply, player, validLag8Pkt,
                                StageSupply.DEFAULT_KNOCKDOWN_PROTECT_TICKS, (a, b) -> true, null) == null,
                        "Immune unit at current clock was not rejected");

                // Restore normal unit and confirm exact lag=8 boundary hit succeeds immediately (zero cooldown burn)
                supply.flightsMap().put(unit.id(), shredFlight);
                var ok = RingKnockdown.tryMeleeKnockdown(supply, player, validLag8Pkt,
                        StageSupply.DEFAULT_KNOCKDOWN_PROTECT_TICKS, (a, b) -> true, null);
                h.assertTrue(ok != null && unit.id().equals(ok.id()),
                        "Legitimate lag=8 boundary hit after rejections failed");
                h.assertTrue(supply.credited() == 1 && supply.placed() == 1 && supply.units().isEmpty(),
                        "Conservation delta != 0");
            } finally {
                cleanup.run();
            }
        });
    }

    /** 9. Red-team #1: queued 5th-player paged resync with a new unit on next tick must not re-enqueue stale delta. */
    @GameTest(batch = "r42SyncReplay", template = "joint")
    public static void queuedResyncWithNewUnitDoesNotDesync(GameTestHelper h) {
        var world = h.getLevel();
        short vis = FlowPath.packVisual(FlowPath.PHASE_ORBIT, FlowPath.PALETTE_STONE, 0);
        var units = new ArrayList<FlowPath.Unit>(1026);
        for (int i = 0; i < 1025; i++) units.add(orbitUnit(70_000 + i, vis));

        var players = new ArrayList<ServerPlayer>(5);
        for (int i = 0; i < 5; i++) players.add(fakePlayer(world, 70 + i, CENTER));
        var sentByPlayer = new HashMap<ServerPlayer, List<FlowPacket>>();
        var feed = new FlowBroadcast((player, pkt) -> sentByPlayer.computeIfAbsent(player, k -> new ArrayList<>()).add(pkt));

        // Initial cold join (2 pages)
        feed.publish(world, STAGE_ID, CENTER, RADIUS, BASE_TICK, units, players);
        feed.publish(world, STAGE_ID, CENTER, RADIUS, BASE_TICK + 1, units, players);
        sentByPlayer.clear();

        // All 5 players request resync on the same worldTick: 4 start immediately, 5th is queued.
        long reqWorldTick = world.getGameTime() + 100L;
        for (var p : players) h.assertTrue(feed.requestResync(p, STAGE_ID, reqWorldTick), "requestResync failed");
        var fifth = players.get(4);
        h.assertTrue(sentByPlayer.getOrDefault(fifth, List.of()).isEmpty(), "5th player should have been queued");
        sentByPlayer.clear();

        // Next tick: add 1 new unit so revision advances while drainPendingResyncs starts 5th player's paged snapshot.
        units.add(orbitUnit(79_999, vis));
        var replica5 = new FlowReplica();
        var resyncs = new AtomicInteger();
        replica5.setInstanceResyncSink((id, serial, rev, reason) -> resyncs.incrementAndGet());

        // Tick +2: page 0 of 2 for 5th player
        feed.publish(world, STAGE_ID, CENTER, RADIUS, BASE_TICK + 2, units, players);
        var p5t2 = sentByPlayer.getOrDefault(fifth, List.of());
        h.assertTrue(p5t2.size() == 1 && p5t2.getFirst().isPaged() && p5t2.getFirst().pageIndex() == 0,
                "Expected single page 0 for queued 5th player, got " + p5t2.size());
        h.assertTrue(replica5.accept(p5t2.getFirst(), BASE_TICK + 2), "Replica rejected page 0");
        sentByPlayer.clear();

        // Tick +3: page 1 of 2 (plus trailing anchor if any) — must NOT include stale-base delta!
        feed.publish(world, STAGE_ID, CENTER, RADIUS, BASE_TICK + 3, units, players);
        var p5t3 = sentByPlayer.getOrDefault(fifth, List.of());
        h.assertTrue(!p5t3.isEmpty(), "Expected page 1 for 5th player");
        for (var pkt : p5t3) {
            h.assertTrue(replica5.accept(pkt, BASE_TICK + 3), "5th player desynced after queued resync completion");
        }
        h.assertTrue(replica5.visible(BASE_TICK + 3) && resyncs.get() == 0,
                "5th player replica did not converge cleanly");
        sentByPlayer.clear();

        // Tick +4: normal steady anchor must also be accepted cleanly
        feed.publish(world, STAGE_ID, CENTER, RADIUS, BASE_TICK + 4, units, players);
        var p5t4 = sentByPlayer.getOrDefault(fifth, List.of());
        h.assertTrue(p5t4.size() == 1 && replica5.accept(p5t4.getFirst(), BASE_TICK + 4),
                "5th player rejected subsequent anchor");
        var drawn = new AtomicInteger();
        h.assertTrue(replica5.draw(BASE_TICK + 4, 1.0, (id, pos) -> drawn.incrementAndGet()) == 1026
                        && drawn.get() == 1026 && resyncs.get() == 0,
                "Expected 1026 drawn units with 0 resync loops, got " + drawn.get());
        h.succeed();
    }

    /** 10. Red-team #2: resync strictly separates world clock (cooldown/budget) from authoritative flow clock. */
    @GameTest(batch = "r42SyncReplay", template = "joint")
    public static void resyncSeparatesWorldClockAndFlowClock(GameTestHelper h) {
        var world = h.getLevel();
        short vis = FlowPath.packVisual(FlowPath.PHASE_ORBIT, FlowPath.PALETTE_STONE, 0);
        var units = List.of(orbitUnit(80_001, vis), orbitUnit(80_002, vis));
        var p1 = fakePlayer(world, 80, CENTER);
        var sent = new ArrayList<FlowPacket>();
        var feed = new FlowBroadcast((player, pkt) -> sent.add(pkt));
        var replica = new FlowReplica();

        // Authoritative flow clock = 4000, while worldTick passed to requestResync = 90000
        feed.publish(world, STAGE_ID, CENTER, RADIUS, 4_000L, units, List.of(p1));
        h.assertTrue(replica.accept(sent.removeFirst(), 4_000L) && replica.flowTick() == 4_000L,
                "Initial sync flowTick mismatch");

        h.assertTrue(feed.requestResync(p1, STAGE_ID, 90_000L), "Resync at worldTick=90000 rejected");
        h.assertTrue(sent.size() == 1 && sent.getFirst().tick() == 4_000L,
                "Resync leaked worldTick into FlowPacket.tick(): " + (sent.isEmpty() ? "none" : sent.getFirst().tick()));
        h.assertTrue(replica.accept(sent.removeFirst(), 4_000L) && replica.flowTick() == 4_000L,
                "Replica flowTick jumped on resync");

        // World-clock cooldown: 90001 must be throttled, 90020 must succeed and still emit flowTick=4001
        h.assertTrue(!feed.requestResync(p1, STAGE_ID, 90_001L), "Cooldown did not use worldTick");
        feed.publish(world, STAGE_ID, CENTER, RADIUS, 4_001L, units, List.of(p1));
        h.assertTrue(replica.accept(sent.removeFirst(), 4_001L) && replica.flowTick() == 4_001L,
                "Post-resync flowTick continuity broken");
        h.assertTrue(feed.requestResync(p1, STAGE_ID, 90_020L), "Cooldown did not expire after 20 world ticks");
        h.assertTrue(sent.size() == 1 && sent.getFirst().tick() == 4_001L,
                "Second resync leaked worldTick into FlowPacket.tick()");
        h.succeed();
    }

    /** 11. Red-team #3: consecutive full replacements every tick must finish active paged snapshot without starving. */
    @GameTest(batch = "r42SyncReplay", template = "joint")
    public static void consecutiveFullReplacesCompletePaging(GameTestHelper h) {
        var world = h.getLevel();
        short visA = FlowPath.packVisual(FlowPath.PHASE_ORBIT, FlowPath.PALETTE_STONE, 0);
        short visB = FlowPath.packVisual(FlowPath.PHASE_ORBIT, FlowPath.PALETTE_STORM, 0);
        var units = new ArrayList<FlowPath.Unit>(FlowPacket.LIMIT);
        for (int i = 0; i < FlowPacket.LIMIT; i++) units.add(orbitUnit(90_000 + i, visA));

        var p1 = fakePlayer(world, 90, CENTER);
        var sent = new ArrayList<FlowPacket>();
        var feed = new FlowBroadcast((player, pkt) -> sent.add(pkt));
        var replica = new FlowReplica();
        List<ServerPlayer> audience = List.of(p1);

        int completedSnapshots = 0;
        long firstVisibleStep = -1L;
        for (int step = 0; step < 24; step++) {
            short v = (step & 1) == 0 ? visA : visB;
            for (int i = 0; i < 2049; i++) {
                units.set(i, orbitUnit(90_000 + i, v));
            }
            long t = BASE_TICK + step;
            feed.publish(world, STAGE_ID, CENTER, RADIUS, t, units, audience);
            h.assertTrue(!sent.isEmpty(), "Expected paged packet at step " + step);
            for (var pkt : sent) {
                if (pkt.isPaged() && pkt.pageIndex() == pkt.pageCount() - 1) completedSnapshots++;
                h.assertTrue(replica.accept(pkt, t), "Replica rejected packet at step " + step);
            }
            sent.clear();
            if (replica.visible(t)) {
                if (firstVisibleStep < 0) firstVisibleStep = step;
                if (step == 7 || step == 15 || step == 23) {
                    var seen = new HashMap<UUID, Short>(FlowPacket.LIMIT * 2);
                    int drawn = replica.draw(t, 1.0, new FlowReplica.Sink() {
                        @Override public void cube(UUID id, Vec3 pos) {}
                        @Override public void cube(FlowPath.Unit unit, Vec3 pos, double tick, double r, Vec3 c) {
                            seen.put(unit.id(), unit.visual());
                        }
                    });
                    h.assertTrue(drawn == FlowPacket.LIMIT && seen.size() == FlowPacket.LIMIT,
                            "Expected 8192 drawn units at step " + step + ", got " + drawn);
                    for (int i = 0; i < 2049; i++) {
                        h.assertTrue(Short.valueOf(v).equals(seen.get(units.get(i).id())),
                                "Stale visual state at step " + step + " index " + i);
                    }
                }
            }
        }
        h.assertTrue(firstVisibleStep == 7L,
                "Expected replica visible on step 7 (after 8 pages), got " + firstVisibleStep);
        h.assertTrue(completedSnapshots >= 2,
                "Expected >= 2 completed 8-page snapshots across 24 consecutive full ticks, got " + completedSnapshots);
        h.succeed();
    }

    /** 12. Red-team #4: client interpolated pick (partial=0.1) matches server RingKnockdown rewind exactly. */
    @GameTest(batch = "r42SyncReplay", template = "joint", timeoutTicks = 400)
    public static void interpolatedPartialPickMatchesServerRewind(GameTestHelper h) {
        var world = h.getLevel();
        var anchorPos = h.absolutePos(new BlockPos(8, 24, 8));
        var center = Vec3.atCenterOf(anchorPos);
        var stageId = new UUID(0x5234_9900L, world.getGameTime());
        var forced = new ArrayList<ChunkPos>();
        int cx = anchorPos.getX() >> 4, cz = anchorPos.getZ() >> 4;
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                var cp = new ChunkPos(cx + dx, cz + dz);
                if (!world.getForcedChunks().contains(cp.toLong())) {
                    world.setChunkForced(cp.x, cp.z, true);
                    forced.add(cp);
                }
            }
        }
        var cleanup = new Runnable() {
            @Override
            public void run() {
                for (var cp : forced) world.setChunkForced(cp.x, cp.z, false);
            }
        };

        var supply = new StageSupply(stageId);
        double radius = 12.0;
        var playerRef = new AtomicReference<ServerPlayer>();
        var targetReadyClock = new long[]{-1L};

        h.succeedWhen(() -> {
            h.assertTrue(world.isPositionEntityTicking(anchorPos), "Waiting for chunk entity-ticking readiness");
            if (targetReadyClock[0] < 0L) {
                var player = opPlayer(world, "r42_op_42");
                playerRef.set(player);
                var cutter = new TendrilCut(stageId, (w, id) -> player);
                var srcPos = anchorPos.offset(0, -12, 0);
                var pVec = Vec3.atCenterOf(srcPos);
                for (int k = 1; k <= 4; k++) world.setBlockAndUpdate(srcPos.north(k), Blocks.AIR.defaultBlockState());
                PlayerFixture.look(player, pVec.add(0, 0, -4), pVec);
                world.setBlockAndUpdate(srcPos, Blocks.STONE.defaultBlockState());
                cutter.start(player, 3, srcPos, srcPos);
                var paid = cutter.tick(world, 3, List.of(new TendrilCut.Sweep(pVec.add(0, 0, -3), pVec)));
                cutter.stop();
                h.assertTrue(paid.size() == 1, "TendrilCut debit failed");
                h.assertTrue(supply.receive(world, paid.getFirst(), center, radius), "Seed receive failed");
                var u = supply.units().getFirst();
                targetReadyClock[0] = u.born() + (long) Math.ceil(FlowPath.ingress(u, center, radius)) + 5L;
            }
            supply.tick(world, center, radius);
            h.assertTrue(supply.time() >= targetReadyClock[0], "Advancing StageSupply past ingress for interpolation test");
            try {
                var player = playerRef.get();
                long clock = supply.time();
                var unit = supply.units().getFirst();

                // Feed clock-1 and clock into FlowReplica and draw at partial=0.1F
                var replica = new FlowReplica();
                var pPrev = new FlowPacket(stageId, 1L, clock - 1L, -1L, 1L, center, radius, List.of(unit), List.of(), List.of());
                var pCurr = new FlowPacket(stageId, 2L, clock, 1L, 1L, center, radius, List.of(), List.of(), List.of());
                h.assertTrue(replica.accept(pPrev, clock - 1L) && replica.accept(pCurr, clock), "Replica setup failed");
                var shownRef = new AtomicReference<Vec3>();
                h.assertTrue(replica.draw(clock, 0.1, (id, pos) -> shownRef.set(pos)) == 1, "Replica draw failed");
                h.assertTrue(replica.shownTick() == clock && Math.abs(replica.shownPartial() - 0.1F) < 1e-6F,
                        "Replica did not record exact shownTick/shownPartial");

                var shownPos = shownRef.get();
                var intPos = FlowPath.position(unit, supply.laggedCenter(FlowPath.lagTicks(unit.id())), radius, clock);
                var delta = shownPos.subtract(intPos);
                double sep = delta.length();
                h.assertTrue(sep > 0.15, "Unit did not move enough between ticks to test interpolation mismatch: " + sep);

                // Dominant-axis edge ray: guaranteed |aim_k - shown_k| = 0.45 < 0.5 and |aim_k - int_k| > 0.536 > 0.5.
                double ax = Math.abs(delta.x), ay = Math.abs(delta.y), az = Math.abs(delta.z);
                Vec3 domOffset;
                Vec3 rayAxis;
                if (ax >= ay && ax >= az) {
                    domOffset = new Vec3(delta.x >= 0.0 ? 0.45 : -0.45, 0.0, 0.0);
                    rayAxis = new Vec3(0.0, 1.0, 0.0);
                } else if (ay >= az) {
                    domOffset = new Vec3(0.0, delta.y >= 0.0 ? 0.45 : -0.45, 0.0);
                    rayAxis = new Vec3(1.0, 0.0, 0.0);
                } else {
                    domOffset = new Vec3(0.0, 0.0, delta.z >= 0.0 ? 0.45 : -0.45);
                    rayAxis = new Vec3(1.0, 0.0, 0.0);
                }
                var aimPoint = shownPos.add(domOffset);
                var eyePos = aimPoint.subtract(rayAxis.scale(3.0));
                var endPos = eyePos.add(rayAxis.scale(32.0));
                player.setPos(eyePos.x, eyePos.y - player.getEyeHeight(), eyePos.z);

                // Pure geometric pre-assertion before mutating StageSupply.
                h.assertTrue(FlowPath.nearer(null, unit.id(), shownPos, eyePos, endPos) != null
                                && FlowPath.nearer(null, unit.id(), intPos, eyePos, endPos) == null,
                        "Dominant-axis ray failed geometric separation pre-check");

                var pick = replica.hitSample(eyePos, endPos, clock);
                h.assertTrue(pick != null && unit.id().equals(pick.hit().id())
                                && pick.sampleTick() == clock && Math.abs(pick.samplePartial() - 0.1F) < 1e-6F,
                        "Client replica.hitSample missed shownPos edge");

                // Integer-tick (samplePartial=1.0F) must miss, proving the old bug is reproduced; partial=0.1F must hit!
                var intOnlyPkt = new RingKnockdownPacket(stageId, 1L, unit.id(), clock, 1.0F, eyePos, rayAxis);
                h.assertTrue(RingKnockdown.tryMeleeKnockdown(supply, player, intOnlyPkt,
                                StageSupply.DEFAULT_KNOCKDOWN_PROTECT_TICKS, (a, b) -> true, null) == null,
                        "Test ray unexpectedly hit integer-tick box");

                var interpPkt = new RingKnockdownPacket(stageId, 2L, unit.id(), pick.sampleTick(),
                        pick.samplePartial(), eyePos, rayAxis);
                var ok = RingKnockdown.tryMeleeKnockdown(supply, player, interpPkt,
                        StageSupply.DEFAULT_KNOCKDOWN_PROTECT_TICKS, (a, b) -> true, null);
                h.assertTrue(ok != null && unit.id().equals(ok.id()),
                        "Server rewind with samplePartial=0.1F failed to match client interpolated pick");
                h.assertTrue(supply.credited() == 1 && supply.placed() == 1 && supply.units().isEmpty(),
                        "Conservation delta != 0");
            } finally {
                cleanup.run();
            }
        });
    }

    /** 13. Red-team Rev2 #1 [P1-High]: 8192 cold join + mid-paging removal & full replace never renders removed UUID. */
    @GameTest(batch = "r42SyncReplay", template = "joint")
    public static void coldJoin8192MidPagingFullReplaceNoGhostUuid(GameTestHelper h) {
        var world = h.getLevel();
        short visA = FlowPath.packVisual(FlowPath.PHASE_ORBIT, FlowPath.PALETTE_STONE, 0);
        short visB = FlowPath.packVisual(FlowPath.PHASE_ORBIT, FlowPath.PALETTE_STORM, 0);
        var units = new ArrayList<FlowPath.Unit>(FlowPacket.LIMIT);
        for (int i = 0; i < FlowPacket.LIMIT; i++) units.add(orbitUnit(110_000 + i, visA));

        var p1 = fakePlayer(world, 91, CENTER);
        var sent = new ArrayList<FlowPacket>();
        var feed = new FlowBroadcast((player, pkt) -> sent.add(pkt));
        var replica = new FlowReplica();
        List<ServerPlayer> audience = List.of(p1);

        // Tick 0: start 8-page cold join
        feed.publish(world, STAGE_ID, CENTER, RADIUS, BASE_TICK, units, audience);
        h.assertTrue(sent.size() == 1 && sent.getFirst().isPaged() && replica.accept(sent.removeFirst(), BASE_TICK),
                "Cold join page 0 failed");

        // Tick 1: remove 1 UUID and modify 2,049 units -> triggers full replace while paging
        UUID removedId = units.remove(0).id();
        var modifiedIds = new ArrayList<UUID>(2049);
        for (int i = 0; i < 2049; i++) {
            var u = orbitUnit(110_001 + i, visB);
            units.set(i, u);
            modifiedIds.add(u.id());
        }

        boolean sawCatchUpDelta = false;
        for (int step = 1; step <= 14; step++) {
            long t = BASE_TICK + step;
            feed.publish(world, STAGE_ID, CENTER, RADIUS, t, units, audience);
            h.assertTrue(!sent.isEmpty(), "Expected packet at step " + step);
            for (var pkt : sent) {
                h.assertTrue(wireSize(world, pkt) < 1_048_576, "Packet exceeded 1 MiB at step " + step);
                if (step == 7 && !pkt.isPaged() && pkt.removed().size() == 1 && pkt.updated().size() == 2049) {
                    sawCatchUpDelta = true;
                }
                if (step >= 8) {
                    h.assertTrue(!pkt.isPaged(), "Unexpected redundant paged snapshot at step " + step);
                }
                h.assertTrue(replica.accept(pkt, t), "Replica rejected packet at step " + step);
            }
            sent.clear();
            if (step >= 7) {
                h.assertTrue(replica.visible(t), "Replica not visible at step " + step);
                var seen = new HashMap<UUID, Short>(FlowPacket.LIMIT * 2);
                int drawn = replica.draw(t, 1.0, new FlowReplica.Sink() {
                    @Override public void cube(UUID id, Vec3 pos) {}
                    @Override public void cube(FlowPath.Unit unit, Vec3 pos, double tick, double r, Vec3 c) {
                        seen.put(unit.id(), unit.visual());
                    }
                });
                h.assertTrue(drawn == 8191 && seen.size() == 8191,
                        "Expected 8191 drawn units at step " + step + ", got " + drawn);
                h.assertTrue(!seen.containsKey(removedId),
                        "Ghost removed UUID was rendered at step " + step);
                for (var id : modifiedIds) {
                    h.assertTrue(Short.valueOf(visB).equals(seen.get(id)),
                            "Stale visual rendered at step " + step);
                }
            }
        }
        h.assertTrue(sawCatchUpDelta, "Expected coalesced catch-up delta on final page completion (step 7)");
        h.succeed();
    }

    /** 14. Red-team Rev2 #2 [P1-High]: flowTick() stays authoritative so first frame never overwrites wake history. */
    @GameTest(batch = "r42SyncReplay", template = "joint")
    public static void firstFrameDrawDoesNotOverwriteWakeHistory(GameTestHelper h) {
        var rig = StormAssets.load().join();
        var origin = new BlockPos(80, 660, 160);
        var center = Vec3.atLowerCornerOf(origin);
        double radius = 100.0;
        var restFrame = rig.rest();
        // Find an active intersecting arm frame at 1:30 scale so pose4184 and pose4185 have distinct capsule sets.
        io.github.resetsai.witherstorm.flex.motion.StormFrame activeFrame = null;
        var probe = new TentacleCapsules();
        outer:
        for (var beat : StormScore.Beat.values()) {
            if (beat == StormScore.Beat.IDLE) continue;
            var cue = new StormScore.Cue(beat, 0, 1, 15, -10, -1, 42L);
            int dur = Math.max(40, StormScore.duration(beat));
            for (int t = 0; t <= dur; t += 4) {
                var f = rig.frame(StormScore.sample(t, cue));
                if (probe.sample(f, origin, 30, center, radius, t) > 0) {
                    activeFrame = f;
                    break outer;
                }
            }
        }
        h.assertTrue(activeFrame != null, "Expected intersecting StormFrame");
        var pose4184 = new TentacleWake.Pose(activeFrame, origin, 30);
        var pose4185 = new TentacleWake.Pose(restFrame, origin, 30);
        FlowReplica.WakePoseLookup lookup = (id, tick) -> tick <= 4184L ? pose4184 : pose4185;

        short vis = FlowPath.packVisual(FlowPath.PHASE_ORBIT, FlowPath.PALETTE_STONE, 0);
        var unit = new FlowPath.Unit(new UUID(0x5234_A100L, 1L), 100L,
                center.add(12.0, -8.0, 4.0), center, null, vis, null);
        var replica = new FlowReplica();

        var p4184 = new FlowPacket(STAGE_ID, 1L, 4184L, -1L, 1L, center, radius, List.of(unit), List.of(), List.of());
        h.assertTrue(replica.accept(p4184, 4184L, lookup), "accept 4184 failed");
        h.assertTrue(replica.draw(4184L, 0.75, (id, pos) -> {}, null, lookup.pose(STAGE_ID, replica.flowTick())) == 1,
                "draw 4184 failed");
        h.assertTrue(replica.shownTick() == 4184L && replica.flowTick() == 4184L, "Tick mismatch at 4184");

        // Receive tick 4185: flowTick() must immediately be 4185 while shownTick() stays 4184 until next draw().
        var p4185 = new FlowPacket(STAGE_ID, 2L, 4185L, 1L, 1L, center, radius, List.of(), List.of(), List.of());
        h.assertTrue(replica.accept(p4185, 4185L, lookup), "accept 4185 failed");
        h.assertTrue(replica.flowTick() == 4185L && replica.shownTick() == 4184L,
                "flowTick() and shownTick() were not properly separated after accept(4185)");
        int capsAfterAccept = replica.wake().lastCapsuleCount();

        var pos1 = new AtomicReference<Vec3>();
        var pos2 = new AtomicReference<Vec3>();
        h.assertTrue(replica.draw(4185L, 0.75, (id, pos) -> pos1.set(pos), null, lookup.pose(STAGE_ID, replica.flowTick())) == 1,
                "first draw 4185 failed");
        int capsAfterDraw1 = replica.wake().lastCapsuleCount();
        h.assertTrue(replica.draw(4185L, 0.75, (id, pos) -> pos2.set(pos), null, lookup.pose(STAGE_ID, replica.flowTick())) == 1,
                "second draw 4185 failed");
        int capsAfterDraw2 = replica.wake().lastCapsuleCount();

        h.assertTrue(capsAfterAccept == capsAfterDraw1 && capsAfterDraw1 == capsAfterDraw2,
                "Wake capsule count oscillated across draws: " + capsAfterAccept + " -> " + capsAfterDraw1 + " -> " + capsAfterDraw2);
        h.assertTrue(pos1.get().distanceTo(pos2.get()) == 0.0,
                "Repeated partial=0.75 draws diverged: " + pos1.get().distanceTo(pos2.get()));
        h.succeed();
    }

    /** 15. Red-team Rev2 #3 [P2-Medium]: PHASE_LINED_DEFLECT -> PHASE_ORBIT snap sends samplePartial=1.0F and hits server. */
    @GameTest(batch = "r42SyncReplay", template = "joint", timeoutTicks = 400)
    public static void deflectToOrbitTransitionPickMatchesServerRewind(GameTestHelper h) {
        var world = h.getLevel();
        var anchorPos = h.absolutePos(new BlockPos(10, 24, 10));
        var center = Vec3.atCenterOf(anchorPos);
        var stageId = new UUID(0x5234_A200L, world.getGameTime());
        var forced = new ArrayList<ChunkPos>();
        int cx = anchorPos.getX() >> 4, cz = anchorPos.getZ() >> 4;
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                var cp = new ChunkPos(cx + dx, cz + dz);
                if (!world.getForcedChunks().contains(cp.toLong())) {
                    world.setChunkForced(cp.x, cp.z, true);
                    forced.add(cp);
                }
            }
        }
        Runnable cleanup = () -> { for (var cp : forced) world.setChunkForced(cp.x, cp.z, false); };

        var supply = new StageSupply(stageId);
        double radius = 12.0;
        var playerRef = new AtomicReference<ServerPlayer>();
        var targetReadyClock = new long[]{-1L};

        h.succeedWhen(() -> {
            h.assertTrue(world.isPositionEntityTicking(anchorPos), "Waiting for chunk entity-ticking readiness");
            if (targetReadyClock[0] < 0L) {
                var player = opPlayer(world, "r42_op_43");
                playerRef.set(player);
                var cutter = new TendrilCut(stageId, (w, id) -> player);
                var srcPos = anchorPos.offset(0, -12, 0);
                var pVec = Vec3.atCenterOf(srcPos);
                for (int k = 1; k <= 4; k++) world.setBlockAndUpdate(srcPos.north(k), Blocks.AIR.defaultBlockState());
                PlayerFixture.look(player, pVec.add(0, 0, -4), pVec);
                world.setBlockAndUpdate(srcPos, Blocks.STONE.defaultBlockState());
                cutter.start(player, 3, srcPos, srcPos);
                var paid = cutter.tick(world, 3, List.of(new TendrilCut.Sweep(pVec.add(0, 0, -3), pVec)));
                cutter.stop();
                h.assertTrue(paid.size() == 1, "TendrilCut debit failed");
                h.assertTrue(supply.receive(world, paid.getFirst(), center, radius), "Seed receive failed");
                var u = supply.units().getFirst();
                targetReadyClock[0] = u.born() + (long) Math.ceil(FlowPath.ingress(u, center, radius)) + 5L;
            }
            supply.tick(world, center, radius);
            h.assertTrue(supply.time() >= targetReadyClock[0], "Advancing StageSupply past ingress for deflect transition");
            try {
                var player = playerRef.get();
                long clock = supply.time();
                var orbitUnit = supply.units().getFirst();

                // Tick clock-1: unit was in PHASE_LINED_DEFLECT; Tick clock: retired to PHASE_ORBIT with old born.
                var deflectUnit = new FlowPath.Unit(orbitUnit.id(), orbitUnit.born(), orbitUnit.source(),
                        orbitUnit.origin(), orbitUnit.peel(),
                        FlowPath.packVisual(FlowPath.PHASE_LINED_DEFLECT, FlowPath.PALETTE_STONE, 0), null);
                var replica = new FlowReplica();
                var pPrev = new FlowPacket(stageId, 1L, clock - 1L, -1L, 1L, center, radius, List.of(deflectUnit), List.of(), List.of());
                var pCurr = new FlowPacket(stageId, 2L, clock, 1L, 2L, center, radius, List.of(), List.of(), List.of(orbitUnit));
                h.assertTrue(replica.accept(pPrev, clock - 1L) && replica.accept(pCurr, clock), "Replica setup failed");
                var shownRef = new AtomicReference<Vec3>();
                h.assertTrue(replica.draw(clock, 0.1, (id, pos) -> shownRef.set(pos)) == 1, "Replica draw failed");

                var shownPos = shownRef.get();
                var laggedCenter = supply.laggedCenter(FlowPath.lagTicks(orbitUnit.id()));
                var prevPos = FlowPath.position(orbitUnit, supply.laggedCenter(FlowPath.lagTicks(orbitUnit.id()) + 1),
                        supply.laggedRadius(1), clock - 1L);
                var intPos = FlowPath.position(orbitUnit, laggedCenter, radius, clock);
                var interpPos = prevPos.lerp(intPos, 0.1);
                h.assertTrue(shownPos.distanceTo(intPos) < 1e-6, "Client did not snap freshly rebuilt orbit track");
                var delta = shownPos.subtract(interpPos);
                h.assertTrue(delta.length() > 0.15, "Insufficient separation between snapped and interpolated positions");

                double ax = Math.abs(delta.x), ay = Math.abs(delta.y), az = Math.abs(delta.z);
                Vec3 domOffset;
                Vec3 rayAxis;
                if (ax >= ay && ax >= az) {
                    domOffset = new Vec3(delta.x >= 0.0 ? 0.45 : -0.45, 0.0, 0.0);
                    rayAxis = new Vec3(0.0, 1.0, 0.0);
                } else if (ay >= az) {
                    domOffset = new Vec3(0.0, delta.y >= 0.0 ? 0.45 : -0.45, 0.0);
                    rayAxis = new Vec3(1.0, 0.0, 0.0);
                } else {
                    domOffset = new Vec3(0.0, 0.0, delta.z >= 0.0 ? 0.45 : -0.45);
                    rayAxis = new Vec3(1.0, 0.0, 0.0);
                }
                var aimPoint = shownPos.add(domOffset);
                var eyePos = aimPoint.subtract(rayAxis.scale(3.0));
                var endPos = eyePos.add(rayAxis.scale(32.0));
                player.setPos(eyePos.x, eyePos.y - player.getEyeHeight(), eyePos.z);

                h.assertTrue(FlowPath.nearer(null, orbitUnit.id(), shownPos, eyePos, endPos) != null
                                && FlowPath.nearer(null, orbitUnit.id(), interpPos, eyePos, endPos) == null,
                        "Dominant-axis ray failed geometric separation pre-check");

                var pick = replica.hitSample(eyePos, endPos, clock);
                h.assertTrue(pick != null && orbitUnit.id().equals(pick.hit().id())
                                && pick.sampleTick() == clock && pick.samplePartial() == 1.0F,
                        "Snapped track hitSample must report samplePartial=1.0F");

                // Old bug: sending global partial=0.1F misses! Sending pick.samplePartial() (1.0F) hits!
                var wrongPartialPkt = new RingKnockdownPacket(stageId, 1L, orbitUnit.id(), clock, 0.1F, eyePos, rayAxis);
                h.assertTrue(RingKnockdown.tryMeleeKnockdown(supply, player, wrongPartialPkt,
                                StageSupply.DEFAULT_KNOCKDOWN_PROTECT_TICKS, (a, b) -> true, null) == null,
                        "Global partial=0.1F unexpectedly hit snapped deflect-to-orbit unit");

                var fixedPkt = new RingKnockdownPacket(stageId, 2L, orbitUnit.id(), pick.sampleTick(),
                        pick.samplePartial(), eyePos, rayAxis);
                var ok = RingKnockdown.tryMeleeKnockdown(supply, player, fixedPkt,
                        StageSupply.DEFAULT_KNOCKDOWN_PROTECT_TICKS, (a, b) -> true, null);
                h.assertTrue(ok != null && orbitUnit.id().equals(ok.id()),
                        "Per-track snapped samplePartial=1.0F failed on deflect-to-orbit transition");
                h.assertTrue(supply.credited() == 1 && supply.placed() == 1 && supply.units().isEmpty(),
                        "Conservation delta != 0");
            } finally {
                cleanup.run();
            }
        });
    }

    /** 16. Red-team Rev2 #4 [P2-Medium]: moving repair target interpolates TargetProjector at partial=0.1. */
    @GameTest(batch = "r42SyncReplay", template = "joint", timeoutTicks = 400)
    public static void movingRepairTargetPartialPickMatchesServerRewind(GameTestHelper h) {
        var world = h.getLevel();
        var anchorPos = h.absolutePos(new BlockPos(12, 24, 12));
        var center = Vec3.atCenterOf(anchorPos);
        var targetPos = anchorPos.offset(2, 0, 0);
        var stageId = new UUID(0x5234_A300L, world.getGameTime());
        var forced = new ArrayList<ChunkPos>();
        int cx = anchorPos.getX() >> 4, cz = anchorPos.getZ() >> 4;
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                var cp = new ChunkPos(cx + dx, cz + dz);
                if (!world.getForcedChunks().contains(cp.toLong())) {
                    world.setChunkForced(cp.x, cp.z, true);
                    forced.add(cp);
                }
            }
        }
        Runnable cleanup = () -> { for (var cp : forced) world.setChunkForced(cp.x, cp.z, false); };

        var supply = new StageSupply(stageId);
        double radius = 12.0;
        var playerRef = new AtomicReference<ServerPlayer>();
        var unitIdRef = new AtomicReference<UUID>();
        var launchTickRef = new long[]{-1L};
        int duration = 20;

        h.succeedWhen(() -> {
            h.assertTrue(world.isPositionEntityTicking(anchorPos), "Waiting for chunk entity-ticking readiness");
            if (launchTickRef[0] < 0L) {
                var player = opPlayer(world, "r42_op_44");
                playerRef.set(player);
                var cutter = new TendrilCut(stageId, (w, id) -> player);
                var srcPos = anchorPos.offset(0, -12, 0);
                var pVec = Vec3.atCenterOf(srcPos);
                for (int k = 1; k <= 4; k++) world.setBlockAndUpdate(srcPos.north(k), Blocks.AIR.defaultBlockState());
                PlayerFixture.look(player, pVec.add(0, 0, -4), pVec);
                world.setBlockAndUpdate(srcPos, Blocks.STONE.defaultBlockState());
                cutter.start(player, 3, srcPos, srcPos);
                var paid = cutter.tick(world, 3, List.of(new TendrilCut.Sweep(pVec.add(0, 0, -3), pVec)));
                cutter.stop();
                h.assertTrue(paid.size() == 1, "TendrilCut debit failed");
                h.assertTrue(supply.receive(world, paid.getFirst(), center, radius), "Seed receive failed");
                var f = supply.flightsMap().values().iterator().next();
                unitIdRef.set(f.unit().id());
                long launch = supply.time() + 1L;
                launchTickRef[0] = launch;
                var tgt = new FlowPath.Target(targetPos, launch, duration, Direction.NORTH, FlowPath.Target.MODE_REPAIR);
                short vis = FlowPath.packVisual(FlowPath.PHASE_REPAIR_DIRECT, FlowPath.visualPalette(f.unit().visual()), 0);
                var targeted = new FlowPath.Unit(f.unit().id(), f.unit().born(), f.unit().source(),
                        f.unit().origin(), f.unit().peel(), vis, tgt);
                supply.flightsMap().put(f.unit().id(),
                        new StageSupply.Flight(targeted, f.source(), f.cargo(), f.shredStart(), f.debris(), f.fromReserve()));
                supply.invalidateMotion();
            }
            // Translate target +1.0 block/tick along +X so laggedProjector(0) and laggedProjector(1) differ by 1.0 block.
            supply.tick(world, center, radius);
            long clock = supply.time();
            double shiftCurr = clock - launchTickRef[0];
            FlowPath.TargetProjector stepProj = (pos, face) -> new FlowPath.ProjectedTarget(
                    Vec3.atCenterOf(pos).add(shiftCurr, 0.0, 0.0), Vec3.atLowerCornerOf(face.getNormal()));
            supply.setTargetProjector(stepProj);
            h.assertTrue(clock >= launchTickRef[0] + duration - 2L, "Advancing toward repair arrival");
            try {
                var player = playerRef.get();
                var unit = supply.flightsMap().get(unitIdRef.get()).unit();
                double partial = 0.1;
                double shiftPrev = (clock - 1L) - launchTickRef[0];
                FlowPath.TargetProjector clientProj = (pos, face) -> new FlowPath.ProjectedTarget(
                        Vec3.atCenterOf(pos).add(shiftPrev + (shiftCurr - shiftPrev) * partial, 0.0, 0.0),
                        Vec3.atLowerCornerOf(face.getNormal()));

                var replica = new FlowReplica();
                var pPrev = new FlowPacket(stageId, 1L, clock - 1L, -1L, 1L, center, radius, List.of(unit), List.of(), List.of());
                var pCurr = new FlowPacket(stageId, 2L, clock, 1L, 1L, center, radius, List.of(), List.of(), List.of());
                h.assertTrue(replica.accept(pPrev, clock - 1L) && replica.accept(pCurr, clock), "Replica setup failed");
                var shownRef = new AtomicReference<Vec3>();
                h.assertTrue(replica.draw(clock, partial, (id, pos) -> shownRef.set(pos), clientProj) == 1,
                        "Replica targeted draw failed");

                var shownPos = shownRef.get();
                var eyePos = shownPos.add(0.0, 0.0, -3.0);
                var rayDir = new Vec3(0.0, 0.0, 1.0);
                var endPos = eyePos.add(rayDir.scale(32.0));
                player.setPos(eyePos.x, eyePos.y - player.getEyeHeight(), eyePos.z);

                var pick = replica.hitSample(eyePos, endPos, clock);
                h.assertTrue(pick != null && unit.id().equals(pick.hit().id())
                                && pick.sampleTick() == clock && Math.abs(pick.samplePartial() - 0.1F) < 1e-6F,
                        "Client replica.hitSample missed moving repair target");

                // Integer-tick packet (samplePartial=1.0F) must miss the moved target center ray.
                var intOnlyPkt = new RingKnockdownPacket(stageId, 1L, unit.id(), clock, 1.0F, eyePos, rayDir);
                h.assertTrue(RingKnockdown.tryMeleeKnockdown(supply, player, intOnlyPkt,
                                StageSupply.DEFAULT_KNOCKDOWN_PROTECT_TICKS, (a, b) -> true, null) == null,
                        "Integer-tick ray unexpectedly hit moving repair target");

                var interpPkt = new RingKnockdownPacket(stageId, 2L, unit.id(), pick.sampleTick(),
                        pick.samplePartial(), eyePos, rayDir);
                var ok = RingKnockdown.tryMeleeKnockdown(supply, player, interpPkt,
                        StageSupply.DEFAULT_KNOCKDOWN_PROTECT_TICKS, (a, b) -> true, null);
                h.assertTrue(ok != null && unit.id().equals(ok.id()),
                        "Server rewind with interpolated TargetProjector missed moving repair target at partial=0.1");
                h.assertTrue(supply.credited() == 1 && supply.placed() == 1 && supply.units().isEmpty(),
                        "Conservation delta != 0");
            } finally {
                cleanup.run();
            }
        });
    }
}
