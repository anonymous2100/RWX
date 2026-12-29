#version 120
varying vec2 uv;
uniform sampler2D source,shieldField;
uniform vec2 px;
uniform vec2 rangeY,zScale;
uniform float seconds;
void main(){
    vec4 best=vec4(0.);
    float front=-64000.;
    vec2 offset=vec2(0.);
    for(int i=-8;i<=8;i++){
        float t=float(i);
        vec2 addr=uv+vec2(0.,px.y*t);
        if(addr.y/px.y<rangeY.x-.25||addr.y/px.y>rangeY.y+.25)continue;
        vec4 s=texture2D(source,addr);
        float d=s.r-t*t;
        if(s.g<=0.||d < -s.g)continue;
        float z=s.a+sqrt(max(0.,d));
        if(d>best.r||best.g==0.||d==best.r&&z>front){best=vec4(d,s.gba);front=z;offset=vec2(s.b,t);}
    }
    // The front of the expanded silhouette is tested against actual terrain,
    // buildings and other units. Depth writes remain disabled for particles.
    float r=max(1.,best.g);
    float dist=sqrt(max(0.,r*r-best.r));
    float film=smoothstep(-.65,.65,r-dist);
    float edge=smoothstep(.36,.96,dist/r);
    float slope=length(vec2(dFdx(front),dFdy(front)));
    float fresnel=smoothstep(.24,2.7,min(4.,slope));
    if(best.g<1.||film<=.001)discard;
    gl_FragDepth=clamp(zScale.x-front*zScale.y,0.,1.);
    float shimmer=.5+.5*sin(.083*front+seconds*1.9);
    // Fetch the winning original pixel once, after the distance search.
    vec2 shield=texture2D(shieldField,uv+offset*px).rb;
    float strength=shield.x;
    float pulse=shield.y;
    vec3 color=mix(vec3(.082,.475,.94),vec3(.341,.82,1.),.73*edge+.21*fresnel);
    // Full charge doubles the previous 0.5 gain. Shimmer, rim and hit fade to zero.
    float opacity=(.074+.043*shimmer+.081*fresnel+.32*edge)*strength;
    color+=vec3(.077,.068,.032)*min(1.,pulse/max(strength,.0001));
    gl_FragColor=vec4(color,film*(opacity+.112*pulse));
}
