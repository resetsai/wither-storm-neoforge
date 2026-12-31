#version 150

uniform sampler2D Sampler0;
uniform mat4 Sprites[7];
uniform vec4 Radiance;

in vec3 localPos;
in vec3 toEye;
in vec3 viewNormal;
in vec3 skinNormal;
in vec2 surface;
in float ambient;
flat in int state;
flat in vec4 paint;
flat in float hot;
out vec4 fragColor;

float chip(vec3 p) {
    vec3 q=fract(p*vec3(.1031,.11369,.13787));
    q+=dot(q,q.yzx+19.19);
    return fract((q.x+q.y)*q.z);
}

void main() {
    vec3 n=normalize(skinNormal);
    float key=max(0.0,dot(n,normalize(vec3(-.60,.82,.39))));
    float sky=.5+.5*n.y;
    float rim=1.0-clamp(dot(normalize(viewNormal),normalize(toEye)),0.0,1.0);
    float spot=chip(floor((localPos-.03*n)/19.0));
    vec3 dye=paint.rgb*(.945+.11*spot);
    vec3 cool=vec3(.28,.25,.36)+vec3(.20,.17,.26)*sky;
    vec3 albedo=dye*(cool+key*vec3(.58,.52,.64));
    // At viewing distances where individual texels resolve use the live Minecraft block atlas.
    vec4 tile=Sprites[state/4][state%4];
    float footprint=max(fwidth(surface).x,fwidth(surface).y);
    float detail=1.0-smoothstep(.15,1.1,footprint);
    vec3 blockTex=paint.rgb;
    if (detail>.001) {
        vec2 uv=mix(tile.xy,tile.zw,.015+.97*fract(vec2(surface.x,-surface.y)));
        blockTex=textureLod(Sampler0,uv,clamp(log2(max(.001,footprint*16.0)),0.0,3.0)).rgb;
        albedo=mix(albedo,(blockTex*.72+dye*.28)*(cool+key*vec3(.58,.52,.64)),detail*.83);
    }
    float rf=rim*rim*(.45+.55*ambient);
    vec3 color=ambient*albedo+vec3(.115,.032,.185)*rf;
    if (state==14 || state==15 || state==16) {
        // The window and the recessed lamp are separate materials in the supplied volume.
        float pane=state==15 ? 1.0:.52;
        color=paint.rgb*(.97+.16*pane)+vec3(.085,.020,.095)*pane+vec3(.48,.12,.46)*max(hot,0.0);
        color*=mix(.78,1.0,ambient);
        color=mix(color,color*(.72+.48*max(blockTex.r,blockTex.b)),detail*.84);
        if (hot<0.0 && state!=16) color*=vec3(.25,.125,.25);
    } else if (state==17) {
        // Preserve the silhouette of neighbouring enamel. Full white erased the occluded rims.
        vec3 tooth=mix(paint.rgb,blockTex*.88+paint.rgb*.12,detail);
        float edgeLight=.76+.19*key+.05*max(n.z,0.0);
        color=tooth*edgeLight*(.58+.42*ambient)+vec3(.022,.018,.028);
    } else if (paint.a>.4) {
        color=mix(color,paint.rgb*1.17,min(1.0,paint.a+.33));
    } else {
        color+=paint.rgb*paint.a*.7+vec3(.034,.009,.061)*max(hot,0.0)*sky;
    }
    fragColor=vec4(clamp(color*Radiance.w,0.0,1.0),1.0);
}
