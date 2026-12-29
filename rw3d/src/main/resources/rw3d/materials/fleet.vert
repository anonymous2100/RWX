#version 120
#extension GL_ARB_draw_instanced : require
uniform mat4 pose[48];
varying vec3 world;
varying vec3 local;
varying vec3 normal;
varying vec3 rgb;
varying vec3 props;
invariant gl_Position;
varying vec4 plateUV;
void main(){
    mat4 instance=pose[gl_InstanceIDARB];
    vec3 a=instance[0].xyz,b=instance[1].xyz,c=instance[2].xyz;
    vec3 bc=cross(b,c);
    local=gl_MultiTexCoord3.w<-.9?gl_MultiTexCoord3.xyz:gl_Vertex.xyz;
    world=(instance*gl_Vertex).xyz;
    normal=normalize(mat3(bc,cross(c,a),cross(a,b))*gl_Normal)*sign(dot(a,bc));
    gl_ClipVertex=vec4(world,1.);
    gl_Position=gl_ProjectionMatrix*vec4(world,1.);
    props=gl_MultiTexCoord0.xyz;

    plateUV=gl_MultiTexCoord2;
    rgb=gl_Color.rgb;
}
