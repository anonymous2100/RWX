#version 120
uniform vec3 state;
uniform vec2 zScale;
varying vec3 n;
void main(){
    // Keep depth relative to the focal plane in pixel units for FP16 precision.
    float height=(zScale.x-gl_FragCoord.z)/zScale.y;
    float r=state.x;
    // Preserve glow and flash independently, including on a near-empty shield.
    gl_FragColor=vec4(state.y,r,state.z,height);
}
