#version 120
varying vec2 uv;
uniform sampler2D source;
uniform vec2 px;
uniform vec2 rangeX;
void main(){
    vec4 best=vec4(0.);
    float front=-64000.;
    for(int i=-8;i<=8;i++){
        float t=float(i);
        vec2 addr=uv+vec2(px.x*t,0.);
        if(addr.x/px.x<rangeX.x-.25||addr.x/px.x>rangeX.y+.25)continue;
        vec4 s=texture2D(source,addr);
        float d=s.g*s.g-t*t;
        if(s.g<=0.||d < -s.g)continue;
        float z=s.a+sqrt(max(0.,d));
        if(d>best.r||best.g==0.||d==best.r&&z>front){best=vec4(d,s.g,t,s.a);front=z;}
    }
    gl_FragColor=best;
}
