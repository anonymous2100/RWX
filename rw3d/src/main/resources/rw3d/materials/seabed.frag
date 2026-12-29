// A separate, opaque bottom under the moving water mesh. Vertex depression
// is shared with the shoreline mask, leaving the original gameplay grid intact.
void main(){
    if(props.x<.09)discard;
    vec2 p=world.xy;
    vec3 broad=grit(p*.0027);
    vec2 uv=p+4.4*(broad.rg-.5);
    vec4 grain=texture2D(strata,uv/114.);
    vec4 kelp=texture2D(strata,(uv.yx+.72*grain.rb)/283.);
    float shelf=1.-smoothstep(.54,1.,props.x);
    float bars=.5+.5*cos(dot(uv,vec2(.32,.67))+5.*broad.b+1.8*kelp.a);
    vec3 sand=vec3(.68,.56,.367)*(.76+.34*grain.b+.14*bars);
    vec3 shale=vec3(.19,.258,.214)*(.57+.75*kelp.a+.64*grain.r);
    float stone=smoothstep(.29,.62,kelp.r*.43+broad.g*.38+grain.b*.19);
    vec3 floorColor=mix(sand,shale,stone);
    vec3 a=grit(p*.0049+vec2(.0062,-.0047)*seconds);
    vec3 b=grit(p.yx*.0074+vec2(-.004,.0058)*seconds);
    float lace=1.-smoothstep(.007,.052,abs(a.x+b.g-.997+.033*sin(p.x*.211+seconds)));
    float spill=1.-smoothstep(.017,.083,abs(a.b+b.x-1.04));
    vec2 net=mat2(.841,.541,-.541,.841)*(p*.328+(a.rg-.5)*2.3);
    vec3 folded=sin(vec3(net.x+.713*seconds,net.y-.953*seconds,.64*net.x-.793*net.y+seconds*1.07)+1.3*b.rgb);
    float arc=1.-smoothstep(.017,.139,abs(folded.r+.71*folded.g+.64*folded.b));
    float caustics=(lace+.49*spill+.78*arc)*(.35+.65*bars);
    vec3 under=floorColor*mix(vec3(.24,.55,.59),vec3(.69,.91,.83),shelf);
    under+=vec3(.14,.22,.17)*caustics*(.35+.65*shelf);
    under=mix(vec3(.015,.092,.149),under,.45+.55*shelf);
    gl_FragColor=vec4(under,1.);
}
