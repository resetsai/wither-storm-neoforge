package io.github.resetsai.witherstorm.flex;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.BitSet;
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
import net.minecraft.client.renderer.texture.SpriteContents;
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
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.model.data.ModelData;
import org.joml.Vector3f;

/** Client-only mesh, sourced from baked block models. No client world blocks or ghost inventories. */
@EventBusSubscriber(modid = "witherstorm", value = Dist.CLIENT)
public final class FlexRenderer {
    private static final boolean FULL_DETAIL = Boolean.getBoolean("witherstorm.fullDetail");
    private static Boolean far;
    private static Mesh cached;

    @EventBusSubscriber(modid = "witherstorm", value = Dist.CLIENT)
    public static final class Reload {
        @SubscribeEvent
        public static void models(ModelEvent.BakingCompleted event) {
            cached = null;
            far = null;
        }
    }

    @SubscribeEvent
    public static void leave(ClientPlayerNetworkEvent.LoggingOut event) {
        cached = null;
        far = null;
        LidPacket.clear();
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
            far = null;
            LidPacket.clear();
            return;
        }
        var cells = view.grid.cells.surface();
        if (cached == null || cached.cells != cells) cached = new Mesh(mc, cells);
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        var map = view.renderMap(partial);
        Vec3 eye = event.getCamera().getPosition();
        var buffers = mc.renderBuffers().bufferSource();
        var matrix = event.getPoseStack().last();
        var blocks = RenderType.entityCutoutNoCull(TextureAtlas.LOCATION_BLOCKS);
        var chests = RenderType.entityCutoutNoCull(Sheets.CHEST_SHEET);
        double distance2 = cached.prepare(map, eye, LidPacket.visible(view), partial);
        boolean perspective = event.getProjectionMatrix().m23() != 0;
        cached.selectArea(map,eye,distance2,perspective && !FULL_DETAIL);
        boolean distant = perspective && SurfaceLod.far(Boolean.TRUE.equals(far), distance2);
        int skipped = cached.draw(mc, matrix, cached.faces, buffers.getBuffer(blocks), eye, distant && !FULL_DETAIL);
        buffers.endBatch(blocks);
        cached.draw(mc, matrix, cached.chests, buffers.getBuffer(chests), eye, false);
        if (far == null || far != distant) {
            far = distant;
            int total = cached.faces.size() + cached.chests.size();
            LogUtils.getLogger().debug("FLEX_LOD band={} fullDetail={} distance={} triangles={} eligible={} skipped={} submitted={}",
                    distant ? "far" : "near", FULL_DETAIL, Math.sqrt(distance2), total, cached.eligible.cardinality(),
                    skipped, total-skipped);
        }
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
    private record LidPart(int first, int end, LidHinge hinge) {}
    record Corner(int index, float u, float v, int color, int block, int sky) {}
    record Tri(Corner a, Corner b, Corner c, BlockPos source) {}

    /** Geometry topology and texture coordinates are reused until a block changes. */
    static final class Mesh {
        final CellGrid cells;
        final FlexLighting lighting;
        final List<Tri> faces = new ArrayList<>(), chests = new ArrayList<>();
        private final Map<Vec3,Integer> ids = new HashMap<>();
        private final List<LidPart> lids = new ArrayList<>();
        private Map<Vec3,Integer> partIds = ids;
        private final List<Vec3> local = new ArrayList<>();
        final Vec3[] world;
        final BitSet eligible = new BitSet();
        private final CavityVisibility cavities;
        private final int[] areas;
        private int cameraArea = CavityVisibility.ALL;
        private final Map<SpriteContents,Boolean> opaque = new HashMap<>();

        Mesh(Minecraft mc, CellGrid cells) {
            this(mc,cells,p -> true);
        }

        /** Bake only the specified window. Retain the halo for face culling, lighting and shape queries. */
        Mesh(Minecraft mc, CellGrid cells, java.util.function.Predicate<BlockPos> visible) {
            this.cells = cells;
            lighting = new FlexLighting(cells);
            RandomSource random = RandomSource.create();
            var seal = new SurfaceLod.Seal(cells);
            for (var cell : cells.occupied()) {
                var state = cell.state();
                var pos = cell.pos();
                if (!visible.test(pos)) continue;
                if (state.getBlock() instanceof ChestBlock) {
                    chest(mc, cell);
                    continue;
                }
                if (cells.getBlockEntity(pos) instanceof PistonMovingBlockEntity part)
                    piston(mc,random,pos,part);
                else model(mc,random,pos,state,Vec3.ZERO,true,seal.candidate(pos) ? seal : null);
            }
            var closed = seal.finish();
            for (int i = eligible.nextSetBit(0); i >= 0; i = eligible.nextSetBit(i+1))
                if (!closed.contains(faces.get(i).source)) eligible.clear(i);
            cavities = CavityVisibility.bake(cells,closed);
            areas = cavities == null ? null : new int[faces.size()];
            if (cavities != null) {
                for (int i = eligible.nextSetBit(0); i >= 0; i = eligible.nextSetBit(i+1)) {
                    var t = faces.get(i);
                    var a = local.get(t.a.index);
                    var n = local.get(t.b.index).subtract(a).cross(local.get(t.c.index).subtract(a));
                    areas[i] = cavities.face(t.source,Direction.getNearest(n.x,n.y,n.z));
                }
            }
            opaque.clear();
            world = new Vec3[local.size()];
            ids.clear();
        }

        private void piston(Minecraft mc, RandomSource random, BlockPos pos, PistonMovingBlockEntity part) {
            var state = part.getMovedState();
            var offset = new Vec3(part.getXOff(1),part.getYOff(1),part.getZOff(1));
            if (state.is(Blocks.PISTON_HEAD))
                state = state.setValue(PistonHeadBlock.SHORT,part.getProgress(1) <= .5f);
            else if (part.isSourcePiston() && !part.isExtending() && state.getBlock() instanceof PistonBaseBlock) {
                model(mc,random,pos,state.setValue(PistonBaseBlock.EXTENDED,true),Vec3.ZERO,true,null);
                state = Blocks.PISTON_HEAD.defaultBlockState()
                        .setValue(PistonHeadBlock.TYPE,state.is(Blocks.STICKY_PISTON) ? PistonType.STICKY : PistonType.DEFAULT)
                        .setValue(PistonHeadBlock.FACING,part.getDirection())
                        .setValue(PistonHeadBlock.SHORT,part.getProgress(1) >= .5f);
            }
            model(mc,random,pos,state,offset,false,null);
        }

        private void model(Minecraft mc, RandomSource random, BlockPos pos, BlockState state, Vec3 offset,
                           boolean cull, SurfaceLod.Seal seal) {
            if (state.getRenderShape() != RenderShape.MODEL) return;
            var model = mc.getBlockRenderer().getBlockModel(state);
            int light = state.getLightEmission(cells,pos);
            for (int i = 0; i <= 6; i++) {
                var dir = i == 6 ? null : Direction.from3DDataValue(i);
                boolean covered = cull && dir != null && !Block.shouldRenderFace(state,cells,pos,dir,pos.relative(dir));
                // A repeater covers the entire top of its support without being a solid cube.
                // Keep the real support's opaque boundary in both tiers, even at this interface.
                if (covered && (seal == null || seal.candidate(pos.relative(dir)))) continue;
                random.setSeed(state.getSeed(pos));
                for (var quad : model.getQuads(state,dir,random, ModelData.EMPTY,null)) {
                    int tint = quad.isTinted() ? mc.getBlockColors().getColor(state,null,null,quad.getTintIndex()) : -1;
                    addBaked(quad, pos, tint, light, offset, dir, seal, covered);
                }
            }
        }

        private void addBaked(BakedQuad quad, BlockPos pos, int tint, int light, Vec3 shift,
                              Direction dir, SurfaceLod.Seal seal, boolean covered) {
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
            boolean unit = seal != null && dir != null && quad.getDirection() == dir && unitFace(quad,q,pos,dir);
            if (covered && !unit) return;
            int from = faces.size();
            quad(q, faces, tint, light, pos);
            if (unit && faces.size() == from+2) {
                seal.cover(pos,dir);
                eligible.set(from,faces.size());
            }
        }

        private boolean unitFace(BakedQuad quad, Texel[] q, BlockPos pos, Direction dir) {
            var sprite = quad.getSprite();
            for (var corner : q) {
                if (!(corner.u >= sprite.getU0() && corner.u <= sprite.getU1()
                        && corner.v >= sprite.getV0() && corner.v <= sprite.getV1())) return false;
            }
            // The fourth emitted UV is extrapolated from 0,1,3. Require an ordinary parallelogram.
            if (q[2].u != q[1].u-q[0].u+q[3].u || q[2].v != q[1].v-q[0].v+q[3].v) return false;
            if (!opaque.computeIfAbsent(sprite.contents(), Mesh::fullyOpaque)) return false;
            if (!SurfaceLod.unitFace(pos,dir,SurfaceLod.snap(q[0].p),SurfaceLod.snap(q[1].p),
                    SurfaceLod.snap(q[2].p),SurfaceLod.snap(q[3].p))) return false;
            // Cut the same exact square in both tiers, including rotated pillar models.
            for (int i = 0; i < 4; i++) {
                Vec3 p = SurfaceLod.snap(q[i].p);
                if (p != q[i].p) q[i] = new Texel(p,q[i].u,q[i].v);
            }
            return true;
        }

        // Scan the whole sheet once per sprite per mesh, including all animation frames.
        private static boolean fullyOpaque(SpriteContents sprite) {
            var image = sprite.getOriginalImage();
            if (image == null || image.format() != NativeImage.Format.RGBA
                    || (long) image.getWidth()*image.getHeight() > 1_048_576) return false;
            try {
                for (int y = 0; y < image.getHeight(); y++) for (int x = 0; x < image.getWidth(); x++)
                    if ((image.getPixelRGBA(x,y) >>> 24) != 255) return false;
                return true;
            } catch (IllegalStateException unavailable) {
                return false; // A renderer may have released CPU pixels after uploading the sprite.
            }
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
            var vertices = material.sprite().wrap(consumer);
            if (!model.hasChild("bottom") || !model.hasChild("lid") || !model.hasChild("lock")) {
                model.render(stack, vertices, LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY);
                return;
            }
            model.getChild("bottom").render(stack, vertices, LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY);
            for (String key : List.of("lid", "lock")) {
                var part = model.getChild(key);
                // A moving corner may coincide with a stationary vertex in the closed model.
                int first = local.size();
                partIds = new HashMap<>();
                part.render(stack, vertices, LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY);
                partIds = ids;
                if (first < local.size()) lids.add(new LidPart(first, local.size(),
                        new LidHinge(pos, state.getValue(ChestBlock.FACING), part.y, part.z)));
            }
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
            int index = partIds.computeIfAbsent(point, p -> {
                local.add(p);
                return local.size()-1;
            });
            var d = point.subtract(q[0].p);
            double x = u.dot(d), y = v.dot(d);
            return new Corner(index, (float) (q[0].u + x*(q[1].u-q[0].u) + y*(q[3].u-q[0].u)),
                    (float) (q[0].v + x*(q[1].v-q[0].v) + y*(q[3].v-q[0].v)), sample.shade(tint),
                    Math.max(light,sample.block()),sample.sky());
        }

        /** The bounds follow the same interpolated positions as the rendered faces, even on edits. */
        double prepare(Lattice map, Vec3 eye, Map<BlockPos, LidPacket.Step> steps, float partial) {
            double x0 = Double.MAX_VALUE, y0 = x0, z0 = x0;
            double x1 = -x0, y1 = -x0, z1 = -x0;
            int strip = 0;
            LidPart next = steps.isEmpty() || lids.isEmpty() ? null : lids.getFirst();
            LidHinge.Rotation rotation = null;
            for (int i = 0; i < local.size(); i++) {
                // local stays in bind pose for the mining overlay. World vertices include both transforms.
                var point = local.get(i);
                if (next != null && i >= next.first) {
                    if (i == next.first) {
                        var step = steps.get(next.hinge.owner());
                        rotation = step == null ? null : next.hinge.turn(step, partial);
                    }
                    if (rotation != null) point = rotation.apply(point);
                    if (i + 1 == next.end) next = ++strip < lids.size() ? lids.get(strip) : null;
                }
                Vec3 p = world[i] = map.project(point).subtract(eye);
                x0 = Math.min(x0,p.x); x1 = Math.max(x1,p.x);
                y0 = Math.min(y0,p.y); y1 = Math.max(y1,p.y);
                z0 = Math.min(z0,p.z); z1 = Math.max(z1,p.z);
            }
            return local.isEmpty() ? 0 : new AABB(x0,y0,z0,x1,y1,z1).distanceToSqr(Vec3.ZERO);
        }

        void selectArea(Lattice map, Vec3 eye, double distanceSquared, boolean enabled) {
            cameraArea = enabled && cavities != null ? cavities.camera(map,eye,distanceSquared) : CavityVisibility.ALL;
        }

        int draw(Minecraft mc, PoseStack.Pose matrix, List<Tri> tris, VertexConsumer out, Vec3 eye, boolean distant) {
            boolean filter = cameraArea != CavityVisibility.ALL && tris == faces;
            BlockPos last = null;
            Vec3 sample = null;
            int light = 0, skipped = 0;
            var point = new Vector3f();
            var direction = new Vector3f();
            for (int i = 0; i < tris.size(); i++) {
                Tri tri = tris.get(i);
                var a = world[tri.a.index];
                var b = world[tri.b.index];
                var c = world[tri.c.index];
                if (last != tri.source) {
                    sample = a;
                    last = tri.source;
                }
                if (filter && areas[i] > 0 && areas[i] != cameraArea) {
                    skipped++;
                    continue;
                }
                var cross = b.subtract(a).cross(c.subtract(a));
                if (distant && eligible.get(i) && SurfaceLod.hidden(a,cross)) {
                    skipped++;
                    continue;
                }
                // Sample the original first corner even when its triangle was skipped.
                if (sample != null) {
                    light = LevelRenderer.getLightColor(mc.level, BlockPos.containing(sample.add(eye)));
                    sample = null;
                }
                var normal = cross.normalize();
                // Each *deformed triangle* has one normal, even on an originally flat unit face.
                matrix.transformNormal((float)normal.x,(float)normal.y,(float)normal.z,direction);
                vertex(matrix,out,point,a,tri.a,light,direction,1);
                vertex(matrix,out,point,b,tri.b,light,direction,1);
                // The fourth vertex in the entity QUAD is a byte-for-byte repeat of the third.
                vertex(matrix,out,point,c,tri.c,light,direction,2);
            }
            return skipped;
        }
    }

    private static void vertex(PoseStack.Pose pose, VertexConsumer out, Vector3f point, Vec3 p, Corner uv,
                               int ambient, Vector3f n, int copies) {
        pose.pose().transformPosition((float)p.x,(float)p.y,(float)p.z,point);
        int light = LightTexture.pack(Math.max(uv.block,LightTexture.block(ambient)),Math.min(uv.sky,LightTexture.sky(ambient)));
        for (int i = 0; i < copies; i++)
            out.addVertex(point.x,point.y,point.z,uv.color | 0xFF000000,uv.u,uv.v,OverlayTexture.NO_OVERLAY,
                    light,n.x,n.y,n.z);
    }
}
