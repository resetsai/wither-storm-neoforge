#version 150

// full length, eye radius, radial expansion, signed end fraction (+ only for a receipt)
uniform vec4 Beam;
// survey brightness, wrapped time, phase count, authorized-axis emphasis
uniform vec4 Flow;
uniform float Optics;
uniform float Bright;
in vec3 tube;
in vec3 toEye;
in vec3 alongView;
flat in float shell;
flat in int layer;
out vec4 fragColor;

const float TAU=6.28318530718;
const vec3 ROSE=vec3(.99,.50,.96);
const vec3 POLAR=vec3(.82,.74,1.0);

float crest(float a) {
    float x=.5+.5*cos(a);
    return x*x*x;
}

// The camera ray starts on this finite conical shell. Its first root
// is zero, so the distance to the other wall needs no square root.
// Bound that chord by either cap and by the camera when it is inside.
float pathLength(float t,vec2 radial,float scale,vec3 toward) {
    float dz=toward.z;
    float slope=scale*Beam.z/Beam.x;
    float facing=dot(normalize(radial),toward.xy)-slope*dz;
    float turn=dz*(facing<0.0?1.0:-1.0);
    float radius=scale*(Beam.y+Beam.z*t);
    float side=2.0*radius*abs(facing)/max(1e-5,1.0-dz*dz*(1.0+slope*slope));
    float cap=Beam.x*(turn>0.0?1.0-t:t)/max(.00001,abs(turn));
    float chord=min(side,cap);
    if (facing<0.0) chord=min(chord,length(toEye));
    return min(1.7,chord/(2.0*radius));
}

// A few shards on two moving skins. Limit both the angular and axial
// footprint in pixels, including when the camera is inside a flare.
float spark(float angle,float along,float phase,float skin) {
    vec2 uv=vec2(48.0*angle+skin*7.0,12.0*along+(layer==1?48.0:72.0)*phase)/TAU;
    vec2 id=mod(floor(uv),vec2(48,24));
    float n=fract(dot(id,vec2(.12737,.61958))+.0137*id.x*id.y+skin*.197);
    vec2 offset=fract(vec2(17.0,41.0)*n);
    vec2 q=abs(fract(uv)-.24-.52*offset);
    vec2 dd=max(fwidth(uv),vec2(.0001));
    float spread=max(dd.x,dd.y);
    vec2 width=min(vec2(.060,.139),dd*vec2(1.0,3.8));
    vec2 d=(q-width)/dd;
    float mark=1.0-smoothstep(-.55,.55,max(d.x,d.y));
    return mark*smoothstep(.86,.95,n)*(1.0-smoothstep(.09,.31,spread));
}

vec3 hue(int band) {
    if (band==0) return vec3(.32,.14,.53);
    if (band==1) return vec3(.55,.078,.79);
    if (band==2) return vec3(.85,.21,.97);
    return vec3(1.,.79,.99);
}

void main() {
    float phase=Flow.y;
    float t=tube.z;
    float alpha;
    vec3 color;
    if (layer>=7) {
        // These are exact front-facing material spans, never a decal covering the black frame.
        int band=layer-7;
        float r=max(abs(tube.x),abs(tube.y));
        float scatter=.5+.5*cos(r*24.+3.*phase);
        float thread=crest(8.*(tube.x+tube.y)+2.*phase);
        color=hue(band);
        if (band==0) {
            alpha=.066+.060*thread;
        } else if (band==1) {
            alpha=.42+.10*thread;
        } else if (band==2) {
            alpha=.49+.10*scatter;
        } else {
            alpha=.39+.12*Flow.w;
            color=mix(color,vec3(1.,.94,1.),1.-smoothstep(.0,.48,r));
        }
    } else if (layer==6) {
        float edge=1.0-smoothstep(.03,1.0,length(tube.xy));
        color=mix(ROSE,vec3(1.0,.87,1.0),.48+.50*edge);
        alpha=.49*edge;
    } else {
        float skin=float(layer);
        float bound=abs(Beam.w);
        float boost=Flow.w*(1.0-smoothstep(.89*bound,bound,t));
        // Detailed fibres travel on the two interior skins. Other layers
        // supply body, occlusion and rim. No ray-march or per-frame textures.
        float rolling=.31,weight=.26,line=0.,grain=0.,needle=0.;
        if (layer==1 || layer==3 || Optics>3.5) {
            float angle=atan(tube.y,tube.x+1e-8);
            float along=log(1.0+12.0*t)*(TAU*Flow.z/log(13.0));
            float n=angle+.41*skin+.079*sin(2.0*angle+phase+.24*along);
            float fluting=crest(5.0*n+phase-.18*along);
            float ribs=crest(11.0*n-2.0*phase+.20*along);
            rolling=crest(along+7.0*phase+1.15*sin(3.0*n+phase)+.44*skin);
            float knot=crest(.48*along+5.0*phase+1.6*skin);
            float detail=1.0-smoothstep(.4,2.1,fwidth(along));
            weight=mix(.22,.27*fluting+.52*rolling+.33*knot*ribs,detail);
            float rr=ribs*ribs;
            line=rr*rr*rr*(.62*rolling+.38*knot)*detail;
            if (Bright>.5) {
                // Inward motion in log distance keeps apparent motion
                // readable both near the eye and far from the emitter.
                float thread=crest(27.0*n+phase-.044*along);
                float lanes=crest(19.0*n-.078*along-2.0*phase);
                float slip=crest(2.4*along+phase*(layer==1?21.0:29.0)+5.0*n);
                float resolution=1.0-smoothstep(.52,2.1,fwidth(n)*23.);
                thread*=thread; thread*=thread; thread*=thread;
                lanes*=lanes; lanes*=lanes; lanes*=lanes;
                slip*=slip; slip*=slip;
                needle=detail*resolution*(thread*(.22+.78*rolling)+lanes*slip*.8);
            }
            if (layer==1 || layer==3) grain=spark(n,along,phase,skin);
        }
        float focus=1.0-smoothstep(.007,.15,t);

        vec3 v=normalize(alongView);
        float chord=pathLength(t,tube.xy,shell,v);
        float body=1.0-exp(-1.32*chord);
        float rim=layer==0 ? 1.0-smoothstep(.02,.31,chord) : 0.0;
        bool violet=Optics<.5;
        bool dim=Optics>1.5 && Optics<2.5;
        vec3 col=violet ? vec3(.38,.025,.78) : dim ? vec3(.22,.024,.52) : vec3(.49,.048,.81);
        vec3 edge=dim ? vec3(.65,.39,.99) : vec3(.56,.36,1.0);
        color=mix(col,ROSE,clamp(.19*weight+.10*boost+(1.0-shell)*(violet?.15:.40)+.26*focus,.0,1.0));
        color=mix(color,edge,.76*rim);
        color=mix(color,POLAR,clamp(.80*line+.91*grain+.31*focus*rolling,.0,1.0));

        float opacity=dim ? .116 : violet ? .072 : .090;
        alpha=body*(opacity+.122*weight+.095*boost*(.4+weight)+.058*focus);
        if (layer==0) alpha+=.04+rim*(violet?.15:dim?.38:.28);
        alpha+=.43*line+.84*grain;
        float h=t*Beam.x/Beam.y;
        float on=smoothstep(.0,1.28+.22*skin,h);
        float pearl=1.0-smoothstep(.05,3.8,h);
        float front=1.0-smoothstep(.09,.66,length(v.xy));
        color=mix(color,hue(layer),.90*pearl);
        // Keep the obsidian rim transparent. Let its own bright pores show.
        float source=layer==0?.021:layer==1?.132:layer==2?.172:.137;
        alpha=mix(source*pearl,alpha,on)*(1.-front*(.28+.18*line));
        alpha*=1.0-smoothstep(.66,1.0,t);
        alpha*=.50+.50*smoothstep(0.0,Beam.y*2.7,length(toEye));
        if (Bright>.5) {
            // Restore the middle field more than the rim. Optical depth
            // composes across both sides of each translucent layer.
            float band=layer==0?.33:layer==1?.58:layer==2?.70:layer==3?.62:.44;
            float medium=1.-pow(max(.002,1.-alpha),band);
            vec3 tint=mix(vec3(.47,.043,.92),vec3(.79,.115,.96),.67*rolling+.33*focus);
            color=mix(color,tint,.37*on);
            color=mix(color,vec3(.77,.44,1.),min(.95,1.5*needle+.6*grain));
            alpha=medium+(.275*grain+.132*line+.24*needle)*on*(1.-.75*front)
                    *(1.-smoothstep(.72,1.,t));
        }
    }
    fragColor=vec4(color,clamp(alpha*Flow.x,0.0,1.0));
}
