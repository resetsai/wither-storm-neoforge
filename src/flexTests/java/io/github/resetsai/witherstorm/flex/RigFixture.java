package io.github.resetsai.witherstorm.flex;

import java.util.ArrayList;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;

/** Separate coordinates per test. GameTestServer does not create datapack dimensions. */
abstract class RigFixture {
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
            installed |= rig.active();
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

    private void finish() {
        done = true;
        cleanup();
        if (installed) {
            for (var p : BlockPos.betweenClosed(origin.offset(Workshop.MIN),origin.offset(Workshop.max(arm)))) {
                if (grid.getBlockEntity(p) instanceof Container c) c.clearContent();
            }
            for (int y = 8; y >= -2; y--) for (var p : BlockPos.betweenClosed(
                    origin.offset(-1,y,0),origin.offset(Workshop.max(arm).getX(),y,5))) grid.removeBlock(p.immutable(),false);
        }
        rig.release();
        loaded.forEach(pos -> world.setChunkForced(pos.x,pos.z,false));
    }
}
