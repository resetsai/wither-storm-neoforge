package io.github.resetsai.witherstorm.flex;

import static net.minecraft.commands.Commands.literal;
import com.mojang.logging.LogUtils;
import dev.ryanhcode.sable.api.SubLevelAssemblyHelper;
import dev.ryanhcode.sable.api.physics.constraint.FixedConstraintConfiguration;
import dev.ryanhcode.sable.api.physics.constraint.FixedConstraintHandle;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3i;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/** Explicitly opt-in, fresh single-player fixtures only. No chunk tickets requested. */
@EventBusSubscriber(modid="witherstorm",value=Dist.CLIENT)
public final class PerfPlotMeter {
    private static final BlockPos SITE=new BlockPos(90,240,160);
    private static final LinkedHashMap<BlockPos,BlockState> reference=new LinkedHashMap<>();
    private static ServerSubLevel body;
    private static FixedConstraintHandle joint;

    @SubscribeEvent public static void register(RegisterCommandsEvent e) {
        if (!Boolean.getBoolean("witherstorm.showcase") || !Boolean.getBoolean("witherstorm.plotMeter")
                || System.getProperty("witherstorm.reopen")!=null) return;
        var cmd=literal("plotmeter").requires(src->src.hasPermission(2) && src.getPlayer()!=null
                && src.getServer() instanceof IntegratedServer host && src.getLevel()==host.overworld()
                && host.isSingleplayerOwner(src.getPlayer().getGameProfile())
                && host.getWorldData().getLevelName().startsWith("Showcase-"));
        for (String op:new String[]{"start","verify","remove","flex"})
            cmd.then(literal(op).executes(c->test(c.getSource().getLevel(),op)));
        e.getDispatcher().register(cmd);
    }

    @SubscribeEvent public static void stopped(ServerStoppedEvent e) {
        body=null;
        joint=null;
        reference.clear();
    }

    // Before releasing the fixture owned by this test, reject even one additional block.
    private static boolean unchanged(BlockPos origin) {
        for (var holder:body.getPlot().getLoadedChunks()) {
            var chunk=holder.getChunk();
            for (int section=0;section<chunk.getSectionsCount();section++) {
                var cells=chunk.getSection(section);
                if (cells.hasOnlyAir()) continue;
                int y0=chunk.getSectionYFromSectionIndex(section)<<4;
                for (int y=0;y<16;y++) for (int x=0;x<16;x++) for (int z=0;z<16;z++) {
                    var state=cells.getBlockState(x,y,z);
                    if (state.isAir()) continue;
                    var pos=chunk.getPos().getBlockAt(x,y0+y,z);
                    if (reference.get(pos.subtract(origin))!=state) return false;
                }
            }
        }
        return true;
    }

    private static Vector3d centre(BlockPos p) {
        return new Vector3d(p.getX()+.5,p.getY()+.5,p.getZ()+.5);
    }

    private static int test(ServerLevel level,String op) {
        long start=System.nanoTime();
        var container=SubLevelContainer.getContainer(level);
        var rig=FlexRig.find(level);
        if (op.equals("flex")) {
            if (body!=null || rig==null || !rig.active() || !rig.anchor().equals(SITE)) return 0;
            var occupied=rig.projected().cells.occupied();
            long matches=occupied.stream().filter(c->reference.get(c.pos())==c.state()).count();
            LogUtils.getLogger().info("PLOT_METER flex blocks={} matches={} expected={} controls={}",
                    occupied.size(),matches,reference.size(),rig.controlCount());
            return matches==reference.size() && matches==occupied.size()?1:0;
        }
        if (op.equals("start")) {
            if (rig!=null || body!=null || !reference.isEmpty()) return 0;
            Workshop.requireClear(level,SITE,true);
            Workshop.install(level,SITE,true);
            var positions=new ArrayList<BlockPos>();
            for (var p:BlockPos.betweenClosed(Workshop.MIN,Workshop.ARM_MAX)) {
                var world=SITE.offset(p);
                var state=level.getBlockState(world);
                if (state.isAir()) continue;
                reference.put(p.immutable(),state);
                positions.add(world);
            }
            body=SubLevelAssemblyHelper.assembleBlocks(level,SITE,positions,BoundingBox3i.from(positions));
            joint=container.physicsSystem().getPipeline().addConstraint(null,body,new FixedConstraintConfiguration(
                    centre(SITE),centre(body.getPlot().getCenterBlock()),new Quaterniond()));
        }
        if (body==null || body.getLevel()!=level || !joint.isValid()) return 0;
        var origin=body.getPlot().getCenterBlock();
        int matches=0;
        for (var entry:reference.entrySet()) {
            var p=origin.offset(entry.getKey());
            if (level.getBlockState(p)==entry.getValue()
                    && !(level.getBlockEntity(p) instanceof Container inv && !inv.isEmpty())) matches++;
        }
        double error=body.logicalPose().transformPosition(centre(origin)).distance(centre(SITE));
        LogUtils.getLogger().info("PLOT_METER {} blocks={} matches={} chunks={} error={} ms={}",op,reference.size(),
                matches,body.getPlot().getLoadedChunks().size(),error,(System.nanoTime()-start)/1e6);
        if (matches!=reference.size()) return 0;
        if (op.equals("remove")) {
            if (!unchanged(origin)) return 0;
            joint.remove();
            container.removeSubLevel(body,SubLevelRemovalReason.REMOVED);
            body=null;
            joint=null;
        }
        return 1;
    }
}
