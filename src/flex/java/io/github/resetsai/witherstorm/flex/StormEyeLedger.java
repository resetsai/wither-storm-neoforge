package io.github.resetsai.witherstorm.flex;

import static io.github.resetsai.witherstorm.flex.StormEyeLayout.REGIONS;
import static io.github.resetsai.witherstorm.flex.StormEyeMask.CLEAR;
import static io.github.resetsai.witherstorm.flex.StormEyeMask.UNVERIFIED;

import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.StormEyeLayout.Region;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.BitSet;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.DimensionDataStorage;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.neoforge.network.PacketDistributor;

/** Optical summary only. No materials, writes to body blocks or chunk tickets.
 * Unknown chunks keep the last verified damage, including across a cold restart.
 * An old save with no summary first learns of damage when the real column loads. */
final class StormEyeLedger extends SavedData {
    private record Stamp(UUID id,long epoch,long revision) {}
    private final Map<ServerPlayer,Stamp> clients=StormSupport.actorMap();
    private BitSet lost=new BitSet();
    private final BitSet dirty=new BitSet();
    private StormEyeMask state=CLEAR;
    private int pending=-1;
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
            var root=level.getServer().getWorldPath(LevelResource.ROOT);
            var data=DimensionType.getStorageFolder(level.dimension(),root).resolve("data");
            active[i]=open(level.getDataStorage(),data,region);
        }
        return active[i];
    }

    // DimensionDataStorage.get returns null for both an absent file and an I/O
    // failure. Only the former is a pristine eye. Never replace an unreadable record.
    static StormEyeLedger open(DimensionDataStorage storage,Path directory,Region region) {
        var factory=new Factory<>(()->new StormEyeLedger(region),(tag,provider)->read(tag,region));
        var ledger=storage.get(factory,region.file());
        if (ledger!=null) return ledger;
        var fresh=new StormEyeLedger(region);
        return Files.notExists(directory.resolve(region.file()+".dat"),LinkOption.NOFOLLOW_LINKS)
                ? fresh:fresh.reject("unreadable data");
    }

    private StormEyeLedger reject(String why) {
        pending=-1;
        state=UNVERIFIED;
        LogUtils.getLogger().warn("STORM_EYE_UNVERIFIED head={} file={}.dat reason={} 原记录已保留，修复后重开世界",
                region.head(),region.file(),why);
        return this;
    }

    static void close(MinecraftServer server) {
        if (body!=null && body.getServer()==server) {
            java.util.Arrays.fill(active,null);
            body=null;
        }
        java.util.Arrays.fill(TEST_OVERRIDE,null);
    }

    private static StormEyeLedger read(CompoundTag tag,Region region) {
        var ledger=new StormEyeLedger(region);
        if (!tag.contains("Format",Tag.TAG_INT) || tag.getInt("Format")!=1
                || !tag.contains("Trip",Tag.TAG_INT) || !tag.contains("Damage",Tag.TAG_LONG_ARRAY))
            return ledger.reject("missing or incompatible fields");
        long[] words=tag.getLongArray("Damage");
        int trip=tag.getInt("Trip");
        if (words.length>(region.stride()*StormEyeMask.AREA+63)/64 || (trip&~31)!=0)
            return ledger.reject("invalid addresses or latches");
        ledger.lost=BitSet.valueOf(words);
        if (!ledger.lost.isEmpty()) ledger.pending=trip;
        else if (trip!=0) return ledger.reject("empty injury with active latch");
        return ledger;
    }

    // On the first sample after a cold start, check actual V1 owners and the
    // hysteresis state against the immutable model. No loading of level chunks.
    StormEyeMask mask() {
        if (pending<0) return state;
        if (!ready()) return UNVERIFIED;
        var unknown=(BitSet)lost.clone();
        for (int k=0;k<layout.material.length;k++)
            if (layout.material[k]!=0) unknown.clear(layout.address[k]);
        if (!unknown.isEmpty()) return reject("non-eye block in injury").state;
        var verified=layout.resolve(lost,pending);
        if (verified.latches()!=pending) return reject("inconsistent latch").state;
        pending=-1;
        state=verified;
        return state;
    }

    @Override public CompoundTag save(CompoundTag tag,HolderLookup.Provider provider) {
        if (mask()==UNVERIFIED) throw new IllegalStateException("Cannot rewrite unverified eye data");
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
        if (dirty.isEmpty() || mask()==UNVERIFIED || !ready() || leaving==null && inspected==body.getServer().getTickCount()) return;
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
        var override=TEST_OVERRIDE[head];
        if (override!=null) return !override.dark();
        var ledger=current(world,REGIONS[head]);
        return ledger!=null && !sample(world,head).dark();
    }

    private static final StormEyeMask[] TEST_OVERRIDE=new StormEyeMask[REGIONS.length];

    static void setTestMask(int head,StormEyeMask mask) {
        if (head>=0 && head<TEST_OVERRIDE.length) TEST_OVERRIDE[head]=mask;
    }

    static StormEyeMask sample(ServerLevel world,int head) {
        if (head<0 || head>=REGIONS.length) return CLEAR;
        var override=TEST_OVERRIDE[head];
        if (override!=null) return override;
        var ledger=current(world,REGIONS[head]);
        return ledger==null?CLEAR:ledger.mask();
    }

    boolean synced(ServerPlayer player,UUID id,long epoch) {
        var last=clients.get(player);
        return last!=null && last.revision==revision && last.epoch==epoch && last.id.equals(id);
    }

    void markSynced(ServerPlayer player,UUID id,long epoch) {
        clients.put(player,new Stamp(id,epoch,revision));
    }

    static void publish(ServerPlayer player,StormPacket stage,boolean initial) {
        if (stage.mode()==StormPacket.Mode.STOP) return;
        for (var r:REGIONS) {
            var override=TEST_OVERRIDE[r.head()];
            if (override!=null) {
                if (override==UNVERIFIED) continue;
                PacketDistributor.sendToPlayer(player,new StormEyePacket(stage.id(),stage.epoch(),stage.serverTime(),
                        0,r.head(),override.latches(),override.words()));
                continue;
            }
            var ledger=current(player.serverLevel(),r);
            if (ledger==null) {
                if (initial || stage.serverTime()%200==0)
                    PacketDistributor.sendToPlayer(player,new StormEyePacket(stage.id(),stage.epoch(),stage.serverTime(),
                            0,r.head(),0,new long[0]));
                continue;
            }
            var mask=ledger.mask();
            // Withhold only this channel. The client does not draw a shaft before
            // its first matching-epoch mask and will still accept a later retry.
            if (mask==UNVERIFIED) continue;
            if (!initial && stage.serverTime()%200!=0 && ledger.synced(player,stage.id(),stage.epoch())) continue;
            PacketDistributor.sendToPlayer(player,new StormEyePacket(stage.id(),stage.epoch(),stage.serverTime(),
                    ledger.revision,r.head(),mask.latches(),mask.words()));
            ledger.markSynced(player,stage.id(),stage.epoch());
        }
    }
}
