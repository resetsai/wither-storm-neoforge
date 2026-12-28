package io.github.resetsai.witherstorm.flex;

import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix3f;
import org.joml.Quaternionf;

/** Draw the game's baked models directly. No entity is constructed or added to either level. */
@EventBusSubscriber(modid = "witherstorm", value = Dist.CLIENT)
public final class CartRenderer {
    private static final ResourceLocation TEXTURE =
            ResourceLocation.withDefaultNamespace("textures/entity/minecart.png");
    private static ModelPart empty, loaded, chest;
    private static CellGrid lit;
    private static FlexLighting lighting;

    @EventBusSubscriber(modid = "witherstorm", value = Dist.CLIENT)
    public static final class Reload {
        @SubscribeEvent
        public static void models(ModelEvent.BakingCompleted event) {
            empty = loaded = chest = null;
        }
    }

    private static void clear() {
        CartReplica.SCREEN.clear();
        lit = null;
        lighting = null;
    }

    @SubscribeEvent
    public static void disconnect(ClientPlayerNetworkEvent.LoggingOut event) { clear(); }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        if (Replica.get(Minecraft.getInstance().level) == null) clear();
    }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        var mc = Minecraft.getInstance();
        var view = Replica.get(mc.level);
        if (view == null) return;
        var cars = CartReplica.SCREEN.at(view.id, view.version);
        if (cars.isEmpty()) return;
        if (empty == null) {
            empty = mc.getEntityModels().bakeLayer(ModelLayers.MINECART);
            loaded = mc.getEntityModels().bakeLayer(ModelLayers.CHEST_MINECART);
            chest = mc.getEntityModels().bakeLayer(ModelLayers.CHEST);
        }
        if (lit != view.grid.cells) {
            lit = view.grid.cells;
            lighting = new FlexLighting(lit);
        }
        var stack = event.getPoseStack();
        var buffers = mc.renderBuffers().bufferSource();
        var hulls = RenderType.entityCutoutNoCull(TEXTURE);
        var boxes = RenderType.entityCutoutNoCull(Sheets.CHEST_SHEET);
        float t = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        var map = view.renderMap(t);
        var eye = event.getCamera().getPosition();
        for (var motion : cars) {
            var car = motion.sample(t);
            var pose = car.project(map);
            if (pose == null) continue;
            var world = LevelRenderer.getLightColor(mc.level, BlockPos.containing(pose.center()));
            var local = lighting.sample(car.rail(), Direction.UP, car.point());
            int light = LightTexture.pack(Math.max(local.block(), LightTexture.block(world)),
                    Math.min(local.sky(), LightTexture.sky(world)));
            var orientation = new Matrix3f().setColumn(0, pose.forward().toVector3f())
                    .setColumn(1, pose.up().toVector3f()).setColumn(2, pose.side().toVector3f());
            var relative = pose.center().subtract(eye);
            stack.pushPose();
            stack.translate(relative.x, relative.y, relative.z);
            stack.mulPose(new Quaternionf().setFromNormalized(orientation));
            stack.translate(0, .375, 0);
            if (car.chest()) {
                stack.pushPose();
                stack.mulPose(Axis.YP.rotationDegrees(-90));
                stack.scale(.75f, .75f, .75f);
                stack.translate(-.5, 0, -.5);
                chest.render(stack, Sheets.CHEST_LOCATION.sprite().wrap(buffers.getBuffer(boxes)),
                        light, OverlayTexture.NO_OVERLAY);
                stack.popPose();
            }
            stack.scale(-1, -1, 1);
            (car.chest() ? loaded : empty).render(stack, buffers.getBuffer(hulls), light, OverlayTexture.NO_OVERLAY);
            stack.popPose();
        }
        buffers.endBatch(hulls);
        buffers.endBatch(boxes);
    }
}
