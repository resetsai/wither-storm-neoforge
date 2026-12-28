package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import io.github.resetsai.witherstorm.flex.skin.StormPatch;
import io.github.resetsai.witherstorm.flex.volume.StormEdits;
import io.github.resetsai.witherstorm.flex.volume.StormEditsWindow;
import io.github.resetsai.witherstorm.flex.volume.StormVolume.Bounds;
import java.util.Arrays;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;
import org.joml.Vector3d;

/** A single immutable material-and-pose version. No entity classification and no world reads per corner. */
record StormSupport(UUID id,long tick,long revision,BlockPos origin,StormFrame frame,StormFixtures cells,
                    long epoch,StormPacket.Mode mode) {
    StormSupport(UUID id,long tick,long revision,BlockPos origin,StormFrame frame,StormFixtures cells) {
        this(id,tick,revision,origin,frame,cells,0,frame.action()==null?StormPacket.Mode.BIND:StormPacket.Mode.LIVE);
    }
    boolean sameStream(StormSupport previous) {
        return previous!=null && id.equals(previous.id) && origin.equals(previous.origin)
                && revision==previous.revision && epoch==previous.epoch && mode==previous.mode
                && cells==previous.cells && frame.rig()==previous.frame.rig();
    }

    private static final BlockPos MIN=new BlockPos(-6,-594,987),MAX=new BlockPos(10,-573,1003);
    static final Bounds GRID=new Bounds(-6,-594,987,11,-572,1004);
    private static final Bounds HALO=StormPatch.halo(GRID);
    private static Source source;
    private static Level replica;
    private static StormSupport mirror;
    private static long received,arrivalNanos;
    private static boolean sequence;
    private static int frameIndex,arrivalFrame;
    private static final java.util.ArrayDeque<StormSupport> supplied=new java.util.ArrayDeque<>();

    static void frameBoundary() { frameIndex++; }

    static StormSupport contact(Level level) {
        var current=current(level);
        if (current==null || !level.isClientSide || current.frame.action()==null) return current;
        long local=level.getGameTime();
        // When many successive poses arrive before the first tick of a frame, consume the
        // latest confirmed pose no later than the current simulation tick. Never extrapolate.
        for (var sample:supplied) if (sample.tick>=local) return sample;
        return current;
    }

    /** Confirm the entire server chain before installing any intermediate pose. A missing
     * transmission or an epoch/material change never qualifies for interpolation. */
    static boolean chain(Iterable<StormSupport> history,StormSupport previous,StormSupport next,
                         java.util.function.Consumer<StormSupport> use) {
        if (!next.sameStream(previous) || next.tick<=previous.tick
                || next.tick-previous.tick>RideHistory.MAX_BATCH) return false;
        long at=previous.tick;
        for (var pose:history) if (pose.tick>previous.tick && pose.tick<next.tick) {
            if (++at!=pose.tick || !pose.sameStream(next)) return false;
        }
        if (at+1!=next.tick) return false;
        for (var pose:history)
            if (pose.tick>previous.tick && pose.tick<next.tick) use.accept(pose);
        return true;
    }

    /** Choose an already received position still among the last four server
     * contacts. Never synthesize a pose to close a delayed packet gap. */
    static StormSupport advance(Iterable<StormSupport> history,StormSupport previous,StormSupport wanted) {
        if (previous==null || wanted==null || wanted.frame.action()==null
                || wanted.tick-previous.tick<=3 || wanted.tick-previous.tick>6
                || !chain(history,previous,wanted,unused->{})) return wanted;
        for (var pose:history) if (pose.tick==previous.tick+3) return pose;
        return wanted;
    }

    static StormSupport advance(Level level,StormSupport previous,StormSupport wanted) {
        if (level!=replica || level==null || mirror==null || wanted==null || !wanted.sameStream(mirror))
            return wanted;
        var step=advance(supplied,previous,wanted);
        return mirror.tick-step.tick<=3 ? step : wanted;
    }

    static void preceding(Level level,StormSupport previous,StormSupport next,java.util.function.Consumer<StormSupport> use) {
        if (level==null) return;
        if (level.isClientSide) {
            if (level==replica) chain(supplied,previous,next,use);
        } else if (source!=null && source.world==level) chain(source.history,previous,next,use);
    }

    BlockPos min() { return MIN; }
    BlockPos max() { return MAX; }
    boolean includes(BlockPos p) { return GRID.contains(p.getX(),p.getY(),p.getZ()); }
    int state(BlockPos p) { return includes(p)?cells.state(p):-1; }
    BlockState realState(BlockPos p) {
        if (!includes(p)) throw new IllegalArgumentException("Unverified body cell "+p);
        return cells.getBlockState(p);
    }
    int group(BlockPos p) { return includes(p)?cells.group(p):-2; }
    Vec3 corner(BlockPos p,int bits) {
        int owner=group(p);
        if (owner<0 || bits<0 || bits>=8) throw new IllegalArgumentException("Invalid body corner");
        int x=p.getX()+(bits&1),y=p.getY()+(bits>>1&1),z=p.getZ()+(bits>>2);
        var skin=cells.corner(frame.rig(),owner,x,y,z);
        var v=frame.project(skin,new Vector3d(x,y,z));
        return new Vec3(v.x+origin.getX(),v.y+origin.getY(),v.z+origin.getZ());
    }

    static StormSupport current(Level level) {
        if (level==null) return null;
        if (level.isClientSide()) {
            long age=level.getGameTime()-received;
            if (level!=replica || mirror==null) return null;
            if (age>=0 && age<=3) return mirror;
            // Rendering can deliver many consecutive packets before one burst of simulation
            // ticks. During that burst the latest *server* sample may still be in the future.
            long lag=level.getGameTime()-mirror.tick;
            boolean burst=arrivalFrame==frameIndex;
            return sequence && age>=-3 && age<=10 && lag>=-12 && (lag<=3 || burst && lag<=10)
                    && System.nanoTime()-arrivalNanos<=150_000_000L ? mirror : null;
        }
        var active=source;
        if (active==null || level!=active.world || active.accepted==null) return null;
        long age=level.getGameTime()-active.accepted.tick();
        return age>=0 && age<=1?active.accepted:null;
    }

    private static StormEditsWindow material(StormEdits base,long[] air) {
        var edits=new StormEdits(base.volume());
        for (long encoded:air) {
            var p=BlockPos.of(encoded);
            int x=p.getX(), y=p.getY(), z=p.getZ();
            if (!HALO.contains(x,y,z) || base.stateAt(x,y,z)<=0 || !edits.dig(x,y,z).changed())
                throw new IllegalArgumentException("Invalid material in support sample");
        }
        return edits.window(HALO);
    }

    static void invalidate(ServerLevel body,BlockPos pos) {
        if (source!=null && source.body==body && HALO.contains(pos.getX(),pos.getY(),pos.getZ()))
            source.invalidate();
    }

    static void unloaded(ServerLevel body,LevelChunk chunk) {
        if (source!=null && source.body==body)
            for (var c:source.chunks) if (chunk==c) source.invalidate();
    }

    static void reset(ServerLevel world) {
        if (source!=null && source.world==world) source=null;
    }

    static void accept(ServerLevel world,StormPacket stage,StormFrame frame) {
        var body=world.getServer().getLevel(StormGenerator.KEY);
        if (stage.divisor()!=1 || body==null || stage.mode()==StormPacket.Mode.STOP) {
            reset(world);
            return;
        }
        if (source==null || source.world!=world || source.body!=body || !source.id.equals(stage.id()))
            source=new Source(world,body,stage,frame);
        source.update(stage,frame);
    }

    static void publish(ServerPlayer player,StormPacket stage,boolean initial) {
        if (source==null || source.world!=player.serverLevel()) return;
        source.publish(player,stage,initial);
    }

    private static final class Source {
        final ServerLevel world,body;
        final UUID id;
        final LevelChunk[] chunks=new LevelChunk[4];
        final StormEdits base;
        final StormEditsWindow authored;
        final BlockState[] palette;
        final WeakHashMap<ServerPlayer,Long> sent=new WeakHashMap<>();
        long revision;
        boolean dirty=true;
        long[] air,fixtures;
        StormFixtures valid;
        final java.util.ArrayDeque<StormSupport> history=new java.util.ArrayDeque<>();
        StormSupport accepted;
        Vec3 center;

        Source(ServerLevel world,ServerLevel body,StormPacket stage,StormFrame frame) {
            this.world=world; this.body=body; id=stage.id();
            base=new StormEdits(frame.rig().design().volume());
            authored=base.window(HALO);
            palette=StormGenerator.states(base.volume());
        }

        void invalidate() {
            if (accepted!=null) LogUtils.getLogger().debug("STORM_SUPPORT_INVALID tick={} revision={}",accepted.tick,revision);
            accepted=null;
            history.clear();
            dirty=true;
            valid=null;
            air=fixtures=null;
            Arrays.fill(chunks,null);
        }

        private boolean loaded() {
            for (int i=0;i<4;i++) {
                var chunk=body.getChunkSource().getChunkNow((HALO.x0()>>4)+(i&1),(HALO.z0()>>4)+(i>>1));
                if (chunk==null) return false;
                dirty|=chunks[i]!=chunk;
                chunks[i]=chunk;
            }
            return true;
        }

        private long[] verify() {
            var p=new BlockPos.MutableBlockPos();
            long[] changes=new long[0];
            int n=0,count=0;
            long[] extras=new long[0];
            for (int y=HALO.y0();y<HALO.y1();y++) for (int z=HALO.z0();z<HALO.z1();z++)
                for (int x=HALO.x0();x<HALO.x1();x++) {
                    int i=(x>>4)-(HALO.x0()>>4)+2*((z>>4)-(HALO.z0()>>4));
                    var c=chunks[i];
                    var real=c.getBlockState(p.set(x,y,z));
                    var expected=palette[authored.stateAt(x,y,z)];
                    if (real.hasBlockEntity() || c.getBlockEntities().containsKey(p)) return null;
                    if (real==expected) {
                        if (!real.isAir() && !real.isCollisionShapeFullBlock(body,p)) return null;
                        continue;
                    }
                    if (expected.isAir() && StormFixtures.supported(real)) {
                        if (count>=StormFixtures.LIMIT || !GRID.contains(x,y,z)) return null;
                        if (count==extras.length) extras=Arrays.copyOf(extras,Math.max(16,2*count));
                        extras[count++]=StormFixtures.encode(p,real);
                        continue;
                    }
                    if (!real.is(Blocks.AIR) || expected.isAir() || n==StormScarPacket.LIMIT) return null;
                    if (n==changes.length) changes=Arrays.copyOf(changes,Math.max(16,n*2));
                    changes[n++]=p.asLong();
                }
            fixtures=Arrays.copyOf(extras,count);
            return Arrays.copyOf(changes,n);
        }

        void update(StormPacket stage,StormFrame frame) {
            if (!loaded()) { invalidate(); return; }
            if (dirty) {
                dirty=false;
                long start=System.nanoTime();
                air=verify();
                revision=Math.max(stage.serverTime(),revision+1);
                valid=air==null?null:StormFixtures.read(air.length==0?authored:material(base,air),fixtures);
                LogUtils.getLogger().info("STORM_SUPPORT_SCAN revision={} holes={} additions={} volume={} us={}",revision,
                        valid==null?-1:air.length,valid==null?-1:fixtures.length,HALO.volume(),(System.nanoTime()-start)/1000);
            }
            if (valid==null) { accepted=null; history.clear(); return; }
            var next=new StormSupport(id,stage.serverTime(),revision,stage.origin(),frame,valid,stage.epoch(),stage.mode());
            if (!next.sameStream(accepted) || accepted.tick+1!=next.tick) history.clear();
            history.addLast(accepted=next);
            while (history.size()>RideHistory.MAX_BATCH+2) history.removeFirst();
            var point=frame.project(frame.rig().bind(13,2,-582,998),new Vector3d(2,-582,998));
            center=Vec3.atLowerCornerOf(stage.origin()).add(point.x,point.y,point.z);
        }

        void publish(ServerPlayer player,StormPacket stage,boolean initial) {
            if (accepted==null || !stage.id().equals(id) || stage.serverTime()!=accepted.tick
                    || !stage.origin().equals(accepted.origin) || stage.divisor()!=1
                    || player.distanceToSqr(center)>128.*128) {
                if (sent.remove(player)!=null)
                    PacketDistributor.sendToPlayer(player,new StormSupportPacket(stage,0,null,null));
                return;
            }
            boolean full=initial || sent.getOrDefault(player,-1L)!=revision || stage.serverTime()%40==0;
            PacketDistributor.sendToPlayer(player,new StormSupportPacket(stage,revision,full?air:null,full?fixtures:null));
            sent.put(player,revision);
        }
    }

    static void clearClient() {
        mirror=null;
        replica=null;
        received=0;
        sequence=false;
        supplied.clear();
    }

    static void receive(Level level,StormSupportPacket packet) {
        var stage=packet.stage();
        if (replica!=level) clearClient();
        if (mirror!=null && mirror.id.equals(stage.id()) && mirror.tick>stage.serverTime()) return;
        if (packet.revision()==0 || stage.mode()==StormPacket.Mode.STOP || stage.divisor()!=1) {
            clearClient();
            return;
        }
        var rig=StormAssets.load().getNow(null);
        if (rig==null) return;
        StormFixtures verified;
        if (mirror!=null && mirror.id.equals(stage.id()) && mirror.revision==packet.revision()) verified=mirror.cells;
        else {
            var air=packet.air();
            if (air==null) { clearClient(); return; }
            verified=StormFixtures.read(material(new StormEdits(rig.design().volume()),air),packet.fixtures());
            if (verified==null) { clearClient(); return; }
        }
        // Sample exactly the accepted server endpoint. Never extrapolate between packets.
        var view=stage.render(rig,stage.liveUpdates()?1:0,0);
        replica=level;
        var next=new StormSupport(stage.id(),stage.serverTime(),packet.revision(),stage.origin(),view,verified,
                stage.epoch(),stage.mode());
        sequence=next.sameStream(mirror) && mirror.tick+1==stage.serverTime();
        arrivalFrame=frameIndex;
        arrivalNanos=System.nanoTime();
        received=level.getGameTime();
        mirror=next;
        if (!sequence) supplied.clear();
        supplied.addLast(mirror);
        while (supplied.size()>12) supplied.removeFirst();
    }
}
