#version 120
uniform sampler2D grain;
uniform vec3 rightward,upward,look;
uniform float age,stepSize;
float turb3(vec3 p){
    vec3 a=floor(p),f=fract(p);f=f*f*(3.-2.*f);
    vec2 q=a.xy+a.z*vec2(23.,41.)+f.xy;
    vec2 v=texture2D(grain,(q+.5)/256.,-8.).rg;
    return mix(v.x,v.y,f.z);
}
float billow(vec3 p){
    float a=turb3(p);
    p=p*2.13+vec3(7,0,11);a+=.54*turb3(p);
    p=p*2.11+vec3(0,17,1);a+=.29*turb3(p);
    return a+.17*turb3(p*2.37);
}
void main(){
    vec2 st=gl_TexCoord[0].xy;
    float t=age;
    float open=1.-exp(-t*3.3);
    float h=.14+.56*open+.26*t;
    float radius=.105+.42*open+.115*sqrt(max(.0,t));
    vec3 p=st.x*rightward+st.y*upward+vec3(0.,0.,h*.62)+look*1.32;
    vec4 acc=vec4(0.);
    float dz=stepSize;
    p-=look*dz*fract(sin(dot(gl_FragCoord.xy,vec2(7.32,45.1)))*7853.);
    for(int i=0;i<56;i++){
        if(acc.a>.987||float(i)*dz>2.73)break;
        vec3 v=p;p-=look*dz;
        v.x-=.020*t*v.z;
        float z=v.z;
        float r=length(v.xy);
        float fz=(z-h)/radius;
        float ring=length(vec2(r/radius-.57,fz*1.11))-.374;
        float dome=length(vec2(r/radius,(fz-.146)*1.77))-.79;
        float cap=min(dome,ring);
        float trunk=(r-.103-.098*pow(abs(z/h-.4)*1.72,2.)-.092*exp(-z*6.))/radius;
        float contour=min(cap,max(trunk,(z-h)/radius));
        if(contour>.29||z<0.)continue;
        vec3 q=v*7.-vec3(0.,0.,t*1.64);
        q.xy+=vec2(.14*sin(z*14.+t*2.),.12*sin(z*9.-t*4.));
        float n=billow(q)-1.;
        float ridge=billow(q*2.43+vec3(t,1,2))-1.;
        float thick=clamp(-contour+.24*n+.128*ridge+.027,0.,1.);
        if(thick<=.0)continue;
        float sky=clamp(.5+.46*fz-.29*(v.x+v.y)/radius+.25*n,.03,1.);
        float glow=clamp(1.02-.43*t+.79*thick-.63*fz-.74*r/radius+.87*n+.22*ridge,0.,1.);
        if(z<h-.2*radius)glow=clamp(.83-.37*t+.95*n+.22*ridge+.8*thick+.088*cos(30.*z),0.,1.);
        glow=max(glow,1.-smoothstep(.12,.54,t));
        vec3 soot=mix(vec3(.091,.059,.052),vec3(.67,.61,.534),sky*sky);
        vec3 col=soot+vec3(1.58,.32,.042)*smoothstep(.055,.742,glow)+vec3(.78,.79,.32)*smoothstep(.67,1.,glow);
        col+=vec3(.6,.29,.081)*smoothstep(.4,.8,glow)*(1.-smoothstep(1.,2.9,t));
        float a=1.-exp(-thick*81.22*dz);
        acc+=vec4(col,1.)*a*(1.-acc.a);
    }
    gl_FragColor=vec4(acc.rgb/max(.004,acc.a),acc.a*(1.-smoothstep(2.56,4.15,t)));
}
