package io.github.resetsai.witherstorm.flex;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;

/** R2-A GameTests: FlowBroadcast two-packet delta replace, fallback thresholds, RingCapacity scaling, and shred headroom. */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class RingCapacityBroadcastTests {
    private static final UUID STAGE_ID = UUID.fromString("9f4b8c1e-3a72-4c19-8e25-1b6d90a4c210");
    private static final Vec3 CENTER = new Vec3(96.25, 132.75, -160.5);
    private static final long NOW = 80_000L;
    private static final double R = FlowPath.DEFAULT_RADIUS;

    private static FlowPath.Unit unit(int i, int phase) {
        double angle = 0.271 * i;
        var source = new Vec3(Math.floor(CENTER.x + 50 * Math.cos(angle)) + 0.5, 78.5 + (i % 13),
                Math.floor(CENTER.z + 50 * Math.sin(angle)) + 0.5);
        short visual = FlowPath.packVisual(phase, FlowPath.PALETTE_STONE, 0);
        return new FlowPath.Unit(new UUID(91237L * i + 7, 23119L * i + 11), NOW - 400 - (i % 200), source, CENTER, null, visual);
    }

    private static final class Wire implements AutoCloseable {
        final RegistryFriendlyByteBuf buf;
        final GameTestHelper h;
        int lastBytes;

        Wire(GameTestHelper h) {
            this.h = h;
            buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), h.getLevel().registryAccess(), ConnectionType.NEOFORGE);
        }

        @Override public void close() { buf.release(); }

        FlowPacket roundTrip(FlowPacket packet) {
            buf.clear();
            FlowPacket.CODEC.encode(buf, packet);
            lastBytes = buf.readableBytes();
            var decoded = FlowPacket.CODEC.decode(buf);
            h.assertTrue(decoded.equals(packet) && !buf.isReadable(), "FlowPacket wire round-trip mismatch");
            return decoded;
        }
    }

    @GameTest(batch = "r2aDelta", template = "joint")
    public static void deltaPhaseTransitionAvoidsFullSnapshotStorm(GameTestHelper h) {
        var world = h.getLevel();
        var viewer = PlayerFixture.make(world, "R2ADelta");
        viewer.setPos(CENTER);
        var audience = List.of(viewer);
        var sent = new ArrayList<FlowPacket>();
        var wireBytes = new ArrayList<Integer>();
        var replica = new FlowReplica();
        var units = new ArrayList<FlowPath.Unit>(512);
        for (int i = 0; i < 512; i++) units.add(unit(i, FlowPath.PHASE_ORBIT));

        try (var wire = new Wire(h)) {
            var feed = new FlowBroadcast((p, pkt) -> {
                sent.add(wire.roundTrip(pkt));
                wireBytes.add(wire.lastBytes);
            });
            feed.publish(world, STAGE_ID, CENTER, R, NOW, units, audience);
            h.assertTrue(sent.size() == 1 && sent.getFirst().base() < 0 && sent.getFirst().added().size() == 512,
                    "Expected initial full snapshot of 512 units");
            int fullBytes = wireBytes.getFirst();
            h.assertTrue(replica.accept(sent.getFirst(), NOW), "Replica rejected initial full snapshot");
            var shownBefore = new HashMap<UUID, Vec3>();
            h.assertTrue(replica.draw(NOW, 1.0, shownBefore::put) == 512, "Initial draw count mismatch");
            sent.clear();
            wireBytes.clear();

            // Mutate 4 units to OVERCAP_SHRED, remove index 10, add index 512, and shift center slightly.
            var nextUnits = new ArrayList<FlowPath.Unit>(units);
            for (int i = 0; i < 4; i++) nextUnits.set(i, unit(i, FlowPath.PHASE_OVERCAP_SHRED));
            UUID removedId = nextUnits.remove(10).id();
            var addedUnit = unit(512, FlowPath.PHASE_ORBIT);
            nextUnits.add(addedUnit);
            var movedCenter = CENTER.add(0.12, 0.0, -0.08);

            feed.publish(world, STAGE_ID, movedCenter, R, NOW + 1, nextUnits, audience);
            h.assertTrue(sent.size() == 2, "Expected two-packet same-tick delta replace, got " + sent.size());
            var drop = sent.get(0);
            var upsert = sent.get(1);
            h.assertTrue(drop.base() >= 0 && drop.added().isEmpty() && drop.removed().size() == 5
                    && upsert.base() == drop.revision() && upsert.removed().isEmpty() && upsert.added().size() == 5
                    && drop.tick() == NOW + 1 && upsert.tick() == NOW + 1 && upsert.serial() > drop.serial(),
                    "Invalid two-packet delta structure");
            int deltaBytes = wireBytes.get(0) + wireBytes.get(1);
            h.assertTrue(deltaBytes * 10 < fullBytes,
                    "Delta bytes (" + deltaBytes + ") should be << 10% of full snapshot (" + fullBytes + ")");

            h.assertTrue(replica.accept(drop, NOW + 1) && replica.accept(upsert, NOW + 1),
                    "Replica failed to apply two-packet same-tick delta");
            var shownMid = new HashMap<UUID, Vec3>();
            var phases = new HashMap<UUID, Integer>();
            int drawn = replica.draw(NOW + 1, 0.5, new FlowReplica.Sink() {
                @Override public void cube(UUID id, Vec3 pos) { shownMid.put(id, pos); }
                @Override public void cube(FlowPath.Unit u, Vec3 pos, double tick, double radius, Vec3 rc) {
                    shownMid.put(u.id(), pos);
                    phases.put(u.id(), FlowPath.visualPhase(u.visual()));
                }
            });
            h.assertTrue(drawn == 512 && !shownMid.containsKey(removedId) && shownMid.containsKey(addedUnit.id()),
                    "Post-delta roster mismatch");
            for (int i = 0; i < 4; i++) {
                h.assertTrue(phases.get(unit(i, FlowPath.PHASE_OVERCAP_SHRED).id()) == FlowPath.PHASE_OVERCAP_SHRED,
                        "Modified unit phase not updated");
            }
            // Verify OVERCAP_SHRED units are excluded from ray picking while unchanged ORBIT remains pickable.
            for (int i = 0; i < 4; i++) {
                var shredPos = shownMid.get(unit(i, FlowPath.PHASE_OVERCAP_SHRED).id());
                var hit = replica.hit(shredPos.add(0, 0, -2), shredPos.add(0, 0, 2), NOW + 1);
                h.assertTrue(hit == null || !hit.id().equals(unit(i, FlowPath.PHASE_OVERCAP_SHRED).id()),
                        "OVERCAP_SHRED unit remained pickable after delta replace");
            }
            // Verify unchanged unit preserves prior-to-latest interpolation across same-tick two-packet replace.
            // With historyCount == 2 and lag >= 2, laggedCenter(lag) resolves to CENTER for both endpoints.
            var unchanged = unit(100, FlowPath.PHASE_ORBIT);
            var expectedStart = FlowPath.position(unchanged, CENTER, R, NOW);
            var expectedEnd = FlowPath.position(unchanged, CENTER, R, NOW + 1);
            var expectedMid = expectedStart.lerp(expectedEnd, 0.5);
            var unchangedPos = shownMid.get(unchanged.id());
            h.assertTrue(unchangedPos.distanceTo(expectedMid) < 1e-6,
                    "Unchanged unit lost interpolation across same-tick delta replace");
            var orbitHit = replica.hit(unchangedPos.add(0, 0, -2), unchangedPos.add(0, 0, 2), NOW + 1);
            h.assertTrue(orbitHit != null && orbitHit.id().equals(unchanged.id()),
                    "Unchanged ORBIT unit not pickable after delta replace");
            LogUtils.getLogger().info("R2A_DELTA_OK fullBytes={} deltaBytes={} packets=2 interp=preserved",
                    fullBytes, deltaBytes);
        }
        h.succeed();
    }

    @GameTest(batch = "r2aFallback", template = "joint")
    public static void deltaReplaceThresholdFallsBackToFullSnapshot(GameTestHelper h) {
        var world = h.getLevel();
        var viewer = PlayerFixture.make(world, "R2AFallback");
        viewer.setPos(CENTER);
        var audience = List.of(viewer);
        var sent = new ArrayList<FlowPacket>();
        var replica = new FlowReplica();

        try (var wire = new Wire(h)) {
            var feed = new FlowBroadcast((p, pkt) -> sent.add(wire.roundTrip(pkt)));
            // Case A: Exceed DELTA_REPLACE_THRESHOLD (257 modified out of 600).
            var large = new ArrayList<FlowPath.Unit>(600);
            for (int i = 0; i < 600; i++) large.add(unit(i, FlowPath.PHASE_ORBIT));
            feed.publish(world, STAGE_ID, CENTER, R, NOW, large, audience);
            h.assertTrue(replica.accept(sent.removeFirst(), NOW), "Replica rejected initial 600 snapshot");

            var mutatedLarge = new ArrayList<FlowPath.Unit>(large);
            for (int i = 0; i <= FlowBroadcast.DELTA_REPLACE_THRESHOLD; i++) {
                mutatedLarge.set(i, unit(i, FlowPath.PHASE_OVERCAP_SHRED));
            }
            feed.publish(world, STAGE_ID, CENTER, R, NOW + 1, mutatedLarge, audience);
            h.assertTrue(sent.size() == 1 && sent.getFirst().base() < 0 && sent.getFirst().added().size() == 600,
                    "Expected full snapshot fallback when modified > DELTA_REPLACE_THRESHOLD");
            h.assertTrue(replica.accept(sent.removeFirst(), NOW + 1), "Replica rejected threshold fallback snapshot");

            // Case B: Small roster where 2 * modified >= roster.size() (5 modified out of 10).
            feed.reset();
            h.assertTrue(sent.size() == 1 && sent.getFirst().center() == null
                    && replica.accept(sent.removeFirst(), NOW + 1) && !replica.visible(NOW + 1),
                    "Reset hide packet not delivered or rejected");
            var small = new ArrayList<FlowPath.Unit>(10);
            for (int i = 0; i < 10; i++) small.add(unit(i, FlowPath.PHASE_ORBIT));
            feed.publish(world, STAGE_ID, CENTER, R, NOW + 2, small, audience);
            h.assertTrue(replica.accept(sent.removeFirst(), NOW + 2), "Replica rejected initial 10 snapshot");

            var mutatedSmall = new ArrayList<FlowPath.Unit>(small);
            for (int i = 0; i < 5; i++) mutatedSmall.set(i, unit(i, FlowPath.PHASE_OVERCAP_SHRED));
            feed.publish(world, STAGE_ID, CENTER, R, NOW + 3, mutatedSmall, audience);
            h.assertTrue(sent.size() == 1 && sent.getFirst().base() < 0 && sent.getFirst().added().size() == 10,
                    "Expected full snapshot fallback when 2*modified >= roster.size()");
            h.assertTrue(replica.accept(sent.removeFirst(), NOW + 3), "Replica rejected ratio fallback snapshot");
            LogUtils.getLogger().info("R2A_FALLBACK_OK threshold={} smallRatio=ok",
                    FlowBroadcast.DELTA_REPLACE_THRESHOLD);
        }
        h.succeed();
    }

    @GameTest(batch = "r2aCapacity", template = "joint")
    public static void dynamicRingCapacityScalingHeadroomAndIdempotentSync(GameTestHelper h) {
        h.assertTrue(RingCapacity.SHRED_HEADROOM == 128
                && RingCapacity.MAX_CAPACITY == FlowPacket.LIMIT - RingCapacity.SHRED_HEADROOM
                && RingCapacity.MAX_CAPACITY == 8064, "Shred headroom constants mismatch");
        h.assertTrue(RingCapacity.target(0, 50.0) == RingCapacity.MIN_CAPACITY
                && RingCapacity.target(-1, 50.0) == RingCapacity.MIN_CAPACITY
                && RingCapacity.target(1, Double.NaN) == RingCapacity.MIN_CAPACITY
                && RingCapacity.target(1, 5000.0) == RingCapacity.MIN_CAPACITY, "Invalid input clamp failed");

        int[] divisors = {128, 60, 16, 4, 1};
        int prev = 0;
        for (int d : divisors) {
            int cap = RingCapacity.target(d, 3000.0 / d);
            h.assertTrue(cap >= RingCapacity.MIN_CAPACITY && cap <= RingCapacity.MAX_CAPACITY && cap > prev,
                    "Non-monotonic or out-of-bounds target for divisor " + d + ": " + cap);
            prev = cap;
        }
        h.assertTrue(prev == RingCapacity.MAX_CAPACITY, "Full-scale divisor=1 did not reach MAX_CAPACITY");

        var world = h.getLevel();
        var stage = UUID.randomUUID();
        var supply = new StageSupply(stage);
        supply.load(world);
        h.assertTrue(RingCapacity.sync(supply, 60, 50.0), "First sync should apply target");
        int cap60 = supply.ringCapacity();
        h.assertTrue(cap60 == RingCapacity.target(60, 50.0), "Synced cap60 mismatch");
        h.assertTrue(!RingCapacity.sync(supply, 60, 50.0), "Identical sync should be no-op");

        var reopened = new StageSupply(stage);
        reopened.load(world);
        h.assertTrue(reopened.ringCapacity() == cap60, "Synced ringCapacity did not persist");
        h.assertTrue(RingCapacity.sync(reopened, 1, 3000.0) && reopened.ringCapacity() == RingCapacity.MAX_CAPACITY,
                "Scale-up sync failed");
        h.assertTrue(RingCapacity.sync(reopened, 128, 3000.0 / 128.0)
                && reopened.ringCapacity() == RingCapacity.target(128, 3000.0 / 128.0), "Scale-down sync failed");
        LogUtils.getLogger().info("R2A_CAPACITY_OK cap128={} cap60={} cap1={} headroom={}",
                RingCapacity.target(128, 3000.0 / 128.0), cap60, RingCapacity.MAX_CAPACITY, RingCapacity.SHRED_HEADROOM);
        h.succeed();
    }

    @GameTest(batch = "r2aHeadroom", template = "joint", timeoutTicks = 400)
    public static void headroomAcceptsWhileShreddingAndConservesAcrossReload(GameTestHelper h) {
        var world = h.getLevel();
        var stage = UUID.randomUUID();
        var cookie = CommonListenerCookie.createInitial(new GameProfile(UUID.randomUUID(), "R2AHeadroom"), false);
        var player = new ServerPlayer(world.getServer(), world, cookie.gameProfile(), cookie.clientInformation()) {
            @Override protected int getPermissionLevel() { return 2; }
        };
        new ServerGamePacketListenerImpl(world.getServer(), new Connection(PacketFlow.SERVERBOUND), player, cookie) {
            @Override public void send(Packet<?> packet) {}
            @Override public void send(Packet<?> packet, PacketSendListener listener) {}
        };
        player.setGameMode(GameType.CREATIVE);
        var site = h.absolutePos(new BlockPos(2, 12, 2));
        int cx = site.getX() >> 4, cz = site.getZ() >> 4;
        int cxEnd = site.east(5).getX() >> 4;
        int czNorth = site.north(4).getZ() >> 4;
        boolean forcedBase = world.setChunkForced(cx, cz, true);
        boolean forcedEast = cxEnd != cx && world.setChunkForced(cxEnd, cz, true);
        boolean forcedNorth = czNorth != cz && world.setChunkForced(cx, czNorth, true);
        boolean forcedEastNorth = czNorth != cz && cxEnd != cx && world.setChunkForced(cxEnd, czNorth, true);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) world.getChunk(cx + dx, cz + dz);
        }
        var center = Vec3.atCenterOf(site).add(24, 6, 0);
        var state = new Object() {
            StageSupply owner;
            UUID debrisId;
            int ticks, elapsed;
            boolean started, done, cleaned;
        };
        Runnable cleanup = () -> {
            if (state.cleaned) return;
            state.cleaned = true;
            for (int i = 0; i < 6; i++) world.removeBlock(site.east(i), false);
            if (forcedBase) world.setChunkForced(cx, cz, false);
            if (forcedEast) world.setChunkForced(cxEnd, cz, false);
            if (forcedNorth) world.setChunkForced(cx, czNorth, false);
            if (forcedEastNorth) world.setChunkForced(cxEnd, czNorth, false);
        };

        h.onEachTick(() -> {
            if (state.done) return;
            state.elapsed++;
            try {
                if (state.elapsed >= 398) {
                    state.done = true;
                    cleanup.run();
                    return;
                }
                if (!state.started) {
                for (int i = 0; i < 6; i++) {
                    if (!TendrilTrace.loaded(world, site.east(i))
                            || !TendrilTrace.loaded(world, site.east(i).north(3))
                            || !TendrilTrace.loaded(world, site.east(i).north(4))) return;
                }
                state.started = true;
                state.owner = new StageSupply(stage);
                state.owner.load(world);
                state.owner.setRingCapacity(3);

                BlockState[] blocks = {
                        Blocks.GRASS_BLOCK.defaultBlockState(),
                        Blocks.STONE.defaultBlockState(),
                        Blocks.DIRT.defaultBlockState(),
                        Blocks.DEEPSLATE.defaultBlockState(),
                        Blocks.STONE.defaultBlockState(),
                        Blocks.DIRT.defaultBlockState()
                };
                for (int i = 0; i < 6; i++) {
                    var pos = site.east(i);
                    var p = Vec3.atCenterOf(pos);
                    PlayerFixture.look(player, p.add(0, 0, -4), p);
                    for (int dz = 1; dz <= 4; dz++) world.removeBlock(pos.north(dz), false);
                    world.setBlockAndUpdate(pos, blocks[i]);
                    var cut = new TendrilCut(stage, (w, id) -> player);
                    cut.start(player, 3, pos, pos);
                    var paid = cut.tick(world, 3, List.of(new TendrilCut.Sweep(p.add(0, 0, -3), p)));
                    cut.stop();
                    h.assertTrue(paid.size() == 1 && world.isEmptyBlock(pos), "Cut failed at index " + i);
                    var receipt = paid.getFirst();
                    h.assertTrue(state.owner.receive(world, receipt, center, 50.0),
                            "Receive blocked while shredding at index " + i);
                    if (i == 1) {
                        state.debrisId = receipt.id();
                        h.assertTrue(state.owner.transitionPhase(state.debrisId, FlowPath.PHASE_DEBRIS_EJECT),
                                "Failed to tag debris unit");
                    }
                }
                // All 6 accepted: 3 active non-shredding + 3 proactively evicted into OVERCAP_SHRED headroom.
                long shredCount = state.owner.units().stream()
                        .filter(u -> FlowPath.visualPhase(u.visual()) == FlowPath.PHASE_OVERCAP_SHRED).count();
                var debrisUnit = state.owner.units().stream()
                        .filter(u -> u.id().equals(state.debrisId)).findFirst().orElseThrow();
                h.assertTrue(state.owner.units().size() == 6 && state.owner.activeNonShredCount() == 3
                        && shredCount == 3
                        && FlowPath.visualPhase(debrisUnit.visual()) == FlowPath.PHASE_DEBRIS_EJECT,
                        "Proactive shred headroom state mismatch: total=" + state.owner.units().size()
                                + " active=" + state.owner.activeNonShredCount() + " shred=" + shredCount);
                return;
            }
            state.owner.tick(world, center, 50.0);
            state.ticks++;
            if (state.ticks < 1 + StageSupply.OVERCAP_SHRED_TICKS) return;
            var reopened = new StageSupply(stage);
            reopened.load(world);
            h.assertTrue(reopened.ringCapacity() == 3 && reopened.credited() == 6
                    && reopened.units().size() == 3 && reopened.activeNonShredCount() == 3
                    && reopened.stored() == 3 && reopened.storedNatural() == 3 && reopened.storedDebris() == 0,
                    "Post-shred reload conservation mismatch: " + reopened.status());
                cleanup.run();
                state.done = true;
                LogUtils.getLogger().info("R2A_HEADROOM_OK cap=3 received=6 shred=3 storedNatural=3 delta=0");
                h.succeed();
            } catch (Throwable ex) {
                state.done = true;
                cleanup.run();
                throw ex;
            }
        });
    }

    private static ServerPlayer makeOp(net.minecraft.server.level.ServerLevel world, String name) {
        var cookie = CommonListenerCookie.createInitial(new GameProfile(UUID.randomUUID(), name), false);
        var player = new ServerPlayer(world.getServer(), world, cookie.gameProfile(), cookie.clientInformation()) {
            @Override protected int getPermissionLevel() { return 2; }
        };
        new ServerGamePacketListenerImpl(world.getServer(), new Connection(PacketFlow.SERVERBOUND), player, cookie) {
            @Override public void send(Packet<?> packet) {}
            @Override public void send(Packet<?> packet, PacketSendListener listener) {}
        };
        player.setGameMode(GameType.CREATIVE);
        return player;
    }

    /** Build and commit a save matching StageSupply.save() / Flight.save() byte-for-byte. */
    private static List<UUID> seedFlights(net.minecraft.server.level.ServerLevel world, UUID stage, BlockPos source,
            Vec3 origin, int ringCap, long clock, int count, int shredPrefix) {
        var file = new StageSupplyFile(world, stage);
        var ids = new StageSupplyIds(stage);
        var initTag = new CompoundTag();
        initTag.putInt("Format", 1);
        initTag.putUUID("Stage", stage);
        initTag.putLong("Clock", 0L);
        initTag.putLong("Placed", 0L);
        initTag.put("Spent", ids.save());
        initTag.put("Reserve", new StormReserve().save());
        initTag.put("Carried", new ListTag());
        initTag.put("Flying", new ListTag());
        file.commit(initTag);
        var rows = new ListTag();
        var created = new ArrayList<UUID>(count);
        var cargoTag = BlockCargo.legacy(Blocks.STONE).save();
        for (int i = 0; i < count; i++) {
            var id = UUID.randomUUID();
            created.add(id);
            ids.add(file, id);
            boolean isShred = i < shredPrefix;
            short visual = FlowPath.packVisual(
                    isShred ? FlowPath.PHASE_OVERCAP_SHRED : FlowPath.PHASE_ORBIT,
                    FlowPath.PALETTE_STONE, 0);
            var row = new CompoundTag();
            row.putUUID("Id", id);
            row.putLong("Born", 0L);
            row.putLong("Source", source.asLong());
            row.putDouble("X", origin.x);
            row.putDouble("Y", origin.y);
            row.putDouble("Z", origin.z);
            row.put("Cargo", cargoTag.copy());
            if (visual != 0) row.putShort("Visual", visual);
            if (isShred) row.putLong("ShredStart", Math.max(0L, clock - 5L));
            rows.add(row);
        }
        var tag = new CompoundTag();
        tag.putInt("Format", 1);
        tag.putUUID("Stage", stage);
        tag.putLong("Clock", clock);
        tag.putLong("Placed", 0L);
        if (ringCap > 0) tag.putInt("RingCap", ringCap);
        tag.put("Spent", ids.save());
        tag.put("Reserve", new StormReserve().save());
        tag.put("Carried", new ListTag());
        tag.put("Flying", rows);
        file.commit(tag);
        return created;
    }

    private static void assertRejected(GameTestHelper h, Runnable action, String label) {
        boolean rejected = false;
        try {
            action.run();
        } catch (IllegalStateException | IllegalArgumentException expected) {
            rejected = true;
        }
        h.assertTrue(rejected, "Expected rejection for: " + label);
    }

    @GameTest(batch = "r2aZeroCapDebris", template = "joint", timeoutTicks = 750)
    public static void zeroCapacityDebrisRoutesToDebrisBucketAcrossReload(GameTestHelper h) {
        var world = h.getLevel();
        var stage = UUID.randomUUID();
        var player = makeOp(world, "R2AZeroCapDebris");
        var site = h.absolutePos(new BlockPos(2, 12, 2));
        int cx = site.getX() >> 4, cz = site.getZ() >> 4;
        int czNorth = site.north(4).getZ() >> 4;
        boolean forcedBase = world.setChunkForced(cx, cz, true);
        boolean forcedNorth = czNorth != cz && world.setChunkForced(cx, czNorth, true);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) world.getChunk(cx + dx, cz + dz);
        }
        var center = Vec3.atCenterOf(site).add(12, 0, 0);
        var state = new Object() {
            StageSupply owner;
            int enter;
            int ticks, elapsed;
            boolean started, done, cleaned;
        };
        Runnable cleanup = () -> {
            if (state.cleaned) return;
            state.cleaned = true;
            world.removeBlock(site, false);
            if (forcedBase) world.setChunkForced(cx, cz, false);
            if (forcedNorth) world.setChunkForced(cx, czNorth, false);
        };

        h.onEachTick(() -> {
            if (state.done) return;
            state.elapsed++;
            try {
                if (state.elapsed >= 748) {
                    state.done = true;
                    cleanup.run();
                    return;
                }
                if (!state.started) {
                if (!TendrilTrace.loaded(world, site) || !TendrilTrace.loaded(world, site.north(3))
                        || !TendrilTrace.loaded(world, site.north(4))) return;
                state.started = true;
                state.owner = new StageSupply(stage);
                state.owner.load(world);
                h.assertTrue(state.owner.ringCapacity() == 0, "Expected default ringCapacity == 0");

                var p = Vec3.atCenterOf(site);
                PlayerFixture.look(player, p.add(0, 0, -4), p);
                for (int dz = 1; dz <= 4; dz++) world.removeBlock(site.north(dz), false);
                world.setBlockAndUpdate(site, Blocks.STONE.defaultBlockState());
                var cut = new TendrilCut(stage, (w, id) -> player);
                cut.start(player, 3, site, site);
                var paid = cut.tick(world, 3, List.of(new TendrilCut.Sweep(p.add(0, 0, -3), p)));
                cut.stop();
                h.assertTrue(paid.size() == 1 && world.isEmptyBlock(site), "Cut failed for debris unit");
                var receipt = paid.getFirst();
                h.assertTrue(state.owner.receive(world, receipt, center, 12.0), "Failed to receive debris unit");
                h.assertTrue(state.owner.transitionPhase(receipt.id(), FlowPath.PHASE_DEBRIS_EJECT),
                        "Failed to tag PHASE_DEBRIS_EJECT");
                state.enter = FlowPath.ingress(state.owner.units().getFirst(), center, 12.0);
                return;
            }
            state.owner.tick(world, center, 12.0);
            state.ticks++;
            if (state.ticks < state.enter + StageSupply.CIRCULATE) return;
            var reopened = new StageSupply(stage);
            reopened.load(world);
                cleanup.run();
                state.done = true;
                h.assertTrue(reopened.ringCapacity() == 0 && reopened.credited() == 1
                        && reopened.units().isEmpty() && reopened.stored() == 1
                        && reopened.storedDebris() == 1 && reopened.storedNatural() == 0,
                        "Zero-cap DEBRIS_EJECT misrouted after reload: " + reopened.status());
                LogUtils.getLogger().info("R2A_ZERO_CAP_DEBRIS_OK enter={} circulate={} storedDebris=1 storedNatural=0 delta=0",
                        state.enter, StageSupply.CIRCULATE);
                h.succeed();
            } catch (Throwable ex) {
                state.done = true;
                cleanup.run();
                throw ex;
            }
        });
    }

    @GameTest(batch = "r2aBackPressure", template = "joint", timeoutTicks = 300)
    public static void fullLimitBackPressureDoesNotEvictSecondOrbitUnit(GameTestHelper h) {
        var world = h.getLevel();
        var stage = UUID.randomUUID();
        var player = makeOp(world, "R2ABackPressure");
        var site = h.absolutePos(new BlockPos(2, 12, 2));
        int cx = site.getX() >> 4, cz = site.getZ() >> 4;
        int czNorth = site.north(4).getZ() >> 4;
        boolean forcedBase = world.setChunkForced(cx, cz, true);
        boolean forcedNorth = czNorth != cz && world.setChunkForced(cx, czNorth, true);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) world.getChunk(cx + dx, cz + dz);
        }
        var center = Vec3.atCenterOf(site).add(24, 6, 0);
        var state = new Object() { boolean done, cleaned; int elapsed; };
        Runnable cleanup = () -> {
            if (state.cleaned) return;
            state.cleaned = true;
            world.removeBlock(site, false);
            if (forcedBase) world.setChunkForced(cx, cz, false);
            if (forcedNorth) world.setChunkForced(cx, czNorth, false);
        };

        h.onEachTick(() -> {
            if (state.done) return;
            state.elapsed++;
            if (state.elapsed >= 298) {
                state.done = true;
                cleanup.run();
                return;
            }
            if (!TendrilTrace.loaded(world, site) || !TendrilTrace.loaded(world, site.north(3))
                    || !TendrilTrace.loaded(world, site.north(4))) return;
            state.done = true;
            try {
                seedFlights(world, stage, site, center, RingCapacity.MAX_CAPACITY, 100L, FlowPacket.LIMIT, 1);
                var owner = new StageSupply(stage);
                owner.load(world);

                long shredBefore = owner.units().stream()
                        .filter(u -> FlowPath.visualPhase(u.visual()) == FlowPath.PHASE_OVERCAP_SHRED).count();
                long orbitBefore = owner.units().stream()
                        .filter(u -> FlowPath.visualPhase(u.visual()) == FlowPath.PHASE_ORBIT).count();
                h.assertTrue(owner.units().size() == FlowPacket.LIMIT && shredBefore == 1
                        && orbitBefore == FlowPacket.LIMIT - 1,
                        "Unexpected seeded roster: size=" + owner.units().size() + " shred=" + shredBefore);

                var p = Vec3.atCenterOf(site);
                PlayerFixture.look(player, p.add(0, 0, -4), p);
                for (int dz = 1; dz <= 4; dz++) world.removeBlock(site.north(dz), false);
                world.setBlockAndUpdate(site, Blocks.STONE.defaultBlockState());
                var cut = new TendrilCut(stage, (w, id) -> player);
                cut.start(player, 3, site, site);
                var paid = cut.tick(world, 3, List.of(new TendrilCut.Sweep(p.add(0, 0, -3), p)));
                cut.stop();
                h.assertTrue(paid.size() == 1 && world.isEmptyBlock(site), "Cut failed for back-pressure receipt");

                boolean accepted = owner.receive(world, paid.getFirst(), center, 50.0);
                h.assertTrue(!accepted, "receive() must reject when flights.size() >= FlowPacket.LIMIT");

                long shredAfter = owner.units().stream()
                        .filter(u -> FlowPath.visualPhase(u.visual()) == FlowPath.PHASE_OVERCAP_SHRED).count();
                long orbitAfter = owner.units().stream()
                        .filter(u -> FlowPath.visualPhase(u.visual()) == FlowPath.PHASE_ORBIT).count();
                h.assertTrue(owner.units().size() == FlowPacket.LIMIT && shredAfter == 1
                        && orbitAfter == FlowPacket.LIMIT - 1,
                        "Back-pressure evicted a second ORBIT unit: shredAfter=" + shredAfter + " orbitAfter=" + orbitAfter);

                new TendrilJournal(world, stage).ack(paid.getFirst().id());
                LogUtils.getLogger().info("R2A_BACK_PRESSURE_OK limit={} shred=1 orbit={} accepted=false",
                        FlowPacket.LIMIT, orbitAfter);
            } finally {
                cleanup.run();
            }
            h.succeed();
        });
    }

    @GameTest(batch = "r2aGuardsShrink", template = "joint", timeoutTicks = 400)
    public static void capacityAndPhaseGuardsAndLinearBatchShrink(GameTestHelper h) {
        var world = h.getLevel();
        var stage = UUID.randomUUID();
        var site = h.absolutePos(new BlockPos(2, 12, 2));
        int cx = site.getX() >> 4, cz = site.getZ() >> 4;
        world.setChunkForced(cx, cz, true);
        var center = Vec3.atCenterOf(site).add(24, 6, 0);

        var ids = seedFlights(world, stage, site, center, 20, 10L, 20, 0);
        var firstId = ids.getFirst();
        var owner = new StageSupply(stage);
        owner.load(world);

        // P2 #3 & #4: busy guards
        owner.setBusy(true);
        try {
            assertRejected(h, () -> owner.setRingCapacity(10), "setRingCapacity while busy");
            h.assertTrue(owner.ringCapacity() == 20, "setRingCapacity mutated state while busy");
            h.assertTrue(!owner.transitionPhase(firstId, FlowPath.PHASE_DEBRIS_EJECT),
                    "transitionPhase accepted while busy");
            var u0 = owner.units().stream().filter(u -> u.id().equals(firstId)).findFirst().orElseThrow();
            h.assertTrue(FlowPath.visualPhase(u0.visual()) == FlowPath.PHASE_ORBIT,
                    "transitionPhase mutated phase while busy");
        } finally {
            owner.setBusy(false);
        }

        // P2 #3 & #4: world.noSave guards
        boolean oldNoSave = world.noSave;
        world.noSave = true;
        try {
            assertRejected(h, () -> owner.setRingCapacity(10), "setRingCapacity while noSave");
            h.assertTrue(owner.ringCapacity() == 20, "setRingCapacity mutated state while noSave");
            h.assertTrue(!owner.transitionPhase(firstId, FlowPath.PHASE_DEBRIS_EJECT),
                    "transitionPhase accepted while noSave");
            var u0 = owner.units().stream().filter(u -> u.id().equals(firstId)).findFirst().orElseThrow();
            h.assertTrue(FlowPath.visualPhase(u0.visual()) == FlowPath.PHASE_ORBIT,
                    "transitionPhase mutated phase while noSave");
        } finally {
            world.noSave = oldNoSave;
        }

        // P2 #2: linear batch shrink 20 -> 1 in a single tick
        owner.setRingCapacity(1);
        var state = new Object() { int ticks; boolean done; };
        h.onEachTick(() -> {
            if (state.done) return;
            owner.tick(world, center, 50.0);
            state.ticks++;
            if (state.ticks == 1) {
                long shred = owner.units().stream()
                        .filter(u -> FlowPath.visualPhase(u.visual()) == FlowPath.PHASE_OVERCAP_SHRED).count();
                h.assertTrue(owner.units().size() == 20 && owner.activeNonShredCount() == 1 && shred == 19,
                        "Single-tick batch shrink did not evict all 19 excess units: active="
                                + owner.activeNonShredCount() + " shred=" + shred);
                return;
            }
            if (state.ticks < 1 + StageSupply.OVERCAP_SHRED_TICKS) return;
            var reopened = new StageSupply(stage);
            reopened.load(world);
            world.setChunkForced(cx, cz, false);
            state.done = true;
            h.assertTrue(reopened.ringCapacity() == 1 && reopened.credited() == 20
                    && reopened.units().size() == 1 && reopened.activeNonShredCount() == 1
                    && reopened.stored() == 19 && reopened.storedNatural() == 19 && reopened.storedDebris() == 0,
                    "Post-shrink reload conservation mismatch: " + reopened.status());
            LogUtils.getLogger().info("R2A_GUARDS_SHRINK_OK busy=rejected noSave=rejected shrink=20->1 evicted=19 delta=0");
            h.succeed();
        });
    }

    @GameTest(batch = "r2aDeltaExact", template = "joint")
    public static void deltaReplaceExactBoundary256Vs257(GameTestHelper h) {
        var world = h.getLevel();
        var viewer = PlayerFixture.make(world, "R2ADeltaExact");
        viewer.setPos(CENTER);
        var audience = List.of(viewer);
        var sent = new ArrayList<FlowPacket>();
        var replica = new FlowReplica();
        int threshold = FlowBroadcast.DELTA_REPLACE_THRESHOLD;

        try (var wire = new Wire(h)) {
            var feed = new FlowBroadcast((p, pkt) -> sent.add(wire.roundTrip(pkt)));
            var roster = new ArrayList<FlowPath.Unit>(600);
            for (int i = 0; i < 600; i++) roster.add(unit(i, FlowPath.PHASE_ORBIT));
            feed.publish(world, STAGE_ID, CENTER, R, NOW, roster, audience);
            h.assertTrue(replica.accept(sent.removeFirst(), NOW), "Replica rejected initial 600 snapshot");

            // Exact boundary: modified == 256 (and 2 * 256 = 512 < 600) MUST send 2-packet delta.
            var atBoundary = new ArrayList<FlowPath.Unit>(roster);
            for (int i = 0; i < threshold; i++) {
                atBoundary.set(i, unit(i, FlowPath.PHASE_OVERCAP_SHRED));
            }
            feed.publish(world, STAGE_ID, CENTER, R, NOW + 1, atBoundary, audience);
            h.assertTrue(sent.size() == 2,
                    "Expected 2-packet DELTA at modified == " + threshold + ", got " + sent.size());
            var drop = sent.get(0);
            var upsert = sent.get(1);
            h.assertTrue(drop.base() >= 0 && drop.removed().size() == threshold && drop.added().isEmpty()
                    && upsert.base() == drop.revision() && upsert.added().size() == threshold && upsert.removed().isEmpty(),
                    "Invalid 2-packet DELTA at exact threshold");
            h.assertTrue(replica.accept(drop, NOW + 1) && replica.accept(upsert, NOW + 1),
                    "Replica rejected 2-packet DELTA at exact threshold");
            sent.clear();

            // One over boundary: modified == 257 MUST fall back to a single full snapshot.
            var overBoundary = new ArrayList<FlowPath.Unit>(atBoundary);
            for (int i = threshold; i < threshold + threshold + 1; i++) {
                overBoundary.set(i, unit(i, FlowPath.PHASE_OVERCAP_SHRED));
            }
            feed.publish(world, STAGE_ID, CENTER, R, NOW + 2, overBoundary, audience);
            h.assertTrue(sent.size() == 1 && sent.getFirst().base() < 0 && sent.getFirst().added().size() == 600,
                    "Expected full snapshot fallback at modified == " + (threshold + 1) + ", got " + sent.size());
            h.assertTrue(replica.accept(sent.removeFirst(), NOW + 2),
                    "Replica rejected full snapshot fallback at threshold + 1");
            LogUtils.getLogger().info("R2A_DELTA_EXACT_OK threshold={} deltaPackets=2 overPackets=1", threshold);
        }
        h.succeed();
    }

    @GameTest(batch = "r2aRingCapNbt", template = "joint")
    public static void ringCapNbtLoadValidationRejectsBounds(GameTestHelper h) {
        var world = h.getLevel();
        var stage = UUID.randomUUID();
        var owner = new StageSupply(stage);
        owner.load(world);
        owner.setRingCapacity(4);

        var file = new StageSupplyFile(world, stage);
        var good = file.open();
        h.assertTrue(good != null, "Missing persisted StageSupply save");

        for (int badCap : new int[]{0, -1, FlowPacket.LIMIT + 1}) {
            var bad = good.copy();
            bad.putInt("RingCap", badCap);
            file.commit(bad);
            assertRejected(h, () -> {
                var reopened = new StageSupply(stage);
                reopened.load(world);
            }, "RingCap=" + badCap);
        }

        // Restore valid save and confirm clean reload.
        file.commit(good);
        var restored = new StageSupply(stage);
        restored.load(world);
        h.assertTrue(restored.ringCapacity() == 4, "Valid RingCap did not reload after negative checks");
        LogUtils.getLogger().info("R2A_RING_CAP_NBT_OK rejected=0,-1,{} restored=4", FlowPacket.LIMIT + 1);
        h.succeed();
    }

    @GameTest(batch = "auditBatch2", template = "joint")
    public static void outOfOrderTwoStepDeltaDoesNotAdvanceSerial(GameTestHelper h) {
        var replica = new FlowReplica();
        var u1 = unit(1, FlowPath.PHASE_ORBIT);
        var u1Shred = unit(1, FlowPath.PHASE_OVERCAP_SHRED);
        var full = new FlowPacket(STAGE_ID, 1, NOW, -1, 1, CENTER, R, List.of(u1), List.of());
        h.assertTrue(replica.accept(full, NOW), "Replica rejected baseline");

        // Simulated twoStepDelta: drop(serial=2, base=1, rev=2), upsert(serial=3, base=2, rev=3).
        var drop = new FlowPacket(STAGE_ID, 2, NOW + 1, 1, 2, CENTER, R, List.of(), List.of(u1.id()));
        var upsert = new FlowPacket(STAGE_ID, 3, NOW + 1, 2, 3, CENTER, R, List.of(u1Shred), List.of());

        // Out-of-order arrival: upsert arrives before drop -> rejected, must NOT advance serial to 3.
        h.assertTrue(!replica.accept(upsert, NOW + 1), "Out-of-order upsert must be rejected");

        // A recovery baseline with serial=2 (<= rejected upsert's serial=3) MUST still be accepted.
        var recovery = new FlowPacket(STAGE_ID, 2, NOW + 2, -1, 2, CENTER, R, List.of(u1Shred), List.of());
        h.assertTrue(replica.accept(recovery, NOW + 2) && replica.visible(NOW + 2),
                "Rejected out-of-order delta prematurely advanced serial and blocked lower-serial recovery");
        // Verify normal sequential drop+upsert still works cleanly.
        var u1Back = unit(1, FlowPath.PHASE_ORBIT);
        var drop2 = new FlowPacket(STAGE_ID, 3, NOW + 3, 2, 3, CENTER, R, List.of(), List.of(u1.id()));
        var upsert2 = new FlowPacket(STAGE_ID, 4, NOW + 3, 3, 4, CENTER, R, List.of(u1Back), List.of());
        h.assertTrue(replica.accept(drop2, NOW + 3) && replica.accept(upsert2, NOW + 3),
                "Sequential twoStepDelta failed after recovery");
        // Fresh replica receiving hide(serial=2) must retain serial watermark and reject stale full(serial=1).
        var fresh = new FlowReplica();
        fresh.accept(FlowPacket.hide(STAGE_ID, 2, NOW), NOW);
        var staleFull = new FlowPacket(STAGE_ID, 1, NOW, -1, 1, CENTER, R, List.of(u1), List.of());
        h.assertTrue(!fresh.accept(staleFull, NOW + 1) && !fresh.visible(NOW + 1),
                "Fresh replica resurrected hidden ring from stale lower-serial snapshot");
        var newerFull = new FlowPacket(STAGE_ID, 3, NOW + 2, -1, 3, CENTER, R, List.of(u1), List.of());
        h.assertTrue(fresh.accept(newerFull, NOW + 2) && fresh.visible(NOW + 2),
                "Fresh replica rejected newer snapshot after hide");
        LogUtils.getLogger().info("AUDIT_BATCH2_FLOW_REPLICA_SERIAL_OK");
        h.succeed();
    }
}
