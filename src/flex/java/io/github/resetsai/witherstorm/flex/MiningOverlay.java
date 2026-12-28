package io.github.resetsai.witherstorm.flex;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.model.ModelBakery;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

/** Same clipped triangles and interpolated positions as the rendered materials, including chests. */
final class MiningOverlay {
    static void draw(Replica view, PoseStack.Pose matrix, MultiBufferSource.BufferSource buffers,
                     List<FlexRenderer.Tri> faces, List<FlexRenderer.Tri> chests, List<Vec3> local, Vec3[] world) {
        var stages = MiningPacket.visible(view);
        if (stages.isEmpty()) return;
        var batches = new HashMap<Integer, List<FlexRenderer.Tri>>();
        collect(stages, batches, faces);
        collect(stages, batches, chests);
        for (var batch : batches.entrySet()) {
            var type = ModelBakery.DESTROY_TYPES.get(batch.getKey());
            var out = buffers.getBuffer(type);
            for (var tri : batch.getValue()) {
                int a = tri.a().index(), b = tri.b().index(), c = tri.c().index();
                var start = local.get(a);
                var axis = local.get(b).subtract(start).cross(local.get(c).subtract(start));
                var face = Direction.getNearest(axis.x, axis.y, axis.z);
                var normal = world[b].subtract(world[a]).cross(world[c].subtract(world[a])).normalize();
                var origin = Vec3.atLowerCornerOf(tri.source());
                vertex(matrix, out, world[a], normal, face, start.subtract(origin));
                vertex(matrix, out, world[b], normal, face, local.get(b).subtract(origin));
                var last = local.get(c).subtract(origin);
                vertex(matrix, out, world[c], normal, face, last);
                vertex(matrix, out, world[c], normal, face, last);
            }
            buffers.endBatch(type);
        }
    }

    private static void collect(Map<BlockPos, Integer> stages, Map<Integer, List<FlexRenderer.Tri>> batches,
                                List<FlexRenderer.Tri> triangles) {
        for (var tri : triangles) {
            var stage = stages.get(tri.source());
            if (stage != null) batches.computeIfAbsent(stage, k -> new ArrayList<>()).add(tri);
        }
    }

    // Local planar coordinates keep the pattern fixed to the material across pose and camera changes.
    private static void vertex(PoseStack.Pose matrix, VertexConsumer out, Vec3 world, Vec3 normal,
                               Direction face, Vec3 p) {
        double u = switch (face) {
            case NORTH -> 1 - p.x;
            case EAST -> 1 - p.z;
            case WEST -> p.z;
            default -> p.x;
        };
        double v = switch (face) {
            case UP -> p.z;
            case DOWN -> 1 - p.z;
            default -> 1 - p.y;
        };
        out.addVertex(matrix, (float) world.x, (float) world.y, (float) world.z)
                .setColor(255, 255, 255, 255).setUv((float) u, (float) v).setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(LightTexture.FULL_BRIGHT).setNormal(matrix, (float) normal.x, (float) normal.y, (float) normal.z);
    }

    private MiningOverlay() {}
}
