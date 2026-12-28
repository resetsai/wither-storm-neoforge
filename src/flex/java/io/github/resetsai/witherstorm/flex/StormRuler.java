package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.volume.StormVolume;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;
import org.joml.Vector4f;

/** Optional local instrument in the bind pose. Each tick is projected from the origin's Z plane. */
@EventBusSubscriber(modid="witherstorm",value=Dist.CLIENT)
public final class StormRuler {
    private static boolean enabled;
    private static Mark mark;
    private static boolean logged;
    private static final int PAPER=0xE80E1021;
    private static final int MINT=0xFF80FFE4;
    private record Mark(Matrix4f projection,StormPacket stage,StormVolume.Bounds bounds,double distance) {}
    private StormRuler() {}

    @SubscribeEvent public static void register(RegisterClientCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("stormruler").executes(c->{
            enabled=!enabled;
            logged=false;
            mark=null;
            c.getSource().sendSuccess(()->Component.literal(enabled?
                    "原稿量尺已启用，在 /flex storm bind 绑定姿态下从正面查看":"原稿量尺已关闭"),false);
            return 1;
        }));
    }

    static void clear() { mark=null; enabled=logged=false; }

    static void project(RenderLevelStageEvent event,StormPacket stage,StormVolume volume) {
        mark=null;
        if (!enabled || stage.mode()!=StormPacket.Mode.BIND) return;
        var camera=event.getCamera().getPosition();
        var o=stage.origin();
        var matrix=new Matrix4f(event.getProjectionMatrix()).mul(event.getModelViewMatrix())
                .translate((float)(o.getX()-camera.x),(float)(o.getY()-camera.y),(float)(o.getZ()-camera.z));
        var distance=camera.distanceTo(net.minecraft.world.phys.Vec3.atLowerCornerOf(o));
        mark=new Mark(matrix,stage,volume.bounds(),distance);
        if (!logged) {
            var b=volume.bounds();
            LogUtils.getLogger().info("STORM_RULER divisor={} origin={} bounds={} distance={} blocks={}",
                    stage.divisor(),o.toShortString(),b,distance,volume.blockCount());
            logged=true;
        }
    }

    private static int pixel(float ndc,int extent) { return Math.round(extent*(1+ndc)*.5f); }

    private static void label(GuiGraphics g,String text,int x,int y,int color,boolean left) {
        var font=Minecraft.getInstance().font;
        int w=font.width(text),start=left?x-w:x;
        g.fill(start-3,y-2,start+w+3,y+10,PAPER);
        g.drawString(font,text,start,y,color,false);
    }

    @SubscribeEvent public static void overlay(RenderGuiEvent.Post event) {
        Mark m=mark;
        mark=null;
        if (m==null || Minecraft.getInstance().screen!=null) return;
        var g=event.getGuiGraphics();
        var b=m.bounds();
        float k=m.stage().divisor();
        int w=g.guiWidth(),h=g.guiHeight();
        var projection=m.projection();
        int prevX=-1,prevY=-1;
        // The major gauge is read in world blocks. Minor ticks are always 100 source cells.
        float side=(b.x0()-(b.x1()-b.x0())*.115f)/k;
        for (int y=b.y0();y<=b.y1();y+=100) {
            var p=projection.transform(new Vector4f(side,y/k,0,1));
            if (p.w<=0) break;
            int x=pixel(p.x/p.w,w),v=pixel(-p.y/p.w,h);
            if (x<1 || x>w-2 || v<1 || v>=h) { prevY=-1;continue; }
            if (prevY>=0) {
                int n=Math.max(Math.abs(prevY-v),Math.abs(prevX-x));
                for (int i=0;i<n;i++) {
                    int xx=x+(prevX-x)*i/n,yy=v+(prevY-v)*i/n;
                    g.fill(xx,yy,xx+1,yy+1,0xCCDAECFE);
                }
            }
            int dy=y-b.y0();
            boolean major=dy%500==0;
            g.fill(x,v,x+(major?8:3),v+1,major?MINT:0xCCDAECFE);
            if (major) {
                float value=dy/k;
                String caption=value==Math.round(value)?Integer.toString(Math.round(value)):String.format(Locale.ROOT,"%.2f",value);
                label(g,caption,x-5,v-4,MINT,true);
            }
            prevX=x;
            prevY=v;
        }
        label(g,"BIND   1:"+m.stage().divisor()+"    /    "+(b.x1()-b.x0())+" x "+(b.y1()-b.y0())+
                " x "+(b.z1()-b.z0())+"   VOXELS",11,10,0xFFF9F7FF,false);
        label(g,String.format(Locale.ROOT,"HEIGHT   %.2f   BLOCKS   /   CAMERA   %.0f",(b.y1()-b.y0())/k,
                m.distance()),w-11,h-18,0xFFF9F7FF,true);
    }
}
