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

    /** 7. High-latency melee knockdown (lag = 3, 5, 8 ticks) with active TentacleWake and Delta == 0. */
    @GameTest(batch = "r42SyncReplay", template = "joint", timeoutTicks = 400)
    public static void highLatencyMeleeKnockdownWithWake(GameTestHelper h) {
        var world = h.getLevel();
        var rig = StormAssets.load().join();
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
        var frame = rig.rest();
        double radius = 12.0;
        var playerRef = new AtomicReference<ServerPlayer>();
        var receipts = new ArrayList<UUID>(3);
        var ticksAdvanced = new AtomicInteger(0);

        // Explicit chunk-readiness poll + 16 real server ticks so CENTER_HISTORY (24) & TentacleWake populate.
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
            }
            supply.tick(world, center, radius);
            wake.record(supply.time(), frame, anchorPos, 60, center, radius, 0);
            h.assertTrue(ticksAdvanced.incrementAndGet() >= 16, "Advancing StageSupply ticks for rewind history");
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
                    var unitPos = FlowPath.position(targetUnit,
                            supply.laggedCenter(FlowPath.lagTicks(targetId) + lag),
                            supply.laggedRadius(lag), sampleTick, supply.laggedProjector(lag), wake);
                    var eyePos = unitPos.add(0.0, 0.0, -3.0);
                    player.setPos(eyePos.x, eyePos.y - player.getEyeHeight(), eyePos.z);
                    var dir = unitPos.subtract(eyePos).normalize();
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

    /** 8. Anti-replay & immune-at-current-clock rejections: 100% rejected, zero cooldown burn, Delta == 0. */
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

        h.succeedWhen(() -> {
            h.assertTrue(world.isPositionEntityTicking(anchorPos), "Waiting for chunk entity-ticking readiness");
            try {
                var supply = new StageSupply(stageId);
                double radius = 12.0;
                var player = opPlayer(world, "r42_op_41");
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
                for (int step = 0; step < 12; step++) supply.tick(world, center, radius);

                long clock = supply.time();
                var unit = supply.units().getFirst();
                var unitPos = FlowPath.position(unit, supply.laggedCenter(FlowPath.lagTicks(unit.id())), radius, clock);
                var eyePos = unitPos.add(0.0, 0.0, -3.0);
                var dir = unitPos.subtract(eyePos).normalize();
                player.setPos(eyePos.x, eyePos.y - player.getEyeHeight(), eyePos.z);

                // All invalid packets must be rejected cleanly with zero mutation
                List<RingKnockdownPacket> badPackets = List.of(
                        new RingKnockdownPacket(stageId, 1L, unit.id(), -1L, eyePos, dir), // negative sampleTick
                        new RingKnockdownPacket(stageId, 2L, unit.id(), clock + 1L, eyePos, dir), // future sampleTick
                        new RingKnockdownPacket(stageId, 3L, unit.id(), clock - 9L, eyePos, dir), // stale lag=9 > 8
                        new RingKnockdownPacket(stageId, 4L, unit.id(), clock, eyePos.add(2.6, 0, 0), dir), // spoofed eye > 2.5
                        new RingKnockdownPacket(stageId, 5L, unit.id(), clock, Double.NaN, eyePos.y, eyePos.z, dir.x, dir.y, dir.z),
                        new RingKnockdownPacket(stageId, 6L, unit.id(), clock, eyePos, dir.scale(2.0)), // non-unit dir
                        new RingKnockdownPacket(stageId, 7L, unit.id(), clock, eyePos, Vec3.ZERO) // zero dir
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
                var validPkt = new RingKnockdownPacket(stageId, 8L, unit.id(), clock, eyePos, dir);
                h.assertTrue(RingKnockdown.tryMeleeKnockdown(supply, player, validPkt,
                                StageSupply.DEFAULT_KNOCKDOWN_PROTECT_TICKS, (a, b) -> true, null) == null,
                        "Immune unit at current clock was not rejected");
                // Restore normal unit and confirm a legitimate hit succeeds immediately (zero cooldown burn)
                supply.flightsMap().put(unit.id(), shredFlight);
                var ok = RingKnockdown.tryMeleeKnockdown(supply, player, validPkt,
                        StageSupply.DEFAULT_KNOCKDOWN_PROTECT_TICKS, (a, b) -> true, null);
                h.assertTrue(ok != null && unit.id().equals(ok.id()),
                        "Legitimate hit after rejections failed");
                h.assertTrue(supply.credited() == 1 && supply.placed() == 1 && supply.units().isEmpty(),
                        "Conservation delta != 0");
            } finally {
                cleanup.run();
            }
        });
    }
}
