package io.github.resetsai.witherstorm;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.InputEvent;

@EventBusSubscriber(modid = WitherStorm.MOD_ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class TendrilRenderer extends EntityRenderer<TendrilEntity> {
    private static final ResourceLocation SKIN = ResourceLocation.fromNamespaceAndPath(
            WitherStorm.MOD_ID, "textures/entity/tendril.png");

    public TendrilRenderer(EntityRendererProvider.Context context) {
        super(context);
        shadowRadius = 2.45f;
    }

    @SubscribeEvent
    public static void register(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(WitherStorm.TENDRIL.get(), TendrilRenderer::new);
    }

    @Override public ResourceLocation getTextureLocation(TendrilEntity entity) { return SKIN; }

    @Override
    public void render(TendrilEntity entity, float yaw, float partialTick, PoseStack stack,
                       MultiBufferSource buffers, int packedLight) {
        var mesh = entity.mesh(partialTick);
        var out = buffers.getBuffer(RenderType.entityCutoutNoCull(SKIN));
        var pose = stack.last();
        for (var face : mesh.faces()) {
            int i = face.cell(), segment = i / 25, x = i % 5, z = i / 5 % 5;
            int tile = (i * 3 + segment * 7 + z) % 4;
            if (face.side() <= 1 && x == 4 && z == 2) tile = segment % 2 == 0 ? 5 : 4;
            if (face.side() >= 4 && x == 2) tile = segment % 3 == 1 ? 5 : 4;
            if (segment == entity.length() - 1) tile = 6;
            if (face.wound()) tile = 7;
            int light = tile >= 4 ? LightTexture.FULL_BRIGHT : packedLight;
            Vec3 normal = face.b().subtract(face.a()).cross(face.d().subtract(face.a())).normalize();
            float left = (tile + 0.015f) / 8, right = (tile + 0.985f) / 8;
            float shade = (float) (0.84 + 0.16 * normal.y);
            if (tile >= 4) shade = 1;
            vertex(out, pose, face.a(), normal, left, .99f, light, shade);
            vertex(out, pose, face.b(), normal, right, .99f, light, shade);
            vertex(out, pose, face.c(), normal, right, .01f, light, shade);
            vertex(out, pose, face.d(), normal, left, .01f, light, shade);
        }
    }

    private static void vertex(VertexConsumer out, PoseStack.Pose pose, Vec3 p, Vec3 n,
                               float u, float v, int light, float shade) {
        out.addVertex(pose, (float)p.x, (float)p.y, (float)p.z)
           .setColor(shade, shade, shade, 1f).setUv(u, v)
           .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light)
           .setNormal(pose, (float)n.x, (float)n.y, (float)n.z);
    }

    @EventBusSubscriber(modid = WitherStorm.MOD_ID, value = Dist.CLIENT)
    public static final class Input {
        @SubscribeEvent
        public static void attack(InputEvent.InteractionKeyMappingTriggered event) {
            var mc = Minecraft.getInstance();
            var player = mc.player;
            if (!event.isAttack() || player == null || mc.level == null || player.isSpectator()) return;
            Vec3 eye = player.getEyePosition();
            double reach = player.blockInteractionRange();
            if (mc.hitResult != null && mc.hitResult.getType() != HitResult.Type.MISS) {
                reach = Math.min(reach, eye.distanceTo(mc.hitResult.getLocation()));
            }
            Vec3 dir = player.getLookAngle();
            TendrilEntity target = null;
            for (var e : mc.level.entitiesForRendering()) {
                if (!(e instanceof TendrilEntity t) || t.distanceToSqr(player) > 4096) continue;
                Vec3 local = eye.subtract(t.position());
                var hit = t.mesh(0).hit(local, local.add(dir.scale(reach)));
                if (hit != null) {
                    reach = local.distanceTo(hit.point());
                    target = t;
                }
            }
            if (target != null) {
                event.setCanceled(true);
                event.setSwingHand(true);
                WitherStorm.attack(target);
            }
        }
    }
}
