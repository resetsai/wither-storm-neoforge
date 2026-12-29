package io.github.resetsai.witherstorm.flex;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexBuffer;
import net.minecraft.client.renderer.RenderType;
import org.joml.Matrix4f;

/** Use the active pack's entity material without changing the global projection. */
final class StormMaterialPass {
    private static final Matrix4f IDENTITY=new Matrix4f();

    private StormMaterialPass() {}

    // The caller provides an eye-space mesh and expects the opaque pass state back.
    static void draw(RenderType layer,VertexBuffer stream,MeshData data,Matrix4f projection) {
        int texture=RenderSystem.getShaderTexture(0),overlay=RenderSystem.getShaderTexture(1),
                light=RenderSystem.getShaderTexture(2);
        var original=RenderSystem.getShader();
        boolean transferred=false;
        try {
            layer.setupRenderState();
            RenderSystem.enableCull();
            var shader=RenderSystem.getShader();
            if (shader==null) throw new IllegalStateException("Missing entity material");
            stream.bind();
            transferred=true; // VertexBuffer.upload owns the mesh, including exceptional exits.
            stream.upload(data);
            stream.drawWithShader(IDENTITY,projection,shader);
        } finally {
            try {
                layer.clearRenderState();
            } finally {
                VertexBuffer.unbind();
                RenderSystem.setShaderTexture(0,texture);
                RenderSystem.setShaderTexture(1,overlay);
                RenderSystem.setShaderTexture(2,light);
                RenderSystem.setShader(()->original);
                // Clearing the vanilla LEQUAL shard disables depth testing.
                RenderSystem.enableDepthTest();
                RenderSystem.depthMask(true);
                RenderSystem.enableCull();
                RenderSystem.disableBlend();
                if (!transferred) data.close();
            }
        }
    }
}
