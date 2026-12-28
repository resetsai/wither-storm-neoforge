package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.util.ArrayDeque;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL33;

/** Nonblocking whole-event timestamps. Driver time includes idle intervals between submissions. */
@EventBusSubscriber(modid="witherstorm",value=Dist.CLIENT)
public final class PerfSolarTimer {
    private static final boolean ENABLED=Boolean.getBoolean("witherstorm.sunTimer");
    private record Stamp(String label,boolean shadow,int start,int end,long submit) {
        void release() {
            GL15.glDeleteQueries(start);
            GL15.glDeleteQueries(end);
        }
    }
    private static final ArrayDeque<Stamp> pending=new ArrayDeque<>();
    private static Stamp active;

    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void begin(RenderLevelStageEvent e) {
        if (!ENABLED || pending.size()>=64 || active!=null || !GL.getCapabilities().OpenGL33) return;
        String label=PerfVisibility.measuring();
        if (label==null) return;
        boolean shadow=e.getStage()==RenderLevelStageEvent.Stage.AFTER_SOLID_BLOCKS && StormPipeline.shadowCasting();
        if (!shadow && (e.getStage()!=RenderLevelStageEvent.Stage.AFTER_ENTITIES || StormPipeline.shadow())) return;
        int a=GL15.glGenQueries(),b=GL15.glGenQueries();
        GL33.glQueryCounter(a,GL33.GL_TIMESTAMP);
        active=new Stamp(label,shadow,a,b,System.nanoTime());
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void finish(RenderLevelStageEvent e) {
        if (active==null) return;
        var q=active;
        active=null;
        long cost=System.nanoTime()-q.submit;
        GL33.glQueryCounter(q.end,GL33.GL_TIMESTAMP);
        pending.addLast(new Stamp(q.label,q.shadow,q.start,q.end,cost));
    }

    @SubscribeEvent public static void collect(RenderFrameEvent.Pre e) {
        while (!pending.isEmpty()) {
            var q=pending.peekFirst();
            if (GL15.glGetQueryObjecti(q.end,GL15.GL_QUERY_RESULT_AVAILABLE)==0
                    || GL15.glGetQueryObjecti(q.start,GL15.GL_QUERY_RESULT_AVAILABLE)==0) return;
            long time=GL33.glGetQueryObjectui64(q.end,GL15.GL_QUERY_RESULT)
                    -GL33.glGetQueryObjectui64(q.start,GL15.GL_QUERY_RESULT);
            q.release();
            pending.removeFirst();
            LogUtils.getLogger().info("SUN_TIMER name={} shadow={} cpu={} driver={}",q.label,q.shadow,q.submit,time);
        }
    }

    @SubscribeEvent public static void leave(ClientPlayerNetworkEvent.LoggingOut e) {
        if (active!=null) { active.release();active=null; }
        while (!pending.isEmpty()) pending.removeFirst().release();
    }

    private PerfSolarTimer() {}
}
