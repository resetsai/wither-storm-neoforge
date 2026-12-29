package io.github.resetsai.witherstorm.flex;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.projectile.WitherSkull;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.EntityBasedExplosionDamageCalculator;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.EventHooks;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.ExplosionEvent;
import net.neoforged.neoforge.event.level.ExplosionKnockbackEvent;

/** One original exterior impact. No entity damage, fire, proxy world entity or replay. */
@EventBusSubscriber(modid="witherstorm")
final class StormImpact {
    private static final float POWER=10;
    static final int LIMIT=12, REACH=(int)(2*POWER)+2;
    private static final net.minecraft.core.Direction[] SIDES=net.minecraft.core.Direction.values();

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void noVictims(ExplosionEvent.Detonate event) {
        if (event.getExplosion() instanceof Burst) event.getAffectedEntities().clear();
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void noImpulse(ExplosionKnockbackEvent event) {
        // Another listener may put an entity back or supply a nonzero impulse after the calculator.
        // This only affects our own terrain-only transaction, never vanilla TNT or other explosions.
        if (event.getExplosion() instanceof Burst) event.setKnockbackVelocity(Vec3.ZERO);
    }

    static boolean ordinary(BlockState state) {
        return !state.hasBlockEntity() && state.getFluidState().isEmpty()
                && (state.is(Blocks.STONE) || state.is(Blocks.COBBLESTONE) || state.is(Blocks.OAK_PLANKS)
                || state.is(Blocks.DIRT) || state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.GRANITE));
    }

    // Existing full materials allowed next to an affected block. Sharing
    // its impact plane does not authorize breaking a supporting block.
    static boolean wallMaterial(BlockState state) {
        return ordinary(state) || state.is(Blocks.OBSIDIAN) || state.is(Blocks.BEDROCK) || state.is(Blocks.GLASS);
    }

    /** Event context only. The block assembly is never represented by this projectile. */
    static WitherSkull contact(ServerLevel level,ServerPlayer owner,HitResult hit,Vec3 velocity) {
        var skull=new WitherSkull(EntityType.WITHER_SKULL,level);
        skull.setOwner(owner);
        skull.setPos(hit.getLocation());
        skull.setDeltaMovement(velocity);
        return EventHooks.onProjectileImpact(skull,hit) || skull.isRemoved() ? null : skull;
    }

    static int apply(ServerLevel level,ServerPlayer owner,BlockHitResult hit,BlockState expected,
                     WitherSkull skull,StormShotWard ward,BooleanSupplier still,BooleanSupplier active) {
        BlockPos target=hit.getBlockPos();
        Vec3 at=hit.getLocation();
        if (!ordinary(expected)) return -1;
        var guard=new Guard(level,owner,skull,target,ward);
        if (!still.getAsBoolean() || !guard.allowed() || !still.getAsBoolean()) return -1;
        var event=new Burst(guard,at);
        if (EventHooks.onExplosionStart(level,event) || !guard.allowed() || !still.getAsBoolean()) return -1;
        return event.resolve(still,()->active.getAsBoolean() && ward.outside());
    }

    private static final class Guard extends EntityBasedExplosionDamageCalculator {
        final ServerLevel level;
        final ServerPlayer owner;
        final WitherSkull skull;
        final BlockPos target;
        final StormShotWard ward;
        final HashMap<BlockPos,BlockState> picked=new HashMap<>();

        Guard(ServerLevel level,ServerPlayer owner,WitherSkull skull,BlockPos target,StormShotWard ward) {
            super(skull);
            this.level=level;
            this.owner=owner;
            this.skull=skull;
            this.target=target;
            this.ward=ward;
        }

        boolean allowed() {
            return ward.clear() && level.getGameRules().getBoolean(GameRules.RULE_MOBGRIEFING)
                    && EventHooks.canEntityGrief(level,skull) && !skull.isRemoved() && skull.getOwner()==owner
                    && StormShotSweep.loaded(level,new AABB(target).inflate(REACH))
                    && ward.clear();
        }

        private boolean eligible(BlockPos pos,BlockState state) {
            return pos.distSqr(target)<=LIMIT*LIMIT && ordinary(state) && level.mayInteract(owner,pos)
                    && state.canEntityDestroy(level,pos,skull) && level.getWorldBorder().isWithinBounds(pos);
        }

        @Override public Optional<Float> getBlockExplosionResistance(Explosion burst,BlockGetter reader,
                BlockPos pos,BlockState state,FluidState fluid) {
            if (pos.distSqr(target)>LIMIT*LIMIT) return Optional.of(Float.MAX_VALUE);
            if (state.isAir()) return Optional.empty();
            if (!eligible(pos,state)) return Optional.of(Float.MAX_VALUE);
            var resistance=super.getBlockExplosionResistance(burst,reader,pos,state,fluid);
            return resistance.map(f->f<=6f ? Math.min(f,.6f) : f);
        }

        @Override public boolean shouldBlockExplode(Explosion e,BlockGetter reader,BlockPos pos,BlockState state,float power) {
            if (!eligible(pos,state) || !super.shouldBlockExplode(e,reader,pos,state,power)) return false;
            picked.put(pos.immutable(),state);
            return true;
        }

        @Override public boolean shouldDamageEntity(Explosion explosion,Entity entity) { return false; }
        @Override public float getKnockbackMultiplier(Entity entity) { return 0; }

        boolean current(BlockPos pos) {
            var state=picked.get(pos);
            if (state==null || !eligible(pos,state) || !level.hasChunkAt(pos)
                    || level.getBlockState(pos)!=state || level.getBlockEntity(pos)!=null) return false;
            // Do not withdraw support from a chest, hanging fixture or unknown neighbour.
            for (var d:SIDES) {
                var adjacent=level.getBlockState(pos.relative(d));
                if (!adjacent.isAir() && !wallMaterial(adjacent)) return false;
            }
            return true;
        }
    }

    /** Vanilla computes rays and posts Detonate. Recheck the mutable event results
     * before each real state receives its one and only onExplosionHit. */
    private static final class Burst extends Explosion {
        private final Guard guard;
        Burst(Guard guard,Vec3 at) {
            super(guard.level,guard.skull,null,guard,at.x,at.y,at.z,POWER,false,
                    guard.level.getGameRules().getBoolean(GameRules.RULE_MOB_EXPLOSION_DROP_DECAY)
                            ? BlockInteraction.DESTROY_WITH_DECAY : BlockInteraction.DESTROY,
                    ParticleTypes.EXPLOSION,ParticleTypes.EXPLOSION_EMITTER,SoundEvents.GENERIC_EXPLODE);
            this.guard=guard;
        }

        // A listener must not be able to advance or replay the transaction.
        @Override public void explode() {}
        @Override public void finalizeExplosion(boolean particles) {}

        int resolve(BooleanSupplier still,BooleanSupplier active) {
            var level=guard.level;
            clearToBlow();
            super.explode();
            if (getToBlow().size()>4096 || !guard.allowed() || !still.getAsBoolean()) return -1;
            var approved=new LinkedHashSet<BlockPos>();
            for (var candidate:new ArrayList<>(getToBlow())) {
                if (candidate==null || !guard.picked.containsKey(candidate)) return -1;
                approved.add(candidate.immutable());
            }
            if (!approved.contains(guard.target)) return -1;
            for (var pos:approved) {
                if (!active.getAsBoolean() || !guard.current(pos) || !active.getAsBoolean()
                        || NeoForge.EVENT_BUS.post(new BlockEvent.BreakEvent(
                        level,pos,guard.picked.get(pos),guard.owner)).isCanceled()) return -1;
            }
            if (!guard.allowed() || !still.getAsBoolean() || getToBlow().size()>4096 || !approved.equals(new LinkedHashSet<>(getToBlow()))) return -1;
            for (var pos:approved) if (!guard.current(pos)) return -1;
            if (!guard.ward.clear()) return -1;
            int removed=0;
            var drops=new ArrayList<Drop>();
            for (var pos:approved) {
                if (!active.getAsBoolean()) break;
                if (!guard.current(pos)) continue;
                if (!active.getAsBoolean()) break;
                guard.picked.get(pos).onExplosionHit(level,pos,this,(stack,at)->merge(drops,stack,at));
                if (level.getBlockState(pos).isAir()) removed++;
            }
            for (var drop:drops) Block.popResource(level,drop.pos,drop.stack);
            if (removed>0) {
                var p=center();
                level.playSound(null,p.x,p.y,p.z,SoundEvents.GENERIC_EXPLODE.value(),SoundSource.BLOCKS,4f,.78f);
                level.sendParticles(ParticleTypes.EXPLOSION_EMITTER,p.x,p.y,p.z,1,0,0,0,0);
            }
            return removed;
        }
    }

    private record Drop(BlockPos pos,ItemStack stack) {}
    private static void merge(ArrayList<Drop> drops,ItemStack stack,BlockPos at) {
        for (var entry:drops) {
            var to=entry.stack;
            if (!ItemStack.isSameItemSameComponents(to,stack)) continue;
            int n=Math.min(stack.getCount(),Math.min(16,to.getMaxStackSize())-to.getCount());
            if (n>0) {
                to.grow(n);
                stack.shrink(n);
                if (stack.isEmpty()) return;
            }
        }
        if (!stack.isEmpty()) drops.add(new Drop(at.immutable(),stack));
    }

    private StormImpact() {}
}
