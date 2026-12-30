package io.github.resetsai.witherstorm.flex;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix4f;
import org.joml.Vector3dc;
import org.lwjgl.opengl.GL;
import org.lwjgl.system.MemoryStack;
import static org.lwjgl.opengl.GL43C.*;

/** GL 4.3 is optional. No retention of game-owned shader handles or Iris internals. */
final class StormUnpack implements AutoCloseable {
    static final int SLOTS=8;
    static final int CMD_BYTES=5*4;
    private static final int CMD_INTS=5;
    private static final long COLORS_OFFSET=48L*64L, TABLE_BYTES=COLORS_OFFSET+768L*4L;
    private static final long INDIRECT_BYTES=(long)SLOTS*CMD_BYTES;
    private static final long SCRATCH_BYTES=(8192L+4096L+4096L)*4L;
    private static final long CULL_INDICES_BYTES=(long)SLOTS*StormExactData.LIMIT*6L*4L;
    private final int program, prefixProgram, scatterProgram, tables, indirect, cullScratch, cullIndices;
    private final int owner,mode,model,clipMat,viewport,subpixelCull,split,first,count,hot,eyeLocal,cull,cmdSlot,slotGroupsLoc,scatterGroupsLoc;
    private final int[] slotGroups=new int[SLOTS];
    private final float[] matBuf=new float[16];

    static boolean supported() {
        var c=GL.getCapabilities();
        return c.OpenGL43 && c.glDispatchCompute!=0 && c.glMemoryBarrier!=0 && c.glDrawElementsIndirect!=0
                && glGetInteger(GL_MAX_COMPUTE_UNIFORM_COMPONENTS)>=64
                && glGetInteger(GL_MAX_COMPUTE_SHADER_STORAGE_BLOCKS)>=4
                && glGetIntegeri(GL_MAX_COMPUTE_WORK_GROUP_COUNT,0)>=512
                && glGetIntegeri(GL_MAX_COMPUTE_WORK_GROUP_COUNT,1)>=SLOTS
                && glGetIntegeri(GL_MAX_COMPUTE_WORK_GROUP_SIZE,0)>=512
                && glGetInteger(GL_MAX_COMPUTE_WORK_GROUP_INVOCATIONS)>=512
                && glGetInteger64(GL_MAX_SHADER_STORAGE_BLOCK_SIZE)>=Math.max(StormExactData.LIMIT*112L,CULL_INDICES_BYTES);
    }

    int cullElements() { return cullIndices; }

    private static int location(int prog,String name) {
        int loc=glGetUniformLocation(prog,name);
        if (loc<0) throw new IllegalStateException("Missing exact decoder input "+name);
        return loc;
    }

    private static int buildCompute(String resource) throws IOException {
        var path=ResourceLocation.fromNamespaceAndPath("witherstorm",resource);
        String source;
        try (var in=Minecraft.getInstance().getResourceManager().open(path)) {
            source=new String(in.readAllBytes(),StandardCharsets.UTF_8);
        }
        int cs=glCreateShader(GL_COMPUTE_SHADER);
        int prog=glCreateProgram();
        try {
            glShaderSource(cs,source);
            glCompileShader(cs);
            if (glGetShaderi(cs,GL_COMPILE_STATUS)!=GL_TRUE) throw new IllegalStateException(glGetShaderInfoLog(cs));
            glAttachShader(prog,cs);
            glLinkProgram(prog);
            if (glGetProgrami(prog,GL_LINK_STATUS)!=GL_TRUE) throw new IllegalStateException(glGetProgramInfoLog(prog));
            return prog;
        } catch (RuntimeException cause) {
            glDeleteProgram(prog);
            throw cause;
        } finally { glDeleteShader(cs); }
    }

    StormUnpack() throws IOException {
        int mainProg=0, prefProg=0, scatProg=0;
        int tableBuf=0, cmdBuf=0, scratchBuf=0, idxBuf=0;
        try {
            mainProg=buildCompute("shaders/core/storm_unpack.glsl");
            prefProg=buildCompute("shaders/core/storm_prefix.glsl");
            scatProg=buildCompute("shaders/core/storm_scatter.glsl");
            this.owner=location(mainProg,"owner");
            mode=location(mainProg,"mode");
            model=location(mainProg,"model");
            clipMat=location(mainProg,"clipMat");
            viewport=location(mainProg,"viewport");
            subpixelCull=location(mainProg,"subpixelCull");
            split=location(mainProg,"depthParams");
            first=location(mainProg,"offsetFace");
            count=location(mainProg,"faceCount");
            hot=location(mainProg,"hot");
            eyeLocal=location(mainProg,"eyeLocal");
            cull=location(mainProg,"cull");
            cmdSlot=location(mainProg,"cmdSlot");
            slotGroupsLoc=location(prefProg,"slotGroups");
            scatterGroupsLoc=location(scatProg,"slotGroups");
            // Keep large constant tables out of the default uniform block: NVIDIA caps
            // compute local parameters at 512 slots even when GL_MAX_COMPUTE_UNIFORM_COMPONENTS is large.
            int prior=glGetInteger(GL_SHADER_STORAGE_BUFFER_BINDING);
            tableBuf=glGenBuffers();
            cmdBuf=glGenBuffers();
            scratchBuf=glGenBuffers();
            idxBuf=glGenBuffers();
            try {
                glBindBuffer(GL_SHADER_STORAGE_BUFFER,tableBuf);
                glBufferData(GL_SHADER_STORAGE_BUFFER,TABLE_BYTES,GL_DYNAMIC_DRAW);
                glBindBuffer(GL_SHADER_STORAGE_BUFFER,cmdBuf);
                glBufferData(GL_SHADER_STORAGE_BUFFER,INDIRECT_BYTES,GL_DYNAMIC_COPY);
                glBindBuffer(GL_SHADER_STORAGE_BUFFER,scratchBuf);
                glBufferData(GL_SHADER_STORAGE_BUFFER,SCRATCH_BYTES,GL_DYNAMIC_COPY);
                glBindBuffer(GL_SHADER_STORAGE_BUFFER,idxBuf);
                glBufferData(GL_SHADER_STORAGE_BUFFER,CULL_INDICES_BYTES,GL_DYNAMIC_COPY);
            } finally {
                glBindBuffer(GL_SHADER_STORAGE_BUFFER,prior);
            }
            program=mainProg;
            prefixProgram=prefProg;
            scatterProgram=scatProg;
            tables=tableBuf;
            indirect=cmdBuf;
            cullScratch=scratchBuf;
            cullIndices=idxBuf;
        } catch (IOException | RuntimeException cause) {
            if (tableBuf!=0) glDeleteBuffers(tableBuf);
            if (cmdBuf!=0) glDeleteBuffers(cmdBuf);
            if (scratchBuf!=0) glDeleteBuffers(scratchBuf);
            if (idxBuf!=0) glDeleteBuffers(idxBuf);
            if (scatProg!=0) glDeleteProgram(scatProg);
            if (prefProg!=0) glDeleteProgram(prefProg);
            if (mainProg!=0) glDeleteProgram(mainProg);
            throw cause;
        }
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

    private int generic, priorIndirect, activePass;
    private boolean activeCull;
    private int[] uploadedColors;
    private Binding source,target,table,command;
    void begin(int pass, boolean culling, boolean subpixel, int vpW, int vpH,
               Vector3dc viewer, Matrix4f clip, Matrix4f view, Matrix4f proj, int[] pigments) {
        activePass=pass;
        activeCull=culling;
        generic=glGetInteger(GL_SHADER_STORAGE_BUFFER_BINDING);
        priorIndirect=glGetInteger(GL_DRAW_INDIRECT_BUFFER_BINDING);
        source=Binding.save(0);
        target=Binding.save(1);
        table=Binding.save(2);
        command=Binding.save(3);
        glUseProgram(program);
        glUniform1i(mode,pass);
        glUniform1i(cull,culling?1:0);
        glUniform1i(subpixelCull,subpixel?1:0);
        glUniform2f(viewport,(float)vpW,(float)vpH);
        glUniform3f(eyeLocal,(float)viewer.x(),(float)viewer.y(),(float)viewer.z());
        glUniformMatrix4fv(clipMat,false,clip.get(matBuf));
        glBindBufferBase(GL_SHADER_STORAGE_BUFFER,2,tables);
        // Only pass!=0 reads colors[]; upload once per palette instance.
        if (pass!=0 && uploadedColors!=pigments) {
            if (pigments.length>768) throw new IllegalArgumentException("Palette exceeds decode table");
            glBufferSubData(GL_SHADER_STORAGE_BUFFER,COLORS_OFFSET,pigments);
            uploadedColors=pigments;
        }
        glBindBufferBase(GL_SHADER_STORAGE_BUFFER,3,cullScratch);
        if (culling) glBindBuffer(GL_DRAW_INDIRECT_BUFFER,indirect);
        glUniformMatrix4fv(model,false,view.get(matBuf));
        float a=1+proj.m22(),b=proj.m32();
        float depth=a<0 && b<0 && proj.m23()==-1 && proj.m33()==0?.65f*b/a:0f;
        glUniform3f(split,depth,b,a);
    }

    void select(int group,float[] controls,int heat) {
        glUseProgram(program);
        glUniform1i(owner,group);
        glUniform1i(hot,heat);
        // mode!=0 and activeCull (even pass==0) read frames[] from binding 2 for owner>=2.
        if (group>=2 && (activePass!=0 || activeCull)) {
            if (controls.length>48*16) throw new IllegalArgumentException("Frames exceed decode table");
            glBindBuffer(GL_SHADER_STORAGE_BUFFER,tables);
            glBufferSubData(GL_SHADER_STORAGE_BUFFER,0L,controls);
        }
    }

    void beginBatch() {
        // Wait for previous uses of scratch VBOs / CullScratch before writing them again.
        glMemoryBarrier(GL_SHADER_STORAGE_BARRIER_BIT);
        if (activeCull) {
            glBindBufferBase(GL_SHADER_STORAGE_BUFFER,2,tables);
            glBindBufferBase(GL_SHADER_STORAGE_BUFFER,3,cullScratch);
        }
    }

    void dispatch(int slot,int outputBuffer,int sourceBuffer,int off,int n) {
        int groups=(n+63)/64;
        slotGroups[slot]=groups;
        glUseProgram(program);
        glBindBufferBase(GL_SHADER_STORAGE_BUFFER,0,sourceBuffer);
        glBindBufferBase(GL_SHADER_STORAGE_BUFFER,1,outputBuffer);
        glUniform1i(cmdSlot,slot);
        glUniform1i(first,off);
        glUniform1i(count,n);
        glDispatchCompute(groups,1,1);
    }

    void finishBatch(int slots) {
        if (activeCull) {
            int maxGroups=0;
            for (int i=0;i<slots;i++) if (slotGroups[i]>maxGroups) maxGroups=slotGroups[i];
            glMemoryBarrier(GL_SHADER_STORAGE_BARRIER_BIT);
            glUseProgram(prefixProgram);
            glBindBufferBase(GL_SHADER_STORAGE_BUFFER,0,cullScratch);
            glBindBufferBase(GL_SHADER_STORAGE_BUFFER,1,indirect);
            glUniform1iv(slotGroupsLoc,slotGroups);
            glDispatchCompute(slots,1,1);
            glMemoryBarrier(GL_SHADER_STORAGE_BARRIER_BIT);
            glUseProgram(scatterProgram);
            glBindBufferBase(GL_SHADER_STORAGE_BUFFER,0,cullScratch);
            glBindBufferBase(GL_SHADER_STORAGE_BUFFER,1,cullIndices);
            glUniform1iv(scatterGroupsLoc,slotGroups);
            if (maxGroups>0) glDispatchCompute(maxGroups,slots,1);
            glMemoryBarrier(GL_VERTEX_ATTRIB_ARRAY_BARRIER_BIT|GL_ELEMENT_ARRAY_BARRIER_BIT|GL_COMMAND_BARRIER_BIT);
        } else {
            glMemoryBarrier(GL_VERTEX_ATTRIB_ARRAY_BARRIER_BIT);
        }
        glUseProgram(0);
    }

    /** Diagnostic-only readback used when witherstorm.exactTrace is enabled. */
    int readCulledFaces(int slots) {
        if (!activeCull || slots<=0) return 0;
        glMemoryBarrier(GL_BUFFER_UPDATE_BARRIER_BIT);
        glBindBuffer(GL_SHADER_STORAGE_BUFFER,indirect);
        int total=0;
        try (var stack=MemoryStack.stackPush()) {
            var buf=stack.mallocInt(slots*CMD_INTS);
            glGetBufferSubData(GL_SHADER_STORAGE_BUFFER,0L,buf);
            for (int i=0;i<slots;i++) total+=buf.get(i*CMD_INTS)/6;
        }
        return total;
    }

    void end() {
        if (source==null) return;
        source.restore();
        target.restore();
        table.restore();
        command.restore();
        glBindBuffer(GL_SHADER_STORAGE_BUFFER,generic);
        glBindBuffer(GL_DRAW_INDIRECT_BUFFER,priorIndirect);
        source=target=table=command=null;
    }

    @Override public void close() {
        uploadedColors=null;
        glDeleteBuffers(cullIndices);
        glDeleteBuffers(cullScratch);
        glDeleteBuffers(indirect);
        glDeleteBuffers(tables);
        glDeleteProgram(scatterProgram);
        glDeleteProgram(prefixProgram);
        glDeleteProgram(program);
    }
}
