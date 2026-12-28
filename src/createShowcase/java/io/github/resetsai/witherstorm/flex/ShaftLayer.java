package io.github.resetsai.witherstorm.flex;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.logging.LogUtils;
import com.simibubi.create.AllPartialModels;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.model.data.ModelData;

/** Integrated fixture only. Borrow the installed mod's live partials, with no asset in the project. */
@EventBusSubscriber(modid="witherstorm",value=Dist.CLIENT)
public final class ShaftLayer {
    private static final ResourceLocation MOTOR = ResourceLocation.fromNamespaceAndPath("create","creative_motor");
    private static final ResourceLocation GEARS = ResourceLocation.fromNamespaceAndPath("create","gearshift");
    private static final ResourceLocation SHAFT = ResourceLocation.fromNamespaceAndPath("create","shaft");
    private static Shape full, half;
    private static long logged = Long.MIN_VALUE;
    private static int direction;

    private record Point(Vec3 local, float u, float v) {}
    private record Shape(List<Point> corners) {
        // Canonicalise the partial's actual long axis to +X and centre it on the shaft line.
        // Deriving this from bounds also handles the different native axis of the half-shaft.
        static Shape bake(BakedModel model, boolean shortPart) {
            var random = RandomSource.create(0);
            var vertices = new ArrayList<Point>();
            var min = new double[]{1,1,1};
            var max = new double[]{0,0,0};
            for (int d=0; d<=6; d++) {
                var face = d==6 ? null : Direction.from3DDataValue(d);
                for (var quad : model.getQuads(null,face,random,ModelData.EMPTY,null)) {
                    var data = quad.getVertices();
                    for (int i=0; i<4; i++) {
                        int k = i*(data.length/4);
                        float x = Float.intBitsToFloat(data[k]);
                        float y = Float.intBitsToFloat(data[k+1]);
                        float z = Float.intBitsToFloat(data[k+2]);
                        vertices.add(new Point(new Vec3(x-.5,y-.5,z-.5),
                                Float.intBitsToFloat(data[k+4]),Float.intBitsToFloat(data[k+5])));
                        for (int axis=0; axis<3; axis++) {
                            double value = Float.intBitsToFloat(data[k+axis]);
                            min[axis] = Math.min(min[axis],value);
                            max[axis] = Math.max(max[axis],value);
                        }
                    }
                }
            }
            int axis = 0;
            for (int i=1; i<3; i++)
                if (max[i]-min[i] > max[axis]-min[axis]) axis = i;
            if (vertices.isEmpty()) throw new IllegalStateException("Create partial has no visible faces");
            boolean flip = shortPart && max[axis]+min[axis]<1;
            var result = new ArrayList<Point>(vertices.size());
            for (var vertex : vertices) {
                var p = vertex.local;
                var aligned = switch (axis) {
                    case 1 -> new Vec3(p.y,-p.x,p.z);
                    case 2 -> new Vec3(p.z,p.y,-p.x);
                    default -> p;
                };
                if (flip) aligned = new Vec3(-aligned.x,aligned.y,-aligned.z);
                result.add(new Point(aligned,vertex.u,vertex.v));
            }
            LogUtils.getLogger().info("FLEX_SHAFT_MODEL half={} quads={} axis={} from={} to={} flip={}",
                    shortPart,result.size()/4,axis,min[axis],max[axis],flip);
            return new Shape(List.copyOf(result));
        }
    }

    private static void clear() {
        full = half = null;
        logged = Long.MIN_VALUE;
        direction = 0;
    }

    @SubscribeEvent
    public static void leave(ClientPlayerNetworkEvent.LoggingOut event) { clear(); }

    @SubscribeEvent
    public static void reload(ModelEvent.BakingCompleted event) { clear(); }

    private record Draw(Lattice map, Vec3 eye, PoseStack.Pose matrix, VertexConsumer out, Vec3[] points) {
        void emit(Shape shape, int x, float angle, boolean west, int light) {
            double c = Math.cos(angle), s = Math.sin(angle);
            for (int i=0; i<shape.corners.size(); i+=4) {
                for (int j=0; j<4; j++) {
                    var p = shape.corners.get(i+j).local;
                    double z = west ? -p.z : p.z;
                    points[j] = map.project(x+.5+(west ? -p.x : p.x),1.5+p.y*c-z*s,2.5+p.y*s+z*c)
                            .subtract(eye);
                }
                // Follow the same diagonal on neighbouring shaft segments, even while the deck bends.
                face(shape,i,0,1,2,light);
                face(shape,i,0,2,3,light);
            }
        }

        void face(Shape shape,int i,int a,int b,int c,int light) {
            var n = points[b].subtract(points[a]).cross(points[c].subtract(points[a])).normalize();
            for (int j=0; j<4; j++) {
                int k = j==0 ? a : j==1 ? b : c;
                var p = points[k];
                var v = shape.corners.get(i+k);
                out.addVertex(matrix,(float)p.x,(float)p.y,(float)p.z)
                        .setColor(255,255,255,255).setUv(v.u,v.v).setOverlay(OverlayTexture.NO_OVERLAY)
                        .setLight(light).setNormal(matrix,(float)n.x,(float)n.y,(float)n.z);
            }
        }
    }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage()!=RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        var mc = Minecraft.getInstance();
        if (mc.level==null || mc.getSingleplayerServer()==null || mc.getSingleplayerServer().isPublished()) return;
        var view = Replica.get(mc.level);
        var sample = CreateDemo.sample(view);
        if (sample==null) return;
        if (full==null) full = Shape.bake(AllPartialModels.SHAFT.get(),false);
        if (half==null) half = Shape.bake(AllPartialModels.SHAFT_HALF.get(),true);
        var partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        var map = view.renderMap(partial);
        var buffers = mc.renderBuffers().bufferSource();
        var type = RenderType.entityCutoutNoCull(TextureAtlas.LOCATION_BLOCKS);
        var draw = new Draw(map,event.getCamera().getPosition(),event.getPoseStack().last(),
                buffers.getBuffer(type),new Vec3[4]);
        int shafts = 0, halves = 0;
        for (int x=2; x<=40; x++) {
            var pos = new BlockPos(x,1,2);
            var block = BuiltInRegistries.BLOCK.getKey(view.grid.cells.getBlockState(pos).getBlock());
            int light = LevelRenderer.getLightColor(mc.level,BlockPos.containing(map.project(x+.5,1.5,2.5)));
            if (x==2 && MOTOR.equals(block)) {
                draw.emit(half,x,sample.phase(3,partial),false,light);
                halves++;
            } else if (x==19 && GEARS.equals(block)) {
                // A reversing gear has two independent ends. Keep both in the same increasing-X convention.
                draw.emit(half,x,sample.phase(18,partial),true,light);
                draw.emit(half,x,sample.phase(20,partial),false,light);
                halves+=2;
            } else if (SHAFT.equals(block)) {
                draw.emit(full,x,sample.phase(x,partial),false,light);
                shafts++;
            }
        }
        buffers.endBatch(type);
        int sign = (int)Math.signum(sample.rpm(40));
        if (direction!=sign || logged==Long.MIN_VALUE || view.version-logged>=20) {
            direction = sign;
            logged = view.version;
            LogUtils.getLogger().info("FLEX_SHAFT_FRAME v={} rev={} full={} half={} speedIn={} speedOut={} in={} out={} tip={}",
                    view.version,view.revision,shafts,halves,sample.rpm(18),sample.rpm(40),
                    sample.phase(18,0),sample.phase(20,0),sample.phase(40,0));
        }
    }
}
