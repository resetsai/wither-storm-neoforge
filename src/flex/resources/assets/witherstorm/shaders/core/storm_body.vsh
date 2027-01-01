#version 150

in vec3 Position;
in vec2 UV0;
in vec4 Color;
in vec3 Normal;
uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform mat4 Frames[48];
uniform mat4 Pigment[7];
uniform vec4 Radiance;

out vec3 localPos;
out vec3 toEye;
out vec3 viewNormal;
out vec3 skinNormal;
out vec2 surface;
out float ambient;
flat out int state;
flat out vec4 paint;
flat out float hot;

vec3 rotateBy(vec4 q,vec3 p) {
    return p + 2.0 * cross(q.xyz,cross(q.xyz,p)+q.w*p);
}

void main() {
    int family=int(Color.b*255.0+.5);
    vec3 p=Position;
    skinNormal=Normal;
    if (family>=2) {
        int index=int(UV0.x+.5);
        mat4 a=Frames[index], b=Frames[index+1];
        float w=UV0.y;
        vec4 q=normalize(mix(a[0],dot(a[0],b[0])<0.0 ? -b[0]:b[0],w));
        vec3 mRest0=vec3(a[1].w,a[2].w,a[3].w);
        vec3 mRest1=vec3(b[1].w,b[2].w,b[3].w);
        vec3 mNext0=a[3].xyz;
        vec3 mNext1=b[3].xyz;
        float w2=w*w, w3=w2*w;
        float h00=2.0*w3-3.0*w2+1.0, h10=w3-2.0*w2+w, h01=-2.0*w3+3.0*w2, h11=w3-w2;
        vec3 rest=h00*a[1].xyz+h10*mRest0+h01*b[1].xyz+h11*mRest1;
        vec3 next=h00*a[2].xyz+h10*mNext0+h01*b[2].xyz+h11*mNext1;
        // Keep exactly matching positions where a deformed batch meets a stationary root.
        if (q.w!=1.0 || any(notEqual(q.xyz,vec3(0.0))) || any(notEqual(rest,next)))
            p=rotateBy(q,Position-rest)+next;
        skinNormal=rotateBy(q,Normal);
    }
    vec4 pos=ModelViewMat*vec4(p,1.0);
    gl_Position=ProjMat*pos;
    // Keep vanilla depth at nearby terrain. Beyond 50% of its far plane compress only this mesh's
    // remaining depth interval with a smooth monotonic log curve, preserving far D24 precision.
    float a=1.0+ProjMat[2][2],b=ProjMat[3][2];
    float split=.50*b/a;
    if (split>0.0 && gl_Position.w>split) {
        float t=log2(gl_Position.w/split)*0.2;
        float s=t<=1.0 ? 0.95*t : 0.95+0.05*(1.0-1.0/(1.0+(t-1.0)));
        float r=(a-b/split)*(1.0-s);
        gl_Position.z=gl_Position.w*(1.0-r);
    }
    localPos=Position;
    toEye=-pos.xyz;
    surface=abs(Normal.x)>.5 ? Position.zy : (abs(Normal.y)>.5 ? Position.xz : Position.xy);
    viewNormal=normalize(mat3(ModelViewMat)*skinNormal);
    ambient=Color.g;
    state=int(Color.r*255.0+.5);
    paint=Pigment[state/4][state%4];
    hot=family>=10 && family<16 ? Radiance[(family-10)/2]:0.0;
}
