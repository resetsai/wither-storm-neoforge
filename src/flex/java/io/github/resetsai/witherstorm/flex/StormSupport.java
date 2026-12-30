package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import io.github.resetsai.witherstorm.flex.motion.StormScore;
import io.github.resetsai.witherstorm.flex.skin.StormPatch;
import io.github.resetsai.witherstorm.flex.volume.StormEdits;
import io.github.resetsai.witherstorm.flex.volume.StormEditsWindow;
import io.github.resetsai.witherstorm.flex.volume.StormVolume.Bounds;
import java.util.Arrays;
import java.util.UUID;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;
import org.joml.Vector3d;

/** A single immutable material-and-pose version. No entity classification and no world reads per corner. */
record StormSupport(UUID id,long tick,long revision,BlockPos origin,StormFrame frame,StormFixtures cells,
                    long epoch,StormPacket.Mode mode) {
    StormSupport(UUID id,long tick,long revision,BlockPos origin,StormFrame frame,StormFixtures cells) {
        this(id,tick,revision,origin,frame,cells,0,frame.action()==null?StormPacket.Mode.BIND:StormPacket.Mode.LIVE);
    }
    /** Entity.equals compares reusable network IDs. A contact or material
     * receipt belongs to one instance, including across player respawns.
     * Values must not hold the actor. Access stays on the simulation thread. */
    static <K extends Entity,V> Map<K,V> actorMap() {
        return new com.google.common.collect.MapMaker().concurrencyLevel(1).weakKeys().makeMap();
    }

    boolean sameStream(StormSupport previous) {
        return previous!=null && id.equals(previous.id) && origin.equals(previous.origin)
                && revision==previous.revision && epoch==previous.epoch && mode==previous.mode
                && cells==previous.cells && frame.rig()==previous.frame.rig();
    }

    private static final BlockPos MIN=new BlockPos(-6,-594,987),MAX=new BlockPos(10,-573,1003);
    static final Bounds GRID=new Bounds(-6,-594,987,11,-572,1004);
    static final int R=6;
    static Bounds area(BlockPos site) {
        return site==null?GRID:new Bounds(site.getX()-R,site.getY()-R,site.getZ()-R,
                site.getX()+R+1,site.getY()+R+1,site.getZ()+R+1);
    }
    static StormWorkset active;
    static Source source;
    private static Level replica;
    private static StormSupport mirror;
    private static StormJoin.Pending transfer;
    private static StormPacket latest;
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
        // A newly discovered local patch can be appreciably faster than a broad jaw pose.
        // Consume a complete short burst now if the last confirmed endpoint is reachable.
        // All legs still pass History.travel, including the per-step and total-distance caps.
        var reached=latestReachable(supplied,previous,wanted,mirror);
        if (reached!=null) return reached;
        var step=advance(supplied,previous,wanted);
        return mirror.tick-step.tick<=3 ? step : wanted;
    }

    /** The latest frame may already be too far away even though the middle
     * of this same confirmed burst is reachable. Do not send an endpoint the
     * current server poses have already superseded. Full sweeps and packet
     * validation are still mandatory. No synthetic pose, extrapolation or
     * history extension when a frame or revision is missing. */
    static StormSupport latestReachable(Iterable<StormSupport> history,StormSupport previous,
                                        StormSupport wanted,StormSupport latest) {
        if (catchUp(history,previous,wanted,latest)) return latest;
        if (previous==null || previous.mode!=StormPacket.Mode.LIVE || previous.cells.site==null
                || wanted.tick<=previous.tick
                || !wanted.sameStream(previous) || !latest.sameStream(previous)
                || latest.tick-wanted.tick<=3 || latest.tick-previous.tick>6+3
                || !chain(history,previous,latest,unused->{})) return null;
        // Keep each replay within six real material steps. A packet burst
        // may contain more if its last three poses can wait for the next
        // simulation tick. Never expose those pending poses as fresh ground.
        long seek=Math.max(previous.tick+3,latest.tick-3);
        StormSupport first=null;
        for (var pose:history) {
            if (pose.tick==seek && previous.center().distanceToSqr(pose.center())<=81) {
                first=pose;
                // Preserve the existing split for longer bursts. Only
                // a short (up to six poses) catch-up is retimed.
                if (latest.tick-seek<3 || latest.tick-previous.tick>6) break;
            }
            // The oldest valid endpoint can expire in transit. Keep a
            // one-tick delivery margin only when the adjacent, already
            // received pose fits the same six-leg and nine-block budgets.
            if (first!=null && pose.tick==seek+1) {
                if (previous.center().distanceToSqr(pose.center())<=81) return pose;
                break;
            }
        }
        return first;
    }

    static boolean catchUp(Iterable<StormSupport> supplied,StormSupport previous,StormSupport wanted,
                           StormSupport latest) {
        return previous!=null && previous.cells.site!=null && wanted.tick>previous.tick
                && wanted.sameStream(previous) && latest.sameStream(previous) && latest.tick>=wanted.tick
                && latest.tick-previous.tick>3 && latest.tick-previous.tick<=6
                && previous.center().distanceToSqr(latest.center())<=81
                && chain(supplied,previous,latest,unused->{});
    }

    static void preceding(Level level,StormSupport previous,StormSupport next,java.util.function.Consumer<StormSupport> use) {
        if (level==null) return;
        if (level.isClientSide) {
            if (level==replica) {
                if (transfer!=null && transfer.endpoint()==next) chain(transfer.outgoing(),previous,next,use);
                else chain(supplied,previous,next,use);
            }
        } else if (source!=null && source.world==level) {
            var local=active.get(next.cells.site);
            if (local!=null) chain(local.history,previous,next,use);
        }
    }

    BlockPos min() { return cells.site==null?MIN:cells.site.offset(-R,-R,-R); }
    BlockPos max() { return cells.site==null?MAX:cells.site.offset(R,R,R); }
    boolean includes(BlockPos p) { return cells.grid.contains(p.getX(),p.getY(),p.getZ()); }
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

    // Render-only. A long main draw can outlive the 150 ms motion budget even
    // when the pose and cell packet were consumed together in this frame.
    // Return no motion history, permissions, body lookup or interaction witness.
    static StormFixtures appearance(Level level,StormPacket stage) {
        var s=mirror;
        if (s==null || level==null || level!=replica || !level.isClientSide || stage.divisor()!=1
                || s.mode()!=stage.mode() || stage.mode()==StormPacket.Mode.STOP || s.epoch()!=stage.epoch()
                || !s.origin().equals(stage.origin()) || !s.id().equals(stage.id())) return null;
        long age=level.getGameTime()-received, delta=s.tick()-stage.serverTime();
        return age>=-3 && age<=10 && delta>=0 && delta<20?s.cells():null;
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
        return recent(level,source);
    }

    /** A paired handoff arrives twice on the very same server tick. It is
     * not a new movement frame. A local actor that already stood on that
     * joint may ask to recheck the footprint; do not expose this as current
     * support for selection, editing, other actors or another swept step. */
    static StormJoin.Pending recheck(Level level) {
        if (level==null || !level.isClientSide || level!=replica || sequence || latest==null
                || latest.liveUpdates() || latest.pressure()!=null || latest.focus()!=null
                || latest.cue().beat()!=StormScore.Beat.IDLE) return null;
        return recheck(transfer,mirror,level.getGameTime(),received,System.nanoTime()-arrivalNanos);
    }

    static StormJoin.Pending recheck(StormJoin.Pending pair,StormSupport newest,long local,
                                     long received,long elapsed) {
        if (pair==null || newest!=pair.arrival() || local-received!=4 || elapsed<0 || elapsed>150_000_000L
                || local<newest.tick || local-newest.tick>3) return null;
        var outgoing=pair.outgoing();
        if (outgoing.size()<2) return null;
        var before=outgoing.get(outgoing.size()-2);
        return before.tick+1==newest.tick && before.sameStream(pair.endpoint()) ? pair : null;
    }

    private static StormSupport recent(Level level,Source s) {
        if (s==null || level!=s.world || s.accepted==null) return null;
        long age=level.getGameTime()-s.accepted.tick();
        return age>=0 && age<=1?s.accepted:null;
    }

    static void note(Entity e) {
        if (!e.level().isClientSide && active!=null) active.note(e);
    }

    /** Motion follows the same verified window as the recipient's stream.
     * For entities with no outbound view, selected() is just nearest(). */
    static StormSupport at(Entity actor) {
        var world=actor.level();
        if (world.isClientSide) return contact(world);
        return active==null?null:recent(world,active.selected(actor));
    }

    static StormSupport at(Level level,Vec3 at) {
        if (level==null) return null;
        if (level.isClientSide) return contact(level);
        return active==null?null:recent(level,active.nearest(at));
    }

    static Source nativeSource(ServerLevel level,StormSupport s) {
        var source=active==null || s==null?null:active.get(s.cells.site);
        return source!=null && source.world==level && source.id.equals(s.id) && level.getGameTime()-s.tick<=1?source:null;
    }

    static StormSupport continuing(Level level,StormSupport old) {
        if (level.isClientSide) {
            var requested=contact(level);
            if (transfer!=null && transfer.available(old,requested)) return transfer.endpoint();
            return requested;
        }
        return active==null || old==null?null:recent(level,active.get(old.cells.site));
    }

    /** Do not carry on a superseded pose just before a material handoff.
     * Only a grounded client with the exact last foot box can consume this
     * short, *already received* chain. It still undergoes every passage,
     * terrain and packet check. Never advance a pending two-chart endpoint. */
    static StormSupport rider(Level level,StormSupport old,long exactAt) {
        var wanted=continuing(level,old);
        if (level!=replica || !level.isClientSide || latest==null || mirror==null
                || !sequence || transfer!=null || latest.liveUpdates() || latest.pressure()!=null
                || latest.focus()!=null || latest.cue().beat()!=StormScore.Beat.IDLE)
            return wanted;
        var chosen=confirmedStep(supplied,old,wanted,mirror);
        if (chosen==wanted) chosen=nextFromSole(supplied,old,wanted,mirror,level.getGameTime(),exactAt);
        if (chosen!=wanted && Boolean.getBoolean("witherstorm.showcase"))
            LogUtils.getLogger().debug("STORM_RIDER_STEP from={} nominal={} requested={} revision={}",
                    old.tick,wanted.tick,chosen.tick,chosen.revision);
        return chosen;
    }

    /** A three-step carry can leave the nominal clock two ticks behind
     * the actual sole on the next tick. Require that precise contact and
     * every received pose, including the preceding local tick. Never
     * move beyond four past nominal, including the repeated-clock case. */
    static StormSupport nextFromSole(Iterable<StormSupport> poses,StormSupport old,StormSupport wanted,
                                    StormSupport newest,long local,long heldAt) {
        // The nominal clock can equal the exact sole reached on the
        // preceding logic step, even when level time itself repeated.
        // Four newer poses would expire a walk on the unchanged sole.
        // First verify the actual footprint's own time, then every leg.
        if (old!=null && wanted==old && newest!=null && old.mode==StormPacket.Mode.LIVE
                && old.cells.site!=null && (heldAt==local || heldAt==local-1)
                && old.tick==local && newest.tick-local==4) {
            long expected=heldAt;
            StormSupport third=null;
            for (var pose:poses) {
                if (pose.tick<heldAt) continue;
                if (pose.tick!=expected++ || !pose.sameStream(old)
                        || pose.tick==local && pose!=old) return wanted;
                if (pose.tick==local+3) third=pose;
                if (pose==newest) {
                    if (catchUp(poses,old,newest,newest)) return newest;
                    // Do not cross the nine-block threshold. Retain the
                    // fourth confirmed step for the next logic update.
                    return third!=null && confirmedStep(poses,old,old,third)==third ? third : wanted;
                }
            }
            return wanted;
        }
        if (old==null || wanted==null || newest==null || heldAt!=local-1 || wanted.tick!=local
                || old.tick!=local+2 || newest.tick<=old.tick || newest.tick-old.tick>2
                || !wanted.sameStream(old) || !newest.sameStream(old)) return wanted;
        long expected=heldAt;
        for (var sample:poses) {
            if (sample.tick<heldAt) continue;
            if (sample.tick!=expected++ || !sample.sameStream(old)
                    || sample.tick==local && sample!=wanted
                    || sample.tick==old.tick && sample!=old
                    || sample.tick==newest.tick && sample!=newest) return wanted;
            if (sample==newest) break;
        }
        // Re-use all ordinary chart, distance, presence and stream gates.
        // The subsequent History.travel still has to prove each swept leg.
        return expected==newest.tick+1 && confirmedStep(poses,old,old,newest)==newest ? newest : wanted;
    }

    static StormSupport confirmedStep(Iterable<StormSupport> poses,StormSupport old,
                                      StormSupport wanted,StormSupport newest) {
        // A client burst can leave the nominal clock one tick behind the
        // exact foot already carried on the preceding tick. In that case
        // use the actual foot as the baseline only if BOTH appear back to
        // back in this received sequence. Never infer the missing pose.
        var baseline=wanted;
        if (old!=null && wanted!=null && wanted.tick+1==old.tick && wanted.sameStream(old)) {
            boolean seen=false;
            for (var pose:poses) {
                if (seen) {
                    if (pose==old) baseline=old;
                    break;
                }
                if (pose==wanted) seen=true;
            }
        }
        if (old==null || wanted==null || newest==null || old.mode!=StormPacket.Mode.LIVE
                || old.cells.site==null
                || !wanted.sameStream(old) || !newest.sameStream(old)
                || newest.tick<=baseline.tick || newest.tick-baseline.tick>3
                || baseline.tick<old.tick || newest.tick-old.tick>3
                || !chain(poses,old,newest,unused->{})
                || old.center().distanceToSqr(newest.center())>81) return wanted;
        boolean received=false;
        for (var step:poses) {
            if (step==baseline) received=true;
            if (step==newest) return received?newest:wanted;
        }
        return wanted;
    }

    Vec3 center() {
        var site=cells.site;
        int owner=site==null?13:cells.base.volume().groupAt(site.getX(),site.getY(),site.getZ());
        double x=site==null?2:site.getX()+.5, y=site==null?-582:site.getY()+.5, z=site==null?998:site.getZ()+.5;
        var point=frame.project(frame.rig().bind(owner,x,y,z),new Vector3d(x,y,z));
        return Vec3.atLowerCornerOf(origin).add(point.x,point.y,point.z);
    }

    private static StormEditsWindow material(StormEdits base,long[] air,Bounds halo) {
        var edits=new StormEdits(base.volume());
        for (long encoded:air) {
            var p=BlockPos.of(encoded);
            int x=p.getX(), y=p.getY(), z=p.getZ();
            if (!halo.contains(x,y,z) || base.stateAt(x,y,z)<=0 || !edits.dig(x,y,z).changed())
                throw new IllegalArgumentException("Invalid material in support sample");
        }
        return edits.window(halo);
    }

    static double obstacle(ServerLevel world,StormFrame pose,Vec3 from,Vec3 to,double radius) {
        return source!=null && source.world==world?active.obstacle(pose,from,to,radius):StormBarrier.CLEAR;
    }

    static boolean attachmentsIn(ServerLevel world,AABB region) {
        return source!=null && source.world==world && active.attachmentsIn(region);
    }

    /** Original volume queries do not contain native changes. Bound each placed
     * material corner on the accepted pose, including one block of shape overhang.
     * This hull is for vetoes only. It never grants contact or interaction. */
    AABB attachmentBounds() {
        AABB union=null;
        for (var pos:cells.parts.keySet()) {
            for (int bit=0;bit<8;bit++) {
                var point=corner(pos,bit);
                var extent=new AABB(point,point);
                union=union==null?extent:union.minmax(extent);
            }
        }
        return union==null?null:union.inflate(1);
    }

    static void invalidate(ServerLevel body,BlockPos pos) {
        if (source!=null && source.body==body) active.invalidate(pos);
    }

    static void unloaded(ServerLevel body,LevelChunk chunk) {
        if (source!=null && source.body==body) active.unloaded(chunk);
    }

    static void reset(ServerLevel world) {
        if (source!=null && source.world==world) { source=null; active=null; }
    }

    static void accept(ServerLevel world,StormPacket stage,StormFrame frame) {
        accept(world,world.getServer().getLevel(StormGenerator.KEY),stage,frame);
    }

    static void accept(ServerLevel world,ServerLevel body,StormPacket stage,StormFrame frame) {
        if (stage.divisor()!=1 || body==null || stage.mode()==StormPacket.Mode.STOP) {
            reset(world);
            return;
        }
        if (source==null || source.world!=world || source.body!=body || !source.id.equals(stage.id())) {
            source=new Source(world,body,stage,frame,null);
            active=new StormWorkset(source);
        }
        active.update(stage,frame);
    }

    static void publish(ServerPlayer player,StormPacket stage,boolean initial) {
        if (source==null || source.world!=player.serverLevel()) return;
        active.publish(player,stage,initial);
    }

    static final class Source {
        final ServerLevel world,body;
        final UUID id;
        final BlockPos site;
        final Bounds grid,halo;
        final int countX;
        final LevelChunk[] chunks;
        long touched;
        final StormEdits base;
        final StormEditsWindow authored;
        final BlockState[] palette;
        final Map<ServerPlayer,Long> sent=StormSupport.actorMap();
        long revision;
        boolean dirty=true;
        long[] air,fixtures;
        StormFixtures valid;
        final java.util.ArrayDeque<StormSupport> history=new java.util.ArrayDeque<>();
        StormSupport accepted;
        Vec3 center;
        private AABB fixturesBounds;
        private StormSupport inspected;
        final StormBarrier.Cover cover=new StormBarrier.Cover();
        boolean attachmentsIn(AABB region) {
            if (accepted!=inspected) {
                fixturesBounds=accepted==null?null:accepted.attachmentBounds();
                inspected=accepted;
            }
            return fixturesBounds!=null && fixturesBounds.intersects(region);
        }

        Source(ServerLevel world,ServerLevel body,StormPacket stage,StormFrame frame,BlockPos site) {
            this.site=site;
            grid=area(site);
            halo=StormPatch.halo(grid);
            countX=((halo.x1()-1)>>4)-(halo.x0()>>4)+1;
            chunks=new LevelChunk[countX*(((halo.z1()-1)>>4)-(halo.z0()>>4)+1)];
            this.world=world; this.body=body; id=stage.id();
            base=new StormEdits(frame.rig().design().volume());
            authored=base.window(halo);
            palette=StormGenerator.states(base.volume());
        }

        static boolean ready(ServerLevel level,Bounds box) {
            if (box.y0()<level.getMinBuildHeight() || box.y1()>level.getMaxBuildHeight()) return false;
            for (int z=box.z0()>>4;z<=(box.z1()-1)>>4;z++)
                for (int x=box.x0()>>4;x<=(box.x1()-1)>>4;x++)
                    if (level.getChunkSource().getChunkNow(x,z)==null) return false;
            return true;
        }

        void unloaded(LevelChunk chunk) {
            for (var c:chunks) if (chunk==c) { invalidate(); return; }
        }

        void invalidate(BlockPos pos) {
            if (halo.contains(pos.getX(),pos.getY(),pos.getZ())) invalidate();
        }

        void invalidate() {
            if (accepted!=null) LogUtils.getLogger().debug("STORM_SUPPORT_INVALID tick={} revision={}",accepted.tick,revision);
            accepted=null;
            history.clear();
            dirty=true;
            valid=null;
            fixturesBounds=null;
            inspected=null;
            air=fixtures=null;
            Arrays.fill(chunks,null);
        }

        private boolean loaded() {
            for (int i=0;i<chunks.length;i++) {
                var chunk=body.getChunkSource().getChunkNow((halo.x0()>>4)+i%countX,(halo.z0()>>4)+i/countX);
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
            for (int y=halo.y0();y<halo.y1();y++) for (int z=halo.z0();z<halo.z1();z++)
                for (int x=halo.x0();x<halo.x1();x++) {
                    int i=(x>>4)-(halo.x0()>>4)+countX*((z>>4)-(halo.z0()>>4));
                    var c=chunks[i];
                    var real=c.getBlockState(p.set(x,y,z));
                    var expected=palette[authored.stateAt(x,y,z)];
                    if (real.hasBlockEntity() || c.getBlockEntities().containsKey(p)) {
                        // Only the shape and BlockState of a native, standalone container are sent.
                        // A storage entity never replaces an original body cell.
                        if (site==null || !expected.isAir()
                                || !StormStorage.accepts(real) && !StormStorage.redstoneEntity(real)) return null;
                        var box=c.getBlockEntity(p,LevelChunk.EntityCreationType.CHECK);
                        if (!StormStorage.matchesEntity(real,box)
                                || box.getLevel()!=body || box.getBlockState()!=real || box.isRemoved()
                                || !box.getBlockPos().equals(p)) return null;
                    }
                    if (real==expected) {
                        if (!real.isAir() && !real.isCollisionShapeFullBlock(body,p)) return null;
                        continue;
                    }
                    if (expected.isAir() && StormFixtures.supported(real)) {
                        if (count>=StormFixtures.LIMIT || !grid.contains(x,y,z)) return null;
                        if (count==extras.length) extras=Arrays.copyOf(extras,Math.max(16,2*count));
                        extras[count++]=StormFixtures.encode(p,real,grid);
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
                valid=air==null?null:StormFixtures.read(air.length==0?authored:material(base,air,halo),fixtures,site);
                LogUtils.getLogger().info("STORM_SUPPORT_SCAN revision={} holes={} additions={} volume={} us={}",revision,
                        valid==null?-1:air.length,valid==null?-1:fixtures.length,halo.volume(),(System.nanoTime()-start)/1000);
            }
            if (valid==null) { accepted=null; history.clear(); return; }
            var next=new StormSupport(id,stage.serverTime(),revision,stage.origin(),frame,valid,stage.epoch(),stage.mode());
            if (!next.sameStream(accepted) || accepted.tick+1!=next.tick) history.clear();
            history.addLast(accepted=next);
            while (history.size()>RideHistory.MAX_BATCH+2) history.removeFirst();
            center=accepted.center();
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
            PacketDistributor.sendToPlayer(player,new StormSupportPacket(stage,revision,full?air:null,full?fixtures:null,site));
            sent.put(player,revision);
        }
    }

    static void clearClient() {
        StormFootPhase.clear();
        mirror=null;
        transfer=null;
        latest=null;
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
        var site=packet.site();
        if (site!=null && rig.design().volume().groupAt(site.getX(),site.getY(),site.getZ())<0) {
            clearClient();
            return;
        }
        if (mirror!=null && mirror.id.equals(stage.id()) && mirror.revision==packet.revision()
                && mirror.origin.equals(stage.origin()) && java.util.Objects.equals(site,mirror.cells.site)) verified=mirror.cells;
        else {
            var air=packet.air();
            if (air==null) { clearClient(); return; }
            try {
                verified=StormFixtures.read(material(new StormEdits(rig.design().volume()),air,StormPatch.halo(area(site))),
                        packet.fixtures(),site);
            } catch (IllegalArgumentException bad) {
                clearClient();
                return;
            }
            if (verified==null) { clearClient(); return; }
        }
        // Sample exactly the accepted server endpoint. Never extrapolate between packets.
        boolean paired=mirror!=null && stage.equals(latest);
        var view=paired ? mirror.frame : stage.render(rig,stage.liveUpdates()?1:0,0);
        replica=level;
        var next=new StormSupport(stage.id(),stage.serverTime(),packet.revision(),stage.origin(),view,verified,
                stage.epoch(),stage.mode());
        sequence=next.sameStream(mirror) && mirror.tick+1==stage.serverTime();
        StormFootPhase.received(stage,sequence);
        arrivalFrame=frameIndex;
        arrivalNanos=System.nanoTime();
        received=level.getGameTime();
        if (paired && StormJoin.paired(mirror,next)) {
            transfer=new StormJoin.Pending(java.util.List.copyOf(supplied),next);
        } else if (!sequence || transfer!=null && next.tick-transfer.arrival().tick()>3) transfer=null;
        latest=stage;
        mirror=next;
        if (!sequence) supplied.clear();
        supplied.addLast(mirror);
        while (supplied.size()>12) supplied.removeFirst();
    }
}
