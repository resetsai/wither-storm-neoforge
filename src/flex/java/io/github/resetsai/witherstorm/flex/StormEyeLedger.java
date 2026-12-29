package io.github.resetsai.witherstorm.flex;

import static io.github.resetsai.witherstorm.flex.StormEyeMask.*;

import com.mojang.logging.LogUtils;
import java.util.BitSet;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.neoforge.network.PacketDistributor;

/** Optical summary only. No materials, writes to body blocks or chunk tickets.
 * Unknown chunks keep the last verified damage, including across a cold restart.
 * An old save with no summary first learns of damage when the real column loads. */
final class StormEyeLedger extends SavedData {
    private static final String FILE="witherstorm_middle_eye_v1";
    private static final Factory<StormEyeLedger> FACTORY=new Factory<>(StormEyeLedger::new,StormEyeLedger::read);
    private record Stamp(UUID id,long epoch,long revision) {}
    private final Map<ServerPlayer,Stamp> clients=new WeakHashMap<>();
    private BitSet lost=new BitSet(SLOTS);
    private final BitSet dirty=new BitSet(SLOTS);
    private StormEyeMask state=CLEAR;
    private long revision, inspected=Long.MIN_VALUE;
    private BlockState[] reference;
    private static StormEyeLedger active;
    private static ServerLevel body;

    private static StormEyeLedger get(ServerLevel level) {
        if (level!=body) {
            body=level;
            active=level.getDataStorage().get(FACTORY,FILE);
            if (active==null) active=new StormEyeLedger();
        }
        return active;
    }

    static void close(MinecraftServer server) {
        if (body!=null && body.getServer()==server) {
            active=null;
            body=null;
        }
    }

    private static StormEyeLedger read(CompoundTag tag,HolderLookup.Provider provider) {
        if (tag.getInt("Format")!=1) throw new IllegalArgumentException("Unknown eye file");
        var ledger=new StormEyeLedger();
        ledger.lost=BitSet.valueOf(tag.getLongArray("Damage"));
        ledger.state=resolve(ledger.lost,tag.getInt("Trip"));
        return ledger;
    }

    @Override public CompoundTag save(CompoundTag tag,HolderLookup.Provider provider) {
        tag.putInt("Format",1);
        tag.putLongArray("Damage",lost.toLongArray());
        tag.putInt("Trip",state.latches());
        return tag;
    }

    static boolean relevant(int cx,int cz) {
        return cx>=X>>4 && cx<=(X+SIDE-1)>>4 && cz>=Z>>4 && cz<=(Z+DEPTH-1)>>4;
    }

    // Called on the level thread. Load can precede FULL; mark without reading.
    static void loaded(ServerLevel level,int cx,int cz) {
        if (!relevant(cx,cz) || !(level.getChunkSource().getGenerator() instanceof StormGenerator)) return;
        var ledger=get(level);
        ledger.inspected=Long.MIN_VALUE;
        var pending=ledger.dirty;
        int z0=Math.max(Z,cz<<4),z1=Math.min(Z+DEPTH,(cz+1)<<4);
        for (int y=Y;y<Y+SIDE;y++) for (int x=Math.max(X,cx<<4);x<Math.min(X+SIDE,(cx+1)<<4);x++) {
            int start=slot(x,y,z0);
            pending.set(start,start+z1-z0);
        }
    }

    static void observe(ServerLevel level,BlockPos pos) {
        int k=slot(pos.getX(),pos.getY(),pos.getZ());
        if (k>=0 && level.getChunkSource().getGenerator() instanceof StormGenerator) {
            var ledger=get(level);
            ledger.inspected=Long.MIN_VALUE;
            ledger.dirty.set(k);
        }
    }

    private boolean ready() {
        if (reference!=null) return true;
        var asset=StormAssets.load();
        if (!asset.isDone() || asset.isCompletedExceptionally()) return false;
        var volume=asset.join().design().volume();
        var palette=StormGenerator.states(volume);
        var next=new BlockState[SLOTS];
        for (int i=0;i<SLOTS;i++) {
            int x=X+i/DEPTH%SIDE,y=Y+i/DEPTH/SIDE,z=Z+i%DEPTH;
            int id=volume.stateAt(x,y,z);
            // A stepped edge may have air in front of the first solid layer.
            // A newly built cover in that air stops a ray but cannot injure an eye.
            if (id!=0 && volume.groupAt(x,y,z)==12) next[i]=palette[id];
        }
        reference=next;
        return true;
    }

    static void tick(MinecraftServer server) {
        if (body!=null && body.getServer()==server) active.flush(null);
    }

    static void leaving(ServerLevel level,LevelChunk chunk) {
        var p=chunk.getPos();
        if (body==level && relevant(p.x,p.z)) active.flush(chunk);
    }

    private void flush(LevelChunk leaving) {
        if (dirty.isEmpty() || !ready() || leaving==null && inspected==body.getServer().getTickCount()) return;
        inspected=body.getServer().getTickCount();
        var chunks=new LevelChunk[6];
        for (int i=0;i<chunks.length;i++) {
            int cx=(X>>4)+i%3,cz=(Z>>4)+i/3;
            chunks[i]=leaving!=null && leaving.getPos().x==cx && leaving.getPos().z==cz
                    ? leaving:body.getChunkSource().getChunkNow(cx,cz);
        }
        boolean changed=false;
        int read=0;
        for (int k=dirty.nextSetBit(0);k>=0;k=dirty.nextSetBit(k+1)) {
            int x=X+k/DEPTH%SIDE,y=Y+k/DEPTH/SIDE,z=Z+k%DEPTH;
            var chunk=chunks[(x>>4)-(X>>4)+3*((z>>4)-(Z>>4))];
            if (chunk==null) continue;
            dirty.clear(k);
            if (reference[k]==null) continue;
            var section=chunk.getSection(chunk.getSectionIndex(y));
            boolean missing=section.getBlockState(x&15,y&15,z&15)!=reference[k];
            read++;
            if (lost.get(k)==missing) continue;
            lost.set(k,missing);
            changed=true;
        }
        if (!changed) return;
        var after=resolve(lost,state.latches());
        if (!state.same(after)) revision++;
        state=after;
        body.getDataStorage().set(FILE,this);
        setDirty();
        LogUtils.getLogger().info("STORM_EYE t={} read={} absent={} area={} trip={} active={} revision={}",
                body.getGameTime(),read,lost.cardinality(),state.count(),state.latches(),!state.dark(),revision);
    }

    private static StormEyeLedger current(ServerLevel world) {
        var level=world.getServer().getLevel(StormGenerator.KEY);
        if (level==null || !(level.getChunkSource().getGenerator() instanceof StormGenerator)) return null;
        var ledger=get(level);
        ledger.flush(null);
        return ledger;
    }

    static StormEyeMask sample(ServerLevel world,int head) {
        if (head!=HEAD) return CLEAR;
        var ledger=current(world);
        return ledger==null?CLEAR:ledger.state;
    }

    static void publish(ServerPlayer player,StormPacket stage,boolean initial) {
        if (stage.mode()==StormPacket.Mode.STOP) return;
        var ledger=current(player.serverLevel());
        if (ledger==null) {
            if (initial || stage.serverTime()%200==0)
                PacketDistributor.sendToPlayer(player,new StormEyePacket(stage.id(),stage.epoch(),stage.serverTime(),
                        0,0,new long[0]));
            return;
        }
        var last=ledger.clients.get(player);
        if (!initial && stage.serverTime()%200!=0 && last!=null && last.revision==ledger.revision && last.epoch==stage.epoch()
                && last.id.equals(stage.id())) return;
        var mask=ledger.state;
        PacketDistributor.sendToPlayer(player,new StormEyePacket(stage.id(),stage.epoch(),stage.serverTime(),
                ledger.revision,mask.latches(),mask.words()));
        ledger.clients.put(player,new Stamp(stage.id(),stage.epoch(),ledger.revision));
    }
}
