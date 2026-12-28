package io.github.resetsai.witherstorm.flex;

import static com.mojang.brigadier.arguments.IntegerArgumentType.getInteger;
import static com.mojang.brigadier.arguments.IntegerArgumentType.integer;
import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import io.github.resetsai.witherstorm.flex.motion.StormScore;
import io.github.resetsai.witherstorm.flex.motion.StormScore.Beat;
import io.github.resetsai.witherstorm.flex.motion.StormScore.Cue;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.neoforge.network.PacketDistributor;

/** A single creative-mode block volume. Cue playback alone never grants terrain privileges. */
final class StormStage extends SavedData {
    private static final String FILE="witherstorm_stage";
    private static final Factory<StormStage> FACTORY=new Factory<>(StormStage::new,StormStage::read);
    private UUID id=UUID.randomUUID();
    private BlockPos origin=BlockPos.ZERO;
    private int divisor=1;
    private long epoch;
    private StormPacket.Mode mode=StormPacket.Mode.STOP;
    private Cue prior=StormScore.idle(),cue=StormScore.idle();
    private final Set<ServerPlayer> watching=new HashSet<>();
    private boolean refresh;
    private StormFrame frame;

    private static StormStage read(CompoundTag tag,HolderLookup.Provider access) {
        var stage=new StormStage();
        if (tag.getInt("Format")!=1) throw new IllegalArgumentException("Invalid volume stage");
        stage.id=tag.getUUID("Id");
        stage.origin=BlockPos.of(tag.getLong("Origin"));
        stage.divisor=tag.getInt("Divisor");
        if (stage.divisor<1 || stage.divisor>128) throw new IllegalArgumentException("Invalid display scale");
        stage.mode=StormPacket.Mode.valueOf(tag.getString("Mode"));
        stage.epoch=Math.max(0,tag.getLong("Epoch"));
        // A live command, an operator and a permission to dig are not restored on startup.
        return stage;
    }
    @Override public CompoundTag save(CompoundTag tag,HolderLookup.Provider access) {
        tag.putInt("Format",1);
        tag.putUUID("Id",id);
        tag.putLong("Origin",origin.asLong());
        tag.putInt("Divisor",divisor);
        tag.putString("Mode",mode.name());
        tag.putLong("Epoch",epoch);
        return tag;
    }

    private StormPacket packet(long tick) {
        return new StormPacket(id,tick,origin,divisor,mode,epoch,prior,cue);
    }
    private void changed() {
        refresh=true;
        setDirty();
    }

    static void update(ServerLevel world) {
        var stage=world.getDataStorage().get(FACTORY,FILE);
        if (stage==null || stage.mode==StormPacket.Mode.STOP) return;
        try {
            var asset=StormAssets.load();
            if (!asset.isDone()) return;
            var rig=asset.join();
            long time=world.getGameTime();
            var state=stage.packet(time);
            stage.frame=stage.mode==StormPacket.Mode.BIND ? rig.rest():rig.frame(state.sample(time));
            stage.publish(world,state);
        } catch (RuntimeException error) {
            LogUtils.getLogger().error("Stopping volume presentation",error);
            stage.stop(world);
        }
    }

    private void stop(ServerLevel world) {
        mode=StormPacket.Mode.STOP;
        changed();
        publish(world,packet(world.getGameTime()));
        frame=null;
    }

    private boolean near(ServerPlayer player) {
        double range=Math.min(8192,6600.0/divisor+320);
        return mode!=StormPacket.Mode.STOP && player.distanceToSqr(origin.getX(),origin.getY(),origin.getZ())<=range*range;
    }
    private void publish(ServerLevel world,StormPacket state) {
        watching.removeIf(p->p.hasDisconnected() || p.isRemoved() || p.serverLevel()!=world);
        for (var player:world.players()) {
            if (near(player)) {
                if (watching.add(player) || refresh || state.serverTime()%20==0)
                    PacketDistributor.sendToPlayer(player,state);
            } else if (watching.remove(player)) {
                PacketDistributor.sendToPlayer(player,new StormPacket(id,state.serverTime(),origin,divisor,
                        StormPacket.Mode.STOP,epoch,prior,cue));
            }
        }
        refresh=false;
    }

    private static int run(CommandSourceStack src,BlockPos pos,int scale,String cmd,Beat beat,int lead,int yaw,int pitch,int hit)
            throws CommandSyntaxException {
        var player=src.getPlayerOrException();
        var world=player.serverLevel();
        if (!player.isCreative() || world!=world.getServer().overworld() || !src.hasPermission(2)) {
            src.sendFailure(Component.literal("请用主世界创造模式管理员操作"));
            return 0;
        }
        var storage=world.getDataStorage();
        var stage=storage.get(FACTORY,FILE);
        if (pos!=null && stage==null) {
            stage=new StormStage();
            storage.set(FILE,stage);
        }
        if (stage==null || pos==null && stage.mode==StormPacket.Mode.STOP) {
            src.sendFailure(Component.literal("请先用 /flex storm show 放置整模预览"));
            return 0;
        }
        long time=world.getGameTime();
        if (pos!=null) {
            if (pos.getY() < -2032 || pos.getY()>2031 || !world.hasChunkAt(pos) || !world.getWorldBorder().isWithinBounds(pos)) {
                src.sendFailure(Component.literal("原点区块未载入或坐标越界，原点 Y 要在 −2032 到 2031"));
                return 0;
            }
            stage.mode=StormPacket.Mode.LIVE;
            stage.origin=pos.immutable();
            stage.divisor=scale;
            stage.cue=stage.prior=StormScore.idle();
            stage.epoch=time;
            StormAssets.load();
            stage.changed();
        } else if ("stop".equals(cmd)) stage.stop(world);
        else if ("bind".equals(cmd) || "demo".equals(cmd)) {
            stage.mode="demo".equals(cmd)?StormPacket.Mode.DEMO:StormPacket.Mode.BIND;
            stage.epoch=time;
            stage.cue=stage.prior=StormScore.idle();
            stage.changed();
        } else if (beat!=null) {
            if (stage.mode==StormPacket.Mode.LIVE && time-stage.cue.start()<StormScore.INTERRUPT_TICKS
                    && stage.cue.start()>0 && beat!=Beat.HURT) {
                src.sendFailure(Component.literal("当前动作还在过渡，稍后可切换"));
                return 0;
            }
            stage.prior=stage.packet(time).current(time);
            stage.cue=new Cue(beat,time,lead,yaw,pitch,hit,stage.id.getLeastSignificantBits()+time);
            stage.mode=StormPacket.Mode.LIVE;
            stage.changed();
        }
        String info="整模预览 "+stage.mode+" · "+stage.packet(time).current(time).beat()+" · 1/"+stage.divisor+
                " · 原点 "+stage.origin.toShortString()+" · 只排练动作，未授权拆方块";
        src.sendSuccess(()->Component.literal(info),false);
        LogUtils.getLogger().info("STORM_STAGE t={} op={} {}",time,cmd,info);
        return 1;
    }

    static LiteralArgumentBuilder<CommandSourceStack> command() {
        var root=literal("storm");
        root.then(literal("show").then(argument("origin",BlockPosArgument.blockPos())
                .executes(c->run(c.getSource(),BlockPosArgument.getBlockPos(c,"origin"),1,"show",null,0,0,0,-1))
                .then(argument("divisor",integer(1,128)).executes(c->run(c.getSource(),
                        BlockPosArgument.getBlockPos(c,"origin"),getInteger(c,"divisor"),"show",null,0,0,0,-1)))));
        for (String cmd:new String[]{"bind","stop","demo","status"})
            root.then(literal(cmd).executes(c->run(c.getSource(),null,0,cmd,null,0,0,0,-1)));
        for (var b:Beat.values()) {
            var name=b.name().toLowerCase(Locale.ROOT);
            var beat=literal(name).executes(c->run(c.getSource(),null,0,name,b,1,7,-9,b==Beat.HURT?3:-1));
            if (b==Beat.HURT) beat.then(argument("group",integer(0,20)).executes(c->
                    run(c.getSource(),null,0,name,b,1,0,0,getInteger(c,"group"))));
            else if (b!=Beat.IDLE) beat.then(argument("lead",integer(0,2))
                    .executes(c->run(c.getSource(),null,0,name,b,getInteger(c,"lead"),7,-9,-1))
                    .then(argument("yaw",integer(-30,30)).then(argument("pitch",integer(-30,30))
                        .executes(c->run(c.getSource(),null,0,name,b,getInteger(c,"lead"),
                                getInteger(c,"yaw"),getInteger(c,"pitch"),-1)))));
            root.then(beat);
        }
        return root;
    }
}
