package io.github.resetsai.witherstorm.flex;

import static io.github.resetsai.witherstorm.flex.StormEyeLayout.REGIONS;
import static io.github.resetsai.witherstorm.flex.StormEyeMask.CLEAR;

import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.StormEyeLayout.Region;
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
    private record Stamp(UUID id,long epoch,long revision) {}
    private final Map<ServerPlayer,Stamp> clients=new WeakHashMap<>();
    private BitSet lost=new BitSet();
    private final BitSet dirty=new BitSet();
    private StormEyeMask state=CLEAR;
    private long revision, inspected=Long.MIN_VALUE;
    private BlockState[] palette;
    private final Region region;
    private StormEyeLayout layout;
    private static final StormEyeLedger[] active=new StormEyeLedger[3];
    private static ServerLevel body;

    private StormEyeLedger(Region region) { this.region=region; }

    private static StormEyeLedger get(ServerLevel level,Region region) {
        if (level!=body) {
            body=level;
            java.util.Arrays.fill(active,null);
        }
        int i=region.head();
        if (active[i]==null) {
            Factory<StormEyeLedger> factory=new Factory<>(()->new StormEyeLedger(region),
                    (tag,provider)->read(tag,region));
            active[i]=level.getDataStorage().get(factory,region.file());
            if (active[i]==null) active[i]=new StormEyeLedger(region);
        }
        return active[i];
    }

    static void close(MinecraftServer server) {
        if (body!=null && body.getServer()==server) {
            java.util.Arrays.fill(active,null);
            body=null;
        }
    }

    private static StormEyeLedger read(CompoundTag tag,Region region) {
        if (tag.getInt("Format")!=1) throw new IllegalArgumentException("Unknown eye file");
        var ledger=new StormEyeLedger(region);
        ledger.lost=BitSet.valueOf(tag.getLongArray("Damage"));
        ledger.state=StormEyeLayout.restored(region,ledger.lost,tag.getInt("Trip"));
        return ledger;
    }

    @Override public CompoundTag save(CompoundTag tag,HolderLookup.Provider provider) {
        tag.putInt("Format",1);
        tag.putLongArray("Damage",lost.toLongArray());
        tag.putInt("Trip",state.latches());
        return tag;
    }

    static boolean relevant(int cx,int cz) {
        for (var r:REGIONS) if (r.relevant(cx,cz)) return true;
        return false;
    }

    // Called on the level thread. Load can precede FULL; mark without reading.
    static void loaded(ServerLevel level,int cx,int cz) {
        if (!(level.getChunkSource().getGenerator() instanceof StormGenerator)) return;
        for (var r:REGIONS) if (r.relevant(cx,cz)) {
            var ledger=get(level,r);
            ledger.inspected=Long.MIN_VALUE;
            r.mark(ledger.dirty,cx,cz);
        }
    }

    static void observe(ServerLevel level,BlockPos pos) {
        for (var r:REGIONS) {
            int k=r.slot(pos.getX(),pos.getY(),pos.getZ());
            if (k>=0 && level.getChunkSource().getGenerator() instanceof StormGenerator) {
                var ledger=get(level,r);
                ledger.inspected=Long.MIN_VALUE;
                ledger.dirty.set(k);
            }
        }
    }

    private boolean ready() {
        if (layout!=null) return true;
        var asset=StormAssets.load();
        if (!asset.isDone() || asset.isCompletedExceptionally()) return false;
        var rig=asset.join();
        palette=StormGenerator.states(rig.design().volume());
        layout=new StormEyeLayout(rig,region);
        return true;
    }

    static void tick(MinecraftServer server) {
        if (body!=null && body.getServer()==server)
            for (var ledger:active) if (ledger!=null) ledger.flush(null);
    }

    static void leaving(ServerLevel level,LevelChunk chunk) {
        if (body!=level) return;
        var p=chunk.getPos();
        for (var ledger:active)
            if (ledger!=null && ledger.region.relevant(p.x,p.z)) ledger.flush(chunk);
    }

    private void flush(LevelChunk leaving) {
        if (dirty.isEmpty() || !ready() || leaving==null && inspected==body.getServer().getTickCount()) return;
        inspected=body.getServer().getTickCount();
        int nx=region.nx(),x0=region.x()>>4,z0=region.z()>>4;
        var chunks=new LevelChunk[nx*region.nz()];
        boolean readable=false;
        for (int i=0;i<chunks.length;i++) {
            int cx=x0+i%nx,cz=z0+i/nx;
            chunks[i]=leaving!=null && leaving.getPos().x==cx && leaving.getPos().z==cz
                    ? leaving:body.getChunkSource().getChunkNow(cx,cz);
            readable|=chunks[i]!=null;
        }
        if (!readable) return;
        boolean changed=false;
        int read=0;
        for (int k=dirty.nextSetBit(0);k>=0;k=dirty.nextSetBit(k+1)) {
            int id=layout.material[k];
            if (id==0) { dirty.clear(k); continue; }
            int x=region.cx(k),y=region.cy(k),z=region.cz(k);
            var chunk=chunks[(x>>4)-x0+nx*((z>>4)-z0)];
            if (chunk==null) continue;
            dirty.clear(k);
            var section=chunk.getSection(chunk.getSectionIndex(y));
            boolean missing=section.getBlockState(x&15,y&15,z&15)!=palette[id];
            read++;
            int bit=layout.address[k];
            if (lost.get(bit)==missing) continue;
            lost.set(bit,missing);
            changed=true;
        }
        if (!changed) return;
        var after=layout.resolve(lost,state.latches());
        if (!state.same(after)) revision++;
        state=after;
        body.getDataStorage().set(region.file(),this);
        setDirty();
        LogUtils.getLogger().info("STORM_EYE t={} read={} absent={} area={} trip={} active={} revision={} head={}",
                body.getGameTime(),read,lost.cardinality(),state.count(),state.latches(),!state.dark(),revision,region.head());
    }

    private static StormEyeLedger current(ServerLevel world,Region region) {
        var level=world.getServer().getLevel(StormGenerator.KEY);
        if (level==null || !(level.getChunkSource().getGenerator() instanceof StormGenerator)) return null;
        var ledger=get(level,region);
        ledger.flush(null);
        return ledger;
    }

    // Sight authorizes a *new* live observation, not an existing display or a
    // projectile in flight. An absent dimension must not turn the neutral
    // fallback used by old BIND scenes into permission to acquire a subject.
    static boolean canSee(ServerLevel world,int head) {
        if (world==null || head<0 || head>=REGIONS.length) return false;
        var server=world.getServer();
        if (!server.isSameThread() || server.overworld()!=world) return false;
        var ledger=current(world,REGIONS[head]);
        return ledger!=null && !ledger.state.dark();
    }

    static StormEyeMask sample(ServerLevel world,int head) {
        if (head<0 || head>=REGIONS.length) return CLEAR;
        var ledger=current(world,REGIONS[head]);
        return ledger==null?CLEAR:ledger.state;
    }

    static void publish(ServerPlayer player,StormPacket stage,boolean initial) {
        if (stage.mode()==StormPacket.Mode.STOP) return;
        for (var r:REGIONS) {
            var ledger=current(player.serverLevel(),r);
            if (ledger==null) {
                if (initial || stage.serverTime()%200==0)
                    PacketDistributor.sendToPlayer(player,new StormEyePacket(stage.id(),stage.epoch(),stage.serverTime(),
                            0,r.head(),0,new long[0]));
                continue;
            }
            var last=ledger.clients.get(player);
            if (!initial && stage.serverTime()%200!=0 && last!=null && last.revision==ledger.revision
                    && last.epoch==stage.epoch() && last.id.equals(stage.id())) continue;
            var mask=ledger.state;
            PacketDistributor.sendToPlayer(player,new StormEyePacket(stage.id(),stage.epoch(),stage.serverTime(),
                    ledger.revision,r.head(),mask.latches(),mask.words()));
            ledger.clients.put(player,new Stamp(stage.id(),stage.epoch(),ledger.revision));
        }
    }
}
