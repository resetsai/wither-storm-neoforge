#version 430 core
layout(local_size_x=64) in;
layout(std430,binding=0) readonly buffer SourceFaces { uint source[]; };
layout(std430,binding=1) writeonly buffer DrawVertices { uint vertices[]; };
layout(std430,binding=2) readonly buffer DecodeTables {
    mat4 frames[48];
    uint colors[768];
};
uniform int offsetFace, faceCount, owner, mode, hot;
uniform mat4 model;
uniform vec3 depthParams;

vec3 skin(int frame, float w, vec3 point) {
    mat4 a=frames[frame], b=frames[frame+1];
    vec4 r=normalize(mix(a[0],dot(a[0],b[0])<0. ? -b[0] : b[0],w));
    vec3 rest=mix(a[1].xyz,b[1].xyz,w);
    vec3 next=mix(a[2].xyz,b[2].xyz,w);
    if (r.w==1. && all(equal(r.xyz,vec3(0))) && all(equal(rest,next))) return point;
    vec3 p=point-rest;
    return p+2.*cross(r.xyz,cross(r.xyz,p)+r.w*p)+next;
}

void main() {
    int face=int(gl_GlobalInvocationID.x);
    if (face>=faceCount) return;
    int o=(face+offsetFace)*7;
    uint xy=source[o], z=source[o+1], slots=source[o+2];
    ivec3 cell=ivec3(xy&8191u,(xy>>13)&8191u,z&8191u)-ivec3(4096);
    int W=int((z>>13)&63u)+1,H=int((z>>19)&63u)+1,axis=int((z>>25)&3u);
    int signBit=int((z>>27)&1u),u=(axis+2-signBit)%3,v=3-u-axis;
    cell[axis]+=signBit;
    vec3 origin=vec3(cell);
    uint state=xy>>26;
    bool pane=state==14u||state==15u;
    bool discardShadow=mode==2 && pane;
    for (int j=0;j<4;j++) {
        vec3 p=origin;
        p[u]+=float(j==1||j==2?W:0);
        p[v]+=float(j>=2?H:0);
        int k=int((slots>>(8+j*6))&63u);
        uint ao=(slots>>(2*j))&3u;
        uint weight=source[o+3+j];
        int i=(face*4+j)*(mode==0?7:4);
        if (mode==0) {
            vertices[i+3]=floatBitsToUint(float(k));
            vertices[i+4]=weight;
            vertices[i+5]=state|((255u-39u*ao)<<8)|(uint(owner)<<16)|0xff000000u;
            vertices[i+6]=(signBit!=0?127u:129u)<<(8*axis);
        } else {
            if (owner>=2) p=skin(k,uintBitsToFloat(weight),p);
            if (mode==1) {
                p=(model*vec4(p,1.)).xyz;
                if (-p.z>depthParams.x && depthParams.x>0.)
                    p*=depthParams.y/(-depthParams.z*p.z-(depthParams.x*depthParams.z-depthParams.y));
            } else if (discardShadow) p=vec3(0);
            uint color=colors[state*24u+uint(axis*2+signBit)*4u+ao];
            if (hot<0 && pane) {
                color=0xff000000u|((color&0xfc00fcu)>>2)|((color&0x00f800u)>>3);
            } else if (hot>0 && (pane || state==16u)) {
                uvec3 c=uvec3(color&255u,(color>>8)&255u,(color>>16)&255u);
                c=min(uvec3(255u),c+uint(hot)*uvec3(17,48,28)/100u);
                color=c.x|(c.y<<8)|(c.z<<16)|0xff000000u;
            }
            vertices[i+3]=color;
        }
        vertices[i]=floatBitsToUint(p.x);
        vertices[i+1]=floatBitsToUint(p.y);
        vertices[i+2]=floatBitsToUint(p.z);
    }
}
