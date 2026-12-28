package io.github.resetsai.witherstorm.flex;

import java.util.ArrayList;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.Container;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class FlexTests {
    @GameTest(template = "joint", timeoutTicks = 600)
    public static void coupledGridLifecycle(GameTestHelper h) {
        var world = h.getLevel();
        h.assertTrue(world.getServer() instanceof GameTestServer, "Dedicated GameTest only");
        // GameTestServer ignores datapack dimensions. The integrated fixture uses the real workshop.
        var grid = world.getServer().getLevel(Level.END);
        var site = new BlockPos(1220, 153, 69);
        var origin = new BlockPos(2044, 176, 80);
        var loaded = new ArrayList<ChunkPos>();
        for (int x = 75; x <= 77; x++) for (int z = 3; z <= 5; z++) {
            if (world.setChunkForced(x, z, true)) loaded.add(new ChunkPos(x,z));
        }
        class Test {
            FlexRig rig = new FlexRig(UUID.randomUUID(), site, origin);
            FlexProbe trial = new FlexProbe(world, grid, rig, false);
            boolean reopened, done, installed;

            void tick() {
                if (done) return;
                try {
                    rig.tick(world, grid);
                    installed |= rig.active();
                    if (!trial.advance(rig)) return;
                    if (!reopened) {
                        reopened = true;
                        var tag = rig.save(new CompoundTag(), world.registryAccess());
                        rig.release();
                        var restored = FlexRig.read(tag, world.registryAccess());
                        h.assertTrue(restored.id().equals(rig.id()) && restored.version() == rig.version()
                                && !restored.ownsResources(), "bad restoration");
                        rig = restored;
                        trial = new FlexProbe(world, grid, rig, true);
                        return;
                    }
                    cleanup();
                    h.succeed();
                } catch (RuntimeException e) {
                    if (!done) cleanup();
                    throw e;
                }
            }

            void cleanup() {
                done = true;
                if (installed) {
                    for (int i = 3; i <= 8; i++) {
                        if (grid.getBlockEntity(origin.offset(i,1,4)) instanceof Container c) c.clearContent();
                    }
                    for (int y = 8; y >= -2; y--) for (var p : BlockPos.betweenClosed(
                            origin.offset(-1,y,0), origin.offset(14,y,5))) grid.removeBlock(p.immutable(), false);
                }
                rig.release();
                loaded.forEach(pos -> world.setChunkForced(pos.x, pos.z, false));
            }
        }
        Test test = new Test();
        for (int tick = 1; tick < 590; tick++) h.runAfterDelay(tick, test::tick);
    }
}
