#version 120
varying vec2 probeUV;
uniform sampler2D colortex0,depthtex0,shadowtex0;
uniform mat4 gbufferProjectionInverse,gbufferModelViewInverse,shadowProjection,shadowModelView;
const int shadowMapResolution=1024;
const float shadowDistance=48.0;
/* DRAWBUFFERS:0 */
void main() {
    vec2 uv=probeUV;
    vec3 color=texture2D(colortex0,uv).rgb;
    float depth=texture2D(depthtex0,uv).r;
    vec4 clip=gbufferProjectionInverse*vec4(uv*2.-1.,depth*2.-1.,1.);
    vec4 hit=shadowProjection*shadowModelView*gbufferModelViewInverse*(clip/clip.w);
    vec3 p=hit.xyz/hit.w*.5+.5;
    if (depth<1. && all(greaterThan(p,vec3(0.))) && all(lessThan(p,vec3(1.)))) {
        float z=texture2D(shadowtex0,p.xy).r;
        color*=(p.z>z+.0014?.36:1.);
    }
    gl_FragData[0]=vec4(color,1.0);
}
