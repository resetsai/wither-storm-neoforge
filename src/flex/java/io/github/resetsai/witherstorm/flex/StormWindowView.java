package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import io.github.resetsai.witherstorm.flex.motion.StormSpatialOpening;
import io.github.resetsai.witherstorm.flex.skin.StormPatch;
import io.github.resetsai.witherstorm.flex.volume.StormEdits;
import io.github.resetsai.witherstorm.flex.volume.StormEditsSnapshot;
import io.github.resetsai.witherstorm.flex.volume.StormEditsWindow;
import java.util.Arrays;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

/** The main VBO omits exactly the native owners drawn by this independent, replaceable mesh. */
final class StormWindowView {
    private static StormWindowPacket packet,applied;
    private static Level level;
    private static StormView.Mesh mesh;
    private static StormEdits scars;
    private static long scarsRevision = -1L;
    private static long received,time;
    private StormWindowView() {}

    static void receive(Level world,StormWindowPacket update) {
        if (!world.isClientSide || world.dimension()!=Level.OVERWORLD) return;
        if (level!=world) clear();
        boolean same=packet!=null && packet.id().equals(update.id());
        if (same && time>update.time()) return;
        level=world;
        time=update.time();
        received=world.getGameTime();
        if (same && packet.site()==update.site() && Arrays.equals(packet.data(),update.data())) return;
        packet=update;
    }

    static void reload() { if (mesh!=null) mesh.atlas=false; }

    static void clear() {
        if (mesh!=null) mesh.close();
        mesh=null;
        scars=null;
        scarsRevision=-1L;
        packet=applied=null;
        level=null;
    }

    private static boolean openingEmpty(StormEditsWindow view) {
        try {
            return new StormSpatialOpening(view).empty();
        } catch (IllegalArgumentException battleDamage) {
            return false;
        }
    }

    static void render(Minecraft mc,RenderLevelStageEvent event,StormPacket stage,StormFrame frame) {
        var current=stage.divisor()==1 && packet!=null && packet.id().equals(stage.id()) && level==mc.level
                && level.getGameTime()-received<=60 && packet.site()>=0?packet:null;
        var observed=StormScarView.edits();
        long observedRevision=observed!=null?observed.revision():-1L;
        if (mesh==null || observed!=scars || observedRevision!=scarsRevision
                || !mesh.supports(StormView.stock()) || applied!=current || mesh.rig!=frame.rig()) {
            var rig=frame.rig();
            var volume=rig.design().volume();
            var base=observed!=null?observed:new StormEdits(volume);
            var live=StormEdits.replica(volume);
            var active=current==null?null:StormWindows.values()[current.site()];
            if (active!=null && current.data().length!=0) {
                var snapshot=StormEditsSnapshot.decode(current.data());
                if (!snapshot.section().equals(active.section)) throw new IllegalArgumentException("Wrong section");
                live.install(snapshot);
            }
            try (var source=new StormView.Bake(rig,sink->{
                for (var site:StormWindows.values()) {
                    boolean verified=site==active && current.data().length!=0;
                    var view=(verified?live:base).window(site.halo);
                    boolean open=verified && openingEmpty(view);
                    var result=StormPatch.bake(rig,view,site.owners,sink);
                    if (site==active) LogUtils.getLogger().info(
                            "STORM_WINDOW_VIEW site={} verified={} open={} faces={} tick={}",
                            site,verified,open,result.faces(),current.time());
                }
            })) {
                var next=new StormView.Mesh(source);
                if (mesh!=null) mesh.close();
                mesh=next;
                applied=current;
                scars=observed;
                scarsRevision=observedRevision;
            }
        }
        mesh.draw(mc,event,stage,frame);
    }
}
