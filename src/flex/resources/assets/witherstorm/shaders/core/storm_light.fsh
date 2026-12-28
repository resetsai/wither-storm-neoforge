#version 150

// full length, eye radius, radial expansion, signed end fraction (+ only for a receipt)
uniform vec4 Beam;
// survey brightness, wrapped time, phase count, authorized-axis emphasis
uniform vec4 Flow;
uniform float Optics;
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

void main() {
    float phase=Flow.y;
    float t=tube.z;
    float alpha;
    vec3 color;
    if (layer>=5) {
        float r=length(tube.xy);
        if (layer==5) r=mix(r,max(abs(tube.x),abs(tube.y)),.8);
        float edge=1.0-smoothstep(.03,1.0,r);
        color=mix(ROSE,vec3(1.0,.87,1.0),.48+.50*edge);
        // No endpoint disk is submitted to the rasterizer without payment.
        alpha=edge*(layer==5 ? .32+.17*Flow.w : .49);
    } else {
        float skin=float(layer);
        float bound=abs(Beam.w);
        float boost=Flow.w*(1.0-smoothstep(.89*bound,bound,t));
        float angle=atan(tube.y,tube.x+1e-8);
        float along=log(1.0+12.0*t)*(TAU*Flow.z/log(13.0));
        float n=angle+.41*skin+.079*sin(2.0*angle+phase+.24*along);
        float fluting=crest(5.0*n+phase-.18*along);
        float ribs=crest(11.0*n-2.0*phase+.20*along);
        // Direction of travel is negative t: into the aperture.
        float rolling=crest(along+7.0*phase+1.15*sin(3.0*n+phase)+.44*skin);
        float knot=crest(.48*along+5.0*phase+1.6*skin);
        float detail=1.0-smoothstep(.4,2.1,fwidth(along));
        float weight=mix(.22,.27*fluting+.52*rolling+.33*knot*ribs,detail);
        float line=pow(max(.0,ribs),6.0)*(.62*rolling+.38*knot)*detail;
        float grain=layer==1 || layer==3 ? spark(n,along,phase,skin) : 0.0;
        float focus=1.0-smoothstep(.007,.15,t);

        float chord=pathLength(t,tube.xy,shell,normalize(alongView));
        float body=1.0-exp(-1.32*chord);
        float rim=layer==0 ? 1.0-smoothstep(.02,.31,chord) : 0.0;
        bool violet=Optics<.5;
        bool dim=Optics>1.5;
        vec3 col=violet ? vec3(.38,.025,.78) : dim ? vec3(.22,.024,.52) : vec3(.49,.048,.81);
        vec3 edge=dim ? vec3(.65,.39,.99) : vec3(.56,.36,1.0);
        color=mix(col,ROSE,clamp(.19*weight+.10*boost+(1.0-shell)*(violet?.15:.40)+.26*focus,.0,1.0));
        color=mix(color,edge,.76*rim);
        color=mix(color,POLAR,clamp(.80*line+.91*grain+.31*focus*rolling,.0,1.0));

        float opacity=dim ? .116 : violet ? .072 : .090;
        alpha=body*(opacity+.122*weight+.095*boost*(.4+weight)+.058*focus);
        if (layer==0) alpha+=.04+rim*(violet?.15:dim?.38:.28);
        alpha+=.34*line+.84*grain;
        {
            // Light emerges gradually from the square glass without a hard near cap.
            float h=t*Beam.x/Beam.y;
            float on=smoothstep(.03+.079*skin,1.43+.32*skin,h);
            float pearl=1.0-smoothstep(.04,1.95,h);
            float front=1.0-smoothstep(.09,.66,length(normalize(alongView).xy));
            color=mix(color,vec3(1.0,.76,1.0),.88*pearl);
            alpha*=mix(on,0.0,front*(.21+.23*line));
            alpha+=.082*pearl*smoothstep(.0,.32,h)*(1.0-.64*front);
        }
        alpha*=1.0-smoothstep(.66,1.0,t);
        alpha*=.50+.50*smoothstep(0.0,Beam.y*2.7,length(toEye));
    }
    fragColor=vec4(color,clamp(alpha*Flow.x,0.0,1.0));
}
