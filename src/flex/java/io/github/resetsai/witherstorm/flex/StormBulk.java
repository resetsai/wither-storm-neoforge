package io.github.resetsai.witherstorm.flex;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.logging.LogUtils;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.nio.ByteBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

/** Optional Sodium 0.8 API. One staging buffer per producer, exclusively on the render thread. */
final class StormBulk implements AutoCloseable {
    private static final VertexFormat FORMAT=DefaultVertexFormat.POSITION_COLOR;
    private static final int STRIDE=16;
    private final int bytes;
    private ByteBuffer buffer;
    private Api active;
    private Object writer;

    StormBulk(int capacity) {
        if (capacity<4 || capacity>65536 || capacity%4!=0)
            throw new IllegalArgumentException("Expected 1..16384 complete quads");
        this.bytes=capacity*STRIDE;
    }

    /** If false, use the normal consumer. No replay if a native push failed mid-batch. */
    boolean begin(VertexConsumer destination) {
        if (writer!=null) throw new IllegalStateException("Previous vertex batch is incomplete");
        if (FORMAT.getVertexSize()!=STRIDE || !StormPipeline.bulk()) return false;
        active=StormPipeline.writer();
        if (active==null) return false;
        try {
            writer=active.lookup.invokeExact(destination,FORMAT);
        } catch (VirtualMachineError fatal) {
            throw fatal;
        } catch (Throwable unavailable) {
            active.failed(unavailable);
            return false;
        }
        if (writer==null) return false;
        if (buffer==null) buffer=MemoryUtil.memAlloc(bytes);
        buffer.clear();
        return true;
    }

    void vertex(float x,float y,float z,int argb) {
        if (writer==null) throw new IllegalStateException("Inactive vertex batch");
        buffer.putFloat(x).putFloat(y).putFloat(z).put((byte)(argb>>>16)).put((byte)(argb>>>8))
            .put((byte)argb).put((byte)(argb>>>24));
        if (!buffer.hasRemaining()) flush();
    }
    void end() {
        if (writer==null) return;
        try {
            if (buffer.position()!=0) flush();
        } finally {
            writer=null;
            active=null;
        }
    }

    private void flush() {
        int count=buffer.position()/STRIDE;
        if ((count&3)!=0) throw new IllegalStateException("Incomplete quad");
        try (var stack=MemoryStack.stackPush()) {
            active.push.invokeExact(writer,stack,MemoryUtil.memAddress(buffer,0),count,FORMAT);
            if (!active.used) {
                active.used=true;
                LogUtils.getLogger().info("STORM_BULK active=VertexBufferWriter format=position_color first={}",count);
            }
            buffer.clear();
        } catch (VirtualMachineError fatal) {
            throw fatal;
        } catch (Throwable unavailable) {
            active.failed(unavailable);
            writer=null;
            throw new FailedBatch(unavailable);
        }
    }

    @Override public void close() {
        writer=null;
        active=null;
        if (buffer!=null) {
            MemoryUtil.memFree(buffer);
            buffer=null;
        }
    }

    /** Caller must discard the unfinished BufferBuilder and retry on the next frame. */
    static final class FailedBatch extends RuntimeException {
        private FailedBatch(Throwable cause) { super(cause); }
    }

    static final class Api {
        private MethodHandle lookup,push;
        private boolean used;

        Api() {
            try {
                var api=Class.forName("net.caffeinemc.mods.sodium.api.vertex.buffer.VertexBufferWriter");
                var access=MethodHandles.publicLookup();
                var find=MethodType.methodType(Object.class,VertexConsumer.class,VertexFormat.class);
                lookup=access.findStatic(api,"tryOf",find.changeReturnType(api)).asType(find);
                var submit=MethodType.methodType(void.class,MemoryStack.class,long.class,int.class,VertexFormat.class);
                push=access.findVirtual(api,"sodium$push",submit).asType(submit.insertParameterTypes(0,Object.class));
            } catch (VirtualMachineError fatal) {
                throw fatal;
            } catch (Throwable unavailable) { failed(unavailable); }
        }
        boolean ready() { return lookup!=null && push!=null; }
        private void failed(Throwable failure) {
            lookup=push=null;
            LogUtils.getLogger().warn("STORM_BULK unavailable until next reload",failure);
        }
    }
}
