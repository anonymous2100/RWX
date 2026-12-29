#version 120
varying vec3 n;
void main(){
    n=gl_NormalMatrix*gl_Normal;
    gl_Position=gl_ProjectionMatrix*(gl_ModelViewMatrix*gl_Vertex);
}
