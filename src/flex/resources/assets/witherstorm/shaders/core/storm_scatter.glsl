#version 430 core
layout(local_size_x=64) in;
layout(std430,binding=0) readonly buffer CullScratch {
    uint aliveBits[16384];
    uint wgCounts[8192];
    uint wgOffsets[8192];
};
layout(std430,binding=1) writeonly buffer CullIndices { uint indices[]; };
uniform int slotGroups[16];

void main() {
    uint wg=gl_WorkGroupID.x;
    uint slot=gl_WorkGroupID.y;
    if (wg>=uint(slotGroups[slot])) return;
    uint lid=gl_LocalInvocationIndex;
    uint m0=aliveBits[slot*1024u+wg*2u];
    uint m1=aliveBits[slot*1024u+wg*2u+1u];
    uint word=lid<32u ? m0 : m1;
    uint bit=1u<<(lid&31u);
    if ((word&bit)==0u) return;
    uint rank=uint(bitCount(word&(bit-1u)))+(lid>=32u ? uint(bitCount(m0)) : 0u);
    uint outPos=(slot*32768u+wgOffsets[slot*512u+wg]+rank)*6u;
    uint v0=(wg*64u+lid)*4u;
    indices[outPos]=v0;
    indices[outPos+1u]=v0+1u;
    indices[outPos+2u]=v0+2u;
    indices[outPos+3u]=v0+2u;
    indices[outPos+4u]=v0+3u;
    indices[outPos+5u]=v0;
}
