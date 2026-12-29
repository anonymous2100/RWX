#version 120
varying vec3 world;
varying vec3 local;
varying vec3 normal;
varying vec3 rgb;
varying vec3 props;
varying vec3 sourceUV;
uniform sampler2D noiseMap;
uniform sampler2D strata;
uniform sampler2DShadow sunDepth;
uniform sampler2D field;
uniform vec4 shadowRect;
uniform vec4 tileRect;
uniform vec4 eye;
uniform float stepUV;
uniform float seconds;
uniform vec3 teamColor;
const vec3 sun=vec3(-.5612,-.4784,.6754);
const vec3 direct=vec3(1.08,.977,.83);
const vec3 indirect=vec3(.36,.41,.48);
const vec3 LUMA=vec3(.24,.65,.11);
vec3 eyeRay(){return normalize(eye.xyz-eye.w*world);}
float cloud(vec2 p){return texture2D(noiseMap,p).x;}
vec3 grit(vec2 p){return texture2D(noiseMap,p).rgb;}
float brightness(vec3 c){return dot(c,LUMA);}
// Drift in world space. Ground, roof, paint and water sample one canopy.
// Projection along the sunlight direction keeps the shadow continuous at steps.
uniform float skyPass;
float sunBreak(vec3 pos){
    if(skyPass<.5)return 1.;
    vec2 p=(pos.xy+vec2(.831,.708)*pos.z)*.000339+vec2(-.0041,.0027)*seconds;
    vec3 mainCloud=grit(p);
    float wisps=cloud(mat2(1.71,-.86,.86,1.71)*p+mainCloud.gb*.027);
    float shadow=smoothstep(.445,.722,mainCloud.x*.675+wisps*.325);
    return 1.-shadow*.301;
}
float shadeSun(vec3 pos,vec3 n){
    float cloudLight=sunBreak(pos);
    vec2 st=(pos.xy+vec2(.831,.708)*pos.z-shadowRect.xy)*shadowRect.zw;
    if(stepUV<=0.||min(st.x,st.y)<.003||max(st.x,st.y)>.997)return cloudLight;
    // Half a metre of fixed bias becomes a bright gap at close zoom.
    // Follow the projected texel size, preserving the wide-view allowance.
    float bias=mix(.00133,.00044,max(0.,dot(n,sun)))*
               clamp(.15+1.18*stepUV/shadowRect.z,.37,1.);
    float z=.5-pos.z/1024.-bias;
    vec2 px=vec2(stepUV,0.);
    float v=shadow2D(sunDepth,vec3(st,z)).r*2.;
    v+=shadow2D(sunDepth,vec3(st+px,z)).r;
    v+=shadow2D(sunDepth,vec3(st-px,z)).r;
    v+=shadow2D(sunDepth,vec3(st+px.yx,z)).r;
    v+=shadow2D(sunDepth,vec3(st-px.yx,z)).r;
    float shade=v/6.;
    if(skyPass>1.5&&shade>.001&&shade<.999){
        vec2 t=vec2(px.x*.96,px.x*.96);
        float wings=shadow2D(sunDepth,vec3(st+t,z)).r+shadow2D(sunDepth,vec3(st-t,z)).r;
        wings+=shadow2D(sunDepth,vec3(st+vec2(-t.x,t.y),z)).r+shadow2D(sunDepth,vec3(st+vec2(t.x,-t.y),z)).r;
        // An isotropic diagonal kernel with a soft outer feather.
        vec2 arm=vec2(px.x*1.83,px.x*.62);
        vec2 wing=vec2(-arm.y,arm.x);
        float feather=shadow2D(sunDepth,vec3(st+arm,z)).r+shadow2D(sunDepth,vec3(st-arm,z)).r;
        feather+=shadow2D(sunDepth,vec3(st+wing,z)).r+shadow2D(sunDepth,vec3(st-wing,z)).r;
        shade=.55*shade+.085*wings+.0275*feather;
    }
    return shade*cloudLight;
}
vec3 mapInk(vec2 p){
    vec2 uv=(p-tileRect.xy)*tileRect.zw;
    return texture2D(field,vec2(uv.x,1.-uv.y)).rgb;
}
// Small, bounded bank of visible effect lights. All positions are world
// coordinates, so lighting follows the moving armour, not the screen.
uniform int flashCount;
uniform vec4 flashPosition[6],flashColour[6];
vec3 flashLight(vec3 n,vec3 albedo){
    vec3 illumination=vec3(0.);
    vec3 refl=reflect(-eyeRay(),n);
    for(int i=0;i<6;i++){
        if(i>=flashCount)break;
        vec3 d=flashPosition[i].xyz-world;
        float d2=dot(d,d);
        float w=max(0.,1.-d2*flashPosition[i].w);
        if(w<=0.)continue;
        vec3 L=d*inversesqrt(1.+d2);
        float facing=max(0.,dot(n,L));
        float catchLight=max(0.,dot(refl,L));
        catchLight*=catchLight;catchLight*=catchLight;catchLight*=catchLight;
        illumination+=flashColour[i].rgb*w*w*(.22+.86*facing+.86*catchLight*catchLight);
    }
    return (.19+albedo*.85)*illumination/(1.+illumination*.47);
}
vec3 grade(vec3 c){
    c=clamp(c,0.,2.);
    vec3 shoulder=max(c-.76,vec3(0.));
    return c-shoulder+shoulder/(1.+2.3*shoulder);
}

