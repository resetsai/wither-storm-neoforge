package io.github.resetsai.witherstorm.flex;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.logging.LogUtils;
import java.util.SplittableRandom;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.commands.arguments.coordinates.Vec3Argument;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** Four art studies, strictly outside the distributed mod. No entities, item transfers, or weather changes. */
@EventBusSubscriber(modid="witherstorm",value=Dist.CLIENT)
public final class FlowStudy {
    private static final double TAU = Math.PI*2;
    private static final int COUNT = 4900;
    private static final int[][] SIDES = {{0,4,6,2},{1,3,7,5},{0,1,5,4},{2,6,7,3},{0,2,3,1},{4,5,7,6}};
    private static volatile Model view;
    private record Model(int mode,Vec3 center,long start) {}
    private record Fleck(double phase,double skew,double noise,double noise2,double weight,double spin,int type) {}
    private static final Fleck[] POINTS = new Fleck[COUNT];
    static {
        var random = new SplittableRandom(0x736B79626C6F636BL);
        for (int i=0;i<COUNT;i++) {
            double weight = random.nextDouble();
            POINTS[i] = new Fleck(random.nextDouble(),random.nextDouble(),random.nextGaussian(),
                    random.nextGaussian(),weight*weight,random.nextDouble(-1,1),
                    random.nextDouble()<.045 ? 3 : random.nextInt(3));
        }
    }

    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        if (!Boolean.getBoolean("witherstorm.showcase") || Boolean.getBoolean("witherstorm.guest")) return;
        event.getDispatcher().register(literal("flexflow")
                .requires(s -> s.hasPermission(2) && s.getPlayer()!=null
                        && s.getServer() instanceof IntegratedServer host
                        && host.isSingleplayerOwner(s.getPlayer().getGameProfile())
                        && host.getWorldData().getLevelName().startsWith("Showcase-"))
                .then(literal("off").executes(c -> { view=null; return 1; }))
                .then(argument("mode",IntegerArgumentType.integer(1,4)).then(argument("center",Vec3Argument.vec3(false))
                        .executes(c -> {
                            view=new Model(IntegerArgumentType.getInteger(c,"mode"),Vec3Argument.getVec3(c,"center"),
                                    c.getSource().getLevel().getGameTime());
                            LogUtils.getLogger().info("FLOW_STUDY mode={} visual={} entities=0",view.mode,COUNT);
                            return 1;
                        }))));
    }

    @SubscribeEvent
    public static void leave(ClientPlayerNetworkEvent.LoggingOut event) { view=null; }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        var model=view;
        if (model==null || event.getStage()!=RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        var mc=Minecraft.getInstance();
        if (mc.level==null) return;
        double time=(mc.level.getGameTime()-model.start+event.getPartialTick().getGameTimeDeltaPartialTick(false))/20.;
        var camera=event.getCamera();
        var buffers=mc.renderBuffers().bufferSource();
        var layer=RenderType.entityCutoutNoCull(TextureAtlas.LOCATION_BLOCKS);
        var draw=new Draw(buffers.getBuffer(layer),event.getPoseStack().last().pose(),mc);
        var delta=model.center.subtract(camera.getPosition());
        var look=camera.getLookVector();
        for (int i=0;i<COUNT;i++) {
            var p=POINTS[i];
            boolean inner=i<460;
            double radius,angle,y;
            if (inner) {
                // A porous, irregular halo, common to all alternatives.
                radius=17.8+1.9*p.noise+Math.sin(3*TAU*p.phase);
                angle=p.phase*TAU+time*(.34+.041*p.spin);
                y=p.noise2*3.2+Math.sin(3*angle+time*.23)*1.8;
            } else if (model.mode==1) {
                int band=i%4;
                radius=26+band*9+1.9*p.noise+Math.sin(p.phase*TAU*3+time*.14)*.72;
                angle=p.phase*TAU+time*(.27-.031*band+.012*p.spin);
                y=p.noise2*1.35+.76*Math.sin(2*angle+band*1.5);
            } else if (model.mode==2) {
                // Inward transport, with ragged lanes. Fade only on ingress and at the inner hand-off.
                double s=p.phase-time/23;
                s-=Math.floor(s);
                radius=18+39*s+p.noise*1.05;
                angle=TAU*(i%3)/3-3.72*s+time*.105+p.noise2*.075;
                y=1.5*Math.sin(2*angle+3*s)+p.skew*5-2.5;
            } else if (model.mode==4) {
                // Thin, broken outer streams above and below a readable middle. No camera-relative tricks.
                int belt=i%5;
                double center=22+belt*8.15;
                double progress=p.phase*TAU+time*(.21-.026*belt+p.spin*.006);
                double lobe=3*progress+1.6*belt+time*.105;
                angle=progress+.235*Math.sin(lobe)+.044*p.noise2;
                radius=center+p.noise*(1.12+.6*Math.sin(lobe))+
                        1.25*Math.sin(2*angle+time*.35+belt*.73)+.64*Math.cos(4*angle+time*.1);
                double lift=(belt==0 || belt==3 || (belt==4 && p.skew<.55)) ? 1 : -1;
                y=lift*(5.6+1.55*belt+1.7*p.noise2)+1.85*Math.sin(angle*2+belt*1.1+time*.24);
                if (i%9==0) y*=.27;
            } else {
                int band=i%3;
                double s=p.phase-time/26;
                s-=Math.floor(s);
                radius=18+s*36+p.noise*2.7;
                angle=TAU*band/3-6.1*s+time*.09+(p.skew-.5)*.81;
                y=8-24*s+5*Math.sin(angle*2+time*.14)+p.noise2*2.2;
            }
            double x=delta.x+Math.cos(angle)*radius,z=delta.z+Math.sin(angle)*radius;
            y+=delta.y;
            double dot=x*look.x()+y*look.y()+z*look.z();
            if (dot<.04) continue;
            double far=x*x+y*y+z*z;
            if (dot*dot<far*.08) continue;
            double width=.25+p.weight*(inner ? .91 : .73);
            if (model.mode==4) width*=inner ? .67 : .74;
            if (!inner && (model.mode==2 || model.mode==3)) {
                double edge=p.phase-time/(model.mode==2 ? 23 : 26);
                edge-=Math.floor(edge);
                width*=Math.min(1,Math.min(edge,1-edge)*18);
            }
            if (width<.06 || far<width*width*1.12) continue;
            draw.cube((float)x,(float)y,(float)z,(float)width*.5f,
                    angle+p.skew*TAU+time*p.spin*.63, p.skew*TAU+time*p.spin*.38,p.type);
        }
        buffers.endBatch(layer);
    }

    private static final class Draw {
        final VertexConsumer out;
        final Matrix4f matrix;
        final TextureAtlasSprite[] icons=new TextureAtlasSprite[4];
        final Vector3f[] corner=new Vector3f[8];
        Draw(VertexConsumer out,Matrix4f matrix,Minecraft mc) {
            this.out=out;
            this.matrix=matrix;
            var atlas=mc.getTextureAtlas(TextureAtlas.LOCATION_BLOCKS);
            var names=new String[]{"storm_block","storm_block_2","storm_block_3","crystal_vein"};
            for (int i=0;i<icons.length;i++)
                icons[i]=atlas.apply(ResourceLocation.fromNamespaceAndPath("witherstorm","block/"+names[i]));
            for (int i=0;i<8;i++) corner[i]=new Vector3f();
        }

        void cube(float x,float y,float z,float r,double yaw,double bend,int type) {
            float cy=(float)Math.cos(yaw),sy=(float)Math.sin(yaw);
            float cb=(float)Math.cos(bend),sb=(float)Math.sin(bend);
            for (int i=0;i<8;i++) {
                float a=(i&1)==0 ? -r:r,b=(i&2)==0 ? -r:r,c=(i&4)==0 ? -r:r;
                float d=sb*b+cb*c;
                matrix.transformPosition(x+cy*a+sy*d,y+cb*b-sb*c,z-sy*a+cy*d,corner[i]);
            }
            float local=sy*x+cy*z;
            face(0,cy*x-sy*z,cy,0,-sy,r,type);
            face(2,cb*y+sb*local,sy*sb,cb,cy*sb,r,type);
            face(4,-sb*y+cb*local,sy*cb,-sb,cy*cb,r,type);
        }

        void face(int axis,float dot,float nx,float ny,float nz,float r,int type) {
            if (Math.abs(dot)<=r) return;
            if (dot>0) { nx=-nx; ny=-ny; nz=-nz; } else axis++;
            var icon=icons[type];
            int shade=(int)(192+56*ny);
            int color=0xff000000|shade*0x010101;
            int light=LightTexture.pack(type==3 ? 12 : 4,15);
            for (int i=0;i<4;i++) {
                var point=corner[SIDES[axis][i]];
                out.addVertex(point.x,point.y,point.z,color,i==0 || i==3 ? icon.getU0():icon.getU1(),
                        i<2 ? icon.getV0():icon.getV1(),OverlayTexture.NO_OVERLAY,light,nx,ny,nz);
            }
        }
    }
}
