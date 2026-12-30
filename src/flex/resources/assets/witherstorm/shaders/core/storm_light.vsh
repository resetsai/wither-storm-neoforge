#version 150

in vec3 Position;
in vec2 UV0;
uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform vec4 Beam;
uniform float Optics;
uniform float RailStops[121];

out vec3 tube;
out vec3 toEye;
out vec3 alongView;
flat out float shell;
flat out int layer;

void main() {
    layer=int(UV0.x);
    float a=1.0+ProjMat[2][2],b=ProjMat[3][2];
    float split=.50*b/a;
    vec3 local;
    if (layer<5) {
        float station=8.0*fract(UV0.x);
        vec2 radial=normalize(Position.xy)*UV0.y;
        float throat=min(.18,3.8*Beam.y/Beam.x);
        float t=station<3.0 ? station*.5*throat : station==3.0 ? .5 : 1.0;
        if (station==3.0 && split>0.0) {
            float a=-(ModelViewMat*vec4(radial*Beam.y,0.0,1.0)).z;
            float b=-(ModelViewMat*vec4(radial*Beam.z,Beam.x,0.0)).z;
            if (abs(b)>.00001) {
                float cut=(split-a)/b;
                if (cut>throat && cut<1.0) t=cut;
            }
        }
        // Keep the square footprint for a short distance. Each layer starts
        // on its own exposed material staircase before it rounds into light.
        int start=(gl_VertexID-int(RailStops[120]))/16;
        int corner=gl_VertexID%4;
        int offset=corner==1 || corner==2 ? 1:0;
        t=min(t,RailStops[layer*24+((start+offset)%24)]);
        vec3 root=vec3(Position.xy*(Beam.y+Beam.z*t),Position.z*Beam.y+Beam.x*t);
        vec3 far=vec3(radial*(Beam.y+Beam.z*t),Beam.x*t);
        local=mix(root,far,smoothstep(.04*throat,throat,t));
        tube=vec3(radial,t);
    } else if (layer==6) {
        local=vec3(Position.xy*.65,Beam.x*abs(Beam.w)-min(.01,.001*Beam.x));
        tube=Position;
    } else {
        local=Position*Beam.y;
        tube=Position;
    }
    vec4 pos=ModelViewMat*vec4(local,1.0);
    gl_Position=ProjMat*pos;
    if (split>0.0 && gl_Position.w>split) {
        float t=log2(gl_Position.w/split)*0.2;
        float s=t<=1.0 ? 0.95*t : 0.95+0.05*(1.0-1.0/(1.0+(t-1.0)));
        float r=(a-b/split)*(1.0-s);
        gl_Position.z=gl_Position.w*(1.0-r);
    }
    if ((layer==6 && Beam.w<=0.0) || (Optics>2.5 && Optics<3.5 && (layer==0 || layer==7)))
        gl_Position=vec4(0.0,0.0,2.0,1.0);
    alongView=transpose(mat3(ModelViewMat))*(-pos.xyz);
    shell=UV0.y;
    toEye=-pos.xyz;
}
