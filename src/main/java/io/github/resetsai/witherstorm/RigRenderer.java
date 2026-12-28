package io.github.resetsai.witherstorm;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

/** Visual trim on exposed vertical faces only. No floor spanning unsupported air. */
@EventBusSubscriber(modid = "witherstorm", value = Dist.CLIENT)
public final class RigRenderer {
    private static final RenderType PLATES = RenderType.entityCutoutNoCull(
        ResourceLocation.fromNamespaceAndPath("witherstorm", "textures/plates.png"));

    private record Edge(Vec3 bottom, Vec3 top) {}
    private record Strip(Edge start, Edge end) {}

    @SubscribeEvent
    public static void onRender(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        var view = RigView.current;
        var mc = Minecraft.getInstance();
        if (view == null || mc.level == null || mc.getEntityRenderDispatcher().shouldRenderHitBoxes()) return;
        var container = SubLevelContainer.getContainer(mc.level);
        if (container == null || !(container.getSubLevel(view.base()) instanceof ClientSubLevel base)
            || !(container.getSubLevel(view.arm()) instanceof ClientSubLevel arm)) return;
        Vec3 eye = event.getCamera().getPosition();
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        var a = base.renderPose(partial);
        var b = arm.renderPose(partial);
        var p = base.getPlot().getCenterBlock();
        var q = arm.getPlot().getCenterBlock();
        if (a.transformPosition(Vec3.atCenterOf(p)).distanceToSqr(eye) > 128 * 128) return;
        var buffers = mc.renderBuffers().bufferSource();
        var out = buffers.getBuffer(PLATES);
        var pose = event.getPoseStack().last();
        for (int side : new int[]{-1, 1}) {
            Edge left = null, right = null;
            for (int i = 0; i < 15; i++) {
                boolean root = i < 7;
                var cell = (root ? p : q).offset(root ? i : i - 7, 0, 2 * side);
                var strip = strip(mc.level, cell, side, root ? Blocks.DEEPSLATE_TILES :
                    Blocks.POLISHED_BLACKSTONE_BRICKS, root ? a : b, eye);
                if (strip == null) continue;
                quad(out, pose, strip.start, strip.end, i % 4 == 2 ? 5 : 4);
                if (i == 6) left = strip.end;
                if (i == 7) right = strip.start;
            }
            // Only bridge two exposed matching faces in contact range. Stop on splits and cuts.
            if (left != null && right != null && left.top.distanceTo(right.top) < 0.95
                && left.bottom.distanceTo(right.bottom) < 1.15 && left.top.distanceTo(right.top) > .005)
                quad(out, pose, left, right, 4);
        }
        buffers.endBatch(PLATES);
    }

    private static Strip strip(ClientLevel level, BlockPos cell, int side, Block expected, Pose3dc transform, Vec3 eye) {
        if (!level.getBlockState(cell).is(expected) || !level.isEmptyBlock(cell.offset(0, 0, side))) return null;
        double z = cell.getZ() + (side == 1 ? 1.006 : -.006);
        return new Strip(edge(transform, cell.getX(), cell.getY(), z, eye),
            edge(transform, cell.getX() + 1, cell.getY(), z, eye));
    }

    private static Edge edge(Pose3dc pose, double x, double y, double z, Vec3 eye) {
        return new Edge(pose.transformPosition(new Vec3(x, y + .02, z)).subtract(eye),
            pose.transformPosition(new Vec3(x, y + .98, z)).subtract(eye));
    }

    private static void quad(VertexConsumer out, PoseStack.Pose pose, Edge a, Edge b, int tile) {
        float l = (tile + .01f) / 8, r = (tile + .99f) / 8;
        vertex(out, pose, a.bottom, l, .99f);
        vertex(out, pose, b.bottom, l, .01f);
        vertex(out, pose, b.top, r, .01f);
        vertex(out, pose, a.top, r, .99f);
    }

    private static void vertex(VertexConsumer out, PoseStack.Pose pose, Vec3 p, float u, float v) {
        out.addVertex(pose, (float)p.x, (float)p.y, (float)p.z)
           .setColor(255,255,255,255).setUv(u,v).setOverlay(OverlayTexture.NO_OVERLAY)
           .setLight(LightTexture.FULL_BRIGHT).setNormal(pose, 0, 1, 0);
    }
}
