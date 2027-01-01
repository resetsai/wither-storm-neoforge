package io.github.resetsai.witherstorm.flex;

import static io.github.resetsai.witherstorm.flex.GrowthRules.require;

import com.mojang.logging.LogUtils;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.common.CommonHooks;

/** One transient controller per rig. Sweeps must come from consecutive accepted server poses. */
final class TendrilCut {
    record Sweep(Vec3 from,Vec3 to) {}
    record Receipt(UUID id,int group,UUID operator,BlockPos source,BlockCargo cargo,FlowPath.Peel peel) {
        Receipt(UUID id,int group,UUID operator,BlockPos source,BlockCargo cargo) {
            this(id,group,operator,source,cargo,null);
        }
        Receipt {
            require(peel==null || group==10 || group==12 || group==14,"表面牵引凭据归属错误");
        }
    }

    private static final int TICKS=2400, POINTS=64, CUTS=256, RANGE=128;
    private static final class Permit {
        final ServerPlayer owner;
        final BoundingBox area;
        final long opened;
        final int duration;
        final BooleanSupplier sight;
        FlowPath.Peel peel;
        boolean jaw;

        boolean material(BlockState state) {
            return jaw || peel!=null ? StormLift.material(state) : BeamExcavation.natural(state);
        }
        final Set<BlockPos> removed = new HashSet<>();
        long tick = Long.MIN_VALUE;
        boolean[] sealed;
        Vec3[] last;

        Permit(ServerPlayer owner,BoundingBox area,int duration,BooleanSupplier sight) {
            this.sight=sight;
            this.duration = duration;
            this.owner = owner;
            this.area = area;
            opened = owner.serverLevel().getGameTime();
        }
    }

    @FunctionalInterface interface Protection {
        boolean clear(ServerLevel world,int group,BlockPos block);
    }

    private final Protection protection;
    private final UUID rig;
    private final BiFunction<ServerLevel,UUID,ServerPlayer> session;
    private final HashMap<Integer,Permit> permits = new HashMap<>();
    private boolean busy;
    private long attempted = Long.MIN_VALUE;

    TendrilCut(UUID rig) {
        this(rig,(world,id) -> world.getServer().getPlayerList().getPlayer(id));
    }

    TendrilCut(UUID rig,BiFunction<ServerLevel,UUID,ServerPlayer> session) {
        this(rig,session,(world,group,block)->true);
    }

    TendrilCut(UUID rig,BiFunction<ServerLevel,UUID,ServerPlayer> session,Protection protection) {
        this.protection=Objects.requireNonNull(protection);
        this.rig = Objects.requireNonNull(rig);
        this.session = Objects.requireNonNull(session);
    }

    static boolean group(int index) { return index>=2 && index<=9 || index>=16 && index<=20; }
    static boolean source(int g) { return group(g) || g==10 || g==12 || g==14; }
    boolean active(int group) { return permits.containsKey(group); }
    boolean debitUsed(long now) { return attempted==now; }
    void deferThrottle(int group,long now) {
        Permit permit = permits.get(group);
        if (permit!=null && permit.tick!=Long.MIN_VALUE && permit.tick<now) permit.tick = now;
    }
    String status() { return "触手拆取授权 " + permits.size() + " 条"; }
    String stop(int group) { permits.remove(group); return status(); }
    String stop() { permits.clear(); return status(); }

    private boolean allowed(ServerLevel world,Permit permit) {
        var p = permit.owner;
        long age = world.getGameTime()-permit.opened;
        if (!world.getServer().isSameThread() || world.getServer().overworld()!=world || world.noSave
                || p.serverLevel()!=world || !p.isAlive() || p.isRemoved() || p.hasDisconnected()
                || !p.hasPermissions(2) || !p.isCreative() || !p.mayBuild() || age<0 || age>=permit.duration
                || permit.removed.size()>=CUTS
                || !(p.distanceToSqr(Vec3.atCenterOf(permit.area.getCenter()))<=RANGE*RANGE)) return false;
        return session.apply(world,p.getUUID())==p;
    }

    String start(ServerPlayer operator,int group,BlockPos a,BlockPos b) {
        return start(operator,group,a,b,TICKS);
    }

    String start(ServerPlayer operator,int group,BlockPos a,BlockPos b,int duration) {
        require(group(group),"只能授权一条指定的触手");
        return authorize(operator,group,a,b,duration,()->true);
    }

    /** Light may debit only the named surface cell. Recheck the full sight line after event listeners. */
    void aperture(ServerPlayer operator,int head,BlockPos target,BooleanSupplier clear) {
        require(head>=0 && head<3,"光束头号越界");
        authorize(operator,10+2*head,target,target,2,Objects.requireNonNull(clear));
    }

    /** Exclusive per-debit access for a previously surveyed, bounded surface. */
    void aperture(ServerPlayer operator,int head,BlockPos target,BooleanSupplier clear,StormLift lift) {
        require(lift==null || target.equals(lift.next()),"未经确认的牵引面");
        aperture(operator,head,target,clear);
        if (lift!=null) permits.get(10+2*head).peel=lift.peel();
    }

    /** An opposed bite can debit only the checked bottom cell. It has no
     * neighbouring peel authorization. The closing witness is rechecked
     * after event listeners, just like the eye's line of sight. */
    void pinch(ServerPlayer operator,int head,BlockPos target,BooleanSupplier clear) {
        aperture(operator,head,target,clear);
        permits.get(10+2*head).jaw=true;
    }

    private String authorize(ServerPlayer operator,int group,BlockPos a,BlockPos b,int duration,BooleanSupplier clear) {
        var world = operator.serverLevel();
        require(duration>=1 && duration<=TICKS,"触手授权时长越界");
        require(!busy && source(group),"授权通道正在使用或部位无效");
        require(Math.abs((long)a.getX()-b.getX())<=32 && Math.abs((long)a.getY()-b.getY())<=32
                && Math.abs((long)a.getZ()-b.getZ())<=32,"触手授权区域每轴最多 33 格");
        var area = BoundingBox.fromCorners(a,b);
        var permit = new Permit(operator,area,duration,clear);
        require(allowed(world,permit),"需要目标附近的主世界创造管理员");
        require(!active(group) || !allowed(world,permits.get(group)),"请先停止该触手的旧授权");
        require(TendrilTrace.loaded(world,a) && TendrilTrace.loaded(world,b),"授权目标未加载或越界");
        for (int x=area.minX()>>4;x<=area.maxX()>>4;x++) for (int z=area.minZ()>>4;z<=area.maxZ()>>4;z++) {
            var p = new BlockPos(Math.max(x<<4,area.minX()),area.minY(),Math.max(z<<4,area.minZ()));
            require(TendrilTrace.loaded(world,p),"授权范围跨越未激活区块");
        }
        require(pending(world)==null,"上笔触手实材尚未入账");
        permits.put(group,permit);
        return status()+" · "+group+" 号，最多 "+duration+" 刻";
    }

    /** At-least-once delivery. The receiver persists the ID and cargo together before ack. */
    Receipt pending(ServerLevel world) {
        require(!busy,"正在拆取，暂不可读交付收据");
        var held = new TendrilJournal(world,rig).pending();
        if (held==null) return null;
        var p = held.source();
        require(air(world,p),"收据来源未激活或已变化，暂停交付");
        var stored = world.getChunkSource().chunkMap.read(new ChunkPos(p)).join();
        require(stored.isPresent(),"触手来源区块尚未落盘");
        GrowthChunk.verify(stored.get(),p,Blocks.AIR.defaultBlockState());
        return held;
    }

    private static boolean air(ServerLevel world,BlockPos p) {
        return TendrilTrace.loaded(world,p) && world.getBlockState(p)==Blocks.AIR.defaultBlockState()
                && world.getBlockEntity(p)==null;
    }

    boolean ack(ServerLevel world,UUID id) {
        return !busy && new TendrilJournal(world,rig).ack(id);
    }

    private boolean current(ServerLevel world,int group,Permit permit) {
        return permits.get(group)==permit && allowed(world,permit);
    }

    /** One call per active group per server tick. Point order must remain stable for the whole permit. */
    List<Receipt> tick(ServerLevel world,int group,List<Sweep> points) {
        if (busy || !active(group)) return List.of();
        return tickPaths(world,group,points==null || points.size()>POINTS ? null :
                points.stream().map(Collections::singletonList).toList());
    }

    private static boolean continuous(List<Sweep> path,Vec3 last) {
        for (var sweep:path) {
            if (!TendrilTrace.valid(sweep) || last!=null && !last.equals(sweep.from())) return false;
            last=sweep.to();
        }
        return true;
    }

    private static TendrilTrace first(ServerLevel world,List<Sweep> path) {
        for (var sweep:path) {
            var hit=TendrilTrace.first(world,sweep);
            if (hit!=null) return hit;
        }
        return null;
    }

    /** Stable material lanes. Subdivision may vary by tick. All lanes share the segment budget. */
    List<Receipt> tickPaths(ServerLevel world,int group,List<List<Sweep>> points) {
        Permit permit = permits.get(group);
        if (permit==null || busy) return List.of();
        long now = world.getGameTime();
        if (!allowed(world,permit) || points==null || points.isEmpty() || points.size()>POINTS) {
            stop(group);
            return List.of();
        }
        if (permit.tick==now) return List.of();
        busy = true;
        try {
            int remaining=POINTS;
            for (var path:points) {
                if (path==null || path.isEmpty() || path.size()>remaining) {
                    stop(group);
                    return List.of();
                }
                remaining-=path.size();
            }
            if (permit.last==null) {
                permit.last = new Vec3[points.size()];
                permit.sealed = new boolean[points.size()];
            } else if (permit.tick+1!=now || points.size()!=permit.last.length) {
                stop(group);
                return List.of();
            }
            permit.tick = now;
            int candidate = -1;
            TendrilTrace contact = null;
            boolean live = false;
            for (int i=0;i<points.size();i++) {
                if (permit.sealed[i]) continue;
                var path = points.get(i);
                if (!continuous(path,permit.last[i])) {
                    permit.sealed[i] = true;
                    continue;
                }
                permit.last[i] = path.getLast().to();
                var hit = first(world,path);
                if (hit==null) {
                    live = true;
                    continue;
                }
                // Never let a point tunnel through a wall on the next tick. Even a lane
                // deferred by the shared debit budget stays sealed until re-authorized.
                permit.sealed[i] = true;
                if (hit!=TendrilTrace.BLOCKED && candidate<0 && attempted!=now && permit.area.isInside(hit.pos())
                        && !permit.removed.contains(hit.pos())) {
                    candidate = i;
                    contact = hit;
                }
            }
            if (candidate>=0) {
                attempted = now;
                var path = List.copyOf(points.get(candidate));
                var receipt = debit(world,group,permit,path,contact);
                if (receipt!=null) {
                    // A second wall anywhere on this path must seal the lane after debit.
                    if (current(world,group,permit) && first(world,path)==null) {
                        permit.sealed[candidate] = false;
                        live = true;
                    }
                    if (!live || !current(world,group,permit)) stop(group);
                    return List.of(receipt);
                }
            }
            if (!live || !current(world,group,permit)) stop(group);
            return List.of();
        } catch (RuntimeException failure) {
            stop();
            LogUtils.getLogger().error("FLEX_TENDRIL_PAUSE rig={} group={} check outbox before restarting",
                    rig,group,failure);
            return List.of();
        } finally {
            busy = false;
        }
    }

    private boolean clear(ServerLevel world,int group,Permit permit,List<Sweep> path,TendrilTrace hit,BlockState expected) {
        var p = hit.pos();
        var owner = permit.owner;
        if (!current(world,group,permit) || !permit.area.isInside(p)
                || TendrilTrace.occupied(world,new AABB(p).deflate(1e-7)) || permit.removed.contains(p)
                || world.captureBlockSnapshots || world.restoringBlockSnapshots || !world.capturedBlockSnapshots.isEmpty()
                || !hit.equals(first(world,path)) || !world.mayInteract(owner,p)
                || owner.blockActionRestricted(world,p,owner.gameMode.getGameModeForPlayer())
                || world.getBlockState(p)!=expected || !permit.material(expected)
                || expected.hasBlockEntity() || world.getBlockEntity(p)!=null) return false;
        for (var side : Direction.values()) {
            var q = p.relative(side);
            if (!TendrilTrace.loaded(world,q) || world.getBlockEntity(q)!=null) return false;
            var neighbor = world.getBlockState(q);
            if (!neighbor.getFluidState().isEmpty() || !neighbor.isAir()
                    && (side==hit.face() || !permit.material(neighbor))) return false;
        }
        return current(world,group,permit) && permit.sight.getAsBoolean() && protection.clear(world,group,p);
    }

    private Receipt debit(ServerLevel world,int group,Permit permit,List<Sweep> path,TendrilTrace hit) {
        var journal = new TendrilJournal(world,rig);
        var p = hit.pos();
        if (journal.pending()!=null || !TendrilTrace.loaded(world,p)) return null;
        var state = world.getBlockState(p);
        if (!clear(world,group,permit,path,hit,state)) return null;
        var cargo = BlockCargo.capture(world,p);
        var owner = permit.owner;
        if (CommonHooks.fireBlockBreak(world,owner.gameMode.getGameModeForPlayer(),owner,p,state).isCanceled()
                || !clear(world,group,permit,path,hit,state) || !cargo.matches(world,p)) return null;
        var receipt = new Receipt(UUID.randomUUID(),group,permit.owner.getUUID(),p,cargo,permit.peel);
        journal.prepare(receipt);
        cargo.remove(world,p);
        GrowthChunk.confirm(world,p,Blocks.AIR.defaultBlockState());
        journal.commit(receipt);
        permit.removed.add(p);
        LogUtils.getLogger().info("FLEX_TENDRIL_HELD id={} group={} source={} material={}",
                receipt.id(),group,p.toShortString(),state.getBlock());
        world.levelEvent(2001,p,Block.getId(state));
        world.gameEvent(GameEvent.BLOCK_DESTROY,p,GameEvent.Context.of(permit.owner,state));
        require(air(world,p),"触手扣款后来源已变化，请先核账");
        return receipt;
    }
}
