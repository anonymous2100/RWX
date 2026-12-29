#version 120
varying vec3 world;
varying vec3 local;
varying vec3 normal;
varying vec3 rgb;
varying vec3 props;
varying vec3 sourceUV;
varying vec4 plateUV;
uniform float seaSurface,seconds;
void main(){
    local=gl_MultiTexCoord3.w<-.9?gl_MultiTexCoord3.xyz:gl_Vertex.xyz;
    world=(gl_ModelViewMatrix*gl_Vertex).xyz;
    normal=normalize(gl_NormalMatrix*gl_Normal);
    if(seaSurface<-.5){
        // Fine beach contours, then a channel below the tallest submerged rig.
        world.z-=.65+23.*smoothstep(.16,.68,gl_MultiTexCoord0.x)+12.*smoothstep(.67,.99,gl_MultiTexCoord0.x);
    }
    if(seaSurface>.5 && gl_MultiTexCoord0.x>.37){
        float strength=smoothstep(.37,.669,gl_MultiTexCoord0.x);
        vec3 phase=vec3(dot(world.xy,vec2(.036,.048)),
            dot(world.xy,vec2(-.064,.031))+.5,
            dot(world.xy,vec2(.102,-.022))+1.2)-seconds*vec3(1.63,2.12,2.74);
        vec3 gain=strength*vec3(1.15,.58,.27);
        world.z+=dot(gain,sin(phase));
        vec3 slope=gain*cos(phase);
        normal=normalize(normal-vec3(dot(slope,vec3(.036,-.064,.102)),dot(slope,vec3(.048,.031,-.022)),0.));
    }
    gl_ClipVertex=vec4(world,1.);
    gl_Position=gl_ProjectionMatrix*vec4(world,1.);
    props=gl_MultiTexCoord0.xyz;
    sourceUV=gl_MultiTexCoord1.xyz;
    plateUV=gl_MultiTexCoord2;
    rgb=gl_Color.rgb;
}
