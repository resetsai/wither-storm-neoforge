package io.github.resetsai.witherstorm.showcase;

import com.mojang.logging.LogUtils;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.AccessibilityOnboardingScreen;
import net.minecraft.client.gui.screens.BackupConfirmScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.client.tutorial.TutorialSteps;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import org.slf4j.Logger;

/** Development-only, single-player screenshot harness. Include only in the showcase run. */
@EventBusSubscriber(modid = "witherstorm", value = Dist.CLIENT)
public final class ShowcaseDirector {
    private static final Logger LOG = LogUtils.getLogger();
    private static final String REOPEN = System.getProperty("witherstorm.reopen");
    private static final String WORLD = "Showcase-" + (REOPEN == null ? UUID.randomUUID() : UUID.fromString(REOPEN));
    private static final Path SCRIPT = Path.of("director.txt");
    private static boolean started, setupQueued, tracing, backedUp;
    private static int cursor, delay, traceTick;
    private static volatile Vec3 root;
    // Unspawned optical mount for kilometre-scale shots. No server move, distance ticket or hit.
    private static net.minecraft.world.entity.decoration.ArmorStand lens;
    private static Vec3 lensFrom,lensAt,nextFrom,nextAt;
    private static int cameraStep,cameraTicks;
    private static int walkLeft;
    private static int waitingGuest;
    private static volatile boolean guestPresent;
    private static double walkEnd;
    private static boolean walkEast;
    public static Vec3 tracked;
    public static int audit;
    public static boolean volumeReady;
    private static int awaitingVolume;
    private static long until;
    private static volatile int serverClock;

    @SubscribeEvent
    public static void onServerClock(net.neoforged.neoforge.event.tick.ServerTickEvent.Post event) {
        if (event.getServer() instanceof IntegratedServer) serverClock = event.getServer().getTickCount();
    }
    /** Optional diagnostic installed by the flexible-volume test profile. Run on the server thread. */
    public static volatile java.util.function.ObjIntConsumer<ServerPlayer> sampleContact;
    public record BeamSnapshot(int count, int mask, long frame, long gameTick, String detail) {}
    public static volatile java.util.function.Supplier<BeamSnapshot> sampleBeams;
    private static int awaitingBeams, awaitingBeamMin;
    private static long awaitingBeamUntil;
    public static java.util.function.Function<String,java.util.concurrent.CompletableFuture<Void>> sampleShot;
    private static java.util.concurrent.CompletableFuture<Void> checkingShot;

    @SubscribeEvent
    public static void onTick(ClientTickEvent.Post event) {
        if (!Boolean.getBoolean("witherstorm.showcase")) return;
        Minecraft mc = Minecraft.getInstance();
        if (Boolean.getBoolean("witherstorm.guest")) {
            GuestShowcase.tick(mc);
            return;
        }
        if (!started) {
            if (!mc.isGameLoadFinished() || mc.getOverlay() != null || mc.level != null
                    || !(mc.screen instanceof TitleScreen || mc.screen instanceof AccessibilityOnboardingScreen)) return;
            started = true;
            mc.options.pauseOnLostFocus = false;
            mc.options.hideGui = true;
            mc.options.tutorialStep = TutorialSteps.NONE;
            mc.options.fov().set(48);
            mc.options.bobView().set(false);
            if (REOPEN != null) {
                LOG.info("[showcase] reopening {}", WORLD);
                mc.createWorldOpenFlows().openWorld(WORLD, mc::stop);
                return;
            }
            GameRules rules = new GameRules();
            rules.getRule(GameRules.RULE_DAYLIGHT).set(false, null);
            rules.getRule(GameRules.RULE_WEATHER_CYCLE).set(false, null);
            rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, null);
            LevelSettings settings = new LevelSettings(WORLD, GameType.CREATIVE, false, Difficulty.NORMAL,
                    true, rules, WorldDataConfiguration.DEFAULT);
            LOG.info("[showcase] creating {}", WORLD);
            mc.createWorldOpenFlows().createFreshLevel(WORLD, settings,
                    new WorldOptions(Long.getLong("showcase.seed", 1L), true, false),
                    WorldPresets::createNormalWorldDimensions, mc.screen);
            return;
        }

        // A custom dimension marks the new fixture world as experimental in 1.21.1.
        // Only handle the named showcase world's initial experimental prompt, and make a backup.
        if (REOPEN != null && !setupQueued && !backedUp && mc.screen instanceof BackupConfirmScreen screen
                && screen.getTitle().equals(Component.translatable("selectWorld.backupQuestion.experimental"))) {
            for (var widget : screen.children()) {
                if (widget instanceof Button button && button.getMessage().equals(
                        Component.translatable("selectWorld.backupJoinConfirmButton"))) {
                    backedUp = true;
                    LOG.info("[showcase] backing up test world {}", WORLD);
                    button.onPress();
                    return;
                }
            }
        }
        IntegratedServer server = mc.getSingleplayerServer();
        if (server == null || server.isPublished() || !WORLD.equals(server.getWorldData().getLevelName())
                || mc.level == null || mc.player == null) return;
        UUID id = mc.player.getUUID();
        if (lens!=null && (lens.level()!=mc.level || lens!=mc.getCameraEntity())) {
            lens=null;
            cameraTicks=0;
        }
        if (cameraTicks>0) {
            double u=(double)++cameraStep/cameraTicks;
            double v=u*u*(3-2*u);
            moveLens(lensFrom.lerp(nextFrom,v),lensAt.lerp(nextAt,v),false);
            if (cameraStep==cameraTicks) {
                lensFrom=nextFrom;
                lensAt=nextAt;
                cameraTicks=0;
            }
        } else if (lens!=null) {
            lens.setOldPosAndRot();
            lens.yHeadRotO=lens.getYHeadRot();
        }
        // This gates the script on the local game clock. Confirm the actual
        // server tick separately for each landing, especially after a stall.
        if (checkingShot!=null) {
            if (!checkingShot.isDone()) return;
            try { checkingShot.join(); }
            catch (RuntimeException failure) {
                LOG.error("[showcase] native projectile check failed",failure);
                mc.stop();
                return;
            }
            checkingShot=null;
        }
        if (mc.level.getGameTime()<until) return;
        if (awaitingVolume > 0) {
            if (!volumeReady) {
                if (--awaitingVolume == 0) {
                    LOG.error("[showcase] timed out waiting for a real volume snapshot");
                    mc.stop();
                }
                return;
            }
            awaitingVolume = 0;
            LOG.info("[showcase] volume ready");
        }
        if (awaitingBeams > 0) {
            var snap = sampleBeams == null ? null : sampleBeams.get();
            if (snap != null && snap.count() >= awaitingBeamMin) {
                LOG.info("[showcase] BEAMS_READY count={} mask={} frame={} tick={} detail={}",
                        snap.count(), snap.mask(), snap.frame(), snap.gameTick(), snap.detail());
                awaitingBeams = 0;
                awaitingBeamMin = 0;
                delay = 0;
            } else if (mc.level.getGameTime() >= awaitingBeamUntil || --awaitingBeams == 0) {
                LOG.error("[showcase] timed out waiting for >= {} active beams (last={})",
                        awaitingBeamMin, snap);
                awaitingBeams = 0;
                mc.stop();
                return;
            } else {
                return;
            }
        }
        if (waitingGuest > 0) {
            if (!guestPresent) {
                server.execute(() -> guestPresent = server.getPlayerList().getPlayerByName("FlexGuest") != null);
                if (--waitingGuest == 0) {
                    LOG.error("[showcase] guest did not join");
                    mc.stop();
                }
                return;
            }
            waitingGuest = 0;
            delay = 55;
        }
        if (mc.screen instanceof net.minecraft.client.gui.screens.DeathScreen) {
            LOG.error("[showcase] player died in test world {} at {}",WORLD,mc.player.position());
            mc.stop();
            return;
        }
        if (tracing && traceTick++ % 4 == 0) trace(mc, server, id, traceTick - 1);
        if (walkLeft > 0) {
            if ((walkEast ? mc.player.getX() < walkEnd : mc.player.getX() > walkEnd) && --walkLeft > 0) return;
            mc.options.keyUp.setDown(false);
            if (walkLeft <= 0) LOG.error("[showcase] walk timeout at {}",mc.player.position());
            walkLeft = 0;
            delay = 7;
        }
        if (mc.screen != null && !(mc.screen instanceof net.minecraft.client.gui.screens.inventory.ContainerScreen)
                && !(mc.screen instanceof net.minecraft.client.gui.screens.inventory.FurnaceScreen)) return;
        if (!setupQueued) {
            setupQueued = true;
            delay = 80;
            if (!Boolean.getBoolean("witherstorm.legacy")) {
                root = mc.player.position();
                LOG.info("[showcase] ready at {}", root);
                return;
            }
            server.execute(() -> {
                ServerPlayer player = server.getPlayerList().getPlayer(id);
                if (player == null) return;
                ServerLevel level = player.serverLevel();
                level.setDayTime(10500);
                level.setWeatherParameters(100000, 0, false, false);
                Vec3 base = findClearing(level, player.blockPosition());
                camera(player, base, 9, 6, 25, 6, 7, 0);
                BlockPos pos = BlockPos.containing(base);
                String spawn = "tendril spawn " + pos.getX() + " " + pos.getY() + " " + pos.getZ();
                LOG.info("[showcase] /{}", spawn);
                server.getCommands().performPrefixedCommand(player.createCommandSourceStack(), spawn);
                root = base;
            });
            return;
        }
        if (root == null || delay-- > 0) return;
        delay = 3;
        try {
            if (!Files.isRegularFile(SCRIPT)) return;
            var lines = Files.readAllLines(SCRIPT);
            if (cursor >= lines.size()) return;
            String line = lines.get(cursor++).trim();
            if (line.isEmpty() || line.startsWith("#")) return;
            LOG.info("[showcase] {} {}", cursor, line);
            String[] args = line.split("\\s+");
            switch (args[0]) {
                case "origin" -> root = new Vec3(Double.parseDouble(args[1]),
                        Double.parseDouble(args[2]), Double.parseDouble(args[3]));
                case "lens","glide" -> {
                    boolean glide=args[0].equals("glide");
                    int k=glide ? 2:1;
                    nextFrom=root.add(Double.parseDouble(args[k]),Double.parseDouble(args[k+1]),Double.parseDouble(args[k+2]));
                    nextAt=root.add(Double.parseDouble(args[k+3]),Double.parseDouble(args[k+4]),Double.parseDouble(args[k+5]));
                    if (glide) {
                        if (lens==null || cameraTicks>0) throw new IllegalStateException("Start from a stationary lens");
                        cameraStep=0;
                        cameraTicks=Math.max(1,Integer.parseInt(args[1]));
                    } else {
                        cameraTicks=0;
                        if (lens==null) lens=new net.minecraft.world.entity.decoration.ArmorStand(mc.level,0,0,0);
                        moveLens(lensFrom=nextFrom,lensAt=nextAt,true);
                        mc.setCameraEntity(lens);
                    }
                }
                case "attach" -> mc.setCameraEntity(mc.player);
                case "cam" -> {
                    if (lens!=null) mc.setCameraEntity(mc.player);
                    double[] v = new double[6];
                    for (int i = 0; i < 6; i++) v[i] = Double.parseDouble(args[i + 1]);
                    Vec3 base = root;
                    server.execute(() -> {
                        var player = server.getPlayerList().getPlayer(id);
                        if (player != null) camera(player, base, v[0], v[1], v[2], v[3], v[4], v[5]);
                    });
                }
                case "fov" -> mc.options.fov().set(Integer.parseInt(args[1]));
                case "turn" -> {
                    mc.player.setYRot(Float.parseFloat(args[1]));
                    mc.player.setYHeadRot(mc.player.getYRot());
                    mc.player.setXRot(Float.parseFloat(args[2]));
                }
                case "back" -> mc.options.keyDown.setDown(args[1].equals("on"));
                case "walkWest", "walkEast" -> {
                    walkEast = args[0].equals("walkEast");
                    walkEnd = Double.parseDouble(args[1]);
                    walkLeft = Integer.parseInt(args[2]);
                    mc.options.keyUp.setDown(true);
                }
                case "look" -> {
                    var target = root.add(Double.parseDouble(args[1]),Double.parseDouble(args[2]),Double.parseDouble(args[3]));
                    var delta = target.subtract(mc.player.getEyePosition());
                    mc.player.setYRot((float)Math.toDegrees(Math.atan2(-delta.x,delta.z)));
                    mc.player.setYHeadRot(mc.player.getYRot());
                    mc.player.setXRot((float)Math.toDegrees(-Math.atan2(delta.y,delta.horizontalDistance())));
                }
                case "left" -> mc.options.keyLeft.setDown(args[1].equals("on"));
                case "right" -> mc.options.keyRight.setDown(args[1].equals("on"));
                case "feet" -> {
                    double x = Double.parseDouble(args[1]);
                    double y = Double.parseDouble(args[2]);
                    double z = Double.parseDouble(args[3]);
                    float yaw = Float.parseFloat(args[4]);
                    float pitch = Float.parseFloat(args[5]);
                    server.execute(() -> {
                        var player = server.getPlayerList().getPlayer(id);
                        if (player == null) return;
                        player.getAbilities().flying = false;
                        player.onUpdateAbilities();
                        player.connection.teleport(x, y, z, yaw, pitch);
                    });
                }
                case "forward" -> mc.options.keyUp.setDown(args[1].equals("on"));
                case "trace" -> {
                    tracing = args[1].equals("on");
                    traceTick = 0;
                }
                case "use" -> net.minecraft.client.KeyMapping.click(mc.options.keyUse.getKey());
                case "view" -> mc.getEntityRenderDispatcher().setRenderHitBoxes(args[1].equals("bare"));
                case "close" -> mc.player.closeContainer();
                case "supply" -> {
                    if (mc.gameMode != null && mc.player.containerMenu instanceof net.minecraft.world.inventory.ChestMenu menu) {
                        for (var slot : menu.slots) {
                            if (slot.container == mc.player.getInventory() && slot.getItem().is(net.minecraft.world.item.Items.COBBLESTONE)) {
                                mc.gameMode.handleInventoryMouseClick(menu.containerId, slot.index, 0,
                                    net.minecraft.world.inventory.ClickType.QUICK_MOVE, mc.player);
                                break;
                            }
                        }
                    }
                }
                case "attack" -> net.minecraft.client.KeyMapping.click(mc.options.keyAttack.getKey());
                case "select" -> mc.player.getInventory().selected = Integer.parseInt(args[1]);
                case "dig" -> {
                    boolean down = args[1].equals("on");
                    mc.options.keyAttack.setDown(down);
                    if (down) net.minecraft.client.KeyMapping.click(mc.options.keyAttack.getKey());
                }
                case "jump" -> mc.options.keyJump.setDown(args[1].equals("on"));
                case "smelted" -> {
                    if (mc.gameMode != null && mc.player.containerMenu instanceof net.minecraft.world.inventory.FurnaceMenu menu) {
                        var result = menu.getSlot(2);
                        if (result.hasItem())
                            mc.gameMode.handleInventoryMouseClick(menu.containerId, result.index, 0,
                                    net.minecraft.world.inventory.ClickType.QUICK_MOVE, mc.player);
                    }
                }
                case "sneak" -> mc.options.keyShift.setDown(args[1].equals("on"));
                case "take" -> {
                    if (mc.gameMode != null && mc.player.containerMenu instanceof net.minecraft.world.inventory.ChestMenu menu) {
                        for (var slot : menu.slots) {
                            if (slot.container != mc.player.getInventory() && slot.hasItem()) {
                                mc.gameMode.handleInventoryMouseClick(menu.containerId, slot.index, 0,
                                        net.minecraft.world.inventory.ClickType.QUICK_MOVE, mc.player);
                                break;
                            }
                        }
                    }
                }
                case "hud" -> mc.options.hideGui = !args[1].equals("on");
                case "peer" -> GuestShowcase.host(server,args[1]);
                case "pair" -> server.execute(() -> GuestShowcase.inspect(server));
                case "track" -> tracked = args[1].equals("off") ? null
                        : new Vec3(Double.parseDouble(args[1]),Double.parseDouble(args[2]),Double.parseDouble(args[3]));
                case "audit" -> audit++;
                case "awaitGuest" -> {
                    waitingGuest = 1800;
                    guestPresent = false;
                }
                case "inspect" -> server.execute(() -> {
                    var player = server.getPlayerList().getPlayer(id);
                    if (player == null) return;
                    var inv = player.getInventory();
                    var b = new StringBuilder();
                    for (int i = 0; i < inv.getContainerSize(); i++) {
                        var stack = inv.getItem(i);
                        if (!stack.isEmpty()) b.append(" ").append(i).append("=").append(stack)
                                .append("/").append(stack.getDamageValue());
                    }
                    var p = new BlockPos(Integer.parseInt(args[1]),Integer.parseInt(args[2]),Integer.parseInt(args[3]));
                    LOG.info("[showcase] INSPECT at={} pos={} state={} menu={} inv={}",
                            player.position(),p.toShortString(),player.level().getBlockState(p),
                            player.containerMenu.getClass().getName(),b);
                });
                case "realwait" -> until=mc.level.getGameTime()+Integer.parseInt(args[1]);
                case "waitbeams" -> {
                    awaitingBeamMin = Integer.parseInt(args[1]);
                    int ticks = Integer.parseInt(args[2]);
                    awaitingBeamUntil = mc.level.getGameTime() + ticks;
                    awaitingBeams = Math.max(ticks * 4, 240);
                }
                case "draftAudit" -> System.setProperty("witherstorm.draftAudit",args[1]);
                case "until" -> until=Long.parseLong(args[1]);
                case "wait" -> delay = Integer.parseInt(args[1]);
                case "awaitRig" -> awaitingVolume = 1200;
                case "stall" -> {
                    // This local-only test holds the render thread while the real server advances.
                    // Never fake an input packet or alter a world tick to manufacture a batch.
                    int count = Integer.parseInt(args[1]);
                    if (count < 1 || count > 32) throw new IllegalArgumentException("Expected 1..32 ticks");
                    int begin = serverClock;
                    long start = System.nanoTime();
                    while (serverClock-begin < count && System.nanoTime()-start < 3_000_000_000L
                            && !Thread.currentThread().isInterrupted())
                        java.util.concurrent.locks.LockSupport.parkNanos(1_000_000L);
                    LOG.info("[showcase] STALL requested={} elapsed={} ms={}",
                            count,serverClock-begin,(System.nanoTime()-start)/1_000_000L);
                }
                case "shotUv" -> {
                    if (sampleShot==null) throw new IllegalStateException("Needs the flex showcase");
                    checkingShot=sampleShot.apply(args[1]);
                }
                case "shot" -> {
                    var camera=mc.gameRenderer.getMainCamera();
                    LOG.info("[showcase] VIEW {} fps={} pos={} yaw={} pitch={}",args[1],mc.getFps(),camera.getPosition(),camera.getYRot(),camera.getXRot());
                    var snap = sampleBeams == null ? null : sampleBeams.get();
                    if (snap != null) {
                        LOG.info("[showcase] SHOT_BEAMS {} count={} mask={} frame={} tick={} detail={}",
                                args[1], snap.count(), snap.mask(), snap.frame(), snap.gameTick(), snap.detail());
                    }
                    if (!args[1].matches("[a-zA-Z0-9_-]+")) throw new IllegalArgumentException("Expected filename stem");
                    Screenshot.grab(mc.gameDirectory, args[1] + ".png", mc.getMainRenderTarget(),
                            result -> LOG.info("[showcase] {}", result.getString()));
                }
                case "toggleShaders" -> {
                    for (var k : mc.options.keyMappings)
                        if (k.getName().contains("toggleShaders")) net.minecraft.client.KeyMapping.click(k.getKey());
                }
                case "clientcmd" -> mc.player.connection.sendCommand(line.substring(10));
                case "quit" -> mc.stop();
                default -> {
                    if (line.startsWith("/")) server.execute(() -> {
                        ServerPlayer p = server.getPlayerList().getPlayer(id);
                        if (p != null) server.getCommands().performPrefixedCommand(p.createCommandSourceStack(), line.substring(1));
                    });
                }
            }
        } catch (Exception e) {
            LOG.warn("[showcase] invalid director input", e);
        }
    }

    private static void trace(Minecraft mc, IntegratedServer server, UUID id, int sample) {
        var client = mc.player;
        Vec3 pos = client.position();
        boolean grounded = client.onGround();
        boolean climbing = client.onClimbable();
        boolean forward = mc.options.keyUp.isDown();
        long clientTime = mc.level.getGameTime();
        // Snapshot each side on its own thread. The two game clocks can differ.
        server.execute(() -> {
            var player = server.getPlayerList().getPlayer(id);
            if (player == null) return;
            Vec3 remote = player.position();
            LOG.info("[showcase] TRACE tick={} forward={} ct={} cx={} cy={} cz={} cg={} climbC={} st={} sx={} sy={} sz={} sg={} climbS={}",
                sample, forward, clientTime, pos.x, pos.y, pos.z, grounded, climbing,
                player.serverLevel().getGameTime(), remote.x, remote.y, remote.z, player.onGround(), player.onClimbable());
            var contact = sampleContact;
            if (contact != null) contact.accept(player,sample);
        });
    }

    private static Vec3 findClearing(ServerLevel level, BlockPos center) {
        int bestScore = Integer.MIN_VALUE;
        BlockPos best = center;
        for (int x = center.getX() - 64; x <= center.getX() + 64; x += 4) {
            for (int z = center.getZ() - 64; z <= center.getZ() + 64; z += 4) {
                if (!level.hasChunk(x >> 4, z >> 4)) continue;
                int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
                BlockPos pos = new BlockPos(x, y, z);
                if (!level.getBlockState(pos.below()).is(Blocks.GRASS_BLOCK)) continue;
                int score = 0;
                for (int i = -4; i <= 16; i += 4) {
                    for (int j = -4; j <= 28; j += 4) {
                        if (!level.hasChunk((x + i) >> 4, (z + j) >> 4)) {
                            score -= 20;
                            continue;
                        }
                        int h = level.getHeight(Heightmap.Types.MOTION_BLOCKING, x + i, z + j);
                        score -= Math.abs(h - y);
                        if (h > y + 3) score -= 30;
                        if (level.getBlockState(new BlockPos(x + i, h - 1, z + j)).is(Blocks.GRASS_BLOCK)) score += 4;
                    }
                }
                if (score > bestScore) {
                    bestScore = score;
                    best = pos;
                }
            }
        }
        return Vec3.atBottomCenterOf(best);
    }

    private static void moveLens(Vec3 eye, Vec3 target, boolean cut) {
        Vec3 line=target.subtract(eye);
        float yaw=(float)Math.toDegrees(Math.atan2(-line.x,line.z));
        float pitch=(float)Math.toDegrees(Math.atan2(-line.y,line.horizontalDistance()));
        lens.setOldPosAndRot();
        lens.setPos(eye.x,eye.y-lens.getEyeHeight(),eye.z);
        lens.setYRot(lens.getYRot()+net.minecraft.util.Mth.wrapDegrees(yaw-lens.getYRot()));
        lens.yHeadRotO=lens.getYHeadRot();
        lens.setYHeadRot(lens.getYRot());
        if (cut) lens.yHeadRotO=lens.getYHeadRot();
        lens.setXRot(pitch);
        if (cut) lens.setOldPosAndRot();
    }

    private static void camera(ServerPlayer p, Vec3 base, double x, double y, double z, double tx, double ty, double tz) {
        Vec3 eye = base.add(x, y, z);
        float yaw = (float) Math.toDegrees(Math.atan2(x - tx, tz - z));
        float pitch = (float) Math.toDegrees(Math.atan2(y - ty, Math.hypot(tx - x, tz - z)));
        p.getAbilities().flying = true;
        p.onUpdateAbilities();
        p.connection.teleport(eye.x, eye.y - p.getEyeHeight(), eye.z, yaw, pitch);
    }
}
