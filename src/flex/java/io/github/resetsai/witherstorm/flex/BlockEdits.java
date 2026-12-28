package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.sounds.SoundSource;
import net.minecraft.stats.Stats;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.portal.DimensionTransition;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.EventHooks;
import net.neoforged.neoforge.event.level.BlockEvent;

/** Bounded server-side adapter for single-cell vanilla placements and harvesting in the logical level. */
final class BlockEdits {
    private static final Set<Block> FIXTURES = Set.of(Blocks.LEVER,Blocks.LADDER,Blocks.REPEATER,Blocks.COMPARATOR,
            Blocks.REDSTONE_WIRE,Blocks.REDSTONE_LAMP,Blocks.REDSTONE_BLOCK,Blocks.REDSTONE_TORCH,
            Blocks.REDSTONE_WALL_TORCH,Blocks.HOPPER,Blocks.CHEST,Blocks.POLISHED_DEEPSLATE,Blocks.AMETHYST_BLOCK,
            Blocks.PURPUR_BLOCK,Blocks.SEA_LANTERN,Blocks.CRYING_OBSIDIAN,Blocks.DEEPSLATE,Blocks.OBSIDIAN,
            Blocks.POLISHED_BLACKSTONE_BRICKS,Blocks.CHISELED_POLISHED_BLACKSTONE,Blocks.DEEPSLATE_BRICKS,
            Blocks.DEEPSLATE_TILES);

    static boolean ordinary(Block block) {
        return block.getClass() == Block.class && BuiltInRegistries.BLOCK.getKey(block).getNamespace().equals("minecraft")
                && block.defaultBlockState().canOcclude() && !block.defaultBlockState().hasBlockEntity();
    }

    private static boolean supported(Block block) { return ordinary(block) || FIXTURES.contains(block); }

    static boolean place(VolumeAccess ctx, ProjectedGrid.Hit hit, InteractionHand hand) {
        var player = ctx.player();
        var grid = ctx.grid();
        var item = player.getItemInHand(hand);
        if (item.isEmpty() || !(item.getItem() instanceof BlockItem blockItem) || blockItem.getClass() != BlockItem.class
                || !item.isComponentsPatchEmpty() || !item.isItemEnabled(grid.enabledFeatures())
                || !supported(blockItem.getBlock())) return false;
        var input = new LocalPlacement(player,grid,hand,ctx.localHit(hit),ctx.rig().projected().map,hit.pos());
        var at = input.getClickedPos();
        var local = at.subtract(ctx.rig().origin());
        if (!ctx.permits(local,VolumeActionEvent.Operation.PLACE) || !grid.isEmptyBlock(at)
                || !ctx.rig().projected().cells.getBlockState(local).isAir() || !input.canPlace()) return false;
        var next = blockItem.getBlock().getStateForPlacement(input);
        if (next == null || !next.canSurvive(grid,at) || next.is(Blocks.CHEST) && next.getValue(ChestBlock.TYPE) != ChestType.SINGLE)
            return false;
        if (!next.getCollisionShape(grid,at).isEmpty()) {
            var bounds = ctx.rig().projected().bounds(local).deflate(1e-6);
            if (!ctx.world().noCollision(bounds) || !ctx.world().getEntities((Entity)null,bounds,
                    e -> !e.isSpectator() && e.blocksBuilding).isEmpty()) return false;
        }
        // Capture like NeoForge's placement hook, but retain the transformed context and single target.
        if (grid.captureBlockSnapshots || grid.restoringBlockSnapshots || !grid.capturedBlockSnapshots.isEmpty()) return false;
        grid.captureBlockSnapshots = true;
        boolean placed;
        try {
            placed = grid.setBlock(at,next,Block.UPDATE_ALL);
        } finally {
            grid.captureBlockSnapshots = false;
        }
        var changes = new ArrayList<>(grid.capturedBlockSnapshots);
        grid.capturedBlockSnapshots.clear();
        boolean accepted = false;
        try {
            if (!placed || changes.size() != 1 || !changes.getFirst().getPos().equals(at)
                    || EventHooks.onBlockPlace(player,changes.getFirst(),hit.face())
                    || grid.getBlockState(at) != next || player.getItemInHand(hand) != item || item.isEmpty()) return false;
            accepted = true;
        } finally {
            if (!accepted) {
                grid.restoringBlockSnapshots = true;
                try {
                    for (var snap : changes.reversed()) snap.restore(snap.getFlags() | Block.UPDATE_CLIENTS);
                } finally {
                    grid.restoringBlockSnapshots = false;
                }
            }
        }
        var old = changes.getFirst().getState();
        next.getBlock().setPlacedBy(grid,at,next,player,item);
        next.onPlace(grid,at,old,false);
        grid.markAndNotifyBlock(at,grid.getChunkAt(at),old,next,Block.UPDATE_ALL,512);
        grid.gameEvent(GameEvent.BLOCK_PLACE,at,GameEvent.Context.of(player,next));
        ctx.rig().growth.protect(local);
        ctx.rig().setDirty();
        player.awardStat(Stats.ITEM_USED.get(item.getItem()));
        item.consume(1,player);
        var sound = next.getSoundType(grid,at,player);
        sound(ctx,ctx.center(local),sound.getPlaceSound());
        LogUtils.getLogger().debug("FLEX_PLACE v={} local={} item={} remaining={}",ctx.rig().version(),
                local.toShortString(),next,item.getCount());
        return true;
    }

    static boolean destroy(VolumeAccess ctx, ProjectedGrid.Hit hit, BlockState state) {
        var player = ctx.player();
        var grid = ctx.grid();
        var at = ctx.address(hit.pos());
        var block = state.getBlock();
        var tool = player.getMainHandItem();
        if (!supported(block) || !ctx.permits(hit.pos(),VolumeActionEvent.Operation.BREAK)
                || !tool.isEmpty() && !tool.getItem().canAttackBlock(state,grid,at,player)) return false;
        // CommonHooks.fireBlockBreak sends an update for the storage coordinate to the observer on denial.
        // Post the same cancellable event here, without leaking a foreign block into the player's level.
        if (NeoForge.EVENT_BUS.post(new BlockEvent.BreakEvent(grid,at,state,player)).isCanceled()
                || grid.getBlockState(at) != state || player.getMainHandItem() != tool) return false;
        var entity = grid.getBlockEntity(at);
        var nearby = new AABB(at).inflate(2);
        var existing = grid.getEntities((Entity)null,nearby,BlockEdits::loot);
        var oldTool = tool.copy();
        boolean harvest = !player.isCreative() && state.canHarvestBlock(grid,at,player);
        var removed = block.playerWillDestroy(grid,at,state,player);
        if (!removed.onDestroyedByPlayer(grid,at,player,harvest,grid.getFluidState(at))) return false;
        block.destroy(grid,at,removed);
        if (!player.isCreative()) {
            tool.mineBlock(grid,removed,at,player);
            if (harvest) block.playerDestroy(grid,player,at,removed,entity,oldTool);
            if (tool.isEmpty() && !oldTool.isEmpty()) EventHooks.onPlayerDestroyItem(player,oldTool,InteractionHand.MAIN_HAND);
        }
        var contact = hit.world();
        var exit = contact.add(player.getEyePosition().subtract(contact).normalize().scale(.32));
        int drops = 0;
        for (var drop : grid.getEntities((Entity)null,nearby,BlockEdits::loot)) {
            if (existing.contains(drop)) continue;
            var moved = drop.changeDimension(new DimensionTransition(ctx.world(),exit,drop.getDeltaMovement().scale(.5),
                    drop.getYRot(),drop.getXRot(),DimensionTransition.DO_NOTHING));
            if (moved instanceof ItemEntity item) drops += item.getItem().getCount();
        }
        ctx.rig().growth.protect(hit.pos());
        ctx.rig().setDirty();
        ctx.world().sendParticles(new BlockParticleOption(ParticleTypes.BLOCK,state),
                contact.x,contact.y,contact.z,16,.22,.22,.22,.06);
        sound(ctx,contact,state.getSoundType(grid,at,player).getBreakSound());
        LogUtils.getLogger().debug("FLEX_BREAK v={} local={} material={} drops={} damage={}",ctx.rig().version(),
                hit.pos().toShortString(),state,drops,tool.getDamageValue());
        return true;
    }

    private static boolean loot(Entity e) { return e instanceof ItemEntity || e instanceof ExperienceOrb; }

    private static void sound(VolumeAccess ctx, Vec3 point, net.minecraft.sounds.SoundEvent sound) {
        ctx.world().playSound(null,point.x,point.y,point.z,sound, SoundSource.BLOCKS,1,.95F);
    }

    private BlockEdits() {}
}
