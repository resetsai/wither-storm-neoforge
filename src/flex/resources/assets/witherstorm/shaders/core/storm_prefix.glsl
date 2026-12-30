#version 430 core
layout(local_size_x=512) in;
layout(std430,binding=0) buffer CullScratch {
    uint aliveBits[16384];
    uint wgCounts[8192];
    uint wgOffsets[8192];
};
layout(std430,binding=1) writeonly buffer DrawCommands { uint cmds[]; };
uniform int slotGroups[16];
shared uint scan[512];

void main() {
    uint slot=gl_WorkGroupID.x;
    uint tid=gl_LocalInvocationIndex;
    uint c=tid<uint(slotGroups[slot]) ? wgCounts[slot*512u+tid] : 0u;
    scan[tid]=c;
    barrier();
    for (uint step=1u; step<512u; step<<=1u) {
        uint add=tid>=step ? scan[tid-step] : 0u;
        barrier();
        scan[tid]+=add;
        barrier();
    }
    uint inclusive=scan[tid];
    if (tid<uint(slotGroups[slot])) {
        wgOffsets[slot*512u+tid]=inclusive-c;
    }
    if (tid==511u) {
        uint cmd=slot*5u;
        cmds[cmd]=inclusive*6u;
        cmds[cmd+1u]=1u;
        cmds[cmd+2u]=slot*32768u*6u;
        cmds[cmd+3u]=slot*32768u*4u;
        cmds[cmd+4u]=0u;
    }
}
