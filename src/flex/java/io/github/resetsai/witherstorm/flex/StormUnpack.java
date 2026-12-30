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
    private static final long COLORS_OFFSET=48L*64L, TABLE_BYTES=COLORS_OFFSET+768L*4L;
    private final int program, tables;
    private final int owner,mode,model,split,first,count,hot;

    static boolean supported() {
        var c=GL.getCapabilities();
        return c.OpenGL43 && c.glDispatchCompute!=0 && c.glMemoryBarrier!=0
                && glGetInteger(GL_MAX_COMPUTE_UNIFORM_COMPONENTS)>=64
                && glGetInteger(GL_MAX_COMPUTE_SHADER_STORAGE_BLOCKS)>=3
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
        int buffer=0;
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
            model=location("model");
            split=location("depthParams");
            first=location("offsetFace");
            count=location("faceCount");
            hot=location("hot");
            // Keep large constant tables out of the default uniform block: NVIDIA caps
            // compute local parameters at 512 slots even when GL_MAX_COMPUTE_UNIFORM_COMPONENTS is large.
            int prior=glGetInteger(GL_SHADER_STORAGE_BUFFER_BINDING);
            buffer=glGenBuffers();
            try {
                glBindBuffer(GL_SHADER_STORAGE_BUFFER,buffer);
                glBufferData(GL_SHADER_STORAGE_BUFFER,TABLE_BYTES,GL_DYNAMIC_DRAW);
            } finally {
                glBindBuffer(GL_SHADER_STORAGE_BUFFER,prior);
            }
            tables=buffer;
        } catch (RuntimeException cause) {
            if (buffer!=0) glDeleteBuffers(buffer);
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

    private int generic, activePass;
    private int[] uploadedColors;
    private Binding source,target,table;
    void begin(int output, int pass, Matrix4f view,Matrix4f proj,int[] pigments) {
        activePass=pass;
        generic=glGetInteger(GL_SHADER_STORAGE_BUFFER_BINDING);
        source=Binding.save(0);
        target=Binding.save(1);
        table=Binding.save(2);
        glUseProgram(program);
        glUniform1i(mode,pass);
        glBindBufferBase(GL_SHADER_STORAGE_BUFFER,2,tables);
        // Only pass!=0 reads colors[]; upload once per palette instance.
        if (pass!=0 && uploadedColors!=pigments) {
            if (pigments.length>768) throw new IllegalArgumentException("Palette exceeds decode table");
            glBufferSubData(GL_SHADER_STORAGE_BUFFER,COLORS_OFFSET,pigments);
            uploadedColors=pigments;
        }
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
        // Only mode!=0 and owner>=2 call skin() and read frames[] from binding 2.
        if (activePass!=0 && group>=2) {
            if (controls.length>48*16) throw new IllegalArgumentException("Frames exceed decode table");
            glBindBuffer(GL_SHADER_STORAGE_BUFFER,tables);
            glBufferSubData(GL_SHADER_STORAGE_BUFFER,0L,controls);
        }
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
        table.restore();
        glBindBuffer(GL_SHADER_STORAGE_BUFFER,generic);
        source=target=table=null;
    }

    @Override public void close() {
        uploadedColors=null;
        glDeleteBuffers(tables);
        glDeleteProgram(program);
    }
}
