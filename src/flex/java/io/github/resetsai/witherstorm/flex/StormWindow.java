package io.github.resetsai.witherstorm.flex;

import static io.github.resetsai.witherstorm.flex.GrowthRules.require;
import static net.minecraft.commands.Commands.literal;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import io.github.resetsai.witherstorm.flex.motion.StormSpatial;
import io.github.resetsai.witherstorm.flex.motion.StormSpatialOpening;
import io.github.resetsai.witherstorm.flex.volume.StormEdits;
import io.github.resetsai.witherstorm.flex.volume.StormEdits.Cell;
import io.github.resetsai.witherstorm.flex.volume.StormEditsWindow;
import java.util.function.Function;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.joml.Vector3dc;

/** Opt-in read-through of one native edit site. Optional probe tickets stay independent of the edit path. */
final class StormWindow {
    private static final StormSpatial.Result UNKNOWN=new StormSpatial.Result(StormSpatial.Status.UNKNOWN,null);
    private StormPacket stage;
    private StormFrame frame;
    private ServerLevel world,body;
    private StormWindows site;
    private StormEdits edits;
    private StormEditsWindow original;
    private BlockState[] palette;
    private StormSpatialOpening opening;
    private LevelChunk loaded;
    private byte[] payload=new byte[0];
    private boolean busy;
    private final StormLandingLease lease=new StormLandingLease();

    void reset() {
        lease.close();
        if (site!=null) close();
        world=body=null;
        stage=null;
        frame=null;
        palette=null;
    }

    private void close() {
        site=null;
        edits=null;
        original=null;
        opening=null;
        loaded=null;
        payload=new byte[0];
        publish();
    }

    void tick(ServerLevel world,StormPacket stage,StormFrame frame) {
        this.world=world;
        this.stage=stage;
        this.frame=frame;
        lease.tick(world,world.getServer().getLevel(StormGenerator.KEY),stage,frame);
        if (site==null) return;
        if (stage.divisor()!=1 || world.getServer().getLevel(StormGenerator.KEY)!=body) {
            close();
            return;
        }
        sync();
        if (stage.serverTime()%20==0) publish();
    }

    private void publish() {
        var message=new StormWindowPacket(stage.id(),world.getGameTime(),site==null?-1:site.ordinal(),payload);
        StormStage.sendWindow(world,message);
    }

    private void open(StormWindows requested) {
        var level=world.getServer().getLevel(StormGenerator.KEY);
        require(level!=null && level.getChunkSource().getChunkNow(requested.section.x(),requested.section.z())!=null,
                "body_v1 的目标区块尚未加载");
        var volume=frame.rig().design().volume();
        if (palette==null) palette=StormGenerator.states(volume);
        body=level;
        site=requested;
        edits=StormEdits.verified(volume);
        original=new StormEdits(volume).window(site.halo);
        opening=null;
        loaded=null;
        payload=new byte[0];
        sync();
        if (opening==null) publish();
    }

    private void unavailable() {
        if (loaded==null && opening==null) return;
        loaded=null;
        opening=null;
        edits.invalidate(site.section);
        payload=new byte[0];
        publish();
    }

    // Only the 5^3 proof region is compared on a tick. Capture the full vanilla
    // section on first observation or after a chunk identity change.
    private void sync() {
        var section=site.section;
        var chunk=body.getChunkSource().getChunkNow(section.x(),section.z());
        if (chunk==null) {
            unavailable();
            return;
        }
        var storage=chunk.getSection(body.getSectionIndex(site.y));
        var b=site.halo;
        var pos=new BlockPos.MutableBlockPos();
        for (int x=b.x0();x<b.x1();x++) for (int y=b.y0();y<b.y1();y++) for (int z=b.z0();z<b.z1();z++) {
            var value=storage.getBlockState(x&15,y&15,z&15);
            boolean hole=x==site.x && y==site.y && z==site.z && value.is(Blocks.AIR);
            if ((!hole && value!=palette[original.stateAt(x,y,z)]) || value.hasBlockEntity()
                    || chunk.getBlockEntities().containsKey(pos.set(x,y,z))) {
                unavailable();
                return;
            }
        }
        boolean air=storage.getBlockState(site.x&15,site.y&15,site.z&15).is(Blocks.AIR);
        if (loaded==chunk && opening!=null && opening.empty()==air) return;
        if (loaded!=chunk) {
            edits.replaceSection(section,(x,y,z,s,g)->{
                var real=storage.getBlockState(x&15,y&15,z&15);
                if (real==palette[s]) return new Cell(s,g);
                return real.is(Blocks.AIR)?Cell.AIR:Cell.UNKNOWN;
            });
        } else edits.observe(site.x,site.y,site.z,air?0:original.stateAt(site.x,site.y,site.z),air?-1:site.group);
        opening=new StormSpatialOpening(edits.window(site.halo));
        loaded=chunk;
        payload=edits.snapshot(section).encode();
        publish();
    }

    private boolean ready() {
        if (site==null) return true;
        if (busy) return false;
        sync();
        return opening!=null;
    }

    StormSpatial.Result ray(StormFrame pose,Vector3dc a,Vector3dc b) {
        return ready()?StormSpatial.ray(pose,a,b,opening):UNKNOWN;
    }
    StormSpatial.Result beam(StormFrame pose,Vector3dc a,Vector3dc b) {
        return ready()?StormSpatial.beam(pose,a,b,opening):UNKNOWN;
    }
    StormSpatial.Result box(StormFrame pose,Vector3dc a,Vector3dc b) {
        return ready()?StormSpatial.box(pose,a,b,opening):UNKNOWN;
    }

    StormSpatial.Result contact(StormFrame pose,Vector3dc a,Vector3dc b,int arm) {
        return ready()?StormSpatial.contactBox(pose,a,b,opening,arm):UNKNOWN;
    }

    private String act(ServerPlayer player,String op) {
        require(!busy && stage!=null && stage.divisor()==1 && player.serverLevel()==world
                && world.getGameTime()-stage.serverTime()<=1,"请先启动 1∶1 整模，等待姿态就绪");
        if (op.equals("touch")) return lease.request(player,world.getServer().getLevel(StormGenerator.KEY),stage,frame);
        if (op.equals("ready")) return lease.status(player);
        if (op.equals("land")) return lease.land(player);
        if (op.equals("leave")) return lease.leave(player);
        if (op.equals("close")) {
            close();
            return "已关闭原格操作，回到原稿预览";
        }
        if (op.equals("jaw")) open(StormWindows.JAW);
        if (op.equals("core")) open(StormWindows.CORE);
        require(site!=null,"请先选择 /flex storm window jaw 或 core");
        require(ready(),"目标区块未载入或窗口存在未知材料，暂停操作");
        var at=new BlockPos(site.x,site.y,site.z);
        boolean patch=op.equals("patch");
        if (patch || op.equals("dig")) {
            require(opening.empty()==patch,"目标已经变更");
            var before=stage;
            var expected=palette[original.stateAt(site.x,site.y,site.z)];
            busy=true;
            try {
                StormWindowEditor.edit(player,body,loaded,frame,stage.origin(),at,expected,opening,patch,
                        ()->stage==before && site!=null && busy);
            } finally {
                busy=false;
                if (site!=null) sync();
            }
            require(stage==before && opening!=null && opening.empty()!=patch,"操作后读回不一致，已暂停");
        }
        var value=loaded.getBlockState(at);
        LogUtils.getLogger().info("STORM_WINDOW op={} group={} pos={} state={} open={} bytes={} t={}",
                op,site.group,at.toShortString(),value,opening.empty(),payload.length,stage.serverTime());
        return "原格 "+site+" "+at.toShortString()+" · "+value;
    }

    static LiteralArgumentBuilder<CommandSourceStack> command(Function<ServerLevel,StormWork> lookup) {
        var root=literal("window");
        for (String op:new String[]{"core","jaw","status","dig","patch","close","touch","ready","land","leave"})
            root.then(literal(op).executes(ctx->{
                var src=ctx.getSource();
                var player=src.getPlayerOrException();
                var world=player.serverLevel();
                try {
                    require(player.isCreative() && player.isAlive() && !player.hasDisconnected() && src.hasPermission(2)
                            && player.hasPermissions(2) && world==world.getServer().overworld() && src.getLevel()==world,
                            "原格操作需要主世界创造模式管理员");
                    var work=lookup.apply(world);
                    require(!work.busy(),"正在提交上一刻材料");
                    var result=work.window.act(player,op);
                    src.sendSuccess(()->Component.literal(result),false);
                    return 1;
                } catch (IllegalArgumentException | IllegalStateException failure) {
                    src.sendFailure(Component.literal(String.valueOf(failure.getMessage())));
                    return 0;
                }
            }));
        return root;
    }
}
