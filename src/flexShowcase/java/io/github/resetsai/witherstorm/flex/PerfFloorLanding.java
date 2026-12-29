package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.util.UUID;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Isolated integrated-server probe. Exactly one initial drop per explicit command.
 * Subsequent movement is entirely ordinary simulation and recorded user input. */
@EventBusSubscriber(modid="witherstorm",value=net.neoforged.api.distmarker.Dist.CLIENT)
public final class PerfFloorLanding {
    private static volatile UUID player,item;
    private static volatile long start;
    private static final BlockPos JAW=new BlockPos(2,-579,993);
    private static final BlockPos ARM=new BlockPos(-949,-334,245);
    private static volatile BlockPos mark=JAW;

    private static Vec3 top(StormSupport s,BlockPos mark) {
        return s.corner(mark,2).lerp(s.corner(mark,7),.5);
    }

    static boolean allowed(CommandSourceStack src) {
        return src.hasPermission(2) && src.getPlayer()!=null
                && src.getServer() instanceof IntegratedServer host
                && host.isSingleplayerOwner(src.getPlayer().getGameProfile()) && !host.isPublished()
                && host.getWorldData().getLevelName().startsWith("Showcase-")
                && src.getLevel()==host.overworld();
    }

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("stormfoot")
                .requires(PerfFloorLanding::allowed)
                .executes(ctx->place(ctx.getSource(),JAW))
                .then(Commands.literal("arm").executes(ctx->place(ctx.getSource(),ARM)))
                .then(Commands.literal("visit").executes(ctx->visit(ctx.getSource())))
                .then(Commands.literal("high").executes(ctx->visit(ctx.getSource(),3,13.5)))
                .then(Commands.literal("focus").executes(ctx->visit(ctx.getSource(),5,4.1)))
                .then(Commands.literal("visitTouch").executes(ctx->{
                    var src=ctx.getSource();
                    if (Boolean.getBoolean("witherstorm.chaseCamera")) {
                        var mc=net.minecraft.client.Minecraft.getInstance();
                        mc.execute(()->{
                            mc.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_BACK);
                            LogUtils.getLogger().info("FOOT_CAMERA actual={}",mc.options.getCameraType());
                        });
                    }
                    int result=visit(src);
                    // Asking on the same clock avoids selecting a face that has
                    // overtaken the camera. No alternate lease admission path.
                    if (result==1) src.getServer().getCommands().performPrefixedCommand(src,"flex storm window touch");
                    return result;
                }))
                .then(Commands.literal("trench").executes(ctx->trench(ctx.getSource(),1,3)))
                .then(Commands.literal("wide").executes(ctx->trench(ctx.getSource(),2,7))));
    }

    // The operator approaches in creative flight once. Never move a rider to
    // "fix" a missed floor, never hold the source chunks from the probe.
    private static int visit(CommandSourceStack src) {
        return visit(src,3,4.1);
    }

    // Pre-drop positioning only. A high approach avoids collecting an
    // unrelated contact while the cold source columns are becoming ready.
    private static int visit(CommandSourceStack src,int north,double height) {
        var world=src.getLevel();
        var stage=world.getDataStorage().get(StormStage.FACTORY,StormStage.FILE);
        if (stage==null) throw new IllegalStateException("Stage not loaded");
        var data=stage.save(new net.minecraft.nbt.CompoundTag(),world.registryAccess());
        var work=StormStage.currentWork(world,data.getUUID("Id"),data.getLong("Epoch"));
        if (work==null || data.getInt("Divisor")!=1 || !src.getPlayer().isCreative())
            throw new IllegalStateException("Missing current 1:1 pose");
        var origin=BlockPos.of(data.getLong("Origin"));
        var frame=work.frame();
        var at=Vec3.atBottomCenterOf(ARM.north(north)).add(0,1,0);
        var pos=frame.project(frame.rig().bind(2,at.x,at.y,at.z),new org.joml.Vector3d(at.x,at.y,at.z));
        var player=src.getPlayer();
        player.getAbilities().flying=true;
        player.onUpdateAbilities();
        player.connection.teleport(origin.getX()+pos.x(),origin.getY()+pos.y()+height,origin.getZ()+pos.z(),180,55);
        LogUtils.getLogger().info("FOOT_VISIT t={} pos={}",world.getGameTime(),player.position());
        return 1;
    }

    private record Pose(long tick,StormSupport sample,CellGrid material,SurfaceMotion surface) {
        boolean matches(StormSupport s) {
            return s.sameStream(sample);
        }
    }
    // Different actors can stand on distinct charts at the same tick.
    // Never discard one observer's accepted history when the other crosses.
    private static final java.util.Deque<Pose> feet=new java.util.ArrayDeque<>();
    private static final java.util.Deque<Pose> stone=new java.util.ArrayDeque<>();

    private static String contact(StormSupport s,net.minecraft.world.entity.Entity actor) {
        boolean dropped=actor.getUUID().equals(item);
        var poses=dropped?stone:feet;
        if (s==null || s.cells().site==null) {
            poses.clear();
            return "-";
        }
        if (!poses.isEmpty() && (!poses.peekFirst().matches(s) || s.tick()<poses.peekFirst().tick()
                || s.tick()>poses.peekFirst().tick()+1)) poses.clear();
        if (poses.isEmpty()) {
            LogUtils.getLogger().info("FOOT_SOURCE actor={} time={} site={} revision={} token={}",
                    dropped?"item":"server",s.tick(),s.cells().site.toShortString(),s.revision(),actor.getId());
        }
        if (poses.isEmpty() || poses.peekFirst().tick()!=s.tick()) {
            // Reuse only the immutable material. Never reuse a prior deformation.
            var cells=poses.isEmpty()?StormFloor.material(s):poses.peekFirst().material();
            if (cells==null) return "-";
            var surface=new SurfaceMotion(new ContactGrid<>(cells,new StormChart(s,cells)));
            poses.addFirst(new Pose(s.tick(),s,cells,surface));
            while (poses.size()>4) poses.removeLast();
        }
        // A server-side player position can still correspond to an earlier
        // packet. Report which chart matched instead of inventing contact.
        var box=actor.getBoundingBox();
        for (var pose:poses) {
            if (s.tick()-pose.tick()>3 || s.tick()<pose.tick()) continue;
            var hit=pose.surface().support(box,.025,.025);
            if (hit!=null && !pose.surface().intersects(box.deflate(1.e-6))) {
                if (!dropped) LogUtils.getLogger().info(
                        "FOOT_PLANE time={} at={} token={} revision={} grounded={} error={} local={} group={} state={}",
                        s.tick(),pose.tick(),actor.getId(),s.revision(),actor.onGround(),
                        box.minY-hit.point().y,hit.local(),s.group(hit.cell()),s.realState(hit.cell()));
                return hit.cell().toShortString()+"@"+pose.tick();
            }
        }
        return "-";
    }

    private static int trench(CommandSourceStack src,int radius,int depth) {
        var world=src.getLevel();
        var support=StormSupport.at(world,src.getPlayer().position());
        if (support==null || support.frame().action()==null || support.state(ARM.east(3))<=0)
            throw new IllegalStateException("Missing real walk surface");
        for (var c:BlockPos.betweenClosed(ARM.offset(-radius,0,-depth),ARM.offset(radius,0,-2)))
            if (!support.includes(c) || support.state(c)!=0 || support.state(c.below())<=0)
                throw new IllegalStateException("Missing real trench "+c);
        var cow=net.minecraft.world.entity.EntityType.COW.create(world);
        if (cow==null) return 0;
        cow.setPos(top(support,ARM.east(3)).add(0,.60,0));
        cow.addTag("landing_sample");
        if (!world.addFreshEntity(cow)) return 0;
        return place(src,ARM);
    }

    private static int place(CommandSourceStack src,BlockPos goal) {
        var level=src.getLevel();
        var p=src.getPlayer();
        var s=StormSupport.at(level,p.position());
        mark=goal;
        feet.clear();
        stone.clear();
        if (s==null || s.frame().action()==null || s.state(mark)<=0 || s.state(mark.above())!=0
                || s.state(mark.west(2))<=0 || s.state(mark.west(2).above())!=0)
            throw new IllegalStateException("Missing real floor");
        var pos=top(s,mark).add(0,.70,0);
        var other=top(s,mark.west(2)).add(0,.60,0);
        var drop=new ItemEntity(level,other.x,other.y,other.z,new ItemStack(Items.STONE,5));
        drop.setDeltaMovement(Vec3.ZERO);
        drop.setPickUpDelay(1800);
        if (!level.addFreshEntity(drop)) return 0;
        start=level.getGameTime();
        item=drop.getUUID();
        player=p.getUUID();
        p.getAbilities().flying=false;
        p.onUpdateAbilities();
        p.connection.teleport(pos.x,pos.y,pos.z,180,51);
        LogUtils.getLogger().info("FOOT_BEGIN t={} pose={} mark={} pos={} depth={} item={}",
                start,s.tick(),mark.toShortString(),pos,s.revision(),other);
        return 1;
    }

    // ServerPlayer.tick (level pass) and ServerPlayer.doTick (connection pass)
    // are distinct. Observe flags before and after vanilla move and restoration.
    private static void flags(String phase, ServerPlayer actor) {
        if (actor==null || player==null || !actor.getUUID().equals(player)) return;
        long time=actor.level().getGameTime();
        if (time<start || time-start>160) return;
        LogUtils.getLogger().info("FOOT_FLAGS time={} token={} phase={} pos={} g={} v={} speedY={} last={} fall={}",
                time,actor.getId(),phase,actor.position(),actor.onGround(),actor.verticalCollision,
                actor.getDeltaMovement().y,actor.getKnownMovement(),actor.fallDistance);
    }

    @SubscribeEvent public static void beforePlayer(PlayerTickEvent.Pre event) {
        if (event.getEntity() instanceof ServerPlayer actor) flags("player.pre",actor);
    }

    @SubscribeEvent public static void afterPlayer(PlayerTickEvent.Post event) {
        if (event.getEntity() instanceof ServerPlayer actor) flags("player.post",actor);
    }

    @SubscribeEvent public static void afterServer(ServerTickEvent.Post event) {
        var id=player;
        if (id!=null) flags("server.post",event.getServer().getPlayerList().getPlayer(id));
    }

    @SubscribeEvent public static void after(EntityTickEvent.Post event) {
        var e=event.getEntity();
        if (player==null) return;
        var level=e.level();
        boolean acting=e.getUUID().equals(player);
        if (!acting && (level.isClientSide || !e.getUUID().equals(item))) return;
        long age=level.getGameTime()-start;
        if (age<0 || age>300) return;
        if (e instanceof ServerPlayer actor) flags("entity.post",actor);
        var s=StormSupport.at(e);
        if (acting && level.isClientSide()) {
            // Local clocks can repeat or skip when a burst is delivered.
            // "request" is the nominal pose, not proof of a confirmed foot.
            var recent=StormSupport.current(level);
            LogUtils.getLogger().info("FOOT_CLOCK local={} request={} latest={} ground={} ms={}",
                    level.getGameTime(),s==null?-1:s.tick(),recent==null?-1:recent.tick(),e.onGround(),System.currentTimeMillis());
        }
        String label=!acting?"item":level.isClientSide?"client":"server";
        LogUtils.getLogger().info("FOOT actor={} age={} pose={} pos={} ground={} speedY={} mark={} count={} face={}",
                label,age,s==null?-1:s.tick(),e.position(),e.onGround(),e.getDeltaMovement().y,
                s==null || s.state(mark)<=0?null:top(s,mark),e instanceof ItemEntity itemActor?itemActor.getItem().getCount():0,
                level.isClientSide?"-":contact(s,e));
    }

    private PerfFloorLanding() {}
}
