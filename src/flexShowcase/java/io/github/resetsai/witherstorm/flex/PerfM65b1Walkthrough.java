package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.motion.StormScore;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.joml.Vector3d;

/**
 * Isolated showcase probe for M6.5b.1 1:1 continuous client walkthrough
 * (moving tentacle -> moving hole/refill -> arm-root ladder into torso -> jump off -> release).
 * Uses only production StormLandingLease, StormFloor, FlexBodies.ladder, and body_v1 block edits.
 */
@EventBusSubscriber(modid = "witherstorm", value = net.neoforged.api.distmarker.Dist.CLIENT)
public final class PerfM65b1Walkthrough {
    private static final BlockPos ARM_ANCHOR = new BlockPos(-115, -601, 237);
    private static final BlockPos TORSO_SITE = new BlockPos(-114, -605, 236);

    private static volatile BlockPos savedHoleCell;
    private static volatile int savedHoleGroup = 4;
    private static volatile BlockState savedFloorState;
    private static volatile BlockPos ladderCell;
    private static volatile int ladderWallGroup = 4;
    private static volatile Direction ladderFacing;
    private static volatile BlockPos hoverOrigin;
    private static volatile double preHoleY;
    private static volatile double preHoleRelY;
    private static volatile double maxDropY;
    private static volatile double preClimbY;
    private static volatile double preClimbRelY;
    private static volatile double maxClimbY;
    private static volatile boolean sawLadder;
    private static volatile boolean sawClimbable;
    private static volatile boolean ladderTouched;
    private static volatile String ladderMode = "NONE";
    private static volatile String activeWatch;
    private static volatile UUID trackedPlayer;
    private static volatile boolean sawTentacleSupported;
    private static volatile boolean sawTentacleClientMatch;
    private static volatile String tentacleMode = "NONE";
    private static volatile int tentacleGroup = -1;
    private static volatile int tentacleBodyChunks;
    private static volatile String tentacleSite = "-";
    private static volatile boolean sawRefillSupported;
    private static volatile boolean sawRefillClientMatch;
    private static volatile String refillMode = "NONE";
    private static volatile boolean sawTorsoSupported;
    private static volatile boolean sawTorsoClientMatch;
    private static volatile String torsoMode = "NONE";
    private static volatile int torsoGroup = -1;

    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        var root = Commands.literal("stormm65b1").requires(PerfFloorLanding::allowed);
        root.then(Commands.literal("init").executes(ctx -> init(ctx.getSource())));
        root.then(Commands.literal("approach").executes(ctx -> approach(ctx.getSource())));
        root.then(Commands.literal("hover").executes(ctx -> hover(ctx.getSource())));
        root.then(Commands.literal("landTentacle").executes(ctx -> landTentacle(ctx.getSource())));
        root.then(Commands.literal("checkTentacle").executes(ctx -> checkTentacle(ctx.getSource())));
        root.then(Commands.literal("digHole").executes(ctx -> digHole(ctx.getSource())));
        root.then(Commands.literal("checkHole").executes(ctx -> checkHole(ctx.getSource())));
        root.then(Commands.literal("refillHole").executes(ctx -> refillHole(ctx.getSource())));
        root.then(Commands.literal("checkRefill").executes(ctx -> checkRefill(ctx.getSource())));
        root.then(Commands.literal("mountLadder").executes(ctx -> mountLadder(ctx.getSource())));
        root.then(Commands.literal("checkLadder").executes(ctx -> checkLadder(ctx.getSource())));
        root.then(Commands.literal("stepTorso").executes(ctx -> stepTorso(ctx.getSource())));
        root.then(Commands.literal("checkTorso").executes(ctx -> checkTorso(ctx.getSource())));
        root.then(Commands.literal("jumpOff").executes(ctx -> jumpOff(ctx.getSource())));
        root.then(Commands.literal("checkJumpOff").executes(ctx -> checkJumpOff(ctx.getSource())));
        root.then(Commands.literal("moveAway").executes(ctx -> moveAway(ctx.getSource())));
        root.then(Commands.literal("checkRelease").executes(ctx -> checkRelease(ctx.getSource())));
        event.getDispatcher().register(root);
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        if (!"LADDER".equals(activeWatch)) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        if (FlexBodies.ladder(mc.player)) sawLadder = true;
        if (mc.player.onClimbable()) sawClimbable = true;
    }

    @SubscribeEvent
    public static void onTick(ServerTickEvent.Post event) {
        String watch = activeWatch;
        UUID id = trackedPlayer;
        if (watch == null || id == null) return;
        ServerPlayer player = event.getServer().getPlayerList().getPlayer(id);
        if (player == null) return;
        if ("HOVER".equals(watch)) {
            if (!player.getAbilities().flying) {
                player.getAbilities().mayfly = true;
                player.getAbilities().flying = true;
                player.onUpdateAbilities();
            }
            var world = player.serverLevel();
            if ((world.getGameTime() & 3L) == 0L) {
                var rig = StormAssets.load().getNow(null);
                BlockPos origin = hoverOrigin;
                if (rig != null && origin != null) {
                    var frame = rig.frame(StormScore.sample(world.getGameTime(), StormScore.idle()));
                    Vec3 at = Vec3.atBottomCenterOf(ARM_ANCHOR).add(0, 1.0, 0);
                    var pos = frame.project(rig.bind(4, at.x, at.y, at.z), new Vector3d(at.x, at.y, at.z));
                    player.connection.teleport(origin.getX() + pos.x(), origin.getY() + pos.y() + 3.0, origin.getZ() + pos.z(), 180f, 50f);
                }
            }
        } else if ("HOLE".equals(watch)) {
            double drop = measureHoleDrop(player);
            if (drop > maxDropY) maxDropY = drop;
        } else if ("TENTACLE".equals(watch)) {
            StormSupport s = StormSupport.at(player.serverLevel(), player.position());
            if (s != null && "LIVE".equals(s.mode().name()) && isSupported(player, s)) {
                sawTentacleSupported = true;
                tentacleMode = "LIVE";
                if (s.includes(ARM_ANCHOR)) tentacleGroup = s.group(ARM_ANCHOR);
                if (clientMatchesServer(s)) sawTentacleClientMatch = true;
                ServerLevel body = event.getServer().getLevel(StormGenerator.KEY);
                if (body != null) tentacleBodyChunks = body.getChunkSource().getLoadedChunksCount();
                if (s.cells().site != null) tentacleSite = s.cells().site.toShortString();
            }
        } else if ("REFILL".equals(watch)) {
            StormSupport s = StormSupport.at(player.serverLevel(), player.position());
            if (s != null && "LIVE".equals(s.mode().name()) && isSupported(player, s)) {
                sawRefillSupported = true;
                refillMode = "LIVE";
                if (clientMatchesServer(s)) sawRefillClientMatch = true;
            }
        } else if ("LADDER".equals(watch)) {
            boolean onLad = FlexBodies.ladder(player);
            boolean climbable = player.onClimbable();
            if (onLad) sawLadder = true;
            if (climbable) sawClimbable = true;
            StormSupport s = StormSupport.at(player.serverLevel(), player.position());
            if (s != null && "LIVE".equals(s.mode().name())) ladderMode = "LIVE";
            if (!ladderTouched && (onLad || climbable || sawLadder || sawClimbable)) {
                ladderTouched = true;
                preClimbY = player.getY();
                BlockPos lad = ladderCell;
                BlockPos origin = hoverOrigin;
                if (lad != null && origin != null && s != null) {
                    preClimbRelY = player.getY() - projectCellCenter(s, origin, ladderWallGroup, lad).y;
                }
            }
            if (ladderTouched) {
                double climb = measureLadderClimb(player);
                if (climb > maxClimbY) maxClimbY = climb;
            }
        } else if ("TORSO".equals(watch)) {
            StormSupport s = StormSupport.at(player.serverLevel(), player.position());
            if (s != null && "LIVE".equals(s.mode().name()) && isSupported(player, s)) {
                sawTorsoSupported = true;
                torsoMode = "LIVE";
                if (s.includes(TORSO_SITE)) torsoGroup = s.group(TORSO_SITE);
                if (clientMatchesServer(s)) sawTorsoClientMatch = true;
            }
        }
    }

    @SubscribeEvent
    public static void onStop(ServerStoppedEvent event) {
        savedHoleCell = null;
        savedHoleGroup = 4;
        savedFloorState = null;
        ladderCell = null;
        ladderWallGroup = 4;
        ladderFacing = null;
        hoverOrigin = null;
        activeWatch = null;
        trackedPlayer = null;
        ladderTouched = false;
        ladderMode = "NONE";
        sawTentacleSupported = false;
        sawTentacleClientMatch = false;
        tentacleMode = "NONE";
        tentacleGroup = -1;
        tentacleBodyChunks = 0;
        tentacleSite = "-";
        sawRefillSupported = false;
        sawRefillClientMatch = false;
        refillMode = "NONE";
        sawTorsoSupported = false;
        sawTorsoClientMatch = false;
        torsoMode = "NONE";
        torsoGroup = -1;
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

    private static Vec3 projectCellCenter(StormSupport s, BlockPos origin, int group, BlockPos cell) {
        return projectCellPoint(s, origin, group, cell, 0.5);
    }

    private static double measureHoleDrop(ServerPlayer player) {
        return preHoleY - player.getY();
    }

    private static double measureLadderClimb(ServerPlayer player) {
        double worldClimb = player.getY() - preClimbY;
        BlockPos lad = ladderCell;
        BlockPos origin = hoverOrigin;
        if (lad != null && origin != null) {
            StormSupport s = StormSupport.at(player.serverLevel(), player.position());
            if (s != null) {
                double relY = player.getY() - projectCellCenter(s, origin, ladderWallGroup, lad).y;
                return Math.max(worldClimb, relY - preClimbRelY);
            }
        }
        return worldClimb;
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

    private static boolean isSupported(ServerPlayer p, StormSupport s) {
        if (StormFloor.supported(p, 0, 0, 0.15)) return true;
        return s != null && p.onGround() && StormFloor.recentFoot(p, s, null) != null;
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
        p.getInventory().clearContent();
        p.getInventory().add(new ItemStack(Items.COBBLESTONE, 5));
        p.getInventory().add(new ItemStack(Items.LADDER, 8));
        trackedPlayer = p.getUUID();
        activeWatch = null;
        int chunks = body.getChunkSource().getLoadedChunksCount();
        int forced = body.getForcedChunks().size();
        LogUtils.getLogger().info(
                "M65B1_INIT uuid={} invCobble={} invLadder={} bodyChunks={} force={}",
                p.getUUID(), countItem(p, Items.COBBLESTONE), countItem(p, Items.LADDER), chunks, forced);
        return 1;
    }

    private static int approach(CommandSourceStack src) {
        ServerPlayer p = src.getPlayer();
        if (p == null) return 0;
        StormWork work = requireWork(src);
        BlockPos origin = stageOrigin(src);
        hoverOrigin = origin;
        var frame = work.frame();
        Vec3 at = Vec3.atBottomCenterOf(ARM_ANCHOR).add(0, 1.0, 0);
        var pos = frame.project(frame.rig().bind(4, at.x, at.y, at.z), new Vector3d(at.x, at.y, at.z));
        if (p.onGround() && p.getDeltaMovement().y <= 0) {
            var v = p.getDeltaMovement();
            p.setDeltaMovement(v.x, 0.1, v.z);
            p.connection.send(new net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket(p));
        }
        p.setOnGround(false);
        p.getAbilities().mayfly = true;
        p.getAbilities().flying = true;
        p.onUpdateAbilities();
        p.connection.teleport(origin.getX() + pos.x(), origin.getY() + pos.y() + 3.0, origin.getZ() + pos.z(), 180f, 50f);
        src.getServer().getCommands().performPrefixedCommand(src, "flex storm window touch");
        activeWatch = "HOVER";
        LogUtils.getLogger().info("M65B1_APPROACH t={} anchor={} pos={}",
                src.getLevel().getGameTime(), ARM_ANCHOR.toShortString(), p.position());
        return 1;
    }

    private static int hover(CommandSourceStack src) {
        ServerPlayer p = src.getPlayer();
        if (p == null) return 0;
        StormWork work = requireWork(src);
        BlockPos origin = stageOrigin(src);
        hoverOrigin = origin;
        var frame = work.frame();
        Vec3 at = Vec3.atBottomCenterOf(ARM_ANCHOR).add(0, 1.0, 0);
        var pos = frame.project(frame.rig().bind(4, at.x, at.y, at.z), new Vector3d(at.x, at.y, at.z));
        p.setOnGround(false);
        p.getAbilities().mayfly = true;
        p.getAbilities().flying = true;
        p.onUpdateAbilities();
        p.setDeltaMovement(Vec3.ZERO);
        p.connection.teleport(origin.getX() + pos.x(), origin.getY() + pos.y() + 3.0, origin.getZ() + pos.z(), 180f, 50f);
        if (StormSupport.at(src.getLevel(), p.position()) == null) {
            src.getServer().getCommands().performPrefixedCommand(src, "flex storm window touch");
        }
        activeWatch = "HOVER";
        LogUtils.getLogger().info("M65B1_HOVER t={} pos={}", src.getLevel().getGameTime(), p.position());
        return 1;
    }

    private static int landTentacle(CommandSourceStack src) {
        ServerPlayer p = src.getPlayer();
        if (p == null) return 0;
        activeWatch = null;
        StormSupport s = StormSupport.at(src.getLevel(), p.position());
        if (s == null || !s.includes(ARM_ANCHOR) || s.state(ARM_ANCHOR) <= 0) {
            throw new IllegalStateException("触手根目标窗口尚未就绪: sample=" + s);
        }
        BlockPos origin = stageOrigin(src);
        hoverOrigin = origin;
        Vec3 top = projectCellTop(s, origin, 4, ARM_ANCHOR).add(0, 0.05, 0);
        p.getAbilities().flying = false;
        p.onUpdateAbilities();
        p.setDeltaMovement(Vec3.ZERO);
        p.connection.teleport(top.x, top.y, top.z, 180f, 50f);
        sawTentacleSupported = false;
        sawTentacleClientMatch = false;
        tentacleMode = "NONE";
        tentacleGroup = -1;
        tentacleBodyChunks = 0;
        tentacleSite = "-";
        activeWatch = "TENTACLE";
        LogUtils.getLogger().info("M65B1_LAND_TENTACLE t={} site={} pos={}",
                src.getLevel().getGameTime(), s.cells().site.toShortString(), top);
        return 1;
    }

    private static int checkTentacle(CommandSourceStack src) {
        ServerPlayer p = src.getPlayer();
        ServerLevel body = src.getServer().getLevel(StormGenerator.KEY);
        if (p == null || body == null) return 0;
        activeWatch = null;
        StormSupport s = StormSupport.at(src.getLevel(), p.position());
        boolean supported = sawTentacleSupported || isSupported(p, s);
        boolean clientMatch = sawTentacleClientMatch || clientMatchesServer(s);
        int group = tentacleGroup >= 0 ? tentacleGroup : (s == null || !s.includes(ARM_ANCHOR) ? -1 : s.group(ARM_ANCHOR));
        String mode = !"NONE".equals(tentacleMode) ? tentacleMode : (s == null ? "NONE" : s.mode().name());
        String site = !"-".equals(tentacleSite) ? tentacleSite : (s == null || s.cells().site == null ? "-" : s.cells().site.toShortString());
        int chunks = Math.max(tentacleBodyChunks, body.getChunkSource().getLoadedChunksCount());
        LogUtils.getLogger().info(
                "M65B1_TENTACLE uuid={} mode={} group={} supported={} clientMatch={} bodyChunks={} invCobble={} invLadder={} site={}",
                p.getUUID(), mode, group, supported, clientMatch,
                chunks,
                countItem(p, Items.COBBLESTONE), countItem(p, Items.LADDER), site);
        LogUtils.getLogger().info("M65B1_DEBUG phase=TENTACLE pos={} ground={} anchorTop={}",
                p.position(), p.onGround(), s == null ? "-" : projectCellTop(s, stageOrigin(src), 4, ARM_ANCHOR));
        return 1;
    }

    private static int digHole(CommandSourceStack src) {
        ServerPlayer p = src.getPlayer();
        ServerLevel body = src.getServer().getLevel(StormGenerator.KEY);
        if (p == null || body == null) return 0;
        StormSupport s = StormSupport.at(src.getLevel(), p.position());
        BlockPos origin = stageOrigin(src);
        hoverOrigin = origin;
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
        preHoleY = p.getY();
        preHoleRelY = s != null ? p.getY() - projectCellTop(s, origin, group, target).y : 0.0;
        maxDropY = 0.0;
        activeWatch = "HOLE";
        body.setBlock(target, Blocks.AIR.defaultBlockState(), 3);
        StormSupport.invalidate(body, target);
        LogUtils.getLogger().info("M65B1_DIG_HOLE t={} cell={} group={} orig={}",
                src.getLevel().getGameTime(), target.toShortString(), group, savedFloorState);
        return 1;
    }

    private static int checkHole(CommandSourceStack src) {
        ServerPlayer p = src.getPlayer();
        if (p == null) return 0;
        activeWatch = null;
        double drop = measureHoleDrop(p);
        if (drop > maxDropY) maxDropY = drop;
        StormSupport s = StormSupport.at(src.getLevel(), p.position());
        String mode = s == null ? "NONE" : s.mode().name();
        boolean dropped = maxDropY > 0.35;
        LogUtils.getLogger().info(
                "M65B1_HOLE uuid={} mode={} dropped={} dropY={} invCobble={} invLadder={}",
                p.getUUID(), mode, dropped, String.format(java.util.Locale.ROOT, "%.4f", maxDropY),
                countItem(p, Items.COBBLESTONE), countItem(p, Items.LADDER));
        return 1;
    }

    private static int refillHole(CommandSourceStack src) {
        ServerPlayer p = src.getPlayer();
        ServerLevel body = src.getServer().getLevel(StormGenerator.KEY);
        BlockPos target = savedHoleCell != null ? savedHoleCell : ARM_ANCHOR;
        if (p == null || body == null || savedFloorState == null) return 0;
        StormSupport before = StormSupport.at(src.getLevel(), p.position());
        BlockPos origin = stageOrigin(src);
        hoverOrigin = origin;
        body.setBlock(target, savedFloorState, 3);
        StormSupport.invalidate(body, target);
        Vec3 top;
        if (before != null) {
            top = projectCellPoint(before, origin, savedHoleGroup, target, 1.0).add(0, 0.05, 0);
        } else {
            var frame = requireWork(src).frame();
            double x = target.getX() + 0.5;
            double y = target.getY() + 1.0;
            double z = target.getZ() + 0.5;
            var v = frame.project(frame.rig().bind(savedHoleGroup, x, y, z), new Vector3d(x, y, z));
            top = new Vec3(v.x + origin.getX(), v.y + origin.getY() + 0.05, v.z + origin.getZ());
        }
        p.getAbilities().flying = false;
        p.onUpdateAbilities();
        p.setDeltaMovement(Vec3.ZERO);
        p.connection.teleport(top.x, top.y, top.z, 180f, 50f);
        sawRefillSupported = false;
        sawRefillClientMatch = false;
        refillMode = "NONE";
        activeWatch = "REFILL";
        LogUtils.getLogger().info("M65B1_REFILL_SET t={} cell={} state={} pos={}",
                src.getLevel().getGameTime(), target.toShortString(), savedFloorState, top);
        return 1;
    }

    private static int checkRefill(CommandSourceStack src) {
        ServerPlayer p = src.getPlayer();
        if (p == null) return 0;
        activeWatch = null;
        StormSupport s = StormSupport.at(src.getLevel(), p.position());
        boolean supported = sawRefillSupported || isSupported(p, s);
        boolean clientMatch = sawRefillClientMatch || clientMatchesServer(s);
        String mode = !"NONE".equals(refillMode) ? refillMode : (s == null ? "NONE" : s.mode().name());
        BlockPos target = savedHoleCell != null ? savedHoleCell : ARM_ANCHOR;
        LogUtils.getLogger().info(
                "M65B1_REFILL uuid={} mode={} supported={} clientMatch={} invCobble={} invLadder={}",
                p.getUUID(), mode, supported, clientMatch,
                countItem(p, Items.COBBLESTONE), countItem(p, Items.LADDER));
        LogUtils.getLogger().info("M65B1_DEBUG phase=REFILL pos={} ground={} anchorTop={}",
                p.position(), p.onGround(), s == null ? "-" : projectCellTop(s, stageOrigin(src), savedHoleGroup, target));
        return 1;
    }

    private static int mountLadder(CommandSourceStack src) {
        ServerPlayer p = src.getPlayer();
        ServerLevel body = src.getServer().getLevel(StormGenerator.KEY);
        if (p == null || body == null) return 0;
        StormSupport s = StormSupport.at(src.getLevel(), p.position());
        if (s == null || s.cells().site == null) {
            throw new IllegalStateException("挂载梯子时缺少活动切片");
        }
        var area = StormSupport.area(s.cells().site);
        Direction[] horiz = {Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST};
        BlockPos found = null;
        Direction facing = null;
        BlockPos fallback = null;
        Direction fallbackFacing = null;
        BlockPos fallbackAny = null;
        Direction fallbackAnyFacing = null;
        for (int y = area.y0() + 1; y <= area.y1() - 3 && found == null; y++) {
            for (int z = area.z0() + 1; z <= area.z1() - 1 && found == null; z++) {
                for (int x = area.x0() + 1; x <= area.x1() - 1 && found == null; x++) {
                    BlockPos pos = new BlockPos(x, y, z);
                    if (!body.getBlockState(pos).isAir()) continue;
                    for (Direction d : horiz) {
                        BlockPos wall = pos.relative(d.getOpposite());
                        if (!body.getBlockState(wall).isAir() && body.getBlockState(wall).isSolidRender(body, wall)) {
                            if (fallbackAny == null) {
                                fallbackAny = pos;
                                fallbackAnyFacing = d;
                            }
                            if (!body.getBlockState(pos.below()).isAir() && body.getBlockState(pos.above()).isAir()) {
                                if (fallback == null) {
                                    fallback = pos;
                                    fallbackFacing = d;
                                }
                                BlockPos front = pos.relative(d);
                                if (body.getBlockState(pos.above(2)).isAir()
                                        && body.getBlockState(front).isAir()
                                        && body.getBlockState(front.above()).isAir()
                                        && body.getBlockState(front.above(2)).isAir()) {
                                    found = pos;
                                    facing = d;
                                    break;
                                }
                            }
                        }
                    }
                }
            }
        }
        if (found == null) {
            found = fallback != null ? fallback : fallbackAny;
            facing = fallback != null ? fallbackFacing : fallbackAnyFacing;
        }
        if (found == null || facing == null) {
            throw new IllegalStateException("1:1 触手根窗口内未找到可挂梯子的真实墙面");
        }
        BlockPos wall = found.relative(facing.getOpposite());
        int wGroup = s.includes(wall) ? s.group(wall) : -1;
        ladderCell = found;
        ladderWallGroup = wGroup >= 0 ? wGroup : 4;
        ladderFacing = facing;
        BlockState state = Blocks.LADDER.defaultBlockState().setValue(LadderBlock.FACING, facing);
        body.setBlock(found, state, 3);
        // Consume 1 ladder from player's inventory for honest material accounting.
        for (int i = 0; i < p.getInventory().getContainerSize(); i++) {
            ItemStack st = p.getInventory().getItem(i);
            if (st.is(Items.LADDER) && !st.isEmpty()) {
                st.shrink(1);
                break;
            }
        }
        StormSupport.invalidate(body, found);
        StormSupport refreshed = StormSupport.at(src.getLevel(), p.position());
        BlockPos origin = stageOrigin(src);
        hoverOrigin = origin;
        StormSupport active = refreshed != null ? refreshed : s;
        var frame = active.frame();
        var rig = frame.rig();
        int g = ladderWallGroup >= 0 ? ladderWallGroup : 4;
        double lx = found.getX() + 0.5 + facing.getStepX() * 0.22;
        double ly = found.getY() + 0.25;
        double lz = found.getZ() + 0.5 + facing.getStepZ() * 0.22;
        var lv = frame.project(rig.bind(g, lx, ly, lz), new Vector3d(lx, ly, lz));
        Vec3 center = new Vec3(lv.x + origin.getX(), lv.y + origin.getY(), lv.z + origin.getZ());
        p.getAbilities().flying = false;
        p.onUpdateAbilities();
        p.setDeltaMovement(Vec3.ZERO);
        p.connection.teleport(center.x, center.y, center.z, 180f, 0f);
        preClimbY = center.y;
        preClimbRelY = -0.25;
        maxClimbY = 0.0;
        sawLadder = false;
        sawClimbable = false;
        ladderTouched = false;
        ladderMode = "NONE";
        activeWatch = "LADDER";
        LogUtils.getLogger().info("M65B1_MOUNT_LADDER t={} cell={} group={} facing={} pos={}",
                src.getLevel().getGameTime(), found.toShortString(), ladderWallGroup, facing, center);
        return 1;
    }

    private static int checkLadder(CommandSourceStack src) {
        ServerPlayer p = src.getPlayer();
        if (p == null) return 0;
        activeWatch = null;
        if (FlexBodies.ladder(p)) sawLadder = true;
        if (p.onClimbable()) sawClimbable = true;
        if (ladderTouched) {
            double climb = measureLadderClimb(p);
            if (climb > maxClimbY) maxClimbY = climb;
        }
        StormSupport s = StormSupport.at(src.getLevel(), p.position());
        String mode = !"NONE".equals(ladderMode) ? ladderMode : (s == null ? "NONE" : s.mode().name());
        LogUtils.getLogger().info(
                "M65B1_LADDER uuid={} mode={} ladder={} onClimbable={} climbY={} invCobble={} invLadder={}",
                p.getUUID(), mode, sawLadder, sawClimbable,
                String.format(java.util.Locale.ROOT, "%.4f", maxClimbY),
                countItem(p, Items.COBBLESTONE), countItem(p, Items.LADDER));
        return 1;
    }

    private static int stepTorso(CommandSourceStack src) {
        ServerPlayer p = src.getPlayer();
        if (p == null) return 0;
        StormSupport s = StormSupport.at(src.getLevel(), p.position());
        if (s == null || !s.includes(TORSO_SITE) || s.state(TORSO_SITE) <= 0) {
            throw new IllegalStateException("躯干目标格不在当前跨臂根窗口内: sample=" + s);
        }
        BlockPos origin = stageOrigin(src);
        hoverOrigin = origin;
        Vec3 top = projectCellTop(s, origin, 0, TORSO_SITE).add(0, 0.05, 0);
        p.getAbilities().flying = false;
        p.onUpdateAbilities();
        p.setDeltaMovement(Vec3.ZERO);
        p.connection.teleport(top.x, top.y, top.z, 180f, 35f);
        sawTorsoSupported = false;
        sawTorsoClientMatch = false;
        torsoMode = "NONE";
        torsoGroup = -1;
        activeWatch = "TORSO";
        LogUtils.getLogger().info("M65B1_STEP_TORSO t={} torso={} pos={}",
                src.getLevel().getGameTime(), TORSO_SITE.toShortString(), top);
        return 1;
    }

    private static int checkTorso(CommandSourceStack src) {
        ServerPlayer p = src.getPlayer();
        if (p == null) return 0;
        activeWatch = null;
        StormSupport s = StormSupport.at(src.getLevel(), p.position());
        boolean supported = sawTorsoSupported || isSupported(p, s);
        boolean clientMatch = sawTorsoClientMatch || clientMatchesServer(s);
        int group = torsoGroup >= 0 ? torsoGroup : (s == null || !s.includes(TORSO_SITE) ? -1 : s.group(TORSO_SITE));
        String mode = !"NONE".equals(torsoMode) ? torsoMode : (s == null ? "NONE" : s.mode().name());
        LogUtils.getLogger().info(
                "M65B1_TORSO uuid={} mode={} group={} supported={} clientMatch={} invCobble={} invLadder={}",
                p.getUUID(), mode, group, supported, clientMatch,
                countItem(p, Items.COBBLESTONE), countItem(p, Items.LADDER));
        LogUtils.getLogger().info("M65B1_DEBUG phase=TORSO pos={} ground={} torsoTop={}",
                p.position(), p.onGround(), s == null ? "-" : projectCellTop(s, stageOrigin(src), 0, TORSO_SITE));
        return 1;
    }

    private static int jumpOff(CommandSourceStack src) {
        ServerPlayer p = src.getPlayer();
        if (p == null) return 0;
        activeWatch = null;
        Vec3 pos = p.position();
        p.getAbilities().flying = false;
        p.onUpdateAbilities();
        p.connection.teleport(pos.x, pos.y + 32.0, pos.z + 32.0, 0f, 20f);
        LogUtils.getLogger().info("M65B1_JUMPOFF_START t={} pos={}", src.getLevel().getGameTime(), p.position());
        return 1;
    }

    private static int checkJumpOff(CommandSourceStack src) {
        ServerPlayer p = src.getPlayer();
        if (p == null) return 0;
        StormSupport s = StormSupport.at(src.getLevel(), p.position());
        boolean supported = isSupported(p, s);
        boolean ladder = FlexBodies.ladder(p);
        boolean climbable = p.onClimbable();
        LogUtils.getLogger().info(
                "M65B1_JUMPOFF uuid={} supported={} ladder={} onClimbable={} invCobble={} invLadder={}",
                p.getUUID(), supported, ladder, climbable,
                countItem(p, Items.COBBLESTONE), countItem(p, Items.LADDER));
        return 1;
    }

    private static int moveAway(CommandSourceStack src) {
        ServerPlayer p = src.getPlayer();
        if (p == null) return 0;
        if (p.onGround() && p.getDeltaMovement().y <= 0) {
            var v = p.getDeltaMovement();
            p.setDeltaMovement(v.x, 0.1, v.z);
            p.connection.send(new net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket(p));
        }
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
                "M65B1_RELEASE uuid={} bodyChunks={} force={} invCobble={} invLadder={}",
                p.getUUID(), chunks, forced,
                countItem(p, Items.COBBLESTONE), countItem(p, Items.LADDER));
        return 1;
    }

    private PerfM65b1Walkthrough() {}
}
