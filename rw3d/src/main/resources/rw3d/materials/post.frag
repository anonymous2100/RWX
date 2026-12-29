#version 120
varying vec2 uv;
uniform sampler2D image;
uniform sampler2D depth;
uniform vec2 px;
uniform float distanceScale,detailBoost;
float luma(vec3 c){return dot(c,vec3(.27,.62,.11));}
float linearZ(vec2 s){
    float z=texture2D(depth,s).r;
    if(distanceScale<0.)return z*480.;
    if(distanceScale==0.)return z*48000.;
    return distanceScale*.4/(5.-4.92*z);
}
// A symmetric pair rejects tilted ground. Test each side for depth
// discontinuities independently so a high aircraft never outlines the floor.
float horizon(vec2 axis,float z,float reach){
    vec2 d=axis*px;
    vec2 h=(z-vec2(linearZ(uv+d),linearZ(uv-d)))/reach;
    vec2 a=h*inversesqrt(1.+h*h);
    vec2 window=1.-smoothstep(vec2(2.7),vec2(8.),abs(h));
    return max(0.,dot(a,window)-.065)*min(window.x,window.y);
}
// Symmetric depth pairs cancel the slope of unoccluded planes.
float cavity(vec2 v,float z,float scale){
    vec2 jump=v*px;
    vec2 slope=(z-vec2(linearZ(uv+jump),linearZ(uv-jump)))/scale;
    vec2 m=slope*inversesqrt(1.+slope*slope);
    float mask=1.-smoothstep(3.,16.,min(abs(slope.x),abs(slope.y)));
    return max(0.,m.x+m.y-.066)*mask;
}
// Resolve isolated subpixel lines gently. Wide edges retain the centre sample.
float lineY(vec3 c){return dot(c,vec3(.27,.62,.11));}
vec3 resolveLines(vec3 c,vec3 a,vec3 b,vec3 d,vec3 e,float power){
    float mid=lineY(c);
    vec2 ha=vec2(lineY(a),lineY(b))-mid;
    vec2 va=vec2(lineY(d),lineY(e))-mid;
    float h=max(0.,min(ha.x,ha.y))+max(0.,min(-ha.x,-ha.y));
    float v=max(0.,min(va.x,va.y))+max(0.,min(-va.x,-va.y));
    float thin=smoothstep(.047,.205,max(h,v));
    vec3 mean=(a+b+d+e)*.25;
    vec3 ridge=mix((a+b)*.5,(d+e)*.5,smoothstep(-.07,.07,v-h));
    vec3 shift=clamp(ridge-c,vec3(-.23),vec3(.23));
    return c+shift*power*thin+clamp(c-mean,vec3(-.042),vec3(.042))*.037*(1.-thin);
}
vec3 preserve(vec3 c,float power){
    vec2 x=vec2(px.x,0.),y=vec2(0.,px.y);
    return resolveLines(c,texture2D(image,uv+x).rgb,texture2D(image,uv-x).rgb,
                         texture2D(image,uv+y).rgb,texture2D(image,uv-y).rgb,power);
}
void main(){
    vec3 c=texture2D(image,uv).rgb;
    vec3 lt=texture2D(image,uv-.79*px).rgb;
    vec3 rb=texture2D(image,uv+.79*px).rgb;
    vec3 rt=texture2D(image,uv+vec2(.79,-.79)*px).rgb;
    vec3 lb=texture2D(image,uv+vec2(-.79,.79)*px).rgb;
    vec3 mean=(lt+rb+rt+lb)*.25;
    float edge=max(abs(luma(lt-rb)),abs(luma(rt-lb)));
    float z=linearZ(uv);
    if(distanceScale<0.){
        float w=clamp(.0028/px.x,1.2,8.);
        float d=-distanceScale*px.x*w;
        float s=cavity(vec2(.83,.56)*w,z,d)+cavity(vec2(-.56,.83)*w,z,d);
        s+=.82*(cavity(vec2(1.97,.28)*w,z,2.*d)+cavity(vec2(-.28,1.97)*w,z,2.*d));
        s+=.55*(cavity(vec2(2.6,-2.9)*w,z,4.*d)+cavity(vec2(2.9,2.6)*w,z,4.*d));
        c=preserve(c,.13);
        c*=1.-clamp(.116*s,0.,.51);
        gl_FragColor=vec4((c-.26)*1.038+.26,1.);return;
    }
    float zRatio=distanceScale>0.?clamp(z/distanceScale,.62,1.55):1.;
    float width=clamp(.00345/px.x,2.6,7.4);
    float reach=max(.42,width*z*px.x*.48);
    if(distanceScale==0.)reach=width*.57;
    float ao=horizon(vec2(.95,.31)*width,z,reach)+horizon(vec2(-.31,.95)*width,z,reach);
    ao+=.65*(horizon(vec2(1.44,-1.69)*width,z,reach*2.23)+horizon(vec2(1.69,1.44)*width,z,reach*2.23));
    ao+=.74*(horizon(vec2(1.36,.27),z,reach*1.39/width)+horizon(vec2(-.27,1.36),z,reach*1.39/width));
    c=preserve(c,.085+.061*smoothstep(300.,1380.,distanceScale)+detailBoost);
    c*=1.-min(.39,ao*.133);
    // Aerial perspective uses scene depth, never screen Y. Preserve black fog
    // and bring the distant structures into the same light as the landscape.
    float air=smoothstep(.024,.164,luma(c))*smoothstep(.846,1.25,zRatio);
    float falloff=smoothstep(210.,1740.,distanceScale);
    c=mix(c,vec3(.596,.671,.719),air*(.036+.058*falloff));
    // Subdued photographic shoulder. Glare inherits its source colour,
    // which preserves blue discharges and the warm edge of blast flashes.
    vec3 glare=max(vec3(0.),mean-.614);
    float peak=max(mean.r,max(mean.g,mean.b));
    c+=glare*.153+mean*smoothstep(.79,1.,peak)*.038;
    c+=vec3(.004,.007,.011)*(1.-smoothstep(.04,.29,luma(c)));
    vec3 hot=max(c-.847,vec3(0.));
    c=c-hot+hot/(1.+1.63*hot);
    float y=luma(c);
    c=mix(c,vec3(y),.042);
    c=(c-.31)*1.043+.31;
    c+=smoothstep(.012,.11,y)*(1.-smoothstep(.11,.39,y))*vec3(.006,.012,.018);
    gl_FragColor=vec4(c,1.);
}
