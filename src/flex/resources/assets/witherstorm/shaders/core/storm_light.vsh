#version 150

in vec3 Position;
in vec2 UV0;
uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
// world length, aperture radius, radial expansion, signed segment length fraction
uniform vec4 Beam;

out vec3 tube;
out vec3 toEye;
out vec3 alongView;
flat out float shell;
flat out int layer;

void main() {
    layer=int(UV0.x+.5);
    float t=Position.z;
    if (layer==6) t=abs(Beam.w);
    vec2 radial=Position.xy*UV0.y;
    // The first two stations blend a square footprint into the circular body.
    float throat=min(.22,2.7*Beam.y/Beam.x);
    if (layer<5 && t<.5) {
        t*=4.0*throat;
        float m=max(abs(Position.x),abs(Position.y));
        float square=1.05/max(.5,m);
        radial*=mix(square,1.0,smoothstep(.0,throat,t));
    }
    float split=.65*ProjMat[3][2]/(1.0+ProjMat[2][2]);
    // Split each generator where the opaque body's depth mapping changes. This
    // matters for long beams with one end close to the camera and one beyond fog.
    if (layer<5 && t==.5 && split>0.0) {
        float a=-(ModelViewMat*vec4(radial*Beam.y,0.0,1.0)).z;
        float b=-(ModelViewMat*vec4(radial*Beam.z,Beam.x,0.0)).z;
        if (abs(b)>.00001) {
            float cut=(split-a)/b;
            if (cut>throat && cut<1.0) t=cut;
        }
    }
    vec3 local=vec3(radial*(Beam.y+Beam.z*t),Beam.x*t);
    if (layer==5) local.z=min(.015*Beam.y,.05*Beam.x);
    if (layer==6) {
        local.z-=min(.01,.001*Beam.x);
        local.xy=Position.xy*.65;
    }
    vec4 pos=ModelViewMat*vec4(local,1.0);
    gl_Position=ProjMat*pos;
    if (split>0.0 && gl_Position.w>split) {
        float gap=split*(1.0+ProjMat[2][2])-ProjMat[3][2];
        gl_Position.z=gl_Position.w-gap;
    }
    if (layer==6 && Beam.w<=0.0) gl_Position=vec4(0.0,0.0,2.0,1.0);
    tube=vec3(Position.xy,t);
    alongView=transpose(mat3(ModelViewMat))*(-pos.xyz);
    shell=UV0.y;
    toEye=-pos.xyz;
}
