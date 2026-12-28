package io.github.resetsai.witherstorm.flex;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.piston.PistonHeadBlock;
import net.minecraft.world.level.block.piston.PistonMovingBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.PistonType;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.model.data.ModelData;

/** Client-only mesh, sourced from baked block models. No client world blocks or ghost inventories. */
@EventBusSubscriber(modid = "witherstorm", value = Dist.CLIENT)
public final class FlexRenderer {
    private static Mesh cached;

    @EventBusSubscriber(modid = "witherstorm", value = Dist.CLIENT)
    public static final class Reload {
        @SubscribeEvent
        public static void models(ModelEvent.BakingCompleted event) {
            cached = null;
        }
    }

    @SubscribeEvent
    public static void leave(ClientPlayerNetworkEvent.LoggingOut event) {
        cached = null;
        Replica.clear();
    }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        var mc = Minecraft.getInstance();
        if (mc.level == null) return;
        var view = Replica.get(mc.level);
        if (view == null) {
            cached = null;
            return;
        }
        var cells = view.grid.cells;
        if (cached == null || cached.cells != cells) cached = new Mesh(mc, cells);
        var map = view.renderMap(event.getPartialTick().getGameTimeDeltaPartialTick(false));
        Vec3 eye = event.getCamera().getPosition();
        var buffers = mc.renderBuffers().bufferSource();
        var matrix = event.getPoseStack().last();
        var blocks = RenderType.entityCutoutNoCull(TextureAtlas.LOCATION_BLOCKS);
        var chests = RenderType.entityCutoutNoCull(Sheets.CHEST_SHEET);
        cached.prepare(map, eye);
        cached.draw(mc, matrix, cached.faces, buffers.getBuffer(blocks), eye);
        buffers.endBatch(blocks);
        cached.draw(mc, matrix, cached.chests, buffers.getBuffer(chests), eye);
        buffers.endBatch(chests);
        MiningOverlay.draw(view, matrix, buffers, cached.faces, cached.chests, cached.local, cached.world);
        if (mc.options.hideGui || mc.screen != null || mc.player == null || mc.player.isSpectator()) return;
        var hit = Aim.pick(mc.player,view.grid);
        if (hit == null) return;
        var local = hit.pos();
        var shape = cells.getBlockState(local).getShape(cells,local).move(local.getX(),local.getY(),local.getZ());
        var lines = buffers.getBuffer(RenderType.lines());
        shape.forAllEdges((x,y,z,ex,ey,ez) -> Facet.edge(new Vec3(x,y,z),new Vec3(ex,ey,ez),(a,b) -> {
            var p = map.project(a).subtract(eye).scale(.999);
            var q = map.project(b).subtract(eye).scale(.999);
            var axis = q.subtract(p).normalize();
            outline(matrix,lines,p,axis);
            outline(matrix,lines,q,axis);
        }));
        buffers.endBatch(RenderType.lines());
    }

    private static void outline(PoseStack.Pose matrix, VertexConsumer out, Vec3 p, Vec3 axis) {
        out.addVertex(matrix,(float)p.x,(float)p.y,(float)p.z).setColor(160,239,255,225)
                .setNormal(matrix,(float)axis.x,(float)axis.y,(float)axis.z);
    }

    private record Texel(Vec3 p, float u, float v) {}
    record Corner(int index, float u, float v, int color, int block, int sky) {}
    record Tri(Corner a, Corner b, Corner c, BlockPos source) {}

    /** Geometry topology and texture coordinates are reused until a block changes. */
    private static final class Mesh {
        final CellGrid cells;
        final FlexLighting lighting;
        final List<Tri> faces = new ArrayList<>(), chests = new ArrayList<>();
        private final Map<Vec3,Integer> ids = new HashMap<>();
        private final List<Vec3> local = new ArrayList<>();
        private final Vec3[] world;

        Mesh(Minecraft mc, CellGrid cells) {
            this.cells = cells;
            lighting = new FlexLighting(cells);
            RandomSource random = RandomSource.create();
            for (var cell : cells.occupied()) {
                var state = cell.state();
                var pos = cell.pos();
                if (state.getBlock() instanceof ChestBlock) {
                    chest(mc, cell);
                    continue;
                }
                if (cells.getBlockEntity(pos) instanceof PistonMovingBlockEntity part)
                    piston(mc,random,pos,part);
                else model(mc,random,pos,state,Vec3.ZERO,true);
            }
            world = new Vec3[local.size()];
            ids.clear();
        }

        private void piston(Minecraft mc, RandomSource random, BlockPos pos, PistonMovingBlockEntity part) {
            var state = part.getMovedState();
            var offset = new Vec3(part.getXOff(1),part.getYOff(1),part.getZOff(1));
            if (state.is(Blocks.PISTON_HEAD))
                state = state.setValue(PistonHeadBlock.SHORT,part.getProgress(1) <= .5f);
            else if (part.isSourcePiston() && !part.isExtending() && state.getBlock() instanceof PistonBaseBlock) {
                model(mc,random,pos,state.setValue(PistonBaseBlock.EXTENDED,true),Vec3.ZERO,true);
                state = Blocks.PISTON_HEAD.defaultBlockState()
                        .setValue(PistonHeadBlock.TYPE,state.is(Blocks.STICKY_PISTON) ? PistonType.STICKY : PistonType.DEFAULT)
                        .setValue(PistonHeadBlock.FACING,part.getDirection())
                        .setValue(PistonHeadBlock.SHORT,part.getProgress(1) >= .5f);
            }
            model(mc,random,pos,state,offset,false);
        }

        private void model(Minecraft mc, RandomSource random, BlockPos pos, BlockState state, Vec3 offset, boolean cull) {
            if (state.getRenderShape() != RenderShape.MODEL) return;
            var model = mc.getBlockRenderer().getBlockModel(state);
            int light = state.getLightEmission(cells,pos);
            for (int i = 0; i <= 6; i++) {
                var dir = i == 6 ? null : Direction.from3DDataValue(i);
                if (cull && dir != null && !Block.shouldRenderFace(state,cells,pos,dir,pos.relative(dir))) continue;
                random.setSeed(state.getSeed(pos));
                for (var quad : model.getQuads(state,dir,random, ModelData.EMPTY,null)) {
                    int tint = quad.isTinted() ? mc.getBlockColors().getColor(state,null,null,quad.getTintIndex()) : -1;
                    addBaked(quad, pos, tint, light, offset);
                }
            }
        }

        private void addBaked(BakedQuad quad, BlockPos pos, int tint, int light, Vec3 shift) {
            var packed = quad.getVertices();
            int stride = packed.length / 4;
            if (stride < 6) return;
            Texel[] q = new Texel[4];
            for (int i = 0; i < 4; i++) {
                int offset = i*stride;
                Vec3 localPos = Vec3.atLowerCornerOf(pos).add(shift).add(Float.intBitsToFloat(packed[offset]),
                        Float.intBitsToFloat(packed[offset+1]),Float.intBitsToFloat(packed[offset+2]));
                q[i] = new Texel(localPos, Float.intBitsToFloat(packed[offset+4]),Float.intBitsToFloat(packed[offset+5]));
            }
            quad(q, faces, tint, light, pos);
        }

        /** Bake chest model parts into the same lattice as the surrounding wall. Never read its items. */
        private void chest(Minecraft mc, CellGrid.Cell cell) {
            var state = cell.state();
            var pos = cell.pos();
            var type = state.getValue(ChestBlock.TYPE);
            var layer = switch (type) {
                case LEFT -> ModelLayers.DOUBLE_CHEST_LEFT;
                case RIGHT -> ModelLayers.DOUBLE_CHEST_RIGHT;
                case SINGLE -> ModelLayers.CHEST;
            };
            var material = switch (type) {
                case LEFT -> Sheets.CHEST_LOCATION_LEFT;
                case RIGHT -> Sheets.CHEST_LOCATION_RIGHT;
                case SINGLE -> Sheets.CHEST_LOCATION;
            };
            var model = mc.getEntityModels().bakeLayer(layer);
            var stack = new PoseStack();
            stack.translate(.5, .5, .5);
            stack.mulPose(Axis.YP.rotationDegrees(-state.getValue(ChestBlock.FACING).toYRot()));
            stack.translate(-.5, -.5, -.5);
            var consumer = new VertexConsumer() {
                final Texel[] quad = new Texel[4];
                int index;
                Vec3 point;
                @Override public VertexConsumer addVertex(float x, float y, float z) {
                    point = Vec3.atLowerCornerOf(pos).add(x,y,z);
                    return this;
                }
                @Override public VertexConsumer setUv(float u, float v) {
                    quad[index++] = new Texel(point,u,v);
                    if (index == 4) {
                        Mesh.this.quad(quad, chests, -1, 0, pos);
                        index = 0;
                    }
                    return this;
                }
                @Override public VertexConsumer setColor(int r, int g, int b, int a) { return this; }
                @Override public VertexConsumer setUv1(int u, int v) { return this; }
                @Override public VertexConsumer setUv2(int u, int v) { return this; }
                @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
            };
            model.render(stack, material.sprite().wrap(consumer), LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY);
        }

        private void quad(Texel[] q, List<Tri> destination, int tint, int light, BlockPos owner) {
            var u = q[1].p.subtract(q[0].p);
            var v = q[3].p.subtract(q[0].p);
            var normal = u.cross(v);
            double det = normal.lengthSqr();
            if (det < 1e-14) return;
            var dualU = v.cross(normal).scale(1/det);
            var dualV = normal.cross(u).scale(1/det);
            var face = Direction.getNearest(normal.x,normal.y,normal.z);
            for (var t : Facet.cut(List.of(q[0].p,q[1].p,q[2].p,q[3].p))) {
                destination.add(new Tri(corner(t.a(),q,dualU,dualV,owner,face,tint,light),
                        corner(t.b(),q,dualU,dualV,owner,face,tint,light),
                        corner(t.c(),q,dualU,dualV,owner,face,tint,light),owner));
            }
        }

        private Corner corner(Vec3 point, Texel[] q, Vec3 u, Vec3 v, BlockPos owner, Direction face, int tint, int light) {
            var sample = lighting.sample(owner,face,point);
            int index = ids.computeIfAbsent(point, p -> {
                local.add(p);
                return local.size()-1;
            });
            var d = point.subtract(q[0].p);
            double x = u.dot(d), y = v.dot(d);
            return new Corner(index, (float) (q[0].u + x*(q[1].u-q[0].u) + y*(q[3].u-q[0].u)),
                    (float) (q[0].v + x*(q[1].v-q[0].v) + y*(q[3].v-q[0].v)), sample.shade(tint),
                    Math.max(light,sample.block()),sample.sky());
        }

        void prepare(Lattice map, Vec3 eye) {
            for (int i = 0; i < local.size(); i++) world[i] = map.project(local.get(i)).subtract(eye);
        }

        void draw(Minecraft mc, PoseStack.Pose matrix, List<Tri> tris, VertexConsumer out, Vec3 eye) {
            BlockPos last = null;
            int light = 0;
            for (Tri tri : tris) {
                var a = world[tri.a.index];
                var b = world[tri.b.index];
                var c = world[tri.c.index];
                if (last != tri.source) {
                    light = LevelRenderer.getLightColor(mc.level, BlockPos.containing(a.add(eye)));
                    last = tri.source;
                }
                var normal = b.subtract(a).cross(c.subtract(a)).normalize();
                vertex(matrix, out, a, tri.a, light, normal);
                vertex(matrix, out, b, tri.b, light, normal);
                vertex(matrix, out, c, tri.c, light, normal);
                // Entity render types use QUADS. A repeated last vertex emits one real triangle.
                vertex(matrix, out, c, tri.c, light, normal);
            }
        }
    }

    private static void vertex(PoseStack.Pose pose, VertexConsumer out, Vec3 p, Corner uv, int ambient, Vec3 normal) {
        int light = LightTexture.pack(Math.max(uv.block,LightTexture.block(ambient)),Math.min(uv.sky,LightTexture.sky(ambient)));
        out.addVertex(pose, (float)p.x, (float)p.y, (float)p.z)
                .setColor(uv.color | 0xFF000000).setUv(uv.u, uv.v).setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(light).setNormal(pose, (float)normal.x, (float)normal.y, (float)normal.z);
    }
}
