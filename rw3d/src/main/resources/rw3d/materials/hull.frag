uniform sampler2D unitAtlas;
uniform float previewSize,wrecked;
uniform vec2 immersion,shieldCoat;
uniform float finish,wire,apron;
uniform vec3 motorFinish;
uniform vec3 sourcePaint;
varying vec4 plateUV;
// In the turntable only, draw a recessed concrete work platform.
vec3 platform(){
    vec2 q=world.xy/previewSize;
    if(apron>.5){
        vec2 st=q*2.92+vec2(.13,.41);
        vec3 cell=grit((floor(st)+vec2(.5,3.))*.069);
        vec3 a=grit(q*.71),b=grit(q*2.9),c=grit(q*11.8);
        vec2 g=abs(fract(st+.5+(b.gb-.5)*.004)-.5);
        float d=min(g.x,g.y);
        float soil=max(0.,.68-a.r)*.21;
        float seam=(1.-smoothstep(0.,.008,d))*(.39+.34*b.g);
        float stone=.622+(cell.x-.5)*.21+(a.x-.5)*.18+(a.y-.5)*.19+(b.y-.5)*.135+(c.y-.5)*.119;
        stone-=smoothstep(.71,.85,b.z)*.146+smoothstep(.72,.89,c.g)*.147;
        float scuff=1.-smoothstep(.001,.011,abs(abs(q.x)-.134+.024*q.y));
        stone*=1.-scuff*(1.-smoothstep(.37,.84,c.g))*.142;
        vec3 floorTone=vec3(.994,.952,.877)*stone*(1.-seam-soil);
        float shade=shadeSun(world,vec3(0.,0.,1.));
        return floorTone*mix(vec3(.319,.357,.411),vec3(1.014,1.01,1.),shade)*(1.-.46*exp(-dot(q,q)*44.));
    }
    float r=length(q);
    vec2 st=q*6.;
    vec2 p=abs(fract(st)-.5);
    float border=max(p.x,p.y);
    float fw=clamp(length(fwidth(st)),.002,.18);
    float line=smoothstep(.483-fw*.51,.494+fw*.32,border);
    float bolts=1.-smoothstep(.011,.021+fw*.26,length(p-vec2(.434)));
    float dust=cloud(st*.146)+.22*cloud(st*1.63);
    vec3 steel=mix(vec3(.103,.139,.161),vec3(.245,.289,.309),(1.-smoothstep(.08,.82,r)));
    steel*=.883+.21*dust-.29*line-.38*bolts;
    float rim=1.-smoothstep(.001,.004+fw*.05,abs(r-.392));
    float t=atan(q.y,q.x)*11.459156;
    float dash=(1.-smoothstep(.29,.38,abs(fract(t)-.5)))*(1.-smoothstep(.002,.005+fw*.016,abs(r-.412)));
    steel+=vec3(.114,.137,.135)*rim+vec3(.42,.32,.19)*dash;
    float contact=1.-.42*exp(-r*r*23.);
    float sunlit=shadeSun(world,vec3(0.,0.,1.));
    return steel*contact*(.416+.584*sunlit);
}
float diveWeight(){
    return clamp(immersion.x-(immersion.x>3.5?4.:2.),0.,1.);
}
vec3 underwater(vec3 value){
    float d=max(0.,immersion.y-world.z);
    float submerge=smoothstep(.0,3.,d);
    float caustic=1.-smoothstep(.005,.078,abs(grit(world.xy*.007+seconds*vec2(.005,-.006)).r+
        grit(world.yx*.005+seconds*vec2(-.008,.005)).g-.985));
    if(immersion.x>1.5){
        // Preserve the seam contrast and paint under a cool moving light field.
        // Depth changes continuously even when the conning tower breaks the surface.
        float down=diveWeight();
        float rim=1.-clamp(abs(dot(normalize(normal),eyeRay())),0.,1.);
        float luma=brightness(value);
        float deck=smoothstep(-.06,.88,normalize(normal).z);
        // Low detail skips the depth shadow pass; keep the unshadowed
        // deck from washing out to white below the waves.
        vec3 steel=max(value*(skyPass<.5?.78:1.62)-vec3(.024),vec3(0.));
        vec3 lit=steel*vec3(.72,1.06,1.13)+vec3(.012,.038,.056);
        lit+=vec3(.085,.174,.194)*deck*(.55+.45*smoothstep(.035,.22,luma));
        lit+=vec3(.046,.087,.093)*smoothstep(.035,.12,luma);
        lit+=vec3(.061,.148,.16)*caustic*(.36+.76*luma);
        lit+=vec3(.062,.178,.226)*rim*rim;
        vec3 deep=mix(vec3(.01,.07,.108),lit,.79+.21*exp(-d*.035));
        return mix(value,deep,max(submerge,down*.74));
    }
    vec3 filtered=value*vec3(.25,.66,.72)+vec3(.007,.024,.029)+caustic*vec3(.05,.082,.081);
    return mix(value,mix(vec3(.013,.072,.091),filtered,exp(-d*.049)),submerge);
}
float hullOpacity(){
    if(immersion.x<1.5)return 1.;
    float d=immersion.y-world.z;
    // Store the selection bit and seven bits of hull coverage in the
    // underwater pass. Alpha 255 remains the untouched bottom.
    float cover=smoothstep(-1.35,1.6,d)*diveWeight();
    return ((immersion.x>3.5?0.:128.)+127.*(1.-cover))/255.;
}
vec3 coat(vec3 surface,vec3 N,vec3 V){
    if(shieldCoat.x<=0.)return surface;
    float f=1.-clamp(abs(dot(N,V)),0.,1.);
    float rim=f*f*(.55+.45*f);
    // The surface and the outer shell use the same linear charge scale.
    float veil=(.022+.110*rim)*shieldCoat.x;
    float impact=.60*shieldCoat.y;
    vec3 blue=vec3(.065,.47,1.);
    vec3 base=surface*(1.-veil*.54)+blue*veil;
    return base+impact*(vec3(.006,.027,.052)+vec3(.019,.057,.088)*rim);
}
void main(){
    if(wire>.5){gl_FragColor=vec4(.065,.099,.127,1.);return;}
    if(props.b>3.0){
        float heat=smoothstep(-18.,-3.,local.z);
        vec3 plasma=mix(vec3(.84,.113,.021),vec3(1.,.84,.373),heat);
        gl_FragColor=vec4(plasma,1.);return;
    }
    if(abs(props.b-1.73)<.006){
        vec3 marker=rgb*(.79+.13*max(0.,normal.z));
        gl_FragColor=vec4(grade(marker),1.);return;
    }
    if(props.b<-.5){gl_FragColor=vec4(platform(),1.);return;}
    vec3 N=normalize(normal),V=eyeRay();
    if(props.b>2.01&&props.b<2.96){
        vec2 uv=abs(N.z)>.62?world.xy:(abs(N.x)>.62?world.yz:world.xz);
        vec3 dirt=grit(uv*.0027);
        float fine=grit(uv*.021).b;
        float kind=floor((props.b-2.)*10.+.4);
        vec3 albedo=rgb;
        float light=shadeSun(world,N);
        if(kind<4.5){
            vec2 size=kind<1.5?vec2(3.85,1.53):kind<2.5?vec2(2.21,2.61):kind<3.5?vec2(6.15,3.):vec2(2.07,5.75);
            vec2 q=uv/size;
            if(kind==2.)q=abs(N.x)>.1?world.yx/size:world.xy/size;
            q.x+=mod(floor(q.y),2.)*.5;
            vec2 cell=fract(q);
            float s=fract(sin(dot(floor(q),vec2(25.72,61.9)))*321.27);
            float seam=smoothstep(.409,.498,max(abs(cell.x-.5),abs(cell.y-.5)));
            albedo*=.81+.29*s+.24*(fine-.5)+.33*(dirt.g-.5)-.26*seam;
            albedo+=vec3(.04,.037,.023)*(1.-smoothstep(.046,.157,cell.y));
        }else albedo*=.78+.34*dirt.g+.26*(fine-.48);
        // Water marks under sills and soot in exposed rooms.
        if(kind==8.||kind==1.||kind==3.||kind==9.){
            vec2 faceUV=vec2(uv.x*.013,uv.y*.0014);
            float run=smoothstep(.416,.757,grit(faceUV).b*.58+fine*.22+dirt.r*.2);
            float baseStain=1.-smoothstep(9.2,16.4,world.z+3.*dirt.r);
            albedo*=1.-.115*run-.22*baseStain;
            float spall=smoothstep(.62,.843,.5*dirt.b+.36*fine+.14*dirt.g);
            albedo=mix(albedo,vec3(.363,.265,.21),spall*(kind==8.?.62:.21));
            if(kind==9.)albedo*=.506+.34*dirt.g+.23*fine;
        }
        vec3 colour=albedo*(indirect+direct*max(0.,dot(N,sun))*light);
        if(kind==5.)colour+=vec3(.16,.201,.214)*(.34+.66*pow(1.-abs(dot(N,V)),2.));
        if(kind==6.)colour+=vec3(.49,.296,.087);
        if(kind==7.){
            vec2 canopy=world.xy+world.z*vec2(.61,.76);
            float leaflet=grit(canopy*.009).g;
            float scattered=smoothstep(.34,.71,leaflet*.72+fine*.28);
            colour=albedo*(.49+.53*max(0.,dot(N,sun)))*(.61+.42*light)*(.72+.73*scattered);
            colour+=vec3(.126,.121,.038)*scattered*scattered*light;
        }
        if(flashCount>0)colour+=flashLight(N,albedo)*.7;
        gl_FragColor=vec4(grade(colour),1.);return;
    }
    // The aircraft glass carries a dedicated material code, also packed by BookBake.
    // Use the geometric pane normal: tiny paint noise must never swim over a windscreen.
    if(props.b>.18&&props.b<.21){
        vec3 R=reflect(-V,N);
        float c=clamp(dot(N,V),0.,1.);
        float f=.068+.77*pow(1.-c,4.);
        vec2 q=plateUV.xy;
        float day=shadeSun(world,N);
        float h=smoothstep(-.14,.47,R.z+.12*R.x);
        float streak=1.-smoothstep(.018,.095,abs(R.z+.28*R.x-.367+.038*q.y));
        float band=1.-smoothstep(.01,.066,abs(R.z-.06+.073*R.y));
        vec3 sky=mix(vec3(.14,.132,.111),vec3(.426,.608,.736),h);
        vec3 coating=rgb*(.47+.32*q.y)+vec3(.012,.021,.031);
        float lip=smoothstep(.016,.104,min(min(q.x,1.-q.x),min(q.y,1.-q.y)));
        vec3 result=coating*(.63+.37*lip)*(.74+.26*day);
        result=mix(result,sky,clamp(.064+.22*h+f*.66,0.,.91));
        result+=vec3(.87,.947,1.)*(.16*streak+.071*band+.46*pow(max(0.,dot(R,sun)),120.))*(.45+.55*day);
        result*=.79+.21*smoothstep(.014,.071,min(q.y,1.-q.y));
        if(flashCount>0)result+=flashLight(N,result)*1.18;
        result=coat(result,N,V);
        if(immersion.x>.5)result=underwater(result);
        gl_FragColor=vec4(grade(result),hullOpacity());return;
    }
    // Small rock outcrops use world-space layers. The markings continue
    // across the round shoulder, even between neighbouring stones.
    if(props.g<.08&&props.b>.005&&props.b<.02){
        vec2 p=world.xy+world.z*vec2(.49,.87);
        vec3 a=grit(p*.006),b=grit(p*.041);
        vec3 w=N*N;w/=dot(w,vec3(1.));
        vec4 grain=texture2D(strata,world.xy/96.)*w.z+texture2D(strata,world.yz/88.)*w.x+texture2D(strata,world.xz/97.)*w.y;
        float t=world.z*.91+dot(world.xy,vec2(.154,-.067))+a.r*3.4+b.g*.61;
        float vein=pow(.5+.5*sin(t*1.7),7.);
        vec3 nn=normalize(N+.34*(b.rgb-.5)+.22*(a.bgr-.5)+vec3(grain.rg-.5,grain.a-.5)*.74);
        vec3 pigment=rgb*mix(vec3(.794,.758,.74),vec3(1.08,1.06,1.041),a.g);
        pigment*=.822+.21*b.r+.079*sin(t)+.121*vein+.72*(grain.b-.5)+.94*(grain.a-.5);
        vec3 sunlit=indirect*(.69+.31*N.z)+direct*max(0.,dot(nn,sun))*shadeSun(world,nn);
        gl_FragColor=vec4(grade(pigment*sunlit),1.);
        return;
    }
    // Thin vegetation has no metal wear, baked plate light, or self emission.
    // Wrap sunlight through the back face and retain a cool shadow at the root.
    if(props.b>=.97 && props.g<.09){
        float light=shadeSun(world,vec3(0.,0.,1.));
        float lit=dot(N,sun);
        float soft=.19+.62*max(0.,lit)+.34*max(0.,-lit);
        float root=smoothstep(-.25,4.4,local.z);
        vec3 leafTone=mix(rgb,vec3(brightness(rgb)),.22)*vec3(.85,.949,1.029);
        vec3 canopy=leafTone*(indirect*.94+light*direct*soft)*(.752+.29*root);
        canopy+=vec3(.092,.085,.035)*light*max(-lit,0.)*root;
        canopy*=.47+smoothstep(0.,.15,brightness(mapInk(world.xy)))*.53;
        if(flashCount>0)canopy+=flashLight(N,canopy)*.61;
        gl_FragColor=vec4(grade(canopy),1.);return;
    }
    float joint=step(1.5,props.g);
    float partUnits=mix(1.,7.,joint);
    float partZ=local.z*partUnits+joint*6.;
    vec2 uv=(local.xy+local.z*vec2(.56,1.17))*partUnits;
    vec3 dirt=grit(uv*.016);
    vec3 speck=grit(uv*.0031+vec2(.23,.51));
    float baseOcclusion=mix(.642,1.,smoothstep(-.21,3.58,partZ));
    // Magnify the exact source grid only at close range. A narrow transition
    // retains panel boundaries without rendering aliased square steps at distance.
    vec2 p=sourceUV.xy-.5;
    vec2 dp=fwidth(p);
    vec2 f=fract(p);
    vec2 band=clamp(.16+.49*dp,.19,.5);
    vec2 sampleUV=floor(p)+smoothstep(.5-band,.5+band,f)+.5;
    vec4 ink=texture2D(unitAtlas,sampleUV/2048.);
    float top=step(.5,sourceUV.z);
    float side=step(sourceUV.z,-.5);
    vec3 face=normalize(cross(dFdx(world),dFdy(world)));
    face*=dot(face,N)<0.?-1.:1.;
    N=normalize(mix(N,face,.956*top));
    float light=shadeSun(world,N);
    float rough=clamp(props.g-2.*joint,.1,.98);
    vec3 under=mix(rgb,ink.rgb,.93*top);
    float team=mix(max(0.,props.r),ink.a,.92*top);
    vec3 base=mix(under,teamColor*(.36+brightness(under)*.93),team);
    float motor=clamp(motorFinish.x,0.,1.);
    float lacquer=0.;
    float darkFinish=0.;
    bool structure=motorFinish.x>1.5;
    if(motor>.01 && props.b<.1 && rough<.90){
        float y=brightness(under);
        float isMetal=smoothstep(.117,.32,y)*(1.-smoothstep(.47,.72,y));
        vec3 paint=mix(vec3(.983,.986,.916),vec3(1.016,1.,.803),motorFinish.y);
        float enamel=smoothstep(.138,.331,under.r-under.b);
        if(motorFinish.y< -1.)paint=vec3(.94,.995,1.074);
        vec3 coat=mix(under,y*paint,isMetal*(motorFinish.y< -1.?.292:.81-.66*enamel));
        if(sourcePaint.g>0.){
            // Transfer paint between value bands. Rubber, team trim, glass and
            // saturated components (copper, optics, running lights) keep their own finish.
            float chroma=max(under.r,max(under.g,under.b))-min(under.r,min(under.g,under.b));
            float mask=(1.-smoothstep(.222,.303,chroma))*(1.-team);
            mask*=smoothstep(.115,.225,y)*(1.-smoothstep(.665,.82,y));
            float grey=brightness(sourcePaint);
            darkFinish=1.-smoothstep(.21,.49,grey);
            float coverage=smoothstep(.194,.433,y);
            float exposed=step(props.r,-.5);
            vec3 shadow=vec3(.964,.976,.987)*y*.84;
            vec3 topcoat=sourcePaint*(.458+1.11*y);
            topcoat*=mix(.975,.854,smoothstep(.32,.62,grey));
            topcoat*=1.-.101*smoothstep(.43,.63,y);
            vec3 dyed=mix(shadow,topcoat,coverage);
            // Hinge pins and the raised edge of a dark casting catch bare metal.
            float silver=smoothstep(.465,.672,y);
            dyed+=silver*vec3(.225,.231,.249)*(1.-smoothstep(.44,.83,grey));
            dyed=mix(dyed,vec3(.99,1.,1.017)*y*.86,exposed);
            lacquer=mask*motor;
            coat=mix(coat,dyed,mask);
        }
        coat=mix(coat,teamColor*(.51+.91*y),team);
        base=mix(base,coat,motor);
    }
    // Preserve the hue of identification strips without putting near-white
    // paint in the same luminance range as powered optics.
    if(props.b<.1)base*=1.-.146*team*smoothstep(.38,.79,brightness(base));
    float mask=1.-smoothstep(.17,.98,max(dp.x,dp.y));
    float valley=smoothstep(.16,.52,length(fwidth(ink.rgb)));
    base*=1.-valley*mask*.17*top;
    // Vented lower side panels, rub strips and a dark sill.
    vec2 sheet=vec2(abs(N.x)>abs(N.y)?local.y:local.x,local.z);
    vec2 panel=sheet/vec2(4.8,3.4);
    vec2 e=abs(fract(panel-.5)-.5);
    float seam=1.-smoothstep(.012,.043,min(e.x,e.y));
    float vents=smoothstep(.1,.28,e.x)*smoothstep(.08,.21,e.y)*smoothstep(.12,.62,fract(sheet.y*1.4));
    base*=1.-side*(seam*.44+vents*.3)*(1.-smoothstep(.12,.49,max(fwidth(panel).x,fwidth(panel).y)));
    base+=vec3(.09,.09,.08)*side*smoothstep(.79,.93,fract(sheet.y*.28));
    const float leaf=0.;
    float mineral=smoothstep(.102,.27,brightness(under));
    float metalness=mix(.17,1.,max(mineral,smoothstep(.41,.87,rough)));
    float steel=clamp(.67*rough+.20,0.,1.)*metalness;
    float studio=step(.01,previewSize);
    float scratches=grit(vec2(uv.x*.0038,uv.y*.0643)).y;
    float scratch=smoothstep(.735,.99,scratches)*smoothstep(.39,.84,dirt.z);
    if(finish==1.)base=mix(base,vec3(.588,.626,.675)*(.53+brightness(base)),.63*steel*(1.-team));
    if(finish==2.)base=mix(base,vec3(.565,.404,.219)*(.445+brightness(base)),.74*steel*(1.-team));
    float chips=smoothstep(.7,.92,speck.y)*smoothstep(.35,.77,dirt.b);
    float brushed=.885+.204*speck.r+.138*(dirt.g-.5)+.113*scratch;
    float weather=mix(.10,.0,smoothstep(0.,5.,partZ))+.06*(1.-dirt.r);
    vec3 patina=mix(base*brushed,vec3(.41,.29,.175),weather*(1.-.69*lacquer));
    patina=mix(patina,vec3(.56,.56,.5),chips*.6*(1.-leaf));
    vec2 wh=plateUV.zw;
    vec2 df=fwidth(plateUV.xy);
    float px=max(.009,max(df.x,df.y));
    float fastener=0.,reveal=0.,wear=0.,heightMM=0.;
    // At px >= 1.26 all three panel weights (fade/visible/close) are
    // exactly zero. Preserve the original final clamp in the no-op case.
    if(wh.x>1.&&rough<.91&&props.b<.1&&px>=1.26)rough=clamp(rough,.08,.89);
    else if(wh.x>1.&&rough<.91&&props.b<.1){
        // Pressed access panels. Edge distances are in model units, scaled
        // for each face, with the subpixel parts fading out at gameplay zoom.
        vec2 edge=min(plateUV.xy,wh-plateUV.xy);
        float size=min(wh.x,wh.y);
        float lip=clamp(size*.089,.176,.51);
        float cut=max(0.,.162*size-lip);
        float d=min(min(edge.x,edge.y),.7071*(edge.x+edge.y-cut));
        float fade=1.-smoothstep(.39,1.26,px);
        float inset=1.-smoothstep(.018,.065+px*.54,abs(d-lip));
        float shine=1.-smoothstep(.015,.061+px*.49,abs(d-lip-.12));
        float rubbed=(1.-smoothstep(.026,.21+px*.21,d))*smoothstep(.31,.692,dirt.g);
        vec2 anchor=vec2(lip*1.77)+vec2(max(0.,cut-lip)*.62);
        float bolt=length(edge-anchor);
        float seat=1.-smoothstep(.102,.173+px*.32,bolt);
        float stud=1.-smoothstep(.047,.096+px*.29,bolt);
        float visible=1.-smoothstep(.14,.5,px);
        reveal=fade*inset;
        fastener=visible*stud;
        wear=(.23*shine+.67*rubbed)*fade;
        patina*=1.-.43*reveal-.67*seat*visible;
        patina+=vec3(.138,.153,.157)*wear+fastener*vec3(.53,.56,.54);
        if(max(wh.x,wh.y)>9.){
            float span=wh.x>wh.y?wh.x:wh.y;
            float pos=wh.x>wh.y?edge.x:edge.y;
            float across=wh.x>wh.y?edge.y:edge.x;
            float stepLine=pos-span*.256-clamp(across-size*.197,0.,.62)*.63;
            float groove=1.-smoothstep(.021,.099+px*.48,abs(stepLine));
            float bevel=1.-smoothstep(.018,.084+px*.42,abs(stepLine-.154));
            float inside=fade*smoothstep(lip,lip+.15,d);
            heightMM+=inside*(.017*bevel-.052*groove);
            patina=patina*(1.-.52*inside*groove)+.115*bevel*inside;
        }
        float glint=1.-smoothstep(.009,.038+px*.46,abs(d-.076));
        float rim=1.-smoothstep(.013,.069+px*.42,abs(d-.215));
        patina=patina*(1.-.21*rim*fade)+vec3(.144,.152,.16)*fade*glint;
        // Rolled plate lips: the same geometric edge loses paint irregularly.
        // Thin scores and counterbores fade out in minification.
        float close=1.-smoothstep(.12,.49,px);
        float ox=smoothstep(.42,.77,dirt.g*.54+speck.y*.46);
        float nick=(1.-smoothstep(.041,.19,abs(d+.036-.178*ox)))*close*ox;
        float splitLine=abs(edge.y-lip*1.61);
        float seamMark=(1.-smoothstep(.018,.056+px*.32,splitLine))*close*
            smoothstep(1.14,1.57,edge.x)*(1.-smoothstep(2.46,2.84,edge.x));
        float halo=clamp((1.-smoothstep(.161,.378,bolt))*visible-seat*.43,0.,1.);
        float inlay=(1.-smoothstep(.014,.026+px*.31,abs(edge.x-anchor.x+.46*(edge.y-anchor.y))))*stud*close;
        heightMM+=.048*fastener-.028*visible*seat-.036*reveal+.018*shine*fade
                 -.019*seamMark-.027*inlay-.014*halo-.016*rim*fade
                 -.069*fade*(1.-smoothstep(.002,.202+px*.39,d));
        patina*=1.-.27*seamMark-.31*halo-.52*inlay;
        patina=mix(patina,vec3(.43,.447,.451),nick*.74);
        wear=clamp(wear+.78*nick,0.,1.);
        rough=clamp(rough+.34*wear-.14*reveal+.26*fastener,.08,.89);
    }
    if(motor>.01 && props.b<.1 && rough<.90){
        // Chips and dirt use part-local coordinates, including rotating assemblies.
        vec3 fine=grit(uv*.081+vec2(.32,.73));
        vec3 mid=grit(uv*.024);
        float dust=smoothstep(.31,.69,mid.r*.36+speck.g*.32+dirt.b*.32);
        float lower=1.-smoothstep(-.8,3.3+1.6*mid.g,partZ);
        float exposure=mix(.95,1.024,dust);
        vec3 dirtTint=mix(vec3(.27,.205,.155),vec3(.56,.428,.269),smoothstep(.5,1.,motorFinish.z));
        if(motorFinish.z<-.5)dirtTint=vec3(.861,.907,.901);
        float streak=grit(uv*vec2(.016,.157)+vec2(.053,.315)).y;
        float scratches2=smoothstep(.74,.92,streak)*smoothstep(.32,.61,fine.y);
        float relief=(1.-smoothstep(.06,.37,max(fwidth(uv.x),fwidth(uv.y))));
        rough=clamp(rough+relief*(.146*scratches2+.094*(mid.g-.5))-.051*dust,.075,.913);
        patina+=vec3(.155,.159,.15)*relief*scratches2*(1.-reveal);
        float grains=dot(fine-vec3(.5),vec3(.034,.061,.056))*(.31+.69*relief);
        // Pigment collects below the lip, fine scuffs stay in part space.
        float streaks=smoothstep(.315,.814,.54*streak+.32*mid.r+.14*fine.g);
        exposure*=1.-.19*streaks*(.19+lower)*(1.-abs(N.z))*(1.-team);
        float flakes=smoothstep(.678,.83,mid.g*.58+fine.b*.42)*smoothstep(.41,.61,speck.r);
        vec3 paint=patina*exposure+grains;
        float edgePatina=smoothstep(.38,.64,mid.b*.59+fine.y*.41)*wear;
        paint=mix(paint,vec3(.112,.095,.076),min(.86,flakes*.89+edgePatina*.71));
        paint=mix(paint,vec3(.6,.58,.509),clamp(edgePatina*1.23+smoothstep(.83,.94,fine.g)*.53,0.,1.));
        float powder=(.08+.51*dust)*lower*mix(.83,1.42,abs(motorFinish.z));
        paint=mix(paint,dirtTint,clamp(powder*(.695-.31*lacquer)*(.37+.63*mineral),0.,.58));
        patina=mix(patina,paint,motor*(motorFinish.y< -1.?.382:1.));
    }
    // Site surfaces retain the vehicle paint scale. Formwork has a much more porous finish.
    vec3 siteBump=vec3(0.);
    if(structure && props.b<.1){
        vec2 faceUV=mix(plateUV.xy,uv,step(wh.x,.01));
        vec4 pits=texture2D(strata,faceUV*.0341+vec2(.36,.417));
        vec3 stain=grit(vec2(faceUV.x*.017,faceUV.y*.0034)+vec2(.31,.35));
        float ooze=smoothstep(.27,.65,stain.g*.56+stain.r*.44)*(.22+.78*(1.-abs(N.z)));
        float rust=smoothstep(.62,.813,pits.b*.55+stain.b*.45);
        float aggregate=1.-smoothstep(.002,.013,abs(props.g-.111));
        siteBump=vec3(pits.rg-.5,pits.b-.5)*(.108+.376*aggregate);
        float gritScale=.186+.46*aggregate;
        float material=.982+gritScale*(pits.b-.5)+.27*(pits.a-.5)*aggregate-.183*ooze;
        patina*=material;
        vec3 cement=mix(vec3(.331,.325,.303),vec3(.557,.531,.462),speck.r);
        patina=mix(patina,cement*material,.62*aggregate);
        steel*=1.-aggregate*.91;
        rough=mix(rough,.127,aggregate);
        patina=mix(patina,vec3(.296,.177,.105),rust*(.397+.46*ooze)*(1.-aggregate)*(1.-team));
        float rustWater=smoothstep(.641,.782,stain.g)*smoothstep(.38,.656,dirt.b);
        patina=mix(patina,vec3(.262,.167,.098),.231*rustWater);
        patina+=vec3(.141,.129,.093)*smoothstep(.74,.898,pits.b)*wear;
        if(rough>.91){
            vec3 glass=mix(vec3(.056,.106,.128),vec3(.241,.368,.445),smoothstep(.07,.98,V.z));
            patina=mix(patina,glass,.67);
        }
    }
    // Glazed off-white ceramic is neither a bare metal nor structural concrete.
    if(abs(props.g-.336)<.0008){
        float pores=grit(local.xy*.42+local.z*vec2(.11,.34)).r;
        patina=mix(rgb,vec3(.738,.752,.722),.47)*(.949+.076*pores);
        rough=.295;steel=.11;siteBump=vec3(0.);
    }
    // Reconstruct the painted lip and fastener normals in the moving
    // surface basis. Bound grazing gradients and fade subpixel relief.
    vec3 ex=dFdx(world),ey=dFdy(world);
    vec3 tx=cross(ey,N),ty=cross(N,ex);
    float det=dot(ex,tx);
    vec3 grad=(tx*dFdx(heightMM)+ty*dFdy(heightMM))*(sign(det)/max(abs(det),.00001));
    grad*=.37*inversesqrt(.15+dot(grad,grad))*(1.-smoothstep(.16,.62,px));
    vec3 litN=normalize(N-grad+siteBump+.047*(dirt.zxy-.5)+.042*(speck.yzx-.5));
    float lambert=max(0.,dot(litN,sun));
    float fresnel=pow(1.-clamp(dot(N,V),0.,1.),3.);
    vec3 H=normalize(V+sun);
    float nh=clamp(dot(litN,H),0.,1.);
    float vH=clamp(dot(V,H),0.,1.);
    float nv=max(.02,dot(V,litN));
    float a=clamp(.627-.504*rough+.149*(dirt.x-.5),.11,.8);
    float a2=a*a,k=(1.+a)*(1.+a)*.125;
    float t=nh*nh*(a2-1.)+1.;
    float ggx=a2/(3.14159265*t*t);
    float G=lambert/((nv*(1.-k)+k)*(lambert*(1.-k)+k));
    float F=mix(.046,.21,steel*rough);
    float spec=min(.48,ggx*G*(F+(1.-F)*pow(1.-vH,5.))*.36)*metalness;
    float sky=.65+.35*clamp(.38+N.z,0.,1.);
    vec3 key=mix(direct,vec3(1.014,1.005,.993),studio*.79);
    vec3 lighting=(indirect+studio*vec3(.008,.018,.04))*sky+key*(lambert*(1.04-.112*studio)+.08)*light;
    vec3 albedo=patina*lighting*baseOcclusion;
    albedo+=key*light*spec*(1.-leaf)*(1.-.66*reveal);
    // Cool sky across vertical faces, subtle warm bounce on the underside.
    float wrap=clamp(.45-.55*dot(N,sun),0.,1.);
    vec3 fill=mix(vec3(.14,.109,.085),vec3(.184,.214,.24),smoothstep(-.4,.45,N.z));
    albedo+=patina*fill*wrap*(1.-.57*leaf);
    albedo+=vec3(.109,.152,.19)*fresnel*rough*sky*metalness;
    albedo+=vec3(.016,.021,.028)*side*(.48+.52*dirt.r);
    float worn=1.-smoothstep(.01,.078,min(e.x,e.y));
    albedo+=vec3(.036,.038,.037)*worn*side*light*mineral;
    vec3 R=reflect(-V,litN);
    float lens=smoothstep(.875,.94,rough);
    float bounce=smoothstep(-.28,.37,R.z);
    float ribbon=1.-smoothstep(.018,.21,abs(R.z+.26*R.x-.43));
    float window=pow(max(dot(R,normalize(vec3(.23,.86,.49))),0.),9.);
    vec3 reflection=mix(vec3(.17,.129,.088),vec3(.266,.395,.51),bounce)+vec3(.74,.87,.94)*(ribbon*.39+window*.72);
    albedo+=reflection*(rough*rough*(.133+.312*fresnel)+lens*.47)*(1.-leaf)*(.64+.36*light);
    albedo+=vec3(.095,.118,.144)*(wear+.58*fastener)*(.39+light*.61)*metalness;
    float edgeLight=clamp(dot(N,normalize(vec3(.92,.08,.31))),0.,1.);
    albedo+=vec3(.077,.109,.148)*edgeLight*(.32+rough)*(.4+.6*wrap)*metalness;
    vec3 back=normalize(vec3(.61,.72,.34));
    float sil=pow(max(0.,dot(back,litN)),4.)*(.26+.74*fresnel);
    albedo+=vec3(.256,.375,.514)*sil*steel*(.43+studio);
    albedo+=vec3(.214,.228,.25)*scratch*steel;
    if(finish==3.)albedo=albedo*vec3(.459,.597,.78)+vec3(.52,.244,.086)*max(0.,dot(litN,back))*(.37+rough*.6);
    albedo+=base*props.b*1.38*(1.-leaf)*(1.-wrecked);
    if(leaf>.5)albedo*=.47+smoothstep(0.,.15,brightness(mapInk(world.xy)))*.53;
    if(motor>.01&&props.b<.1){
        float m=brightness(albedo);
        vec3 warm=mix(albedo,vec3(m),.114)*vec3(1.033,1.012,.943);
        vec3 darkened=max(vec3(.009),warm*(.865+.169*light)-vec3(.013,.017,.021));
        darkened+=vec3(.038,.032,.021)*(1.-clamp(N.z,0.,1.))*smoothstep(.06,.36,brightness(base));
        if(motorFinish.y< -1.){
            vec3 skyRef=mix(vec3(.116,.107,.091),vec3(.419,.532,.636),smoothstep(-.13,.62,R.z));
            float glint=smoothstep(.61,.895,1.-abs(R.z-.32-.41*R.x));
            darkened=mix(albedo*.979,skyRef,.106*steel)+vec3(.123,.132,.15)*glint*steel;
            if(lens>.75)darkened=mix(vec3(.027,.041,.062),skyRef,.084+.46*fresnel)+vec3(.096,.135,.191)*ribbon+vec3(.32,.411,.446)*window;
        }
        vec3 neutral=albedo*vec3(1.031,.991,.969);
        neutral=mix(neutral,neutral*vec3(.933,.922,.93),darkFinish);
        darkened=mix(darkened,neutral,lacquer*.945);
        albedo=mix(albedo,darkened,motor);
    }
    if(motor>.01&&props.b<.1&&rough>.15&&rough<.91){
        // Satin broad response, with a thinner reflected strip on the turned edges.
        float f=smoothstep(.035,.21,brightness(base))*(1.-leaf)*(1.-reveal);
        float trim=1.-smoothstep(.013,.083,abs(R.z+.195*R.x-.37));
        float skyLine=1.-smoothstep(.04,.22,abs(R.z-.19*R.y-.49));
        vec3 alloy=vec3(.89,.945,1.)*(trim*.139+skyLine*.055+.252*wear);
        albedo=(albedo-.29)*1.054+.29+alloy*steel*f*(.33+.67*light);
    }
    if(motorFinish.x<-.5){
        if(motorFinish.x< -1.5){
            float shard=smoothstep(.038,.21,base.g-base.r);
            float split=1.-smoothstep(.016,.072,abs(R.z+.67*R.x-.31));
            albedo+=shard*(vec3(.033,.121,.109)*(.41+.83*fresnel)+vec3(.33,.54,.486)*(window+.39*split));
        }else{
            float ridge=pow(max(0.,dot(R,normalize(vec3(.52,.27,.89)))),13.);
            float shell=clamp(.7+rough*.36-.4*props.b,0.,1.);
            vec3 sheen=mix(vec3(.146,.192,.171),vec3(.134,.079,.043),smoothstep(.21,.83,N.z));
            albedo=albedo*(.96+.087*dirt.g)+sheen*(fresnel*.64+ridge)*shell*(.57+.43*light);
        }
    }
    // A clear coat over the paint catches sky on exposed bevels.
    // It fades in panel recesses and never tints the team markings.
    float envelope=clamp(steel*(1.-leaf)*(1.-reveal)*(1.-wrecked)*(1.-props.b),0.,1.);
    float grazing=1.-clamp(dot(V,litN),0.,1.);
    float edgeF=grazing*grazing*(.45+.55*grazing);
    float satin=clamp(dot(litN,vec3(.47,.763,.433)),0.,1.);
    float line=1.-smoothstep(.018,.163,abs(R.z+.26*R.y-.198));
    float lobe=pow(nh,83.)*lambert*light;
    vec3 coatSun=vec3(1.,.92,.787)*lobe*(.094+.29*wear);
    vec3 coatSky=vec3(.49,.735,.929)*(.027+.143*edgeF+.094*line)*(.35+.65*satin);
    albedo+=envelope*(coatSun+coatSky)*(.64+.36*baseOcclusion);
    albedo*=1.-.054*envelope*(1.-sky+reveal+.32*(1.-light));
    // A sky/soil split on turned faces, and residue sheltered under
    // hull overhangs. Keep lamps, optical glass and team paint distinct.
    if(motor>.01&&props.b<.1&&rough<.91){
        float foot=(1.-smoothstep(.1,4.1,partZ))*(1.-joint);
        float pocket=clamp(.39*reveal+.36*foot+.16*(1.-sky),0.,.61);
        float dirtMask=clamp((.36+.49*dirt.r+.31*speck.g)*foot,0.,1.);
        vec3 daylight=mix(vec3(.18,.145,.104),vec3(.312,.441,.536),smoothstep(-.065,.42,R.z));
        vec3 steelReflection=daylight*(.042+.183*edgeF+.048*line)*steel*(.44+.56*light);
        albedo=mix(albedo,albedo*vec3(.83,.814,.785),dirtMask*.75);
        albedo=mix(albedo,albedo*vec3(.869,.909,.964),1.-light);
        albedo=albedo*(1.-.41*pocket)+steelReflection;
        albedo=mix(albedo,vec3(brightness(albedo)),.105*(1.-team));
    }
    if(wrecked>.5){
        // Keep the lighting on the bent edges. Soot is fixed to the wreck.
        vec3 ash=grit(world.xy*.052+dirt.gb*.19);
        float scorch=smoothstep(.18,.79,ash.g*.67+dirt.r*.33);
        float bare=smoothstep(.49,.78,ash.r*.56+speck.g*.44);
        vec3 oxide=mix(vec3(.64,.57,.51),vec3(.29,.282,.28),scorch);
        oxide+=vec3(.34,.106,.018)*bare;
        albedo=mix(albedo,vec3(brightness(albedo)),.75)*oxide;
        albedo+=vec3(.089,.073,.061)*light*(.28*bare+wear+.65*scratch);
    }
    if(flashCount>0)albedo+=flashLight(litN,albedo)*(.8+.56*steel+.36*edgeF+.13*wear);
    albedo=coat(albedo,N,V);
    if(immersion.x>.5)albedo=underwater(albedo);
    gl_FragColor=vec4(grade(albedo),hullOpacity());
}
