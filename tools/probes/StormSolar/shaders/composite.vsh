#version 120
varying vec2 probeUV;
void main() {
    gl_Position=ftransform();
    probeUV=gl_MultiTexCoord0.xy;
}
