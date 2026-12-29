package io.github.resetsai.witherstorm.flex;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.showcase.ShowcaseDirector;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import net.minecraft.core.BlockPos;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.SkullModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Live baked vanilla model as the oracle. Never reads or exports texture data. */
@EventBusSubscriber(modid="witherstorm",value=Dist.CLIENT)
public final class PerfShotUv {
    private static final String FIXTURE="file/shot-uv-check";
    private static java.util.List<String> original;

    private static volatile CompletableFuture<Void> pending;

    // The shot rehearsal uses these two preloaded rectangles. A wall can be
    // placed before the chunks accept entity ticks, especially under shaders.
    @SubscribeEvent public static void afterTick(ServerTickEvent.Post event) {
        var ready=pending;
        if (ready==null || ready.isDone()) return;
        var world=event.getServer().overworld();
        for (int z=71;z<=85;z++) for (int x=6;x<=(z<77?8:9);x++) {
            if (!TendrilTrace.loaded(world,new BlockPos(x<<4,270,z<<4))) return;
        }
        LogUtils.getLogger().info("STORM_SHOT_READY chunks=54 t={}",world.getGameTime());
        pending=null;
        ready.complete(null);
    }

    @SubscribeEvent public static void start(ClientPlayerNetworkEvent.LoggingIn event) {
        ShowcaseDirector.sampleShot=PerfShotUv::run;
    }

    private static CompletableFuture<Void> run(String mode) {
        try {
            var mc=Minecraft.getInstance();
            if (mode.equals("ready")) {
                var ready=new CompletableFuture<Void>();
                pending=ready;
                return ready.orTimeout(120,TimeUnit.SECONDS);
            }
            if (mode.equals("witness")) {
                var eye=mc.gameRenderer.getMainCamera().getPosition();
                int n=0;
                for (var e:mc.level.entitiesForRendering()) if (e instanceof net.minecraft.world.entity.projectile.WitherSkull skull) {
                    LogUtils.getLogger().info("SHOT_WITNESS pos={} camera={} rot={},{} age={} compiled={} distanceOK={} dangerous={}",
                            e.position(),eye,e.getYRot(),e.getXRot(),e.tickCount,
                            mc.levelRenderer.isSectionCompiled(e.blockPosition()),e.shouldRender(eye.x,eye.y,eye.z),skull.isDangerous());
                    n++;
                }
                LogUtils.getLogger().info("SHOT_WITNESS_TOTAL n={} player={}",n,mc.player.position());
                return CompletableFuture.completedFuture(null);
            }
            var repo=mc.getResourcePackRepository();
            if (mode.equals("check")) {
                check(mc);
                return CompletableFuture.completedFuture(null);
            }
            boolean enable=mode.equals("on");
            if (enable) {
                if (original!=null || repo.getSelectedIds().contains(FIXTURE))
                    throw new IllegalStateException("Already enabled");
                original=java.util.List.copyOf(repo.getSelectedIds());
                if (!repo.addPack(FIXTURE)) throw new IllegalStateException("Missing "+FIXTURE);
            } else {
                if (!mode.equals("off") || original==null) throw new IllegalStateException("Unexpected "+mode);
                repo.setSelected(original);
                original=null;
            }
            return mc.reloadResourcePacks().thenRunAsync(()->{
                var source=mc.getResourceManager().getResource(StormShotView.SHOT).orElseThrow().sourcePackId();
                if (source.equals(FIXTURE)!=enable) throw new AssertionError("Unexpected mouth source "+source);
                check(mc);
                LogUtils.getLogger().info("STORM_SHOT_PACK fixture={}",enable);
            },mc);
        } catch (Exception | AssertionError failure) {
            return CompletableFuture.failedFuture(failure);
        }
    }

    static void check(Minecraft client) {
        var model=new SkullModel(client.getEntityModels().bakeLayer(ModelLayers.WITHER_SKULL));
        // WitherSkullRenderer looking along our local forward axis (+Z).
        var stack=new PoseStack();
        stack.scale(-1,-1,1);
        model.setupAnim(0,180,0);
        var nativeFace=new Face();
        model.renderToBuffer(stack,nativeFace,0,OverlayTexture.NO_OVERLAY);
        if (nativeFace.mask!=15) throw new AssertionError("Missing front corners");
        StormShotShape.emit(nativeFace,true);
        if (nativeFace.vertices!=64 || nativeFace.covered!=0xFFFF)
            throw new AssertionError("Incomplete mouth strip");
        LogUtils.getLogger().info("STORM_SHOT_UV head=WITHER_SKULL corners={} quads={} maxError={}",
                nativeFace.vertices,Integer.bitCount(nativeFace.covered),nativeFace.error);
    }

    private static final class Face implements VertexConsumer, StormShotShape.Sink {
        final float[] us=new float[4],vs=new float[4];
        float x,y,z,u,v;
        int mask,vertices,covered;
        double error;

        @Override public VertexConsumer addVertex(float x,float y,float z) {
            this.x=x; this.y=y; this.z=z;
            return this;
        }
        @Override public VertexConsumer setUv(float u,float v) { this.u=u; this.v=v; return this; }
        @Override public VertexConsumer setColor(int r,int g,int b,int a) { return this; }
        @Override public VertexConsumer setUv1(int u,int v) { return this; }
        @Override public VertexConsumer setUv2(int u,int v) { return this; }
        @Override public VertexConsumer setNormal(float nx,float ny,float nz) {
            if (nz>.9999f) {
                int i=(x>0?1:0)+(y>.25?2:0);
                if (Math.abs(Math.abs(x)-.25)>1e-5 || Math.abs(y-(i>>1)*.5)>1e-5
                        || Math.abs(z-.25)>1e-5 || (mask&1<<i)!=0)
                    throw new AssertionError("Unexpected baked projectile face");
                mask|=1<<i;
                us[i]=u;
                vs[i]=v;
            }
            return this;
        }

        private static double blend(float[] a,double px,double py) {
            return ((1-px)*a[0]+px*a[1])*(1-py)+((1-px)*a[2]+px*a[3])*py;
        }

        @Override public void vertex(double x,double y,double z,int color) {
            double px=(x+8)/16,py=(y+8)/16;
            if (z!=8 || px<0 || px>1 || py<0 || py>.25) throw new AssertionError("Outside mouth");
            error=Math.max(error,Math.max(Math.abs(StormShotShape.u(x)-blend(us,px,py)),
                    Math.abs(StormShotShape.v(y)-blend(vs,px,py))));
            if (!(error<1e-7)) throw new AssertionError("Wrong native UV at "+x+","+y+" error "+error);
            if ((vertices++&3)==0) covered|=1<<((int)(px*8)+(int)(py*8)*8);
        }
    }
}
