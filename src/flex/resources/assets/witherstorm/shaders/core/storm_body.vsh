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
uniform vec4 Weather;
uniform vec4 ShellRotation;
out vec4 daylight;
out vec2 bounce;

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
        vec3 rest=mix(a[1].xyz,b[1].xyz,w);
        vec3 next=mix(a[2].xyz,b[2].xyz,w);
        // Keep exactly matching positions where a deformed batch meets a stationary root.
        if (q.w!=1.0 || any(notEqual(q.xyz,vec3(0.0))) || any(notEqual(rest,next)))
            p=rotateBy(q,Position-rest)+next;
        skinNormal=rotateBy(q,Normal);
    }
    vec4 pos=ModelViewMat*vec4(p,1.0);
    gl_Position=ProjMat*pos;
    // Keep vanilla depth at nearby terrain. Beyond 65% of its far plane compress only this mesh's
    // remaining depth interval monotonically, so kilometre-scale geometry survives the far clip.
    float split=.65*ProjMat[3][2]/(1.0+ProjMat[2][2]);
    if (split>0.0 && gl_Position.w>split) {
        float gap=split*(1.0+ProjMat[2][2])-ProjMat[3][2];
        gl_Position.z=gl_Position.w-gap;
    }
    localPos=Position;
    toEye=-pos.xyz;
    surface=abs(Normal.x)>.5 ? Position.zy : (abs(Normal.y)>.5 ? Position.xz : Position.xy);
    viewNormal=normalize(mat3(ModelViewMat)*skinNormal);
    ambient=Color.g;
    state=int(Color.r*255.0+.5);
    paint=Pigment[state/4][state%4];
    hot=family>=10 && family<16 ? Radiance[(family-10)/2]:0.0;
    daylight=vec4(0.0);
    bounce=vec2(0.0);
    if (Weather.x>=0.0) {
        // Absolute sky directions. The normal already includes the local bone rotation.
        vec3 n=rotateBy(ShellRotation,skinNormal);
        float key=max(0.0,dot(n,normalize(vec3(-.60,.82,.39))));
        float edge=max(0.0,dot(n,normalize(vec3(.41,.19,-.82))));
        // Large falloff over the gathering mass, with a warmer pool on the front-left.
        float crown=smoothstep(-650.0,1200.0,p.y-.30*p.x);
        float shelf=smoothstep(-600.0,950.0,p.z-.41*p.x);
        daylight=vec4(key,edge,.5+.5*n.y,.61*crown+.39*shelf);
        if (family>=10 && family<16) {
            // Authored glass centres in model units. Re-project the *upper* eye with
            // knot 1, even for the lower teeth which move on an independent hinge.
            vec3 glass=family<12 ? vec3(-331,-239,933) :
                    (family<14 ? vec3(26,-413,1010) : vec3(331,-293,948));
            mat4 upper=Frames[1];
            vec3 eye=rotateBy(upper[0],glass-upper[1].xyz)+upper[2].xyz;
            vec3 delta=eye-p;
            float radius2=dot(delta,delta);
            float nearIris=1.0-smoothstep(361.0,10404.0,radius2);
            float facing=max(0.0,dot(delta,skinNormal)*inversesqrt(max(1.0,radius2)));
            bounce.x=nearIris*(.46+.54*facing);
            bounce.y=smoothstep(18.0,73.0,glass.z-Position.z)
                    *smoothstep(8.0,63.0,glass.y-Position.y);
        }
    }
}
