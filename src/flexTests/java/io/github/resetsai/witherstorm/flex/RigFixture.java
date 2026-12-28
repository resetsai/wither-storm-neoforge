package io.github.resetsai.witherstorm.flex;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;

/** Separate coordinates per test. GameTestServer does not create datapack dimensions. */
abstract class RigFixture {
    // Two tests sharing a site can otherwise both install the room and tear down
    // each other's force-loaded chunks. Claim it before either test touches the world.
    private static final HashMap<BlockPos,String> ACTIVE=new HashMap<>();
    final GameTestHelper h;
    final ServerLevel world, grid;
    final BlockPos anchor, origin;
    FlexRig rig;
    private final ArrayList<ChunkPos> loaded = new ArrayList<>();
    private boolean done, installed;
    private final boolean arm;

    RigFixture(GameTestHelper h, int index) { this(h,index,false); }

    RigFixture(GameTestHelper h, int index, boolean arm) {
        this.arm = arm;
        this.h = h;
        world = h.getLevel();
        h.assertTrue(world.getServer() instanceof GameTestServer,"Dedicated GameTest only");
        grid = world.getServer().getLevel(Level.END);
        anchor = new BlockPos(1220+96*index,153,69);
        origin = new BlockPos(2044+96*index,176,80);
        rig = new FlexRig(UUID.randomUUID(),anchor,origin,arm);
    }

    void run(int limit) {
        String owner=ACTIVE.putIfAbsent(origin,getClass().getName());
        if (owner!=null) {
            h.fail("Fixture already active at "+origin.toShortString()+" by "+owner);
            return;
        }
        int base = anchor.getX() >> 4;
        for (int x = base-1; x <= base+(arm ? 4 : 1); x++) for (int z = arm ? 1 : 3; z <= (arm ? 7 : 5); z++) {
            if (world.setChunkForced(x,z,true)) loaded.add(new ChunkPos(x,z));
        }
        for (int tick = 1; tick < limit; tick++) h.runAfterDelay(tick,this::advance);
        h.runAfterDelay(limit,() -> {
            if (!done) {
                finish();
                h.fail("Fixture timed out");
            }
        });
    }

    VolumeAccess access(ServerPlayer player) { return new VolumeAccess(rig,world,grid,player); }

    private void advance() {
        if (done) return;
        try {
            rig.tick(world, grid);
            if (!installed && rig.active()) {
                installed = true;
                // Older GameTest runs broke attached ladders during teardown. The test End
                // persists across runs, so these may still overlap an otherwise empty site.
                var previous = grid.getEntitiesOfClass(ItemEntity.class,fixtureVolume(),
                        item -> item.getItem().is(Items.LADDER));
                if (!previous.isEmpty()) {
                    com.mojang.logging.LogUtils.getLogger().info("FLEX_FIXTURE_RECOVER origin={} ladders={}",
                            origin.toShortString(),previous.size());
                    previous.forEach(ItemEntity::discard);
                }
            }
            if (rig.active() && sample()) {
                finish();
                h.succeed();
            }
        } catch (RuntimeException | AssertionError failure) {
            if (!done) finish();
            throw failure;
        }
    }

    abstract boolean sample();
    void cleanup() {}

    private AABB fixtureVolume() {
        return AABB.encapsulatingFullBlocks(origin.offset(Workshop.MIN),origin.offset(Workshop.max(arm)));
    }

    private void finish() {
        done = true;
        ACTIVE.remove(origin);
        cleanup();
        if (installed) {
            for (var p : BlockPos.betweenClosed(origin.offset(Workshop.MIN),origin.offset(Workshop.max(arm)))) {
                if (grid.getBlockEntity(p) instanceof Container c) c.clearContent();
            }
            // Test-only cleanup, after the last assertion. Do not break support blocks first
            // and let ladders, rails or doors spawn drops in the next run's fixture.
            for (var p : BlockPos.betweenClosed(origin.offset(Workshop.MIN),origin.offset(Workshop.max(arm))))
                grid.setBlock(p.immutable(),Blocks.AIR.defaultBlockState(),
                        Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS);
            grid.getEntitiesOfClass(ItemEntity.class,fixtureVolume()).forEach(ItemEntity::discard);
        }
        rig.release();
        loaded.forEach(pos -> world.setChunkForced(pos.x,pos.z,false));
    }
}
