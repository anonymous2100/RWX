// Ground type, visibility and command ink have independent inputs.
uniform float bellford;
uniform sampler2D overlays,keelMap;
uniform vec4 keelRect;
uniform vec2 keelTexel;
vec3 paving(vec2 p,vec3 old,float wet,vec3 noise,float grit1){
    vec2 q=abs(p-vec2(1520.,1120.));
    float boulevard=abs(q.y);
    float minor=min(abs(q.y-320.),min(abs(q.x-230.),min(abs(q.x-540.),abs(q.x-836.))));
    float r=min(boulevard-60.,minor-39.);
    float ward=(1.-smoothstep(830.,909.,q.x))*(1.-smoothstep(574.,653.,q.y));
    float pavement=1.-smoothstep(-1.,2.,r+grit1*2.);
    float plaza=(1.-smoothstep(124.,146.,abs(q.x-390.)))*(1.-smoothstep(89.,103.,q.y));
    float quay=(1.-smoothstep(31.,53.,abs(q.x-188.)))*(1.-smoothstep(218.,282.,q.y));
    float hard=max(max(plaza,quay),pavement);
    hard*=ward*(1.-smoothstep(.09,.3,wet));
    vec2 t=p+noise.rg*.34;
    vec2 uv=t/vec2(2.51,1.67);
    uv.x+=mod(floor(uv.y),2.)*.5;
    vec2 e=abs(fract(uv)-.5);
    float seam=smoothstep(.375,.493,max(e.x,e.y));
    float variation=fract(sin(dot(floor(uv),vec2(41.7,73.13)))*127.183);
    float curb=1.-smoothstep(.56,1.26,abs(r+1.6));
    float rut=min(abs(abs(q.y-21.)-6.),abs(abs(minor-12.)-5.));
    float wheel=(1.-smoothstep(1.,4.,rut))*(1.-smoothstep(-6.,0.,r));
    vec3 stones=mix(vec3(.314,.305,.28),vec3(.536,.507,.459),variation*.52+noise.r*.48);
    stones*=1.-.29*seam-.15*wheel+.26*grit1+.24*curb;
    stones+=vec3(.063,.056,.044)*smoothstep(.25,.41,e.x)*(1.-seam);
    float avenue=1.-smoothstep(802.,858.,q.x);
    float rail=abs(abs(q.y-17.)-4.89);
    float edge=1.-smoothstep(0.,11.,abs(r+1.8)+noise.b*4.);
    float drain=length(vec2(mod(q.x+12.,97.)-48.5,q.y-53.));
    float stain=clamp(.71*noise.g+.32*noise.r+.42*grit1,0.,1.);
    stones*=.83+.32*stain-.26*edge-.19*(1.-smoothstep(.64,3.3,rail))*avenue;
    stones+=vec3(.033,.046,-.013)*edge*noise.g;
    float stripe=(1.-smoothstep(3.1,3.56,abs(q.x-486.)))*(1.-smoothstep(48.,52.,q.y))
        *step(3.,mod(q.y+1.5,7.1))*smoothstep(.31,.79,stain+grit1);
    stones+=vec3(.21,.19,.137)*stripe;
    float aa=clamp(fwidth(rail)*.63,.075,1.7);
    stones=mix(stones,vec3(.124,.112,.108),avenue*(1.-smoothstep(.63-aa,.8+aa,rail)));
    stones+=vec3(.44,.414,.38)*avenue*(1.-smoothstep(.18-aa,.24+aa,rail));
    float rim=smoothstep(2.2,2.38,drain)-smoothstep(2.49,2.71,drain);
    stones=mix(stones,vec3(.18,.167,.142)+rim*.21+.031*sin(q.x*6.6),1.-smoothstep(2.65,2.91,drain));
    vec3 yard=mix(old,vec3(.421,.372,.293)*(.72+.59*noise.b),ward*.58*(1.-smoothstep(.07,.33,wet)));
    float track=(1.-smoothstep(42.,76.,q.y+noise.g*11.))*(1.-ward);
    vec3 dirt=vec3(.463,.392,.297)*(.76+.48*noise.g+grit1-.14*wheel);
    return mix(mix(yard,dirt,track),stones,hard);
}
uniform sampler2D sightMap,bedMap;
uniform vec3 sightScale;
void main(){
    vec2 p=world.xy;
    vec3 raw=mapInk(p);
    float sight=sightScale.z>.5?texture2D(sightMap,p*sightScale.xy).r:1.;
    vec3 A=grit(p*.00067);
    vec2 bend=p+15.*(A.gb-.5);
    vec3 B=grit(bend*.0025);
    vec3 C=grit((bend+(B.rg-.5)*5.)*.0082);
    vec3 D=grit(p*.023);
    float coast=props.x+.077*(B.r-.5)+.067*(C.g-.5)+.034*(D.b-.5);
    if(bellford>.5)coast=mix(coast,props.x,.79);
    float water=smoothstep(.292,.53,coast);
    float lava=smoothstep(.16,.71,props.y);
    vec3 N=normalize(normal);
    vec3 V=eyeRay();
    float light=shadeSun(vec3(p,local.z),N);
    float footprint=max(length(dFdx(p)),length(dFdy(p)));
    float nearField=1.-smoothstep(.62,2.58,footprint);
    // Open water is opaque to the terrain material pass. Seabed and
    // submerged geometry are composited separately with wave transmission.
    vec3 outColor=vec3(0.);
    vec3 n=N;
    float grass=0.;
    vec3 shore=vec3(0.);
    // No shore pigment survives beyond the last coastal blend.
    if(coast<.578){
    vec2 warp=p+1.89*(C.gb-.5)+.68*(D.rb-.5);
    vec4 micro=texture2D(strata,warp/218.);
    vec4 scree=texture2D(strata,mat2(.86,.51,-.51,.86)*p/491.);
    vec4 sandFine=texture2D(strata,p/98.);
    float quilt=.33*(C.b-.5)+.19*(D.g-.5)+.24*(micro.b-.5);
    float cold=smoothstep(.575,.93,rgb.g+.22*quilt);
    float sand=1.-smoothstep(.059,.434,rgb.g+.63*quilt);
    grass=smoothstep(.11,.787,rgb.b+quilt+.21*(D.r-.5)+.21*(B.r-.5));
    float basalt=smoothstep(.135,.78,props.z+.61*quilt);
    float broad=dot(vec3(A.r,B.r,C.r),vec3(.46,.30,.24));
    float scrub=smoothstep(.235,.79,broad+.14*(C.g-.5)+.08*(D.r-.5));
    // Kilometre-scale colour groups and tilted, wind-cut beds. Keep the
    // existing soil classes and surface height in lockstep with pathing.
    float belt=.54*A.g+.31*B.r+.15*C.g;
    float wash=smoothstep(.29,.65,belt+.065*(D.b-.5));
    float basin=(1.-smoothstep(.445,.61,belt+.072*(micro.a-.5)))*smoothstep(.74,.98,N.z);
    vec3 dunes=mix(vec3(.469,.383,.287),vec3(.75,.639,.478),.47*scrub+.53*wash);
    dunes+=vec3(.072,.075,.075)*smoothstep(.51,.78,B.g+.15*C.b);
    float beach=smoothstep(.015,.24,coast+.067*(B.g-.48))*(1.-basalt*.86);
    float darken=smoothstep(.22,.415,coast);
    float ridge=cos(dot(p,vec2(.32,.65))+A.b*16.+B.r*5.+C.y*.72);
    shore=mix(dunes*(.924+.045*ridge+.184*(D.b-.5)),vec3(.763,.781,.799),cold);
    shore=mix(shore,vec3(.413,.337,.241),.72*darken*(1.-cold));
    if(water<1.){
    float reliefMix=clamp(.42+.39*basalt+.22*(1.-N.z)+.25*nearField+.17*(1.-basin),.35,1.);
    float talus=clamp(.62*basalt+.35*smoothstep(.45,.685,B.g*.64+.36*A.y)+.33*scrub,0.,1.);
    float clay=(1.-max(max(sand,grass),max(basalt,cold)));
    vec2 fine=(micro.rg-.5)*(.65+.65*talus)+(sandFine.rg-.5)*.35+(scree.rg-.5)*(.23+.92*talus);
    n=normalize(N+vec3(reliefMix*(fine+.14*(C.bg-.5)+(.12+.29*basalt)*(D.gb-.5)),0.));
    float nl;
    float occlusion=.656+.344*rgb.r;
    vec3 grassy=mix(vec3(.151,.221,.157),vec3(.424,.438,.264),.61*scrub+.39*wash);
    grassy=mix(grassy,vec3(.18,.258,.16),.48*smoothstep(.25,.82,A.y));
    float dry=smoothstep(.51,.736,A.r+.23*(B.g-.5)+.15*(C.b-.5)+.09*(D.r-.5));
    grassy=mix(grassy,vec3(.429,.379,.254),dry*.77);
    grassy=mix(grassy,vec3(.134,.196,.139),basin*.37);
    float damp=smoothstep(.32,.68,.35*A.r+.41*B.g+.24*C.r+.24*(D.b-.5));
    vec3 mud=mix(vec3(.516,.452,.367),vec3(.29,.249,.195),damp);
    float vein=.57*(micro.a-.5)+.49*(scree.a-.5);
    float crack=clamp(.47+1.41*vein,0.,1.);
    vec3 base=mix(mud,grassy,grass);
    base=mix(base,dunes,sand);
    float drift=smoothstep(.4,.88,A.r+.25*B.g);
    base=mix(base,mix(vec3(.625,.691,.749),vec3(.886,.907,.914),drift),cold);
    float strataWave=sin(world.z*1.63+B.r*8.+C.b*1.8+D.g*.83);
    vec3 stone=mix(vec3(.298,.281,.256),vec3(.669,.616,.53),scrub);
    stone+=.041*strataWave+.138*(D.g-.5);
    stone=mix(stone,grassy,.34*smoothstep(.82,.968,N.z)*smoothstep(.42,.72,C.r));
    base=mix(base,stone,basalt);
    base=mix(base,shore,beach);
    float grain=.166*(C.g-.5)+.143*(D.g-.5)+.51*(micro.b-.5)+.31*(sandFine.b-.5)+(.22+.47*talus)*(scree.b-.5);
    base*=.94+.12*broad+grain*(.49+.35*nearField+.24*basalt-.22*cold)+(crack-.47)*(.18+clay*.75+basalt*.64);
    base+=vec3(.094,.082,.071)*smoothstep(.64,.87,micro.b)*talus;
    // Worn hinges, broken strata and wind ripples live in world space.
    // Filter the fine bands before they become subpixel lines at travel zoom.
    float deposit=smoothstep(.32,.71,C.g*.58+micro.a*.42);
    float granite=smoothstep(.044,.244,1.-N.z)*(.33+.67*basalt);
    float drainage=(1.-smoothstep(.01,.083+footprint*.013,abs(scree.a-.48+.183*(C.r-.5))))*deposit;
    vec2 driftUV=mat2(.735,.678,-.678,.735)*p;
    float dunePhase=driftUV.y*1.317+6.*B.b+2.4*C.g+.83*D.r;
    float ripples=sin(dunePhase)+.24*sin(2.*dunePhase+.62);
    float windward=sand*(1.-basalt)*nearField*smoothstep(.32,.72,micro.a+.17*B.g);
    float bed=cos(world.z*2.41+B.g*5.41+C.b*1.83);
    base*=1.+.061*ripples*windward+.086*bed*granite-.167*drainage*nearField*(.47+clay+.55*granite);
    base+=vec3(.071,.066,.057)*granite*smoothstep(.26,.79,bed)*scree.b;
    float meadow=grass*(1.-sand)*(1.-cold)*max(0.,1.-beach);
    float low=clamp(1.-rgb.r,0.,1.);
    base=mix(base,base*vec3(.68,.776,.565),meadow*clamp(.56*low+.31*deposit,0.,1.));
    base+=vec3(.106,.081,.019)*meadow*dry*smoothstep(.51,.696,D.g)*nearField;
    // Soft, isolated glints in damp indentations. Keep roads, lava, shore
    // and orders separate; only the material normal takes this extra relief.
    // Blend a second, rotated sample domain. Fine clasts have an illuminated
    // edge and a shaded foot; bare soil gives way to moss inside damp hollows.
    vec2 bedUV=mat2(.604,.797,-.797,.604)*(p+4.1*(A.xy-.5));
    vec4 gravel=texture2D(bedMap,bedUV/113.+.0037*(D.bg-.5));
    float rockMix=smoothstep(.35,.73,.44*B.g+.38*scree.a+.27*C.g);
    float screeWeight=smoothstep(.24,.77,rockMix)*(.28+.69*basalt+.39*clay+.31*beach+.18*grass);
    vec2 ridges=mat2(.604,-.797,.797,.604)*(gravel.rg*2.-1.);
    float fractured=smoothstep(.158,.58,rockMix+.29*basalt-.24*grass);
    float shale=smoothstep(.113,.58,gravel.a)*fractured*(1.-cold*.81);
    vec3 ochre=mix(vec3(.277,.252,.217),vec3(.651,.605,.512),gravel.b);
    base=mix(base,ochre,(.55-.21*sand)*shale);
    base*=1.-.28*fractured*max(0.,.52-gravel.b);
    float pebble=smoothstep(.492,.773,gravel.a+.16*(gravel.b-.5))*nearField;
    float gritSlope=dot(ridges,sun.xy);
    base*=1.+screeWeight*(pebble*(.13+.124*gritSlope)-.102*(1.-pebble)+.23*(gravel.b-.5));
    n=normalize(n+vec3(ridges*(screeWeight*.42+.36*shale)*(.42+.58*nearField),0.));
    float lichen=meadow*smoothstep(.31,.82,gravel.a+.21*(D.g-.5)+.13*(B.b-.5));
    base=mix(base,base*vec3(.674,.825,.631),lichen*(.32+.64*damp));
    float weathered=smoothstep(.3,.74,deposit*.43+rockMix*.46+C.r*.16);
    vec3 clayShift=mix(vec3(1.049,.972,.866),vec3(.796,.839,.811),weathered);
    base*=mix(vec3(1.),clayShift,.735*clamp(sand+clay+beach,0.,1.));
    float seep=smoothstep(.251,.42,coast+.015*sin(seconds*.94+3.19*B.b)+.022*(D.r-.51));
    base*=1.-.187*seep*beach;
    float facet=smoothstep(.019,.28,1.-N.z);
    vec2 strataUV=vec2(dot(p,vec2(.362,.244)),world.z*2.32+4.*C.g);
    vec4 escarpment=texture2D(bedMap,strataUV/273.);
    float seam=smoothstep(.22,.57,escarpment.a);
    float eroded=facet*(.38+.54*basalt+.15*rockMix);
    base=mix(base,stone*(.641+.78*escarpment.b),eroded*seam);
    base*=1.-eroded*(.21-.18*seam);
    base*=1.+(.43*(escarpment.b-.5)+.27*(escarpment.a-.5))*facet;
    n=normalize(n+vec3((escarpment.rg-.5)*facet*.77,0.));
    float puddle=smoothstep(.48,.865,damp*.43+low*.46+micro.a*.29)
        *clay*(1.-beach)*smoothstep(.95,1.,N.z);
    n=normalize(n+vec3(vec2(-.043,.066)*windward*cos(dunePhase)+granite*(scree.rg-.5)*.28,0.));
    n=normalize(mix(n,N,.82*puddle));
    base*=1.-puddle*.159;
    // Unconsolidated grit gathers along the margins of wind streaks. Smooth
    // troughs and broken stone on ridges give the eye a larger scale reference.
    float loose=(1.-max(basalt,beach))*(1.-cold)*smoothstep(.82,.98,N.z);
    float lip=1.-smoothstep(.008,.055+.002*footprint,abs(belt-.48+.029*(gravel.g-.5)));
    float ripple=sin(dot(p,vec2(.287,.613))+6.2*A.g+2.69*B.g+.87*C.b);
    float fines=loose*(.38+.62*basin)*sand;
    base=mix(base,dunes*(.933+.081*wash+.036*ripple+.18*(micro.b-.5)),.53*fines);
    base*=1.+loose*(.106*(wash-.5)-.058*basin+.089*lip*(.16+gravel.b));
    n=normalize(mix(n,N,.48*fines+.13*basin*grass));
    if(bellford>.5)base=paving(p,base,coast,B,grain);
    // Retain displaced plateaus and add near-field relief to the
    // exposed soil. Reuse the existing strata and gravel taps.
    float apron=(1.-water)*(1.-lava)*(1.-smoothstep(.23,.55,coast));
    float gouge=clamp(sourceUV.x+.71*sourceUV.x*quilt,0.,1.);
    float scar=clamp(sourceUV.y*(1.+.39*(micro.a-.5)+.49*quilt),0.,1.);
    float rimBand=smoothstep(.095,.35,scar)*(1.-smoothstep(.36,.67,scar));
    float dirtBand=smoothstep(.024,.218,scar+quilt*.19);
    float charcoal=smoothstep(.409,.921,scar);
    float reclaim=smoothstep(.34,.688, .47*A.g+.33*B.b+.2*C.r);
    float weather=1.-.42*reclaim;
    vec3 loam=mix(vec3(.13,.107,.082),vec3(.32,.224,.142),clamp(.38+grain+.41*sand,0.,1.));
    vec3 exposed=mix(loam,vec3(.112,.099,.082)*(.88+.71*grain),charcoal);
    base=mix(base,loam,apron*clamp(gouge*.44+drainage*gouge*.33,0.,.73));
    base=mix(base,exposed,weather*apron*dirtBand*(.192+.647*charcoal));
    base+=vec3(.152,.126,.084)*apron*rimBand*(.36+.82*gravel.g);
    base*=1.+apron*(-.28*min(sourceUV.x,0.)+.137*(B.g-.5)+.25*grain*rimBand);
    // Recesses collect moisture while their exposed rims catch the sun.
    damp=max(damp,apron*gouge*.67);
    float mineral=nearField*(1.-puddle)*(1.-water)*(1.-cold*.76);
    float rift=smoothstep(.52,.86,.48*micro.a+.34*gravel.a+.18*D.b);
    vec2 grainN=(micro.rg-.5)*.185+(gravel.rg-.5)*(.054+.179*rift);
    n=normalize(n+vec3(grainN*mineral*(1.+.91*rimBand+.26*gouge),0.));
    nl=max(0.,dot(n,sun));
    vec3 bounce=mix(vec3(.058,.042,.026),vec3(.028,.046,.077),smoothstep(.24,.98,n.z));
    outColor=base*(indirect+direct*nl*light+bounce*(1.-nl*light))*occlusion;
    outColor*=1.+mineral*((rift-.27)*.117-.084*(1.-micro.a)-.061*drainage);
    outColor+=vec3(.073,.064,.049)*pebble*mineral*nl*light*rift;
    float spec=pow(max(0.,dot(n,normalize(V+sun))),32.);
    outColor+=direct*light*spec*(clay*damp*.173+.021+darken*.079+puddle*.28+gouge*apron*.109);
    // A damp foreshore reflects the same blue sky as the adjacent waves.
    float film=beach*seep*(1.-basalt)*(.48+.52*B.r);
    outColor+=vec3(.125,.177,.208)*film*(.26+spec+.81*(1.-max(dot(n,V),0.)));
    outColor=mix(outColor,vec3(brightness(outColor)),.079+.048*sand);
    }
    }
    float transmission=0.;
    if(water>.002){
        // A broad wind field carries three wave trains. Long crests stay coherent
        // over the length of a ship. Fine capillaries fade with the pixel footprint.
        vec2 wind=mat2(.863,-.505,.505,.863)*p;
        vec3 gust=grit(wind*.00145+vec2(-.009,.0021)*seconds);
        vec2 wuv=wind+vec2(6.75,3.65)*(gust.rg-.5);
        vec3 w1=grit(wuv*vec2(.00321,.00123)-seconds*vec2(.013,.002));
        vec3 w2=grit(wuv.yx*vec2(.00331,.0073)+seconds*vec2(.0035,-.017));
        vec3 w3=grit(wuv*vec2(.0076,.0147)+vec2(-.024,.007)*seconds);
        vec3 ph=vec3(.139*wuv.x+.043*wuv.y-1.79*seconds+2.67*gust.r+1.1*w1.g,
                   .228*wuv.x-.106*wuv.y-2.61*seconds+2.5*w1.g+1.6*gust.b,
                   .217*wuv.y+.38*wuv.x-3.69*seconds+2.17*w1.b);
        vec3 bands=sin(ph);
        vec3 roll=cos(ph);
        vec2 slope=vec2(.061,.028)*roll.x+vec2(.045,-.031)*roll.y+vec2(.032,.024)*roll.z;
        slope+=.216*(w1.gb-.5)+.151*(w2.bg-.5)+(.044+.077*nearField)*(w3.rg-.5);
        vec3 wn=normalize(vec3(N.xy*.73+slope,1.));
        float incidence=clamp(dot(wn,V),0.,1.);
        float fres=.046+.75*pow(1.-incidence,3.27);
        float upper=clamp(.51+.24*bands.x+.162*bands.y+.103*bands.z,0.,1.);
        vec3 look=reflect(-V,wn);
        vec2 skyUV=look.xy/(.63+max(.03,look.z))*.16+p*.000119+seconds*vec2(-.0021,.00135);
        float vapor=smoothstep(.32,.7,grit(skyUV).r*.56+grit(skyUV*2.47).b*.44);
        vec3 sky=mix(vec3(.68,.787,.821),vec3(.157,.338,.55),smoothstep(.0,.87,look.z));
        sky=mix(sky,vec3(.78,.809,.85),vapor*.58);
        float skin=clamp(1.63*(.973-coast)+.329*(A.x-.5)+.208*(B.r-.5),0.,1.);
        float shoal=smoothstep(.06,.89,skin);
        vec3 deep=mix(vec3(.018,.109,.171),vec3(.044,.239,.273),gust.r*.77+.16*A.y);
        vec3 lagoon=mix(vec3(.051,.347,.363),vec3(.189,.493,.413),clamp(.68*A.r+.31*C.b,0.,1.));
        vec3 sea=mix(deep,lagoon,shoal)*(.78+.27*upper+.169*w2.x);
        sea=mix(sea,shore,(1.-smoothstep(.32,.578,coast))*.31);
        sea+=vec3(.012,.051,.049)*smoothstep(.6,1.,upper);
        sea=mix(sea,sky,clamp(fres+.047+.073*max(0.,wn.y),0.,.819));
        float sdot=clamp(dot(wn,normalize(V+sun)),0.,1.);
        float narrow=pow(sdot,347.)*(.414+.783*w3.g);
        float broadSun=pow(sdot,39.);
        float fold=smoothstep(.46,.93,upper)*smoothstep(.15,.74,w1.r+.29*w2.b);
        float glitter=pow(sdot,617.)*smoothstep(.16,.76,w3.r)*nearField;
        // Break up mirror glare in the wind band so a dark hull remains
        // legible against the sun, with only the smallest facets at white.
        float window=smoothstep(.18,.80,.67*w2.g+.33*w1.b);
        float reflectionBand=narrow*(.238+.245*window)+broadSun*.061;
        float pinprick=glitter*(.17+.68*smoothstep(.54,.78,w3.b));
        float windLine=smoothstep(.28,.91,gust.g*.59+.41*w1.r);
        float sheen=pow(max(0.,dot(look,normalize(vec3(-.31,-.59,.74)))),6.);
        vec3 horizon=mix(vec3(.295,.406,.469),sky,smoothstep(-.12,.67,look.z));
        sea=mix(sea,horizon,(.055+.118*windLine)*(.7+.45*upper));
        sea+=direct*(reflectionBand+pinprick+.067*sheen*(.28+windLine)*(.42+w2.b));
        sea+=vec3(.017,.075,.071)*fold*(.23+.77*shoal);
        // Subsurface light on the shore follows two crossing wave trains.
        float caustic=1.-smoothstep(.012,.159+footprint*.018,abs(bands.x*.45+bands.y*.32+w3.r-.53));
        sea+=vec3(.068,.11,.089)*shoal*caustic*nearField*(.31+.69*upper);
        if(flashCount>0)sea+=flashLight(wn,sea)*(.46+.78*fres+.27*upper);
        // Advancing wash, receding filtered lace, and broken offshore whitecaps.
        float pulse=.5+.5*sin(.96*seconds+3.88*gust.g+1.34*w1.r);
        float coastD=coast+.053*(w2.g-.5)+.071*(w1.b-.5)+.014*bands.z;
        float bore=coastD-.53+.108*pulse;
        float strand=1.-smoothstep(.008,.027+.028*w3.x+footprint*.00045,abs(bore));
        float veil=1.-smoothstep(.008,.083,abs(bore-.068));
        float wakeMask=smoothstep(.351,.756,.41*w1.g+.47*w2.b+.26*w3.g);
        float surf=(strand*(.327+.665*wakeMask)+.436*veil*wakeMask)*(.54+.4*pulse);
        float cap=smoothstep(.799,.993,upper+.09*(gust.b-.5))*smoothstep(.51,.83,w3.b*.51+w2.r*.58);
        float froth=1.-smoothstep(.005,.051+footprint*.0004,abs(bore-.129+.032*bands.y));
        float lace=smoothstep(.47,.73,.52*w3.b+.43*w2.g+.15*w1.b);
        float feather=smoothstep(.42,.71,w1.g*.34+w3.r*.66);
        float white=fold*windLine*smoothstep(.633,.83,w2.b+.16*(w3.g-.5));
        float foam=clamp(surf*(.73+.42*feather)+cap*.38+white*.28+froth*lace*(.33+.31*(1.-pulse)),0.,.94);
        sea=mix(sea,vec3(.822,.913,.891),foam);
        sea*=.41+light*.59;
        float trans=mix(.164,.646,shoal);
        transmission=water*trans*(1.-clamp(fres+foam+reflectionBand+.37*pinprick,0.,1.))
             *smoothstep(.19,.95,sight)*(.54+.46*light);
        // Only change transmission over the visible 3D silhouette. The front
        // of the wave, command ink, terrain, sight and bridges still occlude it.
        vec2 k=gl_FragCoord.xy-keelRect.xy;
        if(keelRect.z>0. && all(greaterThanEqual(k,vec2(0.))) && all(lessThan(k,keelRect.zw))){
            float a=texture2D(keelMap,k*keelTexel).a;
            bool selected=a<.5;
            float hull=clamp(((selected?127.:255.)-a*255.)/127.,0.,1.);
            if(hull>.001){
                float clarity=clamp(.735+.114*(w1.g-.5)+.087*(w2.r-.5)-.27*foam
                    -.125*fres-.095*clamp(reflectionBand+.49*pinprick,0.,1.),.49,.815);
                float clearPath=water*clarity*smoothstep(.19,.95,sight)*(.72+.28*light);
                transmission=mix(transmission,max(clearPath,transmission),hull);
                vec2 dk=keelTexel;
                vec2 uv=k*dk;
                vec2 span=vec2(dk.x,0.);
                vec2 rise=vec2(0.,dk.y);
                float edge=max(max(texture2D(keelMap,uv-span).a,texture2D(keelMap,uv+span).a),
                               max(texture2D(keelMap,uv-rise).a,texture2D(keelMap,uv+rise).a));
                float rim=clamp((edge-a)*(selected?1.:255./127.),0.,1.);
                if(selected){
                    float line=hull*smoothstep(.08,.82,rim);
                    sea=mix(sea,vec3(.405,.968,.668),line);
                    transmission*=1.-.94*line;
                }else sea+=vec3(.113,.331,.379)*rim;
            }
        }
        outColor=mix(outColor,sea,water);
    }
    if(lava>.0)outColor=mix(outColor,raw*vec3(1.39,1.26,.92)*(.8+.38*C.r)+vec3(.27,.05,0.)*B.g,lava);
    if(flashCount>0&&water<1.)outColor+=flashLight(n,outColor)*(.94*(1.-water));
    outColor*=sight;
    // Reapply just the change from the original drawing pass, at the
    // undistorted coordinate. No neighbour samples of the overlay are used.
    vec2 source=(p-tileRect.xy)*tileRect.zw;
    vec3 over=texture2D(overlays,vec2(source.x,1.-source.y)).rgb;
    vec3 change=over-raw;
    float mask=clamp(max(max(abs(change.r),abs(change.g)),abs(change.b))*1.24,0.,1.);
    // Native additive flashes can saturate red on bright sand. Apply the
    // warm light in linear proportions, keeping green command strokes intact.
    float flash=smoothstep(.68,.96,over.r)*smoothstep(.0,.13,change.g)*smoothstep(-.08,.04,change.r);
    // Keep the native command overlay's original classification even if
    // a green command stroke crosses entirely open water.
    if(coast>=.578&&change.g-max(change.r,change.b)>.025){
        vec2 warp=p+1.89*(C.gb-.5)+.68*(D.rb-.5);
        float quilt=.33*(C.b-.5)+.19*(D.g-.5)+.24*(texture2D(strata,warp/218.).b-.5);
        grass=smoothstep(.11,.787,rgb.b+quilt+.21*(D.r-.5)+.21*(B.r-.5));
    }
    float spill=smoothstep(.025,.21,change.g-max(change.r,change.b))*(1.-smoothstep(.26,.52,mask))*(1.-grass);
    change=mix(change,vec3(.88,.73,.42)*max(0.,brightness(change)),spill);
    // Neutral dust mixed onto the old vivid grass can have a magenta
    // *difference* even though the composited colour was grey. Rebuild its
    // luminance response on the new soil. Keep coloured orders and flashes.
    float antiGreen=min(change.r,change.b)-change.g;
    float neutral=grass*(1.-water)*smoothstep(.009,.06,antiGreen)
        *(1.-smoothstep(.16,.41,mask))*(1.-flash)
        *(1.-smoothstep(.039,.2,max(over.r,over.b)-over.g));
    vec3 dustResponse=vec3(1.02,.976,.898)*brightness(change);
    change=mix(change,dustResponse,neutral);
    vec3 lit=mix(outColor+change,outColor+vec3(1.,.78,.38)*max(change.r,change.g),flash);
    // Gentle lights reflect off the sea without tinting a disc of water.
    // Full-contrast command markers and wake crests remain visible.
    float reflection=water*(1.-smoothstep(.16,.39,mask))*smoothstep(.01,.09,min(change.r,change.g));
    vec3 sheen=outColor*(1.+max(change.r,change.g)*.62);
    outColor=mix(outColor,mix(mix(lit,over,mask*(1.-spill)*(1.-neutral)),sheen,reflection),smoothstep(.14,.57,sight));
    gl_FragColor=vec4(grade(outColor),1.-transmission*(1.-smoothstep(.015,.25,mask)));
}
