uniform vec3 tint;
uniform float opacity;
void main(){
    vec3 n=normalize(normal);
    float l=max(0.,dot(n,sun));
    if(tint.x<0.){
        vec3 metal=mix(vec3(brightness(rgb)),rgb,.46);
        float sunlit=.48+.31*l+.21*max(0.,n.z);
        gl_FragColor=vec4((metal*.72+vec3(.042,.052,.058))*sunlit,.93);
        return;
    }
    float band=1.-smoothstep(.01,.115,abs(fract(world.z*.033-seconds*.51)-.5));
    float grid=.92+.08*cos(gl_FragCoord.y*1.57);
    float value=.22+.42*l+.17*max(0.,n.z)+.51*brightness(rgb);
    float edge=smoothstep(.15,.84,length(fwidth(n)));
    vec3 c=tint*(value+band*.39)+rgb*.15+edge*vec3(.36,.44,.47);
    c+=vec3(.53,.81,.86)*max(0.,props.b)*.52;
    gl_FragColor=vec4(min(vec3(1.),c*grid),min(.96,opacity+edge*.33+band*.12));
}
