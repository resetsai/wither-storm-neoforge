package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import com.mojang.serialization.Codec;
import io.github.resetsai.witherstorm.flex.volume.StormEdits;
import io.github.resetsai.witherstorm.flex.volume.StormEdits.Section;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.registries.NeoForgeRegistries;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * Display only. The dimension is authoritative. Store four marker words per touched
 * column, never a list of materials. Re-read only already loaded sections on the server.
 */
@EventBusSubscriber(modid="witherstorm")
public final class StormScars {
    private static final AttachmentType<BitSet> MARKS=AttachmentType.builder(()->new BitSet(256))
            .serialize(Codec.LONG_STREAM.xmap(s->BitSet.valueOf(s.limit(4).toArray()),b->Arrays.stream(b.toLongArray())))
            .build();
    private static final int QUEUE=512, PER_TICK=4;
    private static final long[] EMPTY=new long[0];
    private static StormScars active;
    private final ServerLevel level;
    private final LinkedHashMap<Section,Integer> pending=new LinkedHashMap<>();
    private final Map<Section,long[]> holes=new HashMap<>();
    private final Map<ServerPlayer,Long> sent=StormSupport.actorMap();
    private StormEdits base;
    private BlockState[] palette;
    private long[] snapshot=EMPTY;
    private long revision,nextPublish,nextWarning;
    private int count;
    private boolean changed;

    private StormScars(ServerLevel level) { this.level=level; }

    @SubscribeEvent public static void register(RegisterEvent event) {
        event.register(NeoForgeRegistries.Keys.ATTACHMENT_TYPES,
                ResourceLocation.fromNamespaceAndPath("witherstorm","authored_recheck"),()->MARKS);
    }

    private static StormScars get(ServerLevel level) {
        if (active==null || active.level!=level) active=new StormScars(level);
        return active;
    }

    // Called at the return of a successful vanilla write. Never alter its result.
    public static void observe(LevelChunk chunk,BlockPos pos) {
        if (!(chunk.getLevel() instanceof ServerLevel level) || level.dimension()!=StormGenerator.KEY
                || !level.getServer().isSameThread()) return;
        StormSupport.invalidate(level,pos);
        StormEyeLedger.observe(level,pos);
        int i=chunk.getSectionIndex(pos.getY());
        if (i<0 || i>=256) return;
        var marks=chunk.getData(MARKS);
        if (!marks.get(i)) {
            var next=(BitSet)marks.clone();
            next.set(i);
            chunk.setData(MARKS,next);
        }
        get(level).enqueue(Section.at(pos.getX(),pos.getY(),pos.getZ()));
    }

    @SubscribeEvent public static void load(ChunkEvent.Load event) {
        if (!(event.getLevel() instanceof ServerLevel level) || level.dimension()!=StormGenerator.KEY
                || !(event.getChunk() instanceof LevelChunk chunk)) return;
        var eye=chunk.getPos();
        if (StormEyeLedger.relevant(eye.x,eye.z)) {
            Runnable enqueue=()->StormEyeLedger.loaded(level,eye.x,eye.z);
            if (level.getServer().isSameThread()) enqueue.run();
            else level.getServer().execute(enqueue);
        }
        if (!chunk.hasData(MARKS)) return;
        // May be before FULL. Take only the marker and position, never a level lookup.
        var marks=chunk.getData(MARKS);
        var p=chunk.getPos();
        Runnable task=()->{
            for (int i=marks.nextSetBit(0);i>=0 && i<level.getSectionsCount();i=marks.nextSetBit(i+1))
                get(level).enqueue(new Section(p.x,level.getSectionYFromSectionIndex(i),p.z));
        };
        if (level.getServer().isSameThread()) task.run();
        else level.getServer().execute(task);
    }

    @SubscribeEvent public static void unload(ChunkEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level && level.dimension()==StormGenerator.KEY
                && event.getChunk() instanceof LevelChunk chunk && level.getServer().isSameThread()) {
            StormEyeLedger.leaving(level,chunk);
            StormSupport.unloaded(level,chunk);
        }
    }

    @SubscribeEvent public static void stopped(ServerStoppedEvent event) {
        StormEyeLedger.close(event.getServer());
        StormSupport.reset(event.getServer().overworld());
        if (active!=null && active.level.getServer()==event.getServer()) active=null;
    }

    private void skip(Section section,String reason) {
        replace(section,EMPTY);
        if (level.getGameTime()>=nextWarning) {
            nextWarning=level.getGameTime()+100;
            LogUtils.getLogger().warn("STORM_SCAR_LIMIT section={} reason={} using authored preview",section,reason);
        }
    }

    private void enqueue(Section section) {
        if (pending.size()>=QUEUE && !pending.containsKey(section)) skip(section,"queue");
        else pending.put(section,0);
    }

    private void replace(Section key,long[] update) {
        var old=holes.getOrDefault(key,EMPTY);
        if (Arrays.equals(old,update)) return;
        count+=update.length-old.length;
        if (update.length==0) holes.remove(key);
        else holes.put(key,update);
        changed=true;
    }

    private void sample(Section s,int retries) {
        var chunk=level.getChunkSource().getChunkNow(s.x(),s.z());
        if (chunk==null) {
            if (retries<20) pending.put(s,retries+1);
            else skip(s,"not full");
            return;
        }
        var storage=chunk.getSection(level.getSectionIndex(s.y()<<4));
        var canonical=base.window(s.bounds());
        var pos=new BlockPos.MutableBlockPos();
        int remaining=StormScarPacket.LIMIT-count+holes.getOrDefault(s,EMPTY).length;
        int n=0,unknown=0;
        long[] air=EMPTY;
        for (int i=0;i<4096;i++) {
            int x=(s.x()<<4)+(i&15),y=(s.y()<<4)+(i>>8),z=(s.z()<<4)+(i>>4&15);
            var expected=palette[canonical.stateAt(x,y,z)];
            var actual=storage.getBlockState(x&15,y&15,z&15);
            if (actual==expected) continue;
            pos.set(x,y,z);
            if (!actual.is(Blocks.AIR) || expected.isAir() || chunk.getBlockEntities().containsKey(pos)) {
                unknown++;
                continue;
            }
            if (n>=remaining) { skip(s,"cells"); return; }
            if (n==air.length) air=Arrays.copyOf(air,Math.max(16,2*n));
            air[n++]=pos.asLong();
        }
        if (unknown!=0) LogUtils.getLogger().debug("STORM_SCAR_UNSUPPORTED section={} ignored={}",s,unknown);
        replace(s,n==0?EMPTY:Arrays.copyOf(air,n));
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        StormEyeLedger.tick(event.getServer());
        if (active!=null && active.level.getServer()==event.getServer()) active.drain();
    }

    private void drain() {
        if (!pending.isEmpty()) {
            if (base==null) {
                var asset=StormAssets.load();
                if (!asset.isDone() || asset.isCompletedExceptionally()) return;
                var volume=asset.join().design().volume();
                base=new StormEdits(volume);
                palette=StormGenerator.states(volume);
            }
            int budget=Math.min(PER_TICK,pending.size());
            while (budget-->0) {
                var entry=pending.pollFirstEntry();
                sample(entry.getKey(),entry.getValue());
            }
        }
        if (!changed || level.getGameTime()<nextPublish) return;
        long[] next=new long[count];
        int i=0;
        for (var section:holes.values()) {
            System.arraycopy(section,0,next,i,section.length);
            i+=section.length;
        }
        Arrays.sort(next);
        changed=false;
        if (Arrays.equals(next,snapshot)) return;
        snapshot=next;
        revision++;
        nextPublish=level.getGameTime()+5;
        LogUtils.getLogger().info("STORM_SCAR_SYNC revision={} sections={} holes={} pending={}",
                revision,holes.size(),count,pending.size());
    }

    record Candidate(BlockPos pos,BlockState authored) {}

    private static boolean hasExposedSupport(ServerLevel body,BlockPos pos) {
        for (var dir : net.minecraft.core.Direction.values()) {
            var next = pos.relative(dir);
            var chunk = body.getChunkSource().getChunkNow(next.getX()>>4,next.getZ()>>4);
            if (chunk == null) continue;
            var state = chunk.getBlockState(next);
            if (state.isAir() || state.is(Blocks.GLASS) || !state.getFluidState().isEmpty()
                    || chunk.getBlockEntities().containsKey(next)) continue;
            if (state.isCollisionShapeFullBlock(body,next)) return true;
        }
        return false;
    }

    /** Find one deterministic exposed authored scar inside already-loaded chunks. Never forces loads. */
    static Candidate findRepairable(ServerLevel body) {
        var cache = active;
        if (cache == null || cache.level != body || cache.base == null || cache.palette == null) return null;
        if (cache.snapshot.length == 0) return null;
        for (long key : cache.snapshot) {
            var pos = BlockPos.of(key);
            var chunk = body.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4);
            if (chunk == null || !chunk.getBlockState(pos).is(Blocks.AIR)
                    || chunk.getBlockEntities().containsKey(pos)) continue;
            var canonical = cache.base.window(Section.at(pos.getX(),pos.getY(),pos.getZ()).bounds());
            var authored = cache.palette[canonical.stateAt(pos.getX(),pos.getY(),pos.getZ())];
            if (authored.isAir() || authored.is(Blocks.GLASS) || authored.hasBlockEntity()) continue;
            if (!hasExposedSupport(body,pos)) continue;
            if (!body.getEntities((net.minecraft.world.entity.Entity)null,new net.minecraft.world.phys.AABB(pos),e -> !e.isSpectator()).isEmpty()) continue;
            return new Candidate(pos.immutable(),authored);
        }
        return null;
    }

    /** Place the real collected block into the verified scar, never conjuring authored material. */
    static boolean applyRepair(ServerLevel body,Candidate target,BlockState material) {
        if (body == null || target == null || material == null || body.noSave
                || body.dimension() != StormGenerator.KEY || !BeamExcavation.natural(material)) return false;
        var pos = target.pos();
        var chunk = body.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4);
        if (chunk == null || !chunk.getBlockState(pos).is(Blocks.AIR)
                || chunk.getBlockEntities().containsKey(pos)
                || !hasExposedSupport(body,pos)
                || !body.getEntities((net.minecraft.world.entity.Entity)null,new net.minecraft.world.phys.AABB(pos),e -> !e.isSpectator()).isEmpty())
            return false;
        boolean ok = body.setBlock(pos,material,net.minecraft.world.level.block.Block.UPDATE_ALL);
        if (ok && body.getBlockState(pos) == material) {
            var cache = active;
            if (cache != null && cache.level == body) {
                cache.enqueue(Section.at(pos.getX(),pos.getY(),pos.getZ()));
            }
            return true;
        }
        return false;
    }

    static void publish(ServerPlayer player,StormPacket stage,boolean initial) {
        StormEyeLedger.publish(player,stage,initial);
        var cache=active;
        if (cache==null || cache.level.getServer()!=player.getServer() || cache.revision==0) return;
        if (!initial && cache.sent.getOrDefault(player,-1L)==cache.revision) return;
        PacketDistributor.sendToPlayer(player,new StormScarPacket(stage.id(),stage.serverTime(),cache.revision,cache.snapshot));
        cache.sent.put(player,cache.revision);
    }
}
