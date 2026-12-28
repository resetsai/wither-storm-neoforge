#version 150

uniform vec4 Beam;
// head power, wrapped action time, wave count, head
uniform vec4 Flow;
in vec3 tube;
in vec3 toEye;
in vec3 normal;
flat in int layer;
out vec4 fragColor;

const float TAU=6.28318530718;
const vec3 VIOLET=vec3(.37,.04,.89);
const vec3 LILAC=vec3(.855,.52,1.0);
const vec3 LIGHT=vec3(1.0,.91,1.0);

float crest(float p) {
    float x=.5+.5*cos(p);
    return x*x*x*x;
}

void main() {
    float phase=Flow.y;
    float angle=atan(tube.y,tube.x+1e-8);
    float id=float(layer);
    float t=tube.z;
    float power=Flow.x;
    float alpha;
    vec3 color;
    if (layer>=5) {
        float r=length(tube.xy);
        float edge=1.0-smoothstep(.72,1.0,r);
        if (layer==5) {
            float glow=1.0-smoothstep(0.0,.67,r);
            float spokes=crest(5.0*angle+5.0*phase+2.7*r);
            color=mix(LILAC,LIGHT,glow);
            alpha=glow*.84+edge*(.23+.24*spokes);
        } else {
            // Twisted light collapses to the measured contact, with no free-space flare.
            float curl=angle+2.35*r-2.0*phase;
            float wisp=crest(3.0*curl+.87*sin(2.0*angle-5.0*phase));
            float shock=crest(15.0*r+14.0*phase+.53*sin(3.0*curl));
            float burst=crest(8.0*angle+6.0*r-7.0*phase)*shock;
            color=mix(VIOLET,LIGHT,clamp(1.04-r+.37*wisp+.53*burst,0.0,1.0));
            alpha=Beam.w*edge*(.19+.44*shock+.54*wisp+.6*burst+.69*(1.0-r));
        }
    } else {
        // Positive phase travels toward decreasing t, from the world back into the iris.
        float along=TAU*Flow.z*(t*(.76+.24*t));
        float pull=along+16.0*phase+Flow.w*.8;
        float band=crest(pull+.18*sin(2.0*angle-5.0*phase)+.34*id);
        float drift=angle+id*.91+Flow.w*1.7;
        float braid=2.0*drift+.57*along-6.0*phase+.67*sin(.37*along+3.0*phase+id);
        float fold=crest(braid);
        float thread=crest(2.0*braid-1.0*drift+.21*along+5.0*phase);
        float facing=abs(dot(normalize(normal),normalize(toEye)));
        float rim=smoothstep(.0,.63,facing);
        float pulse=band*(.56+.44*fold);
        float detail=1.0-smoothstep(.45,2.4,fwidth(along));
        float halo=mix(.22,.68*fold+.32*thread+.65*pulse,detail);
        float fire=smoothstep(.0,.5,t)*(1.0-smoothstep(.92,1.0,t));
        float glaze=Beam.w*smoothstep(.91,1.0,t);
        float fade=mix(1.0-smoothstep(.68,1.0,t),1.0,Beam.w);
        color=mix(VIOLET,LILAC,clamp(.05+.18*id+.35*halo,0.0,1.0));
        if (layer==0) {
            alpha=(.019+.140*halo+.064*fire*thread+.12*band)*rim;
        } else if (layer==1) {
            alpha=(.048+.22*halo+.21*band)*rim;
        } else if (layer==2) {
            color=mix(VIOLET,LILAC,.23+.57*fold+.20*band);
            alpha=(.12+.23*halo+.33*band)*(.28+.72*rim);
        } else if (layer==3) {
            color=mix(vec3(.69,.31,1.0),LIGHT,.10+.45*band+.31*thread);
            alpha=(.23+.36*halo+.24*band)*(.48+.52*rim);
        } else {
            color=mix(LILAC,LIGHT,.42+.41*band+.17*fold);
            alpha=.36+.45*band+.11*thread;
        }
        color=mix(color,LIGHT,.47*detail*band+.29*glaze);
        alpha*=fade*(1.0+.45*glaze);
    }
    fragColor=vec4(color,clamp(alpha*power,0.0,1.0));
}
