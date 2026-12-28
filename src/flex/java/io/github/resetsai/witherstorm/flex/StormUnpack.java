package io.github.resetsai.witherstorm.flex;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL;
import static org.lwjgl.opengl.GL43C.*;

/** GL 4.3 is optional. No retention of game-owned shader handles or Iris internals. */
final class StormUnpack implements AutoCloseable {
    private final int program;
    private final int owner,mode,pose,model,split,first,count,hot,colors;

    static boolean supported() {
        var c=GL.getCapabilities();
        return c.OpenGL43 && c.glDispatchCompute!=0 && c.glMemoryBarrier!=0
                && glGetInteger(GL_MAX_COMPUTE_UNIFORM_COMPONENTS)>=1600
                && glGetInteger(GL_MAX_COMPUTE_SHADER_STORAGE_BLOCKS)>=2
                && glGetIntegeri(GL_MAX_COMPUTE_WORK_GROUP_COUNT,0)>=512
                && glGetIntegeri(GL_MAX_COMPUTE_WORK_GROUP_SIZE,0)>=64
                && glGetInteger64(GL_MAX_SHADER_STORAGE_BLOCK_SIZE)>=StormExactData.LIMIT*112L;
    }

    private int location(String name) {
        int loc=glGetUniformLocation(program,name);
        if (loc<0) throw new IllegalStateException("Missing exact decoder input "+name);
        return loc;
    }

    StormUnpack() throws IOException {
        var path=ResourceLocation.fromNamespaceAndPath("witherstorm","shaders/core/storm_unpack.glsl");
        String source;
        try (var in=Minecraft.getInstance().getResourceManager().open(path)) {
            source=new String(in.readAllBytes(),StandardCharsets.UTF_8);
        }
        int cs=glCreateShader(GL_COMPUTE_SHADER);
        program=glCreateProgram();
        try {
            glShaderSource(cs,source);
            glCompileShader(cs);
            if (glGetShaderi(cs,GL_COMPILE_STATUS)!=GL_TRUE) throw new IllegalStateException(glGetShaderInfoLog(cs));
            glAttachShader(program,cs);
            glLinkProgram(program);
            if (glGetProgrami(program,GL_LINK_STATUS)!=GL_TRUE) throw new IllegalStateException(glGetProgramInfoLog(program));
            this.owner=location("owner");
            mode=location("mode");
            pose=location("frames");
            model=location("model");
            split=location("depthParams");
            first=location("offsetFace");
            count=location("faceCount");
            hot=location("hot");
            colors=location("colors");
        } catch (RuntimeException cause) {
            glDeleteProgram(program);
            throw cause;
        } finally { glDeleteShader(cs); }
    }

    private record Binding(int slot,int id,long base,long size) {
        static Binding save(int i) {
            return new Binding(i,glGetIntegeri(GL_SHADER_STORAGE_BUFFER_BINDING,i),
                    glGetInteger64i(GL_SHADER_STORAGE_BUFFER_START,i),glGetInteger64i(GL_SHADER_STORAGE_BUFFER_SIZE,i));
        }
        void restore() {
            if (id==0 || size<=0) glBindBufferBase(GL_SHADER_STORAGE_BUFFER,slot,id);
            else glBindBufferRange(GL_SHADER_STORAGE_BUFFER,slot,id,base,size);
        }
    }

    private int generic;
    private Binding source,target;
    void begin(int output, int pass, Matrix4f view,Matrix4f proj,int[] pigments) {
        generic=glGetInteger(GL_SHADER_STORAGE_BUFFER_BINDING);
        source=Binding.save(0);
        target=Binding.save(1);
        glUseProgram(program);
        glUniform1i(mode,pass);
        glUniform1uiv(colors,pigments);
        glUniformMatrix4fv(model,false,view.get(new float[16]));
        float a=1+proj.m22(),b=proj.m32();
        float depth=a<0 && b<0 && proj.m23()==-1 && proj.m33()==0?.65f*b/a:0f;
        glUniform3f(split,depth,b,a);
        glBindBufferBase(GL_SHADER_STORAGE_BUFFER,1,output);
    }

    void select(int group,float[] controls,int heat) {
        glUseProgram(program);
        glUniform1i(owner,group);
        glUniform1i(hot,heat);
        glUniformMatrix4fv(pose,false,controls);
    }

    void decode(int buffer,int off,int n) {
        glUseProgram(program);
        glBindBufferBase(GL_SHADER_STORAGE_BUFFER,0,buffer);
        glUniform1i(first,off);
        glUniform1i(count,n);
        // Wait for previous uses of the scratch VBO before writing it again.
        glMemoryBarrier(GL_SHADER_STORAGE_BARRIER_BIT);
        glDispatchCompute((n+63)/64,1,1);
        glMemoryBarrier(GL_VERTEX_ATTRIB_ARRAY_BARRIER_BIT);
        glUseProgram(0);
    }

    void end() {
        if (source==null) return;
        source.restore();
        target.restore();
        glBindBuffer(GL_SHADER_STORAGE_BUFFER,generic);
        source=target=null;
    }

    @Override public void close() { glDeleteProgram(program); }
}
