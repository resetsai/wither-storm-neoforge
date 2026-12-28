package io.github.resetsai.witherstorm.flex;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

/** Client effect for an authoritative, already clipped world segment. Call once at AFTER_PARTICLES. */
public final class BeamRenderer {
    public enum Phase { WARMUP, FIRING, DECAY }

    private static final RenderType SKIN = layer("witherstorm_beam_skin",false);
    private static final RenderType GLOW = layer("witherstorm_beam_glow",true);

    private BeamRenderer() {}

    private static RenderType layer(String name,boolean additive) {
        return RenderType.create(name,DefaultVertexFormat.POSITION_COLOR,VertexFormat.Mode.QUADS,65536,
                RenderType.CompositeState.builder().setShaderState(RenderStateShard.POSITION_COLOR_SHADER)
                        .setCullState(RenderStateShard.NO_CULL)
                        .setTransparencyState(additive ? RenderStateShard.LIGHTNING_TRANSPARENCY
                                : RenderStateShard.TRANSLUCENT_TRANSPARENCY)
                        .setDepthTestState(RenderStateShard.LEQUAL_DEPTH_TEST)
                        .setWriteMaskState(RenderStateShard.COLOR_WRITE)
                        .setOutputState(RenderStateShard.PARTICLES_TARGET)
                        .createCompositeState(false));
    }

    /** Intensity is 0..1. Time is the game clock with partial tick, seed is stable for the shot. */
    public static void draw(RenderLevelStageEvent event,Vec3 start,Vec3 end,double intensity,Phase phase,
                            double time,long seed) {
        draw(event,start,end,intensity,phase,time,seed,3);
    }

    /** With phase age available, the firing front reaches the actual impact over three ticks. */
    public static void draw(RenderLevelStageEvent event,Vec3 start,Vec3 end,double intensity,Phase phase,
                            double time,long seed,double phaseTicks) {
        var beam = BeamGeometry.create(start,end,intensity,phase,time,seed,phaseTicks);
        if (beam==null || beam.reach<=.001) return;
        var origin = start.subtract(event.getCamera().getPosition());
        submit(event,beam,origin,SKIN,false);
        submit(event,beam,origin,GLOW,true);
    }

    private static void submit(RenderLevelStageEvent event,BeamGeometry beam,Vec3 offset,RenderType type,boolean glow) {
        var matrix = event.getPoseStack().last().pose();
        var buffers = Minecraft.getInstance().renderBuffers().bufferSource();
        var out = buffers.getBuffer(type);
        beam.emit((s,x,y,color) -> out.addVertex(matrix,
                (float)(offset.x+s*beam.axis.x+x*beam.u.x+y*beam.v.x),
                (float)(offset.y+s*beam.axis.y+x*beam.u.y+y*beam.v.y),
                (float)(offset.z+s*beam.axis.z+x*beam.u.z+y*beam.v.z)).setColor(color),glow);
        buffers.endBatch(type);
    }
}
