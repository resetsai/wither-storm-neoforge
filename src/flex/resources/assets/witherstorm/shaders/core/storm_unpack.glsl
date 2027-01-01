#version 430 core
layout(local_size_x=64) in;
layout(std430,binding=0) readonly buffer SourceFaces { uint source[]; };
layout(std430,binding=1) writeonly buffer DrawVertices { uint vertices[]; };
layout(std430,binding=2) readonly buffer DecodeTables {
    mat4 frames[48];
    uint colors[768];
};
layout(std430,binding=3) writeonly buffer CullScratch {
    uint aliveBits[16384];
    uint wgCounts[8192];
    uint wgOffsets[8192];
};
uniform int slotBase, owner, mode, hot, cull, subpixelCull, rigidOwner;
uniform int slotOffset[16], slotCount[16];
uniform mat4 model, clipMat;
uniform vec3 depthParams, eyeLocal;
uniform vec2 viewport;
shared uint wgMask[2];

vec3 skin(int frame, float w, vec3 point) {
    int f=clamp(frame,0,46);
    mat4 a=frames[f], b=frames[f+1];
    vec4 r=normalize(mix(a[0],dot(a[0],b[0])<0. ? -b[0] : b[0],w));
    vec3 mRest0=vec3(a[1].w,a[2].w,a[3].w);
    vec3 mRest1=vec3(b[1].w,b[2].w,b[3].w);
    vec3 mNext0=a[3].xyz;
    vec3 mNext1=b[3].xyz;
    float w2=w*w, w3=w2*w;
    float h00=2.*w3-3.*w2+1., h10=w3-2.*w2+w, h01=-2.*w3+3.*w2, h11=w3-w2;
    vec3 rest=h00*a[1].xyz+h10*mRest0+h01*b[1].xyz+h11*mRest1;
    vec3 next=h00*a[2].xyz+h10*mNext0+h01*b[2].xyz+h11*mNext1;
    if (r.w==1. && all(equal(r.xyz,vec3(0))) && all(equal(rest,next))) return point;
    vec3 p=point-rest;
    return p+2.*cross(r.xyz,cross(r.xyz,p)+r.w*p)+next;
}

void main() {
    uint slot=uint(slotBase)+gl_WorkGroupID.y;
    int fCount=slotCount[slot];
    if (int(gl_WorkGroupID.x)*64>=fCount) return;
    int face=int(gl_GlobalInvocationID.x);
    bool alive=face<fCount;
    int o=(face+slotOffset[slot])*7;
    vec3 p[4], q[4];
    int ks[4];
    uint aos[4], weights[4];
    int axis=0, signBit=0;
    uint state=0u;
    bool pane=false, discardShadow=false;
    bool fastRigid=cull!=0 && rigidOwner!=0;
    if (alive) {
        uint xy=source[o], z=source[o+1];
        ivec3 cell=ivec3(xy&8191u,(xy>>13)&8191u,z&8191u)-ivec3(4096);
        int W=int((z>>13)&63u)+1,H=int((z>>19)&63u)+1;
        axis=int((z>>25)&3u);
        signBit=int((z>>27)&1u);
        int u=(axis+2-signBit)%3,v=3-u-axis;
        cell[axis]+=signBit;
        vec3 origin=vec3(cell);
        state=xy>>26;
        pane=state==14u||state==15u;
        discardShadow=mode==2 && pane;
        // Exact 1/128-block tangent pad on greedy-merged faces seals FP32 T-junction cracks.
        float pad=(W>1 || H>1)?0.0078125:0.;
        for (int j=0;j<4;j++) {
            vec3 pt=origin;
            pt[u]+=j==1||j==2?float(W)+pad:-pad;
            pt[v]+=j>=2?float(H)+pad:-pad;
            p[j]=pt;
        }
        if (fastRigid) {
            float dir=signBit!=0?1.:-1.;
            if ((eyeLocal[axis]-origin[axis])*dir < -1e-4) alive=false;
            if (alive) {
                vec2 sMin=vec2(1e30), sMax=vec2(-1e30);
                bool clipNear=false;
                for (int j=0;j<4;j++) {
                    vec4 c=clipMat*vec4(p[j],1.);
                    if (c.w<=0.) { clipNear=true; break; }
                    vec2 s=(c.xy/c.w*.5+.5)*viewport;
                    sMin=min(sMin,s);
                    sMax=max(sMax,s);
                }
                if (!clipNear) {
                    if (sMax.x<-2. || sMin.x>=viewport.x+2. || sMax.y<-2. || sMin.y>=viewport.y+2.) {
                        alive=false;
                    } else if (subpixelCull!=0) {
                        // Conservative margin for 1/256 HW subpixel snapping and FP32 rounding.
                        const float eps=1./64.;
                        if (floor(sMax.x-.5+eps)<ceil(sMin.x-.5-eps)
                                || floor(sMax.y-.5+eps)<ceil(sMin.y-.5-eps)) {
                            alive=false;
                        }
                    }
                }
            }
        } else {
            uint slots=source[o+2];
            for (int j=0;j<4;j++) {
                aos[j]=(slots>>(2*j))&3u;
                if (owner<2) {
                    ks[j]=0;
                    weights[j]=0u;
                } else {
                    ks[j]=int((slots>>(8+j*6))&63u);
                    weights[j]=source[o+3+j];
                }
            }
            if (cull!=0) {
                for (int j=0;j<4;j++) q[j]=skin(ks[j],uintBitsToFloat(weights[j]),p[j]);
                vec3 n0=cross(q[1]-q[0],q[2]-q[0]);
                vec3 n1=cross(q[3]-q[2],q[0]-q[2]);
                vec3 d0=q[0]-eyeLocal, d2=q[2]-eyeLocal;
                float s0=dot(d0,n0), s1=dot(d2,n1);
                if (s0>0. && s1>0.
                        && s0*s0 > 1e-8*dot(d0,d0)*dot(n0,n0)
                        && s1*s1 > 1e-8*dot(d2,d2)*dot(n1,n1)) {
                    alive=false;
                }
                if (alive) {
                    vec2 sMin=vec2(1e30), sMax=vec2(-1e30);
                    bool clipNear=false;
                    for (int j=0;j<4;j++) {
                        vec4 c=clipMat*vec4(q[j],1.);
                        if (c.w<=0.) { clipNear=true; break; }
                        vec2 s=(c.xy/c.w*.5+.5)*viewport;
                        sMin=min(sMin,s);
                        sMax=max(sMax,s);
                    }
                    if (!clipNear) {
                        if (sMax.x<-2. || sMin.x>=viewport.x+2. || sMax.y<-2. || sMin.y>=viewport.y+2.) {
                            alive=false;
                        } else if (subpixelCull!=0) {
                            // Conservative margin for 1/256 HW subpixel snapping and FP32 rounding.
                            const float eps=1./64.;
                            if (floor(sMax.x-.5+eps)<ceil(sMin.x-.5-eps)
                                    || floor(sMax.y-.5+eps)<ceil(sMin.y-.5-eps)) {
                                alive=false;
                            }
                        }
                    }
                }
            }
        }
    }
    // Keep all threads in the workgroup aligned across barrier() when culling is active.
    if (cull!=0) {
        if (gl_LocalInvocationIndex==0u) {
            wgMask[0]=0u;
            wgMask[1]=0u;
        }
        barrier();
        if (alive) atomicOr(wgMask[gl_LocalInvocationIndex>>5u],1u<<(gl_LocalInvocationIndex&31u));
        barrier();
        if (gl_LocalInvocationIndex==0u) {
            uint wg=gl_WorkGroupID.x;
            aliveBits[slot*1024u+wg*2u]=wgMask[0];
            aliveBits[slot*1024u+wg*2u+1u]=wgMask[1];
            wgCounts[slot*512u+wg]=uint(bitCount(wgMask[0])+bitCount(wgMask[1]));
        }
        if (!alive) return;
    } else if (!alive) {
        return;
    }
    if (fastRigid) {
        uint slots=source[o+2];
        for (int j=0;j<4;j++) {
            aos[j]=(slots>>(2*j))&3u;
            if (owner<2) {
                ks[j]=0;
                weights[j]=0u;
            } else {
                ks[j]=int((slots>>(8+j*6))&63u);
                weights[j]=source[o+3+j];
                q[j]=p[j];
            }
        }
    }
    for (int j=0;j<4;j++) {
        vec3 pt=p[j];
        int k=ks[j];
        uint ao=aos[j];
        uint weight=weights[j];
        int i=((int(slot)*32768+face)*4+j)*(mode==0?7:4);
        if (mode==0) {
            vertices[i+3]=floatBitsToUint(float(k));
            vertices[i+4]=weight;
            vertices[i+5]=state|((255u-39u*ao)<<8)|(uint(owner)<<16)|0xff000000u;
            vertices[i+6]=(signBit!=0?127u:129u)<<(8*axis);
        } else {
            if (owner>=2 && rigidOwner==0) pt=cull!=0 ? q[j] : skin(k,uintBitsToFloat(weight),pt);
            if (mode==1) {
                pt=(model*vec4(pt,1.)).xyz;
                float w=-pt.z;
                if (w>depthParams.x && depthParams.x>0.) {
                    float t=log2(w/depthParams.x)*0.2;
                    float s=t<=1. ? 0.95*t : 0.95+0.05*(1.-1./(1.+(t-1.)));
                    float r=(depthParams.z-depthParams.y/depthParams.x)*(1.-s);
                    pt*=depthParams.y/(w*(depthParams.z-r));
                }
            } else if (discardShadow) pt=vec3(0);
            uint color=colors[state*24u+uint(axis*2+signBit)*4u+ao];
            if (hot<0 && pane) {
                color=0xff000000u|((color&0xfc00fcu)>>2)|((color&0x00f800u)>>3);
            } else if (hot>0 && (pane || state==16u)) {
                uvec3 c=uvec3(color&255u,(color>>8)&255u,(color>>16)&255u);
                c=min(uvec3(255u),c+uint(hot)*uvec3(48,12,46)/100u);
                color=c.x|(c.y<<8)|(c.z<<16)|0xff000000u;
            }
            vertices[i+3]=color;
        }
        vertices[i]=floatBitsToUint(pt.x);
        vertices[i+1]=floatBitsToUint(pt.y);
        vertices[i+2]=floatBitsToUint(pt.z);
    }
}
