package io.github.resetsai.witherstorm.flex;

import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.logging.LogUtils;
import dev.ryanhcode.sable.api.SubLevelAssemblyHelper;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3i;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import java.util.ArrayList;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Same aperture and same tick, one subject in the open and one behind
 * a Sable plot. Remove the plot, not the subject, for the positive control. */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class StormBarrierDraftTests {
    private static final BlockPos MID=new BlockPos(63560,247,136);
    private final ArrayList<ChunkPos> forced=new ArrayList<>();
    private GameTestHelper h;
    private ServerLevel level;
    private StormStage trial;
    private ServerPlayer op;
    private Pig exposed,covered;
    private Runnable remove;
    private boolean framed;
    private long start;

    private Pig pig(int x) {
        var result=EntityType.PIG.create(level);
        result.setNoAi(true);
        result.setNoGravity(true);
        result.setPos(Vec3.atCenterOf(MID.east(x)).add(0,-.45,0));
        h.assertTrue(level.addFreshEntity(result),"Unable to add witness");
        return result;
    }

    private void wall() {
        var p=MID.east(8).north(5);
        var cells=new ArrayList<BlockPos>();
        for (int x=-1;x<=1;x++) for (int y=-1;y<=1;y++) {
            var b=p.offset(x,y,0);
            h.assertTrue(level.isEmptyBlock(b),"Draft lane occupied");
            cells.add(b);
        }
        if (framed) {
            // Extend this very plot around the aperture and the other animal.
            // Only the original nine cells are on a real line of sight.
            for (int x=-20;x<=4;x++) for (int y=-4;y<=4;y++) {
                if (Math.abs(x+8)!=12 && Math.abs(y)!=4 && !(x==0 && y>=2)) continue;
                var b=p.offset(x,y,0);
                h.assertTrue(level.isEmptyBlock(b),"Frame lane occupied");
                cells.add(b);
            }
        }
        try {
            for (var b:cells) level.setBlockAndUpdate(b,Blocks.STONE.defaultBlockState());
            var body=SubLevelAssemblyHelper.assembleBlocks(level,p,cells,BoundingBox3i.from(cells));
            remove=()->SubLevelContainer.getContainer(level).removeSubLevel(body,SubLevelRemovalReason.REMOVED);
            for (var b:cells) h.assertTrue(level.isEmptyBlock(b),"Wall left ordinary blocks");
        } finally {
            for (var b:cells) if (level.getBlockState(b).is(Blocks.STONE)) level.removeBlock(b,false);
        }
    }

    private void cleanup() {
        if (remove!=null) remove.run();
        if (exposed!=null) exposed.discard();
        if (covered!=null) covered.discard();
        if (op!=null) level.removePlayerImmediately(op,Entity.RemovalReason.DISCARDED);
        for (var c:forced) level.setChunkForced(c.x,c.z,false);
    }

    private void begin() {
        var tag=new CompoundTag();
        var id=UUID.randomUUID();
        tag.putInt("Format",1);
        tag.putUUID("Id",id);
        tag.putLong("Origin",MID.offset(18,413,-1092).asLong());
        tag.putString("Mode","LIVE");
        tag.putInt("Divisor",1);
        tag.putLong("Epoch",1);
        tag.put("Targeting",new StormPolicy(id,null).save());
        trial=StormStage.read(tag,level.registryAccess());
        op=new FakePlayer(level,new GameProfile(UUID.randomUUID(),"BarrierDraft")) {
            @Override protected int getPermissionLevel() { return 2; }
        };
        op.setPos(Vec3.atCenterOf(MID.east(32)));
        op.setGameMode(GameType.CREATIVE);
        level.addNewPlayer(op);
        StormAssets.load().join();
        start=level.getGameTime();
    }

    // Only install our stage for this synchronous step, never across test ticks.
    private void step() {
        var data=level.getDataStorage();
        var previous=data.get(StormStage.FACTORY,StormStage.FILE);
        boolean pending=false;
        try {
            if (trial==null) begin();
            data.set(StormStage.FILE,trial);
            long age=level.getGameTime()-start;
            if (age==72) {
                exposed=pig(-8);
                covered=pig(8);
                wall();
            }
            StormStage.update(level);
            if (age==0) {
                var command="flex storm draft 1 "+MID.getX()+" "+MID.getY()+" "+MID.getZ();
                int result=level.getServer().getCommands().getDispatcher().execute(command,op.createCommandSourceStack());
                h.assertTrue(result==1,"Draft command rejected");
            }
            if (age>=72) {
                if (remove==null) {
                    h.assertTrue(covered.getDeltaMovement().z<-.02,"No traction after wall removal");
                    LogUtils.getLogger().info("STORM_COVER_FORCE frame={} age={} released={}",framed,age,covered.getDeltaMovement());
                    h.succeed();
                    return;
                }
                h.assertTrue(covered.getDeltaMovement().lengthSqr()<1e-10,"Unexpected motion behind a side wall at "+age+" "+covered.getDeltaMovement()+" open="+exposed.getDeltaMovement());
                if (exposed.getDeltaMovement().z<-.02) {
                    LogUtils.getLogger().info("STORM_COVER_FORCE frame={} age={} clear={} covered={}",
                            framed,age,exposed.getDeltaMovement(),covered.getDeltaMovement());
                    remove.run();
                    remove=null;
                }
            }
            h.assertTrue(age<85,"A wall out of the central ray blocked all traction");
            h.runAfterDelay(1,this::step);
            pending=true;
        } catch (CommandSyntaxException error) {
            h.fail(error.getMessage());
        } finally {
            data.set(StormStage.FILE,previous);
            if (!pending) cleanup();
        }
    }

    @GameTest(template="joint",batch="barrierForce",timeoutTicks=220)
    public static void draftBehindPlot(GameTestHelper h) { start(h,false); }

    @GameTest(template="joint",batch="barrierAperture",timeoutTicks=220)
    public static void draftThroughOpening(GameTestHelper h) { start(h,true); }

    private static void start(GameTestHelper h,boolean framed) {
        h.assertTrue(h.getLevel().getServer() instanceof GameTestServer,"Disposable GameTest only");
        var test=new StormBarrierDraftTests();
        test.level=h.getLevel();
        test.h=h;
        test.framed=framed;
        var home=new ChunkPos(MID);
        for (int x=-2;x<=3;x++) for (int z=-7;z<=1;z++) {
            var pos=new ChunkPos(home.x+x,home.z+z);
            if (test.level.setChunkForced(pos.x,pos.z,true)) test.forced.add(pos);
        }
        h.runAfterDelay(35,test::step);
    }
}
