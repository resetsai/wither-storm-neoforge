#version 150

uniform sampler2D Sampler0;
uniform mat4 Sprites[7];
uniform vec4 Radiance;
uniform vec4 Weather;
in vec4 daylight;
in vec2 bounce;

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

void classic() {
    vec3 n=normalize(skinNormal);
    float key=max(0.0,dot(n,normalize(vec3(-.60,.82,.39))));
    float sky=.5+.5*n.y;
    float rim=1.0-clamp(dot(normalize(viewNormal),normalize(toEye)),0.0,1.0);
    float spot=chip(floor((localPos-.03*n)/19.0));
    vec3 dye=paint.rgb*(.945+.11*spot);
    vec3 cool=vec3(.37,.40,.55)+vec3(.51,.46,.58)*sky;
    vec3 albedo=dye*(cool+key*vec3(.68,.62,.65));
    // At viewing distances where individual texels resolve use the live Minecraft block atlas.
    vec4 tile=Sprites[state/4][state%4];
    float footprint=max(fwidth(surface).x,fwidth(surface).y);
    float detail=1.0-smoothstep(.15,1.1,footprint);
    vec3 blockTex=paint.rgb;
    if (detail>.001) {
        vec2 uv=mix(tile.xy,tile.zw,.015+.97*fract(vec2(surface.x,-surface.y)));
        blockTex=textureLod(Sampler0,uv,clamp(log2(max(.001,footprint*16.0)),0.0,3.0)).rgb;
        albedo=mix(albedo,(blockTex*.72+dye*.28)*(cool+vec3(key*.65)),detail*.83);
    }
    vec3 color=ambient*(albedo+vec3(.048,.039,.096)*rim*rim);
    if (state==14 || state==15 || state==16) {
        // The window and the recessed lamp are separate materials in the supplied volume.
        float pane=state==15 ? 1.0:.52;
        color=paint.rgb*(.97+.16*pane)+vec3(.04,.087,.078)*pane+vec3(.17,.48,.28)*hot;
        color*=mix(.78,1.0,ambient);
        color=mix(color,color*(.72+.48*max(blockTex.r,blockTex.b)),detail*.84);
    } else if (state==17) {
        // Preserve the silhouette of neighbouring enamel. Full white erased the occluded rims.
        vec3 tooth=mix(paint.rgb,blockTex*.88+paint.rgb*.12,detail);
        float edgeLight=.71+.22*key+.07*max(n.z,0.0);
        color=tooth*edgeLight*(.49+.51*ambient)+vec3(.024,.012,.042);
    } else if (paint.a>.4) {
        color=mix(color,paint.rgb*1.17,min(1.0,paint.a+.33));
    } else {
        color+=paint.rgb*paint.a*.7+vec3(.034,.009,.061)*hot*sky;
    }
    fragColor=vec4(clamp(color*Radiance.w,0.0,1.0),1.0);
}

void main() {
    if (Weather.x<0.0) {
        classic();
        return;
    }
    float storm=Weather.x;
    float day=Weather.w;
    float key=daylight.x*(.52+.48*day)*(1.0-.14*storm);
    float edge=daylight.y;
    float sky=daylight.z;
    float high=daylight.w;
    vec3 n=normalize(viewNormal);
    vec3 v=normalize(toEye);
    float rim=1.0-clamp(dot(n,v),0.0,1.0);
    rim*=rim;

    // Filter the atlas on the footprint of the original faces. Coarse silhouettes
    // retain the palette rather than a synthetic noise field floating over them.
    vec2 span=fwidth(surface);
    float footprint=max(span.x,span.y);
    float detail=1.0-smoothstep(.15,1.1,footprint);
    vec3 texel=paint.rgb;
    if (detail>.001) {
        vec4 tile=Sprites[state/4][state%4];
        vec2 uv=mix(tile.xy,tile.zw,.015+.97*fract(vec2(surface.x,-surface.y)));
        texel=textureLod(Sampler0,uv,clamp(log2(max(.001,footprint*16.0)),0.0,3.0)).rgb;
    }
    vec3 base=mix(paint.rgb,texel,detail*.70);
    float cavity=bounce.y;
    float ao=ambient*(1.0-.31*cavity);
    // Keep near-vertical planes, the underside, the crown and the backlit
    // ridges legible as separate masses even when the meridian faces away.
    vec3 fill=vec3(.40,.46,.59)*(.57+.64*sky+.34*high);
    vec3 sun=vec3(1.03,.86,.72)*key*(.56+.61*high);
    vec3 cold=vec3(.27,.42,.69)*edge*(.44+.56*Weather.y);
    float flash=bounce.x*(.15+.37*hot+.09*Weather.z);
    vec3 glow=vec3(.70,.25,.89)*flash;
    vec3 color;
    if (state>=14 && state<=16) {
        float core=state==15 ? 1.0:.54;
        color=base*(.87+.16*core)+vec3(.054,.11,.08)*core+vec3(.13,.41,.26)*hot;
        color*=mix(.78,1.0,ambient);
    } else if (state==17 || state==6) {
        // The source is sea lantern and calcite. Keep the faceted silhouette
        // and warm enamel highlights below the peak of the luminous iris.
        float lit=.56+.18*sky+.24*key+.09*high;
        vec3 ivory=mix(vec3(.77,.74,.72),vec3(1.0,.95,.84),.5*sky+.5*key);
        vec3 enamel=mix(paint.rgb,texel,detail*.89);
        color=ivory*min(vec3(.96),enamel*vec3(1.12,1.0,.91))*lit;
        color*=mix(.38,1.0,ambient)*(1.0-.17*cavity);
        color+=.59*glow+.034*cold;
    } else if (paint.a>.4) {
        color=base*1.12;
    } else {
        bool stone=state<=3 || state==8 || state==9 || state==13;
        if (stone) {
            float gray=dot(base,vec3(.26,.65,.09));
            base=mix(base,vec3(gray),.57-.19*detail);
        }
        // A thin blue edge belongs to exposed profiles only. It must not
        // wash out concave faces or brighten all blackstone under the sky.
        vec3 edgeLight=vec3(.073,.094,.155)*(.28+.72*Weather.y)
                *(.20+.59*high+.37*edge)*rim;
        color=base*(fill+sun+cold)*(.79+.23*high)+edgeLight;
        color=ao*(color+glow)+paint.rgb*paint.a*.7;
    }
    fragColor=vec4(clamp(color*Radiance.w,0.0,1.0),1.0);
}
