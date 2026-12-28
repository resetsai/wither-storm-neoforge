package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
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
import net.minecraft.world.item.DoubleHighBlockItem;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.portal.DimensionTransition;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.EventHooks;
import net.neoforged.neoforge.event.level.BlockEvent;

/** Bounded server-side adapter for placement and harvesting in the logical level. */
final class BlockEdits {
    private static final Set<Block> FIXTURES = Set.of(Blocks.LEVER,Blocks.LADDER,Blocks.REPEATER,Blocks.COMPARATOR,
            Blocks.REDSTONE_WIRE,Blocks.REDSTONE_LAMP,Blocks.REDSTONE_BLOCK,Blocks.REDSTONE_TORCH,
            Blocks.REDSTONE_WALL_TORCH,Blocks.HOPPER,Blocks.CHEST,Blocks.POLISHED_DEEPSLATE,Blocks.AMETHYST_BLOCK,
            Blocks.PURPUR_BLOCK,Blocks.SEA_LANTERN,Blocks.CRYING_OBSIDIAN,Blocks.DEEPSLATE,Blocks.OBSIDIAN,
            Blocks.POLISHED_BLACKSTONE_BRICKS,Blocks.CHISELED_POLISHED_BLACKSTONE,Blocks.DEEPSLATE_BRICKS,
            Blocks.DEEPSLATE_TILES,Blocks.PISTON,Blocks.STICKY_PISTON,Blocks.OAK_DOOR,Blocks.IRON_DOOR,Blocks.FURNACE,
            Blocks.STONE_PRESSURE_PLATE,Blocks.GLASS);

    static boolean ordinary(Block block) {
        return block.getClass() == Block.class && BuiltInRegistries.BLOCK.getKey(block).getNamespace().equals("minecraft")
                && block.defaultBlockState().canOcclude() && !block.defaultBlockState().hasBlockEntity();
    }

    private static boolean supported(Block block) { return ordinary(block) || FIXTURES.contains(block) || ShellBlocks.isShell(block); }

    static boolean place(VolumeAccess ctx, ProjectedGrid.Hit hit, InteractionHand hand) {
        var player = ctx.player();
        var grid = ctx.grid();
        var item = player.getItemInHand(hand);
        if (item.isEmpty() || !(item.getItem() instanceof BlockItem blockItem)
                || blockItem.getClass() != BlockItem.class && !((item.is(Items.OAK_DOOR) || item.is(Items.IRON_DOOR))
                    && blockItem instanceof DoubleHighBlockItem)
                || !item.isComponentsPatchEmpty() || !item.isItemEnabled(grid.enabledFeatures())
                || !supported(blockItem.getBlock()) && !RailPlacement.supported(blockItem.getBlock())) return false;
        var input = new LocalPlacement(player,grid,hand,ctx.localHit(hit),ctx.rig().projected().map,hit.pos());
        var at = input.getClickedPos();
        var local = at.subtract(ctx.rig().origin());
        if (!ctx.permits(local,VolumeActionEvent.Operation.PLACE) || !ctx.live() || !grid.isEmptyBlock(at)
                || !ctx.rig().projected().cells.getBlockState(local).isAir() || !input.canPlace()) return false;
        var next = blockItem.getBlock().getStateForPlacement(input);
        if (next == null || !next.canSurvive(grid,at)
                || next.is(Blocks.STONE_PRESSURE_PLATE) && (!ctx.rig().contains(local.below())
                        || !grid.getBlockState(at.below()).isCollisionShapeFullBlock(grid,at.below()))
                || next.getBlock() instanceof PistonBaseBlock && !PistonLimits.fits(ctx.rig(), local,
                        next.getValue(PistonBaseBlock.FACING), next.is(Blocks.STICKY_PISTON))
                || !next.getCollisionShape(grid,at).isEmpty() && !MechanismPlacement.clear(ctx,local)
                || player.getItemInHand(hand) != item || !MechanismPlacement.place(ctx,hit,hand,local,next)) return false;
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
        if (ctx.rig().growth.tissue.assimilated(hit.pos())) {
            if (!ctx.rig().growth.harvest(ctx,hit,state)) return false;
            ctx.world().sendParticles(new BlockParticleOption(ParticleTypes.BLOCK,ShellBlocks.STORM.get().defaultBlockState()),
                    hit.world().x,hit.world().y,hit.world().z,16,.22,.22,.22,.06);
            sound(ctx,hit.world(),state.getSoundType().getBreakSound());
            return true;
        }
        var player = ctx.player();
        var grid = ctx.grid();
        var at = ctx.address(hit.pos());
        var block = state.getBlock();
        var tool = player.getMainHandItem();
        if (!supported(block) && !RailPlacement.supported(block) || !ctx.permits(hit.pos(),VolumeActionEvent.Operation.BREAK)
                || !tool.isEmpty() && !tool.getItem().canAttackBlock(state,grid,at,player)) return false;
        // CommonHooks.fireBlockBreak sends an update for the storage coordinate to the observer on denial.
        // Post the same cancellable event here, without leaking a foreign block into the player's level.
        if (NeoForge.EVENT_BUS.post(new BlockEvent.BreakEvent(grid,at,state,player)).isCanceled()
                || !PairedAccess.canBreak(ctx,hit,state) || !RailPlacement.canBreak(ctx,hit.pos(),state)
                || grid.getBlockState(at) != state || grid.getBlockState(at.above()).is(Blocks.STONE_PRESSURE_PLATE)
                || grid.getBlockState(at.above()).getBlock() instanceof DoorBlock && !(block instanceof DoorBlock)
                || player.getMainHandItem() != tool) return false;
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
        if (DoorSafety.supported(state)) ctx.rig().growth.protect(PairedAccess.doorPartner(hit.pos(),state));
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
