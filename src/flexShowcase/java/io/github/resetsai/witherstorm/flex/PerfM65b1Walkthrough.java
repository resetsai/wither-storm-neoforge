package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.motion.StormScore;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.joml.Vector3d;

/**
 * Isolated showcase probe for M6.5b.1 1:1 continuous client walkthrough
 * (moving tentacle -> moving hole/refill -> >=3-block arm-root ladder -> walk across arm-root seam
 * into torso triggering real STORM_LEASE_MOVE -> jump off -> release).
 * Uses zero inter-phase hover/teleport stitching and strictly enforces sustained end-of-window
 * grounding and body-local ladder displacement.
 */
@EventBusSubscriber(modid = "witherstorm", value = net.neoforged.api.distmarker.Dist.CLIENT)
public final class PerfM65b1Walkthrough {
    private static final BlockPos ARM_ANCHOR = new BlockPos(-115, -601, 237);
    private static final BlockPos TORSO_SITE = new BlockPos(-114, -605, 236);
    private static final int LADDER_HEIGHT = 3;
    private static final double MAX_VERT_ERR = 0.25;
    private static final double MAX_HORIZ_ERR = 0.65;
    private static final int MIN_SUPPORT_STREAK = 5;

    private static volatile BlockPos savedHoleCell;
    private static volatile int savedHoleGroup = 4;
    private static volatile BlockState savedFloorState;
    private static volatile BlockPos ladderBase;
    private static volatile int ladderWallGroup = 4;
    private static volatile Direction ladderFacing;
    private static volatile int ladderCount;
    private static volatile BlockPos stageOriginPos;

    private record SupportPose(long tick, StormSupport sample, CellGrid material, SurfaceMotion surface) {
        boolean matches(StormSupport s) {
            return s.sameStream(sample);
        }
    }
    private static final Deque<SupportPose> recentPoses = new ArrayDeque<>();
    private static volatile boolean clientGroundedLive;
    private static volatile int clientSupportStreak;
    private static volatile Vec3 lastObservedPos;

    private static volatile double preHoleRelY;
    private static volatile double clientPreHoleRelY = Double.NaN;
    private static volatile double maxDropY;

    private static volatile boolean ladderActive;
    private static volatile boolean sawLadder;
    private static volatile boolean sawClimbable;
    private static volatile double startLocalClimbY;
    private static volatile double maxLocalClimbY;
    private static volatile int climbTicks;
    private static volatile int ladderStreak;
    private static volatile String ladderMode = "NONE";

    private static volatile String activeWatch;
    private static volatile UUID trackedPlayer;
    private static volatile BlockPos watchTargetCell;
    private static volatile int watchTargetGroup = 4;
    private static volatile int supportStreak;
    private static volatile int clientMatchStreak;
    private static volatile int watchTicks;
    private static volatile boolean lastOnGround;
    private static volatile boolean lastSupported;
    private static volatile double lastVertErr = 999.0;
    private static volatile double lastHorizErr = 999.0;
    private static volatile String lastMode = "NONE";
    private static volatile int lastGroup = -1;
    private static volatile int lastBodyChunks;
    private static volatile String lastSite = "-";

    // Client-side real-input steering (never teleports or sets flying=true; mutated only via volatile flags).
    private static volatile BlockPos steerCell;
    private static volatile int steerGroup = 4;
    private static volatile double steerYOffset = 1.0;
    private static volatile boolean steerClimbJump;
    private static volatile boolean steerAutoStepJump;
    private static volatile boolean steerActive;
    private static volatile boolean steerJumpOff;
    private static volatile boolean clearKeys;

    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        var root = Commands.literal("stormm65b1").requires(PerfFloorLanding::allowed);
        root.then(Commands.literal("init").executes(ctx -> init(ctx.getSource())));
        root.then(Commands.literal("approach").executes(ctx -> approach(ctx.getSource())));
        root.then(Commands.literal("landTentacle").executes(ctx -> landTentacle(ctx.getSource())));
        root.then(Commands.literal("checkTentacle").executes(ctx -> checkTentacle(ctx.getSource())));
        root.then(Commands.literal("digHole").executes(ctx -> digHole(ctx.getSource())));
        root.then(Commands.literal("checkHole").executes(ctx -> checkHole(ctx.getSource())));
        root.then(Commands.literal("stepAsideRefill").executes(ctx -> stepAsideRefill(ctx.getSource())));
        root.then(Commands.literal("refillHole").executes(ctx -> refillHole(ctx.getSource())));
        root.then(Commands.literal("stepBackRefill").executes(ctx -> stepBackRefill(ctx.getSource())));
        root.then(Commands.literal("checkRefill").executes(ctx -> checkRefill(ctx.getSource())));
        root.then(Commands.literal("placeLadder").executes(ctx -> placeLadder(ctx.getSource())));
        root.then(Commands.literal("climbLadder").executes(ctx -> climbLadder(ctx.getSource())));
        root.then(Commands.literal("checkLadder").executes(ctx -> checkLadder(ctx.getSource())));
        root.then(Commands.literal("walkToTorso").executes(ctx -> walkToTorso(ctx.getSource())));
        root.then(Commands.literal("checkTorso").executes(ctx -> checkTorso(ctx.getSource())));
        root.then(Commands.literal("jumpOff").executes(ctx -> jumpOff(ctx.getSource())));
        root.then(Commands.literal("checkJumpOff").executes(ctx -> checkJumpOff(ctx.getSource())));
        root.then(Commands.literal("moveAway").executes(ctx -> moveAway(ctx.getSource())));
        root.then(Commands.literal("checkRelease").executes(ctx -> checkRelease(ctx.getSource())));
        event.getDispatcher().register(root);
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;
        if (clearKeys) {
            clearKeys = false;
            mc.options.keyUp.setDown(false);
            mc.options.keyJump.setDown(false);
        }
        StormSupport liveCs = StormSupport.at(mc.level, mc.player.position());
        boolean cLive = liveCs != null
                && "LIVE".equals(liveCs.mode().name())
                && mc.player.onGround()
                && StormFloor.supported(mc.player, 0, 0, 0.15);
        String watch = activeWatch;
        BlockPos wTarget = watchTargetCell;
        BlockPos wOrigin = stageOriginPos;
        if (cLive && wTarget != null && wOrigin != null
                && ("TENTACLE".equals(watch) || "REFILL".equals(watch) || "TORSO".equals(watch))) {
            BlockPos cEval = wTarget;
            BlockPos cFoot = StormFloor.recentFoot(mc.player, liveCs, null);
            if (cFoot != null && liveCs.includes(cFoot)) {
                int cg = liveCs.group(cFoot);
                if ("TENTACLE".equals(watch) && cg == 4 && cFoot.distManhattan(wTarget) <= 3) {
                    cEval = cFoot;
                } else if ("TORSO".equals(watch) && cg == 0 && cFoot.distManhattan(wTarget) <= 4) {
                    cEval = cFoot;
                }
            }
            Vec3 cTop = projectCellTop(liveCs, wOrigin, watchTargetGroup, cEval);
            double cVErr = Math.abs(mc.player.getY() - cTop.y);
            double cHErr = Math.hypot(mc.player.getX() - cTop.x, mc.player.getZ() - cTop.z);
            if (cVErr <= MAX_VERT_ERR && cHErr <= MAX_HORIZ_ERR) {
                clientGroundedLive = true;
                clientSupportStreak++;
            } else {
                clientGroundedLive = false;
                clientSupportStreak = 0;
            }
        } else {
            clientGroundedLive = cLive;
            if (!cLive) clientSupportStreak = 0;
        }
        if ("HOLE".equals(activeWatch) && liveCs != null && savedHoleCell != null && stageOriginPos != null) {
            double cRelY = mc.player.getY() - projectCellPoint(liveCs, stageOriginPos, savedHoleGroup, savedHoleCell, 1.0).y;
            if (Double.isNaN(clientPreHoleRelY)) {
                clientPreHoleRelY = cRelY;
            } else {
                double cDrop = clientPreHoleRelY - cRelY;
                if (cDrop > maxDropY) maxDropY = cDrop;
            }
        }
        if ("LADDER".equals(activeWatch)) {
            if (FlexBodies.ladder(mc.player)) sawLadder = true;
            if (mc.player.onClimbable()) sawClimbable = true;
        }
        if (steerJumpOff) {
            mc.player.setYRot(0.0f);
            mc.player.setXRot(15.0f);
            mc.options.keyUp.setDown(true);
            mc.options.keyJump.setDown(mc.player.onGround());
            return;
        }
        if (!steerActive) return;
        BlockPos target = steerCell;
        BlockPos origin = stageOriginPos;
        if (target == null || origin == null) return;
        StormSupport cs = StormSupport.at(mc.level, mc.player.position());
        if (cs == null) {
            mc.options.keyUp.setDown(false);
            mc.options.keyJump.setDown(false);
            return;
        }
        Vec3 goal = projectCellPoint(cs, origin, steerGroup, target, steerYOffset);
        double dx = goal.x - mc.player.getX();
        double dz = goal.z - mc.player.getZ();
        double horiz = Math.hypot(dx, dz);
        if (horiz > 0.12) {
            float yaw = (float) (Mth.atan2(dz, dx) * (180.0 / Math.PI)) - 90.0f;
            mc.player.setYRot(yaw);
            mc.options.keyUp.setDown(true);
        } else {
            mc.options.keyUp.setDown(false);
        }
        boolean wantJump;
        if (steerClimbJump) {
            wantJump = true;
        } else if (steerAutoStepJump) {
            wantJump = mc.player.onGround()
                    && horiz > 0.25
                    && (mc.player.getY() < goal.y - 0.10 || mc.player.horizontalCollision);
        } else {
            wantJump = false;
        }
        mc.options.keyJump.setDown(wantJump);
    }

    /** Thread-safe stop: clears volatile flags and schedules key release on the client thread. */
    private static void stopSteering() {
        steerActive = false;
        steerJumpOff = false;
        steerClimbJump = false;
        steerAutoStepJump = false;
        steerCell = null;
        clearKeys = true;
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onApproachTick(ServerTickEvent.Post event) {
        if (!"APPROACH".equals(activeWatch)) return;
        UUID id = trackedPlayer;
        BlockPos origin = stageOriginPos;
        if (id == null || origin == null) return;
        ServerPlayer player = event.getServer().getPlayerList().getPlayer(id);
        if (player == null || !player.getAbilities().flying) return;
        var rig = StormAssets.load().getNow(null);
        if (rig == null) return;
        var world = player.serverLevel();
        if ((world.getGameTime() & 1L) != 0L) return;
        var frame = rig.frame(StormScore.sample(world.getGameTime(), StormScore.idle()));
        Vec3 at = Vec3.atBottomCenterOf(ARM_ANCHOR).add(0, 1.0, 0);
        var pos = frame.project(rig.bind(4, at.x, at.y, at.z), new Vector3d(at.x, at.y, at.z));
        player.setDeltaMovement(Vec3.ZERO);
        player.connection.teleport(
                origin.getX() + pos.x(), origin.getY() + pos.y() + 3.0, origin.getZ() + pos.z(),
                180f, 50f);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onTick(ServerTickEvent.Post event) {
        String watch = activeWatch;
        UUID id = trackedPlayer;
        if (watch == null || id == null || "APPROACH".equals(watch)) return;
        ServerPlayer player = event.getServer().getPlayerList().getPlayer(id);
        if (player == null) return;
        BlockPos origin = stageOriginPos;
        if ("HOLE".equals(watch)) {
            double drop = measureHoleDrop(player, origin);
            if (drop > maxDropY) maxDropY = drop;
        } else if ("TENTACLE".equals(watch) || "REFILL".equals(watch) || "TORSO".equals(watch)) {
            sampleSustainedSupport(player, event.getServer().getLevel(StormGenerator.KEY), origin);
        } else if ("LADDER".equals(watch)) {
            boolean onLad = FlexBodies.ladder(player);
            boolean climbable = player.onClimbable();
            if (onLad) sawLadder = true;
            if (climbable) sawClimbable = true;
            StormSupport s = StormSupport.at(player.serverLevel(), player.position());
            if (s != null && "LIVE".equals(s.mode().name())) ladderMode = "LIVE";
            if (onLad && s != null && origin != null && ladderBase != null) {
                double localY = sampleLadderLocalY(player, s, origin);
                if (Double.isNaN(localY)) {
                    ladderActive = false;
                } else if (!ladderActive) {
                    ladderActive = true;
                    startLocalClimbY = localY;
                    climbTicks = 0;
                    ladderStreak = 1;
                } else {
                    climbTicks++;
                    ladderStreak++;
                    double climb = localY - startLocalClimbY;
                    if (climb > maxLocalClimbY) maxLocalClimbY = climb;
                }
            } else if (ladderActive) {
                // Stop accumulating once detached from the ladder; never count airborne drift.
                ladderActive = false;
            }
        }
    }

    private static void resetSupportWatch(String watch, BlockPos target, int group) {
        watchTargetCell = target;
        watchTargetGroup = group;
        supportStreak = 0;
        clientMatchStreak = 0;
        watchTicks = 0;
        lastOnGround = false;
        lastSupported = false;
        lastVertErr = 999.0;
        lastHorizErr = 999.0;
        lastMode = "NONE";
        lastGroup = -1;
        lastBodyChunks = 0;
        lastSite = "-";
        recentPoses.clear();
        clientSupportStreak = 0;
        lastObservedPos = null;
        activeWatch = watch;
    }

    private static void recordPose(StormSupport s) {
        if (s == null || s.cells().site == null) {
            recentPoses.clear();
            return;
        }
        if (!recentPoses.isEmpty() && (!recentPoses.peekFirst().matches(s)
                || s.tick() < recentPoses.peekFirst().tick()
                || s.tick() > recentPoses.peekFirst().tick() + 1)) {
            recentPoses.clear();
        }
        if (recentPoses.isEmpty() || recentPoses.peekFirst().tick() != s.tick()) {
            CellGrid cells = recentPoses.isEmpty() ? StormFloor.material(s) : recentPoses.peekFirst().material();
            if (cells == null) return;
            SurfaceMotion surface = new SurfaceMotion(new ContactGrid<>(cells, new StormChart(s, cells)));
            recentPoses.addFirst(new SupportPose(s.tick(), s, cells, surface));
            while (recentPoses.size() > 7) recentPoses.removeLast();
        }
    }

    private static void sampleSustainedSupport(ServerPlayer player, ServerLevel body, BlockPos origin) {
        StormSupport s = StormSupport.at(player.serverLevel(), player.position());
        BlockPos target = watchTargetCell;
        if (s == null || origin == null || target == null) {
            recentPoses.clear();
            supportStreak = 0;
            clientMatchStreak = 0;
            lastOnGround = false;
            lastSupported = false;
            lastVertErr = 999.0;
            lastHorizErr = 999.0;
            lastMode = "NONE";
            return;
        }
        recordPose(s);
        lastMode = s.mode().name();
        if (s.includes(target)) lastGroup = s.group(target);
        if (s.cells().site != null) lastSite = s.cells().site.toShortString().replace(" ", "");
        if (body != null) lastBodyChunks = body.getChunkSource().getLoadedChunksCount();

        // Match player's last received movement packet against the exact [t-6, t] chart
        // (same architectural pattern as PerfFloorLanding.contact; client owns LocalPlayer motion).
        AABB box = player.getBoundingBox();
        SupportPose matchedPose = null;
        BlockPos matchedCell = null;
        for (SupportPose pose : recentPoses) {
            if (s.tick() - pose.tick() > 6 || s.tick() < pose.tick()) continue;
            var hit = pose.surface().support(box, 0.15, 0.025);
            if (hit != null && !pose.surface().intersects(box.deflate(1.0e-6))) {
                matchedPose = pose;
                matchedCell = hit.cell();
                break;
            }
        }

        StormSupport evalSample = matchedPose != null ? matchedPose.sample() : s;
        BlockPos evalCell = target;
        if (matchedCell != null && evalSample.includes(matchedCell)) {
            int hitGroup = evalSample.group(matchedCell);
            if ("TENTACLE".equals(activeWatch) && hitGroup == 4 && matchedCell.distManhattan(target) <= 3) {
                evalCell = matchedCell;
            } else if ("TORSO".equals(activeWatch) && hitGroup == 0 && matchedCell.distManhattan(target) <= 4) {
                evalCell = matchedCell;
            }
            if (hitGroup >= 0) lastGroup = hitGroup;
        }
        Vec3 top = projectCellTop(evalSample, origin, watchTargetGroup, evalCell);
        double vertErr = Math.abs(player.getY() - top.y);
        double horizErr = Math.hypot(player.getX() - top.x, player.getZ() - top.z);
        Vec3 curPos = player.position();
        boolean newPacket = lastObservedPos == null || !curPos.equals(lastObservedPos);
        lastObservedPos = curPos;

        boolean poseSupported = matchedPose != null || StormFloor.supported(player, 0, 0, 0.15);
        boolean geomInBounds = "LIVE".equals(lastMode) && poseSupported
                && vertErr <= MAX_VERT_ERR && horizErr <= MAX_HORIZ_ERR;
        boolean rawGround = player.onGround();
        boolean idleHold = !newPacket && !rawGround && geomInBounds && clientGroundedLive && lastOnGround;

        if (idleHold) {
            // Vanilla ServerPlayer.doTick() clears onGround on server ticks without a new client packet
            // (observed even on RTX 4070 in flex-storm-clock-gap.txt). Preserve streak only while
            // geometry on the active pose AND live client physics remain grounded and within bounds.
            lastVertErr = vertErr;
            lastHorizErr = horizErr;
            if (clientMatchesServer(s)) {
                clientMatchStreak++;
            } else {
                clientMatchStreak = 0;
            }
        } else {
            boolean groundedNow = rawGround && clientGroundedLive;
            boolean supportedNow = groundedNow && poseSupported;
            boolean inBounds = geomInBounds && supportedNow;
            lastOnGround = groundedNow;
            lastSupported = supportedNow;
            lastVertErr = vertErr;
            lastHorizErr = horizErr;
            if (inBounds) {
                supportStreak++;
            } else {
                supportStreak = 0;
            }
            if (inBounds && clientMatchesServer(s)) {
                clientMatchStreak++;
            } else {
                clientMatchStreak = 0;
            }
        }
        watchTicks++;
        if (watchTicks <= 10 && ("TENTACLE".equals(activeWatch) || "REFILL".equals(activeWatch) || "TORSO".equals(activeWatch))) {
            LogUtils.getLogger().info(
                    "M65B1_TRACE w={} tick={} t={} lag={} cell={} py={} topY={} g={} cG={} cStr={} sStr={} vE={} hE={}",
                    activeWatch, watchTicks, player.serverLevel().getGameTime(),
                    matchedPose != null ? (s.tick() - matchedPose.tick()) : -1,
                    evalCell.toShortString().replace(" ", ""),
                    String.format(java.util.Locale.ROOT, "%.3f", player.getY()),
                    String.format(java.util.Locale.ROOT, "%.3f", top.y),
                    rawGround, clientGroundedLive, clientSupportStreak, supportStreak,
                    String.format(java.util.Locale.ROOT, "%.3f", vertErr),
                    String.format(java.util.Locale.ROOT, "%.3f", horizErr));
        }
    }

    @SubscribeEvent
    public static void onStop(ServerStoppedEvent event) {
        stopSteering();
        savedHoleCell = null;
        savedHoleGroup = 4;
        savedFloorState = null;
        ladderBase = null;
        ladderWallGroup = 4;
        ladderFacing = null;
        ladderCount = 0;
        stageOriginPos = null;
        activeWatch = null;
        trackedPlayer = null;
        ladderActive = false;
        sawLadder = false;
        sawClimbable = false;
        climbTicks = 0;
        ladderStreak = 0;
        maxLocalClimbY = 0.0;
        ladderMode = "NONE";
        resetSupportWatch(null, null, 4);
    }

    private static Vec3 projectCellPoint(StormSupport s, BlockPos origin, int group, BlockPos cell, double yOffset) {
        var frame = s.frame();
        var rig = frame.rig();
        int g = group >= 0 ? group : 0;
        double x = cell.getX() + 0.5;
        double y = cell.getY() + yOffset;
        double z = cell.getZ() + 0.5;
        var v = frame.project(rig.bind(g, x, y, z), new Vector3d(x, y, z));
        return new Vec3(v.x + origin.getX(), v.y + origin.getY(), v.z + origin.getZ());
    }

    private static Vec3 projectCellTop(StormSupport s, BlockPos origin, int group, BlockPos cell) {
        if (s.includes(cell) && s.state(cell) > 0) {
            return s.corner(cell, 2).lerp(s.corner(cell, 7), 0.5);
        }
        return projectCellPoint(s, origin, group, cell, 1.0);
    }

    private static double measureHoleDrop(ServerPlayer player, BlockPos origin) {
        BlockPos cell = savedHoleCell;
        if (cell != null && origin != null) {
            StormSupport s = StormSupport.at(player.serverLevel(), player.position());
            if (s != null) {
                double relY = player.getY() - projectCellPoint(s, origin, savedHoleGroup, cell, 1.0).y;
                return preHoleRelY - relY;
            }
        }
        return 0.0;
    }

    /**
     * Strictly measures player's position along the ladder column's single consistent
     * deformed body-local vertical basis while FlexBodies.ladder(player) is true.
     * Never mixes world-space vertical motion or switches coordinate frames mid-streak.
     */
    private static double sampleLadderLocalY(ServerPlayer player, StormSupport s, BlockPos origin) {
        BlockPos base = ladderBase;
        if (base == null || ladderCount <= 0) return Double.NaN;
        StormFloor.History h = StormFloor.history(player, player.getBoundingBox());
        if (h != null && h.source != null && h.grid != null && h.grid.map != null) {
            Vec3 samplePt = player.position().add(0, 1e-4, 0);
            for (int k = 0; k < ladderCount; k++) {
                BlockPos rung = base.above(k);
                if (h.source.includes(rung) && h.source.state(rung) > 0) {
                    Vec3 local = h.grid.map.inverseInCell(samplePt, rung);
                    if (local != null) return local.y;
                }
            }
        }
        return Double.NaN;
    }

    private static StormWork requireWork(CommandSourceStack src) {
        ServerLevel world = src.getLevel();
        var stage = world.getDataStorage().get(StormStage.FACTORY, StormStage.FILE);
        if (stage == null) throw new IllegalStateException("1:1 整模尚未加载");
        var data = stage.save(new net.minecraft.nbt.CompoundTag(), world.registryAccess());
        var work = StormStage.currentWork(world, data.getUUID("Id"), data.getLong("Epoch"));
        if (work == null || data.getInt("Divisor") != 1) {
            throw new IllegalStateException("缺少当前 1:1 整模姿态");
        }
        return work;
    }

    private static BlockPos stageOrigin(CommandSourceStack src) {
        ServerLevel world = src.getLevel();
        var stage = world.getDataStorage().get(StormStage.FACTORY, StormStage.FILE);
        var data = stage.save(new net.minecraft.nbt.CompoundTag(), world.registryAccess());
        return BlockPos.of(data.getLong("Origin"));
    }

    private static boolean clientMatchesServer(StormSupport serverSample) {
        if (serverSample == null || serverSample.cells().site == null) return false;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return false;
        StormSupport clientSample = StormSupport.at(mc.level, mc.player.position());
        return clientSample != null
                && clientSample.cells().site != null
                && clientSample.cells().site.equals(serverSample.cells().site)
                && clientSample.mode() == serverSample.mode();
    }

    private static int countItem(ServerPlayer p, net.minecraft.world.item.Item item) {
        return p.getInventory().countItem(item);
    }

    private static int init(CommandSourceStack src) {
        ServerPlayer p = src.getPlayer();
        ServerLevel body = src.getServer().getLevel(StormGenerator.KEY);
        if (p == null || body == null) return 0;
        stopSteering();
        p.getInventory().clearContent();
        p.getInventory().add(new ItemStack(Items.COBBLESTONE, 5));
        p.getInventory().add(new ItemStack(Items.LADDER, 8));
        trackedPlayer = p.getUUID();
        activeWatch = null;
        int chunks = body.getChunkSource().getLoadedChunksCount();
        int forced = body.getForcedChunks().size();
        LogUtils.getLogger().info(
                "M65B1_INIT t={} uuid={} invCobble={} invLadder={} bodyChunks={} force={}",
                src.getLevel().getGameTime(), p.getUUID(),
                countItem(p, Items.COBBLESTONE), countItem(p, Items.LADDER), chunks, forced);
        return 1;
    }

    private static int approach(CommandSourceStack src) {
        ServerPlayer p = src.getPlayer();
        if (p == null) return 0;
        StormWork work = requireWork(src);
        BlockPos origin = stageOrigin(src);
        stageOriginPos = origin;
        var frame = work.frame();
        Vec3 at = Vec3.atBottomCenterOf(ARM_ANCHOR).add(0, 1.0, 0);
        var pos = frame.project(frame.rig().bind(4, at.x, at.y, at.z), new Vector3d(at.x, at.y, at.z));
        p.setOnGround(false);
        p.getAbilities().mayfly = true;
        p.getAbilities().flying = true;
        p.onUpdateAbilities();
        p.connection.teleport(origin.getX() + pos.x(), origin.getY() + pos.y() + 3.0, origin.getZ() + pos.z(), 180f, 50f);
        trackedPlayer = p.getUUID();
        activeWatch = "APPROACH";
        src.getServer().getCommands().performPrefixedCommand(src, "flex storm window touch");
        LogUtils.getLogger().info("M65B1_APPROACH t={} anchor={} pos={}",
                src.getLevel().getGameTime(), ARM_ANCHOR.toShortString().replace(" ", ""), p.position());
        return 1;
    }

    private static int landTentacle(CommandSourceStack src) {
        ServerPlayer p = src.getPlayer();
        if (p == null) return 0;
        stopSteering();
        activeWatch = null;
        StormSupport s = StormSupport.at(src.getLevel(), p.position());
        if (s == null || !s.includes(ARM_ANCHOR) || s.state(ARM_ANCHOR) <= 0) {
            throw new IllegalStateException("触手根目标窗口尚未就绪: sample=" + s);
        }
        BlockPos origin = stageOrigin(src);
        stageOriginPos = origin;
        var rig = s.frame().rig();
        var leadFrame = rig.frame(StormScore.sample(s.tick() + 2, StormScore.idle()));
        Vec3 at = Vec3.atBottomCenterOf(ARM_ANCHOR).add(0, 1.0, 0);
        var leadV = leadFrame.project(rig.bind(4, at.x, at.y, at.z), new Vector3d(at.x, at.y, at.z));
        Vec3 dropPos = new Vec3(origin.getX() + leadV.x, origin.getY() + leadV.y + 0.55, origin.getZ() + leadV.z);
        p.getAbilities().flying = false;
        p.onUpdateAbilities();
        p.setDeltaMovement(Vec3.ZERO);
        p.connection.teleport(dropPos.x, dropPos.y, dropPos.z, 180f, 50f);
        resetSupportWatch("TENTACLE", ARM_ANCHOR, 4);
        LogUtils.getLogger().info("M65B1_LAND_TENTACLE t={} site={} pos={}",
                src.getLevel().getGameTime(), s.cells().site.toShortString().replace(" ", ""), dropPos);
        return 1;
    }

    private static int checkTentacle(CommandSourceStack src) {
        ServerPlayer p = src.getPlayer();
        ServerLevel body = src.getServer().getLevel(StormGenerator.KEY);
        if (p == null || body == null) return 0;
        sampleSustainedSupport(p, body, stageOrigin(src));
        activeWatch = null;
        int effectiveStreak = Math.min(supportStreak, clientSupportStreak);
        boolean effectiveGround = lastOnGround && clientGroundedLive;
        boolean effectiveSupported = lastSupported && clientGroundedLive;
        boolean sustained = "LIVE".equals(lastMode)
                && effectiveGround
                && effectiveSupported
                && lastVertErr <= MAX_VERT_ERR
                && lastHorizErr <= MAX_HORIZ_ERR
                && effectiveStreak >= MIN_SUPPORT_STREAK;
        boolean clientMatch = clientMatchStreak >= Math.min(3, MIN_SUPPORT_STREAK);
        LogUtils.getLogger().info(
                "M65B1_TENTACLE t={} uuid={} mode={} group={} supported={} ground={} vertErr={} horizErr={} supportStreak={} clientMatch={} bodyChunks={} invCobble={} invLadder={} site={}",
                src.getLevel().getGameTime(), p.getUUID(), lastMode, lastGroup, sustained, effectiveGround,
                String.format(java.util.Locale.ROOT, "%.4f", lastVertErr),
                String.format(java.util.Locale.ROOT, "%.4f", lastHorizErr),
                effectiveStreak, clientMatch, lastBodyChunks,
                countItem(p, Items.COBBLESTONE), countItem(p, Items.LADDER), lastSite);
        return 1;
    }

    private static int digHole(CommandSourceStack src) {
        ServerPlayer p = src.getPlayer();
        ServerLevel body = src.getServer().getLevel(StormGenerator.KEY);
        if (p == null || body == null) return 0;
        stopSteering();
        StormSupport s = StormSupport.at(src.getLevel(), p.position());
        BlockPos origin = stageOrigin(src);
        stageOriginPos = origin;
        BlockPos target = ARM_ANCHOR;
        int group = 4;
        if (s != null) {
            BlockPos foot = StormFloor.recentFoot(p, s, null);
            if (foot != null && s.includes(foot) && s.state(foot) > 0 && !body.getBlockState(foot).isAir()) {
                target = foot;
            }
            int g = s.group(target);
            if (g >= 0) group = g;
        }
        savedHoleCell = target;
        savedHoleGroup = group;
        savedFloorState = body.getBlockState(target);
        if (savedFloorState.isAir()) {
            throw new IllegalStateException("脚下原格已为空，无法执行开孔测试");
        }
        preHoleRelY = s != null ? p.getY() - projectCellPoint(s, origin, group, target, 1.0).y : 0.0;
        clientPreHoleRelY = Double.NaN;
        maxDropY = 0.0;
        activeWatch = "HOLE";
        BlockState belowState = body.getBlockState(target.below());
        body.setBlock(target, Blocks.AIR.defaultBlockState(), 3);
        StormSupport.invalidate(body, target);
        LogUtils.getLogger().info("M65B1_DIG_HOLE t={} cell={} group={} orig={} below={}",
                src.getLevel().getGameTime(), target.toShortString().replace(" ", ""), group, savedFloorState, belowState);
        return 1;
    }

    private static int checkHole(CommandSourceStack src) {
        ServerPlayer p = src.getPlayer();
        if (p == null) return 0;
        activeWatch = null;
        double drop = measureHoleDrop(p, stageOrigin(src));
        if (drop > maxDropY) maxDropY = drop;
        StormSupport s = StormSupport.at(src.getLevel(), p.position());
        String mode = s == null ? "NONE" : s.mode().name();
        boolean dropped = maxDropY > 0.35;
        LogUtils.getLogger().info(
                "M65B1_HOLE t={} uuid={} mode={} dropped={} dropY={} invCobble={} invLadder={}",
                src.getLevel().getGameTime(), p.getUUID(), mode, dropped,
                String.format(java.util.Locale.ROOT, "%.4f", maxDropY),
                countItem(p, Items.COBBLESTONE), countItem(p, Items.LADDER));
        return 1;
    }

    /** Dynamically picks a solid horizontal neighbor of savedHoleCell with 2 air blocks above and steps onto it. */
    private static int stepAsideRefill(CommandSourceStack src) {
        ServerPlayer p = src.getPlayer();
        ServerLevel body = src.getServer().getLevel(StormGenerator.KEY);
        if (p == null || body == null) return 0;
        BlockPos hole = savedHoleCell != null ? savedHoleCell : ARM_ANCHOR;
        Direction[] order = {Direction.SOUTH, Direction.WEST, Direction.NORTH, Direction.EAST};
        BlockPos aside = null;
        boolean needsJump = false;
        for (Direction d : order) {
            BlockPos cand = hole.relative(d);
            if (!body.getBlockState(cand.below()).isAir()
                    && body.getBlockState(cand).isAir()
                    && body.getBlockState(cand.above()).isAir()) {
                aside = cand.below();
                needsJump = false;
                break;
            }
        }
        if (aside == null) {
            for (Direction d : order) {
                BlockPos cand = hole.relative(d);
                if (!body.getBlockState(cand).isAir()
                        && body.getBlockState(cand.above()).isAir()
                        && body.getBlockState(cand.above(2)).isAir()) {
                    aside = cand;
                    needsJump = true;
                    break;
                }
            }
        }
        if (aside == null) {
            throw new IllegalStateException("开孔格周围缺少可供跨步避让的实心邻格: hole=" + hole.toShortString());
        }
        stageOriginPos = stageOrigin(src);
        steerCell = aside;
        steerGroup = savedHoleGroup;
        steerYOffset = 1.0;
        steerClimbJump = false;
        steerAutoStepJump = needsJump;
        steerActive = true;
        LogUtils.getLogger().info("M65B1_STEP_ASIDE t={} target={} jump={}",
                src.getLevel().getGameTime(), aside.toShortString().replace(" ", ""), needsJump);
        return 1;
    }

    /** Restores the dug cell in body_v1 without teleporting the player; recipe waits for slice rebuild before stepping back. */
    private static int refillHole(CommandSourceStack src) {
        ServerPlayer p = src.getPlayer();
        ServerLevel body = src.getServer().getLevel(StormGenerator.KEY);
        BlockPos target = savedHoleCell != null ? savedHoleCell : ARM_ANCHOR;
        if (p == null || body == null || savedFloorState == null) return 0;
        stopSteering();
        body.setBlock(target, savedFloorState, 3);
        StormSupport.invalidate(body, target);
        LogUtils.getLogger().info("M65B1_REFILL_SET t={} cell={} state={} pos={}",
                src.getLevel().getGameTime(), target.toShortString().replace(" ", ""), savedFloorState, p.position());
        return 1;
    }

    /** Walks back onto the refilled cell via real client steering and begins sustained support monitoring. */
    private static int stepBackRefill(CommandSourceStack src) {
        ServerPlayer p = src.getPlayer();
        if (p == null) return 0;
        BlockPos target = savedHoleCell != null ? savedHoleCell : ARM_ANCHOR;
        stageOriginPos = stageOrigin(src);
        steerCell = target;
        steerGroup = savedHoleGroup;
        steerYOffset = 1.0;
        steerClimbJump = false;
        steerAutoStepJump = true;
        steerActive = true;
        resetSupportWatch("REFILL", target, savedHoleGroup);
        LogUtils.getLogger().info("M65B1_STEP_BACK_REFILL t={} target={}",
                src.getLevel().getGameTime(), target.toShortString().replace(" ", ""));
        return 1;
    }

    private static int checkRefill(CommandSourceStack src) {
        ServerPlayer p = src.getPlayer();
        ServerLevel body = src.getServer().getLevel(StormGenerator.KEY);
        if (p == null || body == null) return 0;
        stopSteering();
        sampleSustainedSupport(p, body, stageOrigin(src));
        activeWatch = null;
        int effectiveStreak = Math.min(supportStreak, clientSupportStreak);
        boolean effectiveGround = lastOnGround && clientGroundedLive;
        boolean effectiveSupported = lastSupported && clientGroundedLive;
        boolean sustained = "LIVE".equals(lastMode)
                && effectiveGround
                && effectiveSupported
                && lastVertErr <= MAX_VERT_ERR
                && lastHorizErr <= MAX_HORIZ_ERR
                && effectiveStreak >= MIN_SUPPORT_STREAK;
        boolean clientMatch = clientMatchStreak >= Math.min(3, MIN_SUPPORT_STREAK);
        LogUtils.getLogger().info(
                "M65B1_REFILL t={} uuid={} mode={} supported={} ground={} vertErr={} horizErr={} supportStreak={} clientMatch={} invCobble={} invLadder={} site={}",
                src.getLevel().getGameTime(), p.getUUID(), lastMode, sustained, effectiveGround,
                String.format(java.util.Locale.ROOT, "%.4f", lastVertErr),
                String.format(java.util.Locale.ROOT, "%.4f", lastHorizErr),
                effectiveStreak, clientMatch,
                countItem(p, Items.COBBLESTONE), countItem(p, Items.LADDER), lastSite);
        return 1;
    }

    /** Places >=3 contiguous vertical ladder blocks on the nearest real solid wall without teleporting the player. */
    private static int placeLadder(CommandSourceStack src) {
        ServerPlayer p = src.getPlayer();
        ServerLevel body = src.getServer().getLevel(StormGenerator.KEY);
        if (p == null || body == null) return 0;
        stopSteering();
        StormSupport s = StormSupport.at(src.getLevel(), p.position());
        if (s == null || s.cells().site == null) {
            throw new IllegalStateException("挂载梯子时缺少活动切片");
        }
        var area = StormSupport.area(s.cells().site);
        Direction[] horiz = {Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST};
        BlockPos best = null;
        Direction bestFacing = null;
        int bestGroup = -1;
        double bestDistSq = Double.MAX_VALUE;
        for (int y = area.y0() + 1; y <= area.y1() - LADDER_HEIGHT; y++) {
            for (int z = area.z0() + 1; z <= area.z1() - 1; z++) {
                for (int x = area.x0() + 1; x <= area.x1() - 1; x++) {
                    BlockPos pos = new BlockPos(x, y, z);
                    // Require solid floor directly under bottom rung so player can walk onto it continuously.
                    if (body.getBlockState(pos.below()).isAir()) continue;
                    for (Direction d : horiz) {
                        boolean ok = true;
                        int wGroup = -1;
                        for (int k = 0; k < LADDER_HEIGHT; k++) {
                            BlockPos rung = pos.above(k);
                            BlockPos wall = rung.relative(d.getOpposite());
                            BlockPos front = rung.relative(d);
                            if (!body.getBlockState(rung).isAir()
                                    || !body.getBlockState(front).isAir()
                                    || body.getBlockState(wall).isAir()
                                    || !body.getBlockState(wall).isSolidRender(body, wall)) {
                                ok = false;
                                break;
                            }
                            int g = s.includes(wall) ? s.group(wall) : -1;
                            if (g < 0 || (wGroup >= 0 && g != wGroup)) {
                                ok = false;
                                break;
                            }
                            wGroup = g;
                        }
                        if (ok) {
                            double distSq = pos.distSqr(ARM_ANCHOR);
                            if (distSq < bestDistSq) {
                                bestDistSq = distSq;
                                best = pos;
                                bestFacing = d;
                                bestGroup = wGroup;
                            }
                        }
                    }
                }
            }
        }
        if (best == null || bestFacing == null || bestGroup < 0) {
            throw new IllegalStateException("1:1 触手根窗口内未找到满足连续 " + LADDER_HEIGHT + " 格垂直挂载条件的真实墙面");
        }
        ladderBase = best;
        ladderWallGroup = bestGroup;
        ladderFacing = bestFacing;
        ladderCount = LADDER_HEIGHT;
        BlockState state = Blocks.LADDER.defaultBlockState().setValue(LadderBlock.FACING, bestFacing);
        for (int k = 0; k < LADDER_HEIGHT; k++) {
            body.setBlock(best.above(k), state, 3);
        }
        int remaining = LADDER_HEIGHT;
        for (int i = 0; i < p.getInventory().getContainerSize() && remaining > 0; i++) {
            ItemStack st = p.getInventory().getItem(i);
            if (st.is(Items.LADDER) && !st.isEmpty()) {
                int take = Math.min(remaining, st.getCount());
                st.shrink(take);
                remaining -= take;
            }
        }
        StormSupport.invalidate(body, best);
        LogUtils.getLogger().info("M65B1_PLACE_LADDER t={} base={} count={} group={} facing={}",
                src.getLevel().getGameTime(), best.toShortString().replace(" ", ""), LADDER_HEIGHT, bestGroup, bestFacing);
        return 1;
    }

    /** Walks into the bottom ladder rung and climbs via real client forward+jump input (zero teleport). */
    private static int climbLadder(CommandSourceStack src) {
        ServerPlayer p = src.getPlayer();
        if (p == null || ladderBase == null) return 0;
        stageOriginPos = stageOrigin(src);
        ladderActive = false;
        sawLadder = false;
        sawClimbable = false;
        startLocalClimbY = 0.0;
        maxLocalClimbY = 0.0;
        climbTicks = 0;
        ladderStreak = 0;
        ladderMode = "NONE";
        activeWatch = "LADDER";
        steerCell = ladderBase;
        steerGroup = ladderWallGroup;
        steerYOffset = 0.5;
        steerClimbJump = true;
        steerAutoStepJump = false;
        steerActive = true;
        LogUtils.getLogger().info("M65B1_CLIMB_START t={} base={} count={}",
                src.getLevel().getGameTime(), ladderBase.toShortString().replace(" ", ""), ladderCount);
        return 1;
    }

    private static int checkLadder(CommandSourceStack src) {
        ServerPlayer p = src.getPlayer();
        if (p == null) return 0;
        stopSteering();
        activeWatch = null;
        StormSupport s = StormSupport.at(src.getLevel(), p.position());
        String mode = !"NONE".equals(ladderMode) ? ladderMode : (s == null ? "NONE" : s.mode().name());
        LogUtils.getLogger().info(
                "M65B1_LADDER t={} uuid={} mode={} ladder={} onClimbable={} ladderCount={} climbTicks={} ladderStreak={} climbY={} invCobble={} invLadder={}",
                src.getLevel().getGameTime(), p.getUUID(), mode, sawLadder, sawClimbable,
                ladderCount, climbTicks, ladderStreak,
                String.format(java.util.Locale.ROOT, "%.4f", maxLocalClimbY),
                countItem(p, Items.COBBLESTONE), countItem(p, Items.LADDER));
        return 1;
    }

    /** Walks across the arm-root seam onto TORSO_SITE via real client steering (zero hover, zero teleport). */
    private static int walkToTorso(CommandSourceStack src) {
        ServerPlayer p = src.getPlayer();
        if (p == null) return 0;
        stageOriginPos = stageOrigin(src);
        steerCell = TORSO_SITE;
        steerGroup = 0;
        steerYOffset = 1.0;
        steerClimbJump = false;
        steerAutoStepJump = true;
        steerActive = true;
        resetSupportWatch("TORSO", TORSO_SITE, 0);
        LogUtils.getLogger().info("M65B1_WALK_TORSO t={} from={} torso={} pos={}",
                src.getLevel().getGameTime(),
                ladderBase == null ? "-" : ladderBase.toShortString().replace(" ", ""),
                TORSO_SITE.toShortString().replace(" ", ""), p.position());
        return 1;
    }

    private static int checkTorso(CommandSourceStack src) {
        ServerPlayer p = src.getPlayer();
        ServerLevel body = src.getServer().getLevel(StormGenerator.KEY);
        if (p == null || body == null) return 0;
        stopSteering();
        sampleSustainedSupport(p, body, stageOrigin(src));
        activeWatch = null;
        int effectiveStreak = Math.min(supportStreak, clientSupportStreak);
        boolean effectiveGround = lastOnGround && clientGroundedLive;
        boolean effectiveSupported = lastSupported && clientGroundedLive;
        boolean sustained = "LIVE".equals(lastMode)
                && effectiveGround
                && effectiveSupported
                && lastVertErr <= MAX_VERT_ERR
                && lastHorizErr <= MAX_HORIZ_ERR
                && effectiveStreak >= MIN_SUPPORT_STREAK;
        boolean clientMatch = clientMatchStreak >= Math.min(3, MIN_SUPPORT_STREAK);
        LogUtils.getLogger().info(
                "M65B1_TORSO t={} uuid={} mode={} group={} supported={} ground={} vertErr={} horizErr={} supportStreak={} clientMatch={} invCobble={} invLadder={} site={}",
                src.getLevel().getGameTime(), p.getUUID(), lastMode, lastGroup, sustained, effectiveGround,
                String.format(java.util.Locale.ROOT, "%.4f", lastVertErr),
                String.format(java.util.Locale.ROOT, "%.4f", lastHorizErr),
                effectiveStreak, clientMatch,
                countItem(p, Items.COBBLESTONE), countItem(p, Items.LADDER), lastSite);
        return 1;
    }

    /** Walks/jumps off the torso edge into overworld air via real client input (no +32 teleport). */
    private static int jumpOff(CommandSourceStack src) {
        ServerPlayer p = src.getPlayer();
        if (p == null) return 0;
        stopSteering();
        activeWatch = null;
        p.getAbilities().flying = false;
        p.onUpdateAbilities();
        steerJumpOff = true;
        LogUtils.getLogger().info("M65B1_JUMPOFF_START t={} pos={}", src.getLevel().getGameTime(), p.position());
        return 1;
    }

    private static int checkJumpOff(CommandSourceStack src) {
        ServerPlayer p = src.getPlayer();
        if (p == null) return 0;
        stopSteering();
        boolean supported = p.onGround() && StormFloor.supported(p, 0, 0, 0.15);
        boolean ladder = FlexBodies.ladder(p);
        boolean climbable = p.onClimbable();
        LogUtils.getLogger().info(
                "M65B1_JUMPOFF t={} uuid={} supported={} ladder={} onClimbable={} invCobble={} invLadder={}",
                src.getLevel().getGameTime(), p.getUUID(), supported, ladder, climbable,
                countItem(p, Items.COBBLESTONE), countItem(p, Items.LADDER));
        return 1;
    }

    private static int moveAway(CommandSourceStack src) {
        ServerPlayer p = src.getPlayer();
        if (p == null) return 0;
        stopSteering();
        p.setOnGround(false);
        p.getAbilities().mayfly = true;
        p.getAbilities().flying = true;
        p.onUpdateAbilities();
        p.connection.teleport(1000.0, 260.0, 160.0, 0f, 10f);
        src.getServer().getCommands().performPrefixedCommand(src, "flex storm window leave");
        return 1;
    }

    private static int checkRelease(CommandSourceStack src) {
        ServerPlayer p = src.getPlayer();
        ServerLevel body = src.getServer().getLevel(StormGenerator.KEY);
        if (p == null || body == null) return 0;
        int chunks = body.getChunkSource().getLoadedChunksCount();
        int forced = body.getForcedChunks().size();
        LogUtils.getLogger().info(
                "M65B1_RELEASE t={} uuid={} bodyChunks={} force={} invCobble={} invLadder={}",
                src.getLevel().getGameTime(), p.getUUID(), chunks, forced,
                countItem(p, Items.COBBLESTONE), countItem(p, Items.LADDER));
        return 1;
    }

    private PerfM65b1Walkthrough() {}
}
