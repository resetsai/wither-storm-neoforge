package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.RedstoneLampBlock;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;

/** Disposable integrated-server fixture. Published grids have static shapes and no block entities. */
@EventBusSubscriber(modid="witherstorm",value=Dist.CLIENT)
public final class TwinView {
    private static final Logger LOG = LogUtils.getLogger();
    private static final BlockPos SITE = new BlockPos(256,144,256), BASE = new BlockPos(74,180,157);
    private static final Vec3 PIVOT = Vec3.atLowerCornerOf(BASE).add(6,.5,3);
    private static final BlockPos LEFT = new BlockPos(-25,1,2), RIGHT = new BlockPos(36,1,2);
    private static final BlockPos STOP = BASE.offset(-28,-2,9);
    private static final BlockPos TOP = STOP.offset(1,7,0);

    // One writer. A render frame cannot see mismatched materials and pose endpoints.
    private record View(CellGrid cells, Lattice from, Lattice to, int tick, String mode, boolean blocked) {}
    private static volatile View published;
    private static Session session;
    private static FlexRenderer.Mesh mesh;
    private static String rendered;
    private static boolean braked;

    private static boolean host(CommandSourceStack src) {
        var p = src.getPlayer();
        return src.hasPermission(2) && p != null && src.getServer() instanceof IntegratedServer s && !s.isPublished()
                && s.isSingleplayerOwner(p.getGameProfile()) && s.getPlayerCount()==1
                && s.getWorldData().getLevelName().startsWith("Showcase-") && p.serverLevel()==s.overworld();
    }

    @SubscribeEvent
    public static void register(RegisterCommandsEvent e) {
        if (!Boolean.getBoolean("witherstorm.heightProbe") || !Boolean.getBoolean("witherstorm.showcase")
                || !Boolean.getBoolean("witherstorm.twinProbe") || System.getProperty("witherstorm.reopen") != null) return;
        var cmd = Commands.literal("twinview").requires(TwinView::host);
        for (String action : new String[]{"install","curl","split","zero","wall","clear","dark","light","status","off"})
            cmd.then(Commands.literal(action).executes(c -> {
                var s = (IntegratedServer)c.getSource().getServer();
                if (action.equals("install") && session==null && FlexRig.find(s.overworld())==null) {
                    var level = s.getLevel(Workshop.KEY);
                    if (level == null) return 0;
                    session = new Session(s.overworld(),level);
                    return 1;
                }
                if (session==null || session.world.getServer()!=s) return 0;
                if (action.equals("off")) {
                    session.close();
                    return 1;
                }
                if (session.motor==null) return 0;
                return session.command(action) ? 1 : 0;
            }));
        e.getDispatcher().register(cmd);
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post e) {
        var t = session;
        if (t==null || e.getServer()!=t.world.getServer()) return;
        try {
            if (!(e.getServer() instanceof IntegratedServer s) || s.isPublished() || s.getPlayerCount()!=1
                    || FlexRig.find(t.world)!=null) t.close();
            else t.tick();
        } catch (RuntimeException ex) {
            LOG.error("FLEX_TWIN_VIEW_FAIL",ex);
            if (session==t) t.close();
        }
    }

    @SubscribeEvent
    public static void stop(ServerStoppingEvent e) {
        if (session!=null && session.world.getServer()==e.getServer()) session.close();
    }

    private record Ticket(ServerLevel level, ChunkPos chunk) {}

    private static final class Session {
        final ServerLevel world, grid;
        final ArrayList<Ticket> owned = new ArrayList<>();
        int age, time, held, sampleUntil;
        CellGrid cells;
        TwinMotor motor;
        TwinPose target = TwinPose.target(PIVOT,0,0,0,0);
        String mode = "zero";
        boolean wall;

        Session(ServerLevel world, ServerLevel grid) {
            this.world = world;
            this.grid = grid;
        }

        void force(ServerLevel level, BlockPos low, BlockPos high) {
            for (int x = low.getX()>>4; x <= high.getX()>>4; x++)
                for (int z = low.getZ()>>4; z <= high.getZ()>>4; z++)
                    if (level.setChunkForced(x,z,true)) owned.add(new Ticket(level,new ChunkPos(x,z)));
        }

        void put(int x,int y,int z,Block block) {
            grid.setBlockAndUpdate(SITE.offset(x,y,z),block.defaultBlockState());
        }

        // Two test decks with deliberately different rows of ribs. Original shell materials only.
        void deck(boolean left) {
            var plate = ShellBlocks.PLATE.get();
            var vein = ShellBlocks.VEIN.get();
            var node = ShellBlocks.NODE.get();
            for (int d=0; d<32; d++) {
                int x = left ? -1-d : 12+d;
                int phase = (d+(left ? 0 : 3))%7;
                int width = d<6 ? 3 : d<27 ? 2 : 1;
                for (int z=3-width; z<3+width; z++) put(x,0,z,z==(left?2:3) && phase<3 ? vein : plate);
                if (d<29) put(x,-1,left?2:3,phase==1 ? vein : plate);
                if (d<27) {
                    int rim = left ? 4 : 1;
                    put(x,1,rim,phase==0 ? node : phase<3 ? vein : plate);
                    if (phase==0 || phase==1) put(x,2,rim,phase==0 ? plate : vein);
                    if (phase>=3 && phase<=5) put(x,-1,5-rim,phase==4 ? node : vein);
                }
                if (d==30) put(x,1,left?3:2,node);
            }
            var control = left ? LEFT : RIGHT;
            put(control.getX(),1,3,Blocks.REDSTONE_LAMP);
            if (!left) put(control.getX()+1,1,2,Blocks.REDSTONE_LAMP);
            grid.setBlockAndUpdate(SITE.offset(control),Blocks.LEVER.defaultBlockState()
                    .setValue(LeverBlock.FACE,AttachFace.FLOOR).setValue(LeverBlock.POWERED,true));
        }

        void install() {
            for (var p : BlockPos.betweenClosed(SITE.offset(TwinPose.MIN),SITE.offset(TwinPose.MAX)))
                if (!grid.isEmptyBlock(p) || grid.getBlockEntity(p)!=null)
                    throw new IllegalStateException("Occupied experiment volume "+p);
            Workshop.install(grid,SITE,false);
            deck(true);
            deck(false);
            power(new BlockPos(3,1,1),true);
            read();
            motor = new TwinMotor(world,cells,PIVOT);
            LOG.info("FLEX_TWIN_VIEW_INSTALL grid={} site={} pivot={} blocks={} tickets={}",
                    grid.dimension().location(),SITE,PIVOT,cells.occupied().size(),owned.size());
        }

        void power(BlockPos lever, boolean on) {
            var pos = SITE.offset(lever);
            grid.setBlockAndUpdate(pos,grid.getBlockState(pos).setValue(LeverBlock.POWERED,on));
            sampleUntil = time+25;
        }

        void read() {
            cells = CellGrid.of(TwinPose.MIN,TwinPose.MAX,p -> grid.getBlockState(SITE.offset(p)));
        }

        boolean barrier(boolean add) {
            if (wall==add) return false;
            if (add) {
                for (var p : BlockPos.betweenClosed(STOP,TOP))
                    if (!world.isEmptyBlock(p) || world.getBlockEntity(p)!=null) return false;
                var scene = motor.projected();
                if (SweepGuard.hits(scene,scene,AABB.encapsulatingFullBlocks(STOP,TOP),Vec3.ZERO)) return false;
            }
            wall = add;
            for (var p : BlockPos.betweenClosed(STOP,TOP)) {
                var block = p.getY()==TOP.getY() ? Blocks.SHROOMLIGHT : Blocks.ORANGE_CONCRETE;
                if (add) world.setBlockAndUpdate(p.immutable(),block.defaultBlockState());
                else if (world.getBlockState(p).is(block)) world.removeBlock(p.immutable(),false);
            }
            LOG.info("FLEX_TWIN_VIEW_WALL tick={} add={} leftOnly={}",time,add,STOP);
            return true;
        }

        boolean command(String action) {
            switch (action) {
                case "wall" -> { return barrier(true); }
                case "clear" -> { return barrier(false); }
                case "dark","light" -> power(LEFT,action.equals("light"));
                case "status" -> report();
                case "curl","split","zero" -> {
                    mode = action;
                    target = switch (action) {
                        case "curl" -> TwinPose.target(PIVOT,-31,11,-31,11);
                        case "split" -> TwinPose.target(PIVOT,-31,11,30,-12);
                        default -> TwinPose.target(PIVOT,0,0,0,0);
                    };
                }
                default -> { return false; }
            }
            return true;
        }

        boolean lit(BlockPos lamp) {
            return grid.getBlockState(SITE.offset(lamp)).getValue(RedstoneLampBlock.LIT);
        }

        void report() {
            var map = motor.frame().map;
            var raw = motor.measured();
            LOG.info("FLEX_TWIN_VIEW_STATE tick={} mode={} blocked={} held={} maxPivotError={} left={} right={} raw={}/{} lamps={}/{}/{}/{}",
                    time,mode,motor.obstacle(),held,motor.error(),map.project(-32,.5,3),map.project(44,.5,3),
                    raw.left().yaw(),raw.right().yaw(),lit(LEFT.south()),lit(RIGHT.south()),lit(RIGHT.east()),lit(new BlockPos(8,1,1)));
        }

        void tick() {
            if (++age==1) {
                force(world,BASE.offset(-38,-2,-17),BASE.offset(50,9,23));
                force(grid,SITE.offset(TwinPose.MIN),SITE.offset(TwinPose.MAX));
            }
            if (motor==null) {
                if (age>500) throw new IllegalStateException("Experiment chunks not ticking");
                for (var t : owned)
                    if (!t.level.isPositionEntityTicking(t.chunk.getMiddleBlockPosition(150))) return;
                install();
            }
            time++;
            if (time<=sampleUntil && cells.occupied().stream().anyMatch(c ->
                    grid.getBlockState(SITE.offset(c.pos()))!=c.state())) read();
            var old = motor.frame();
            var frame = motor.advance(cells,target);
            boolean blocked = motor.obstacle()!=null;
            if (blocked && frame!=old) throw new IllegalStateException("Partial movement during stop");
            published = new View(cells,old.map,frame.map,time,mode,blocked);
            if (blocked) {
                if (++held==1) report();
            } else if (held!=0) {
                report();
                held = 0;
            }
            if (time%80==0) report();
        }

        void close() {
            published = null;
            session = null;
            try {
                if (wall) barrier(false);
                if (motor!=null) motor.close();
            } finally {
                for (var t : owned) t.level.setChunkForced(t.chunk.x,t.chunk.z,false);
            }
            LOG.info("FLEX_TWIN_VIEW_CLOSE tick={} live={} released={}",time,motor!=null && motor.live(),owned.size());
        }
    }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent e) {
        if (e.getStage()!=RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        var v = published;
        var mc = Minecraft.getInstance();
        if (v==null || mc.level==null || mc.level.dimension()!=Level.OVERWORLD
                || mc.getSingleplayerServer()==null || mc.getSingleplayerServer().isPublished()) {
            clear();
            return;
        }
        if (mesh==null || mesh.cells!=v.cells) mesh = new FlexRenderer.Mesh(mc,v.cells);
        float partial = e.getPartialTick().getGameTimeDeltaPartialTick(false);
        var map = v.from.between(v.to,partial);
        var eye = e.getCamera().getPosition();
        mesh.prepare(map,eye,Map.of(),partial);
        var buffers = mc.renderBuffers().bufferSource();
        var blocks = RenderType.entityCutoutNoCull(TextureAtlas.LOCATION_BLOCKS);
        var chests = RenderType.entityCutoutNoCull(Sheets.CHEST_SHEET);
        mesh.draw(mc,e.getPoseStack().last(),mesh.faces,buffers.getBuffer(blocks),eye,false);
        buffers.endBatch(blocks);
        mesh.draw(mc,e.getPoseStack().last(),mesh.chests,buffers.getBuffer(chests),eye,false);
        buffers.endBatch(chests);
        if (!v.mode.equals(rendered) || braked!=v.blocked) {
            rendered = v.mode;
            braked = v.blocked;
            LOG.info("FLEX_TWIN_VIEW_DRAW tick={} mode={} brake={} blocks={} triangles={}",
                    v.tick,rendered,braked,mesh.cells.occupied().size(),mesh.faces.size()+mesh.chests.size());
        }
    }

    @SubscribeEvent
    public static void reload(ModelEvent.BakingCompleted e) { clear(); }

    @SubscribeEvent
    public static void leave(ClientPlayerNetworkEvent.LoggingOut e) { clear(); }

    private static void clear() {
        mesh = null;
        rendered = null;
    }
}
