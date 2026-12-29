package io.github.resetsai.witherstorm.flex;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.GameType;
import net.neoforged.neoforge.common.util.FakePlayer;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Counts visible holders, completed material stages and completed FULL futures without loading them. */
@EventBusSubscriber(modid="witherstorm",value=net.neoforged.api.distmarker.Dist.CLIENT)
public final class PerfLandingMeter {
    private static MinecraftServer running;
    private static String last;
    private static UUID observer;
    private static String previous;
    private static boolean expiry;
    private static final UUID guestId=UUID.randomUUID();
    private static FakePlayer guest;
    private static final ChunkPos COLUMN=new ChunkPos(-60,15);

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var root=Commands.literal("stormlocal").requires(PerfFloorLanding::allowed);
        for(String op:new String[]{"start","stop","expiry","join","part","touch"}) root.then(Commands.literal(op).executes(ctx->{
            var server=ctx.getSource().getServer();
            var body=server.getLevel(StormGenerator.KEY);
            if(body==null) return 0;
            if(op.equals("join") || op.equals("part") || op.equals("touch")) {
                if(running!=server) return 0;
                if(op.equals("part")) {
                    if(guest==null) return 0;
                    server.overworld().removePlayerImmediately(guest,Entity.RemovalReason.DISCARDED);
                    guest=null;
                    return 1;
                }
                if(op.equals("join")) {
                    if(guest!=null) return 0;
                    var level=server.overworld();
                    guest=new FakePlayer(level,new GameProfile(guestId,"LeaseTwo")) {
                        @Override protected int getPermissionLevel() { return 2; }
                    };
                    guest.setGameMode(GameType.CREATIVE);
                    guest.getAbilities().flying=true;
                    guest.setPos(ctx.getSource().getPlayer().position());
                    level.addNewPlayer(guest);
                    return 1;
                }
                if(guest==null) return 0;
                var src=guest.createCommandSourceStack().withSuppressedOutput();
                int result=server.getCommands().getDispatcher().execute("flex storm window touch",src);
                LogUtils.getLogger().info("STORM_LOCAL_SECOND t={} result={}",server.overworld().getGameTime(),result);
                return result;
            }
            if(op.equals("stop") && guest!=null) return 0;
            if(op.equals("expiry")) {
                if(running!=server || expiry || body.getChunkSource().getLoadedChunksCount()!=0) return 0;
                expiry=true;
                body.getChunkSource().addRegionTicket(StormLandingLease.TICKET,COLUMN,0,UUID.randomUUID());
                LogUtils.getLogger().info("STORM_LOCAL_EXPIRY t={}",server.overworld().getGameTime());
            } else {
                running=op.equals("start")?server:null;
                last=null;
                observer=ctx.getSource().getPlayer().getUUID();
                previous=null;
            }
            return 1;
        }));
        event.getDispatcher().register(root);
    }

    @SubscribeEvent public static void stop(ServerStoppedEvent event) {
        guest=null;
        running=null;
        observer=null;
        previous=null;
        last=null;
        expiry=false;
    }

    @SubscribeEvent public static void sample(ServerTickEvent.Post event) {
        if(running!=event.getServer()) return;
        var body=running.getLevel(StormGenerator.KEY);
        if(body==null) return;
        var source=body.getChunkSource();
        int holders=0,generated=0,noise=0,full=0,tick=0,entity=0;
        for(int x=-78;x<=-42;x++) for(int z=-3;z<=33;z++) {
            var h=source.chunkMap.getVisibleChunkIfPresent(ChunkPos.asLong(x,z));
            if(h==null) continue;
            holders++;
            if(h.getLatestChunk()!=null) generated++;
            var status=h.getPersistedStatus();
            if(status!=null && status.isOrAfter(ChunkStatus.NOISE)) noise++;
            if(h.getFullChunkFuture().getNow(null)!=null && h.getFullChunkFuture().getNow(null).orElse(null)!=null) full++;
            if(h.getTickingChunkFuture().getNow(null)!=null && h.getTickingChunkFuture().getNow(null).orElse(null)!=null) tick++;
            if(h.getEntityTickingChunkFuture().getNow(null)!=null && h.getEntityTickingChunkFuture().getNow(null).orElse(null)!=null) entity++;
        }
        long now=running.overworld().getGameTime();
        String stats="all="+source.getLoadedChunksCount()+" holders="+holders+" full="+full+" ticking="+tick
                +" entity="+entity+" noise="+noise+" generated="+generated+" force="+body.getForcedChunks().size();
        if(!stats.equals(last) || now%20==0) LogUtils.getLogger().info("STORM_LOCAL t={} {}",now,stats);
        last=stats;
        var actor=running.getPlayerList().getPlayer(observer);
        if(actor!=null) {
            var sample=StormSupport.at(actor.serverLevel(),actor.position());
            String chart="ground="+actor.onGround()+" flight="+actor.getAbilities().flying
                    +" site="+(sample==null || sample.cells().site==null?"-":sample.cells().site.toShortString());
            if (!chart.equals(previous) || now%20==0) LogUtils.getLogger().info(
                    "STORM_LOCAL_ACTOR t={} at={} {}",now,actor.position(),chart);
            previous=chart;
        }
    }

    @SubscribeEvent public static void actor(net.neoforged.neoforge.event.tick.EntityTickEvent.Post event) {
        var e=event.getEntity();
        if (e.level().isClientSide() || running==null || e.level()!=running.overworld()
                || !e.getTags().contains("landing_sample") || e.tickCount%4!=0) return;
        var sample=StormSupport.at(e.level(),e.position());
        LogUtils.getLogger().info("STORM_LOCAL_VISITOR t={} age={} pos={} ground={} onPatch={} site={}",
                e.level().getGameTime(),e.tickCount,e.position(),e.onGround(),
                sample!=null && StormFloor.supported(e,0,0,.03),
                sample==null || sample.cells().site==null?"-":sample.cells().site.toShortString());
    }

    private PerfLandingMeter() {}
}
