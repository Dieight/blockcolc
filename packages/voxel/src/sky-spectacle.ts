import * as THREE from 'three';
import type { SunState } from './lighting';
import type { WeatherState } from './environment';
import { weatherVisualForWeather } from './environment';

const smooth=(a:number,b:number,x:number)=>{const t=Math.max(0,Math.min(1,(x-a)/(b-a)));return t*t*(3-2*t);};
function blend(a:number,b:number,t:number){return new THREE.Color(a).lerp(new THREE.Color(b),t).getHex();}
export function solarAltitudeForSky(state:SunState):number {
  return state.sunAltitudeDeg ?? Math.asin(state.sunPosition[1]/Math.max(.001,Math.hypot(...state.sunPosition)))*180/Math.PI;
}
/** Solar altitude drives both the geographic and local-source palette. */
export function twilightPalette(state:SunState,variant=0):SunState {
  const altitude=solarAltitudeForSky(state);
  const warm=smooth(-7,-1,altitude)*(1-smooth(3,14,altitude));
  const blue=smooth(-12,-6,altitude)*(1-smooth(-2,1,altitude));
  const pink=variant>.5;
  return {...state,
    skyHorizonColor:blend(blend(state.skyHorizonColor,pink?0xf5a4bd:0xf68b64,warm*.74),0x638ac4,blue*.5),
    skyZenithColor:blend(blend(state.skyZenithColor,0x68538f,warm*.3),0x213f86,blue*.72),
    skyColor:blend(blend(state.skyColor,pink?0xca8bb4:0xe09573,warm*.45),0x3a5d9a,blue*.55),
    cloudColor:blend(state.cloudColor,pink?0xefb1c1:0xf1b18c,warm*.52),
    fogColor:blend(blend(state.fogColor,pink?0xc18da3:0xc78d79,warm*.28),0x49658c,blue*.3),
  };
}
export function nightSkyVisibility(state:SunState,weather:WeatherState,coldRegion:boolean){
  const dark=1-smooth(-17,-7,solarAltitudeForSky(state));
  const clear=weatherVisualForWeather(weather).starVisibilityScale;
  const moon=state.moonVisibility*Math.max(0,Math.min(1,state.moonIllumination??1));
  return {stars:dark*clear*(1-moon*.35),galaxy:dark*clear*(1-moon*.62),aurora:coldRegion?dark*clear*(1-moon*.3):0};
}

// One directional field is evaluated by the dome AND reflective surfaces.
// No screen-space stickers or a different random star map in the water.
export const NIGHT_SKY_GLSL = `
uniform float bcSkyStars, bcSkyGalaxy, bcSkyAurora, bcSkyTime, bcSkyDensity, bcSkyMeteor;
uniform vec3 bcSkyColdDirection, bcSkyGalaxyNormal;
float bcSkyHash(vec2 p){return fract(sin(dot(p,vec2(127.1,311.7)))*43758.5453);}
float bcSkyHash3(vec3 p){return bcSkyHash(vec2(p.x+p.z*59.0,p.y+p.z*7.0));}
float bcSkyNoise3(vec3 p){
  vec3 a=floor(p),b=fract(p);b=b*b*b*(b*(b*6.0-15.0)+10.0);
  return mix(mix(mix(bcSkyHash3(a),bcSkyHash3(a+vec3(1.0,0.0,0.0)),b.x),
                 mix(bcSkyHash3(a+vec3(0.0,1.0,0.0)),bcSkyHash3(a+vec3(1.0,1.0,0.0)),b.x),b.y),
             mix(mix(bcSkyHash3(a+vec3(0.0,0.0,1.0)),bcSkyHash3(a+vec3(1.0,0.0,1.0)),b.x),
                 mix(bcSkyHash3(a+vec3(0.0,1.0,1.0)),bcSkyHash3(a+vec3(1.0,1.0,1.0)),b.x),b.y),b.z);
}
float bcSkyCloud(vec3 p){return bcSkyNoise3(p)*0.55+bcSkyNoise3(p*2.07+vec3(11.3,7.1,3.7))*0.3+bcSkyNoise3(p*4.13+vec3(2.9,17.4,6.3))*0.15;}
vec3 bcStarHash3(vec3 p3){
  p3=fract(p3*vec3(0.1031,0.1030,0.0973));
  p3+=dot(p3,p3.yxz+33.33);
  return fract((p3.xxy+p3.yxx)*p3.zyx);
}
vec3 bcStarSpectrum(float t){
  vec3 blue=vec3(0.48,0.70,1.00);
  vec3 blueWhite=vec3(0.76,0.88,1.00);
  vec3 starWhite=vec3(1.00,0.97,0.92);
  vec3 warmIvory=vec3(1.00,0.84,0.60);
  vec3 softAmber=vec3(1.00,0.66,0.42);
  vec3 c=mix(blue,blueWhite,smoothstep(0.0,0.24,t));
  c=mix(c,starWhite,smoothstep(0.24,0.54,t));
  c=mix(c,warmIvory,smoothstep(0.54,0.82,t));
  return mix(c,softAmber,smoothstep(0.82,1.0,t));
}
void bcCubeProject(vec3 d, out float faceId, out vec2 st, out vec3 uAxis, out vec3 vAxis, out vec3 nAxis){
  vec3 ad=abs(d);
  vec2 raw;
  if(ad.x>=ad.y && ad.x>=ad.z){
    float s=d.x>=0.0?1.0:-1.0;
    faceId=d.x>=0.0?0.0:1.0;
    uAxis=vec3(0.0,0.0,-s);vAxis=vec3(0.0,1.0,0.0);nAxis=vec3(s,0.0,0.0);
    raw=vec2(-s*d.z,d.y)/ad.x;
  }else if(ad.y>=ad.z){
    float s=d.y>=0.0?1.0:-1.0;
    faceId=d.y>=0.0?2.0:3.0;
    uAxis=vec3(1.0,0.0,0.0);vAxis=vec3(0.0,0.0,-s);nAxis=vec3(0.0,s,0.0);
    raw=vec2(d.x,-s*d.z)/ad.y;
  }else{
    float s=d.z>=0.0?1.0:-1.0;
    faceId=d.z>=0.0?4.0:5.0;
    uAxis=vec3(s,0.0,0.0);vAxis=vec3(0.0,1.0,0.0);nAxis=vec3(0.0,0.0,s);
    raw=vec2(s*d.x,d.y)/ad.z;
  }
  st=atan(clamp(raw,vec2(-1.0),vec2(1.0)))*0.63661977+0.5;
}
vec3 bcStarLayer(vec3 d, float faceId, vec2 st, vec3 uAxis, vec3 vAxis, vec3 nAxis, float pixelAngle,
                 float scale, float layerSeed, float prob, float magPower, float rMin, float rMax,
                 float gainMin, float gainMax, float haloGain, float haloScale, float glintGain, float skyT){
  vec2 cell=clamp(floor(st*scale),vec2(0.0),vec2(scale-1.0));
  vec3 key=vec3(cell,faceId*13.0+layerSeed);
  vec3 h1=bcStarHash3(key);
  if(h1.z>prob)return vec3(0.0);
  vec3 h2=bcStarHash3(key+vec3(19.19,47.73,7.13));
  vec2 starSt=(cell+mix(vec2(0.22),vec2(0.78),h1.xy))/scale;
  vec2 starRaw=tan((starSt-0.5)*1.57079633);
  vec3 starDir=normalize(nAxis+uAxis*starRaw.x+vAxis*starRaw.y);
  float safeMargin=0.2332/scale;
  float angDist=length(d-starDir);
  if(angDist>=safeMargin)return vec3(0.0);
  float mag=pow(h2.x,magPower);
  float rCore=mix(rMin,rMax,mag);
  float aaRadius=max(rCore,pixelAngle*0.56);
  float sigma=min(aaRadius,safeMargin*0.42);
  float energy=pow(rCore/aaRadius,1.10);
  float x=angDist/sigma;
  float edgeFade=smoothstep(safeMargin,safeMargin*0.58,angDist);
  float core=exp(-x*x*1.90)*energy;
  float halo=0.0;
  if(haloGain>0.0){
    float rHalo=min(max(rCore*haloScale,pixelAngle*1.55),safeMargin*0.46);
    float hx=angDist/rHalo;
    halo=exp(-hx*hx*1.55)*haloGain*(0.42+0.58*mag)*sqrt(energy);
  }
  float glint=0.0;
  if(glintGain>0.0 && mag>0.72){
    float gMask=smoothstep(0.72,1.0,mag);
    vec3 tU=normalize(uAxis-starDir*dot(uAxis,starDir));
    vec3 tV=cross(starDir,tU);
    float rot=0.38+h2.z*0.24;
    float cr=cos(rot),sr=sin(rot);
    vec3 delta=d-starDir;
    float rawU=dot(delta,tU),rawV=dot(delta,tV);
    float du=abs(rawU*cr-rawV*sr),dv=abs(rawU*sr+rawV*cr);
    float sWid=max(rCore*0.22,pixelAngle*0.30);
    float sLen=min(rCore*5.2,safeMargin*0.52);
    float s1=exp(-pow(du/sWid,1.35))*exp(-dv/sLen);
    float s2=exp(-pow(dv/sWid,1.35))*exp(-du/sLen);
    glint=(s1+s2)*glintGain*gMask*energy;
  }
  float speed=mix(0.65,2.2,h1.x);
  float phase=h2.z*62.831853;
  float scin=0.65*sin(skyT*speed+phase)+0.35*sin(skyT*speed*2.13+phase*1.7);
  float twAmp=mix(0.06,0.22,mag);
  float twinkle=1.0-twAmp*0.5+twAmp*0.5*scin;
  vec3 tint=bcStarSpectrum(h2.y);
  vec3 coreTint=mix(tint,vec3(1.0),0.14+0.24*mag);
  float gain=mix(gainMin,gainMax,mag)*twinkle*edgeFade;
  return (coreTint*(core+glint)+tint*halo)*gain;
}
vec3 bcNightSkyField(vec3 direction, bool floatingBackdrop){
  // A floating island has no ground below its horizon: its void is a full
  // celestial backdrop. Other worlds and every reflection retain the physical
  // upper hemisphere. The directional field itself is identical in both.
  vec3 d=normalize(direction);
  float pixelAngle=clamp(max(length(dFdx(d)),length(dFdy(d))),0.00028,0.02);
  float horizon=floatingBackdrop?1.0:smoothstep(0.015,0.13,d.y);
  if(horizon<0.001 || bcSkyStars+bcSkyGalaxy+bcSkyAurora<0.001)return vec3(0.0);
  float skyT=bcSkyTime;
  float band=abs(dot(d,normalize(bcSkyGalaxyNormal)));
  // Sample the sphere itself, not a longitude texture. There is no atlas seam
  // at atan's +/-PI or at the poles, even when reflected across many water cells.
  float dust=bcSkyCloud(d*7.0+vec3(4.3,1.7,8.9)),fine=bcSkyNoise3(d*53.0+vec3(21.0,7.0,14.0));
  float wisp=bcSkyNoise3(d*23.0+vec3(9.4,15.2,5.1));
  float coreBand=exp(-band*band*mix(92.0,165.0,dust));
  float haloBand=exp(-band*band*22.0)*0.075;
  float darkLane=1.0-0.55*exp(-band*band*290.0)*smoothstep(0.36,0.72,wisp);
  float rift=(0.24+0.76*smoothstep(0.26,0.68,bcSkyNoise3(d*13.0+vec3(3.0,11.0,19.0))))*darkLane;
  float galaxy=coreBand*(0.10+0.54*dust+0.20*wisp+0.16*fine)*rift+haloBand*(0.75+0.25*dust);
  vec3 milkCool=mix(vec3(0.055,0.095,0.20),vec3(0.13,0.18,0.34),smoothstep(0.24,0.60,dust));
  vec3 milk=mix(milkCool,vec3(0.30,0.24,0.34),smoothstep(0.46,0.80,dust))*galaxy*bcSkyGalaxy*0.74;
  vec3 stars=vec3(0.0);
  if(bcSkyStars>0.001){
    float faceId;vec2 st;vec3 uAxis,vAxis,nAxis;
    bcCubeProject(d,faceId,st,uAxis,vAxis,nAxis);
    float density=max(0.0,bcSkyDensity);
    float galBoost=clamp(coreBand*(0.40+0.60*dust)*rift+haloBand*2.6,0.0,1.0);
    float faintAtmos=floatingBackdrop?1.0:smoothstep(0.02,0.26,d.y);
    // Equiangular cube-sphere cells with true 3D angular separation keep every
    // star isotropic right down to the nadir and zenith poles without seams.
    stars+=bcStarLayer(d,faceId,st,uAxis,vAxis,nAxis,pixelAngle,
      26.0,1.0,min(0.95,0.052*density),1.55,0.00054,0.00096,0.95,2.95,0.20,2.85,0.14,skyT);
    stars+=bcStarLayer(d,faceId,st,uAxis,vAxis,nAxis,pixelAngle,
      54.0,17.0,min(0.95,(0.072+0.088*galBoost)*density),1.95,0.00038,0.00072,0.24,1.60,0.11,2.25,0.0,skyT)*(0.52+0.48*faintAtmos);
    stars+=bcStarLayer(d,faceId,st,uAxis,vAxis,nAxis,pixelAngle,
      112.0,43.0,min(0.95,(0.078+0.185*galBoost)*density),2.10,0.00026,0.00048,0.10,0.64,0.0,1.0,0.0,skyT)*(0.85+0.65*galBoost)*faintAtmos;
    if(!floatingBackdrop){
      float warmEdge=1.0-smoothstep(0.02,0.22,d.y);
      stars*=mix(vec3(1.0),vec3(1.0,0.91,0.80),warmEdge*0.45);
    }
    stars*=bcSkyStars;
  }
  float hLen=length(d.xz);
  vec3 hDir=hLen>0.0001?vec3(d.x,0.0,d.z)/hLen:vec3(0.0,0.0,1.0);
  float facing=pow(max(0.0,dot(hDir,bcSkyColdDirection)),5.0)*smoothstep(0.0,0.08,hLen);
  float angle=atan(d.z,d.x);
  float wave=0.25+0.07*sin(angle*7.0+skyT*0.18)+0.03*sin(angle*15.0-skyT*0.12);
  float curtain=exp(-pow((d.y-wave)*9.0,2.0))*facing;
  float rays=pow(0.5+0.5*sin(angle*64.0+skyT*0.3+sin(angle*3.0)*12.0),2.0);
  vec3 aurora=mix(vec3(0.06,0.32,0.2),vec3(0.23,0.09,0.32),smoothstep(wave,wave+0.2,d.y))*curtain*(0.35+0.65*rays)*bcSkyAurora;
  float mProg=bcSkyMeteor;
  float meteor=0.0;
  vec3 meteorTint=vec3(0.76,0.89,1.0);
  if(mProg>=0.0 && bcSkyStars>0.001){
    float mp=clamp(mProg,0.0,1.0);
    float mCycle=floor(skyT/48.0);
    vec3 mStart=vec3(-0.476,0.809,-0.346);
    vec3 mEnd=vec3(-0.407,0.536,-0.740);
    if(mCycle>=0.5){
      vec3 mh=bcStarHash3(vec3(mCycle,19.3,47.1));
      float yaw=mh.x*6.2831853;
      float cy=cos(yaw);float sy=sin(yaw);
      float tilt=(mh.y-0.5)*0.22;
      vec3 rStart=vec3(mStart.x*cy-mStart.z*sy,clamp(mStart.y+tilt,0.52,0.92),mStart.x*sy+mStart.z*cy);
      vec3 rEnd=vec3(mEnd.x*cy-mEnd.z*sy,clamp(mEnd.y+tilt*0.7,0.22,0.68),mEnd.x*sy+mEnd.z*cy);
      mStart=normalize(rStart);
      mEnd=normalize(rEnd);
      meteorTint=mix(vec3(0.74,0.89,1.0),vec3(1.0,0.90,0.74),smoothstep(0.35,0.85,mh.z));
    }
    vec3 mHead=normalize(mix(mStart,mEnd,mp));
    vec3 mTail=normalize(mix(mStart,mEnd,max(0.0,mp-0.24)));
    vec3 mSeg=mHead-mTail;
    float mSegSq=max(dot(mSeg,mSeg),0.000001);
    float tAlong=clamp(dot(d-mTail,mSeg)/mSegSq,0.0,1.0);
    float mDist=length(d-(mTail+mSeg*tAlong));
    float mWidth=max(0.0015,pixelAngle*0.92);
    float line=exp(-pow(mDist/mWidth,2.0)*2.2);
    float trail=pow(tAlong,2.6)*smoothstep(0.0,0.12,tAlong);
    meteor=line*trail*sin(mp*3.1415926)*bcSkyStars;
  }
  vec3 dh=bcStarHash3(vec3(floor(gl_FragCoord.xy),3.7));
  float dither=(dh.x+dh.y-1.0)*0.00065*min(1.0,bcSkyGalaxy+bcSkyStars);
  return max(vec3(0.0),(stars+milk+aurora+meteorTint*meteor*2.4+vec3(dither))*horizon);
}
vec3 bcNightSky(vec3 direction){return bcNightSkyField(direction,false);}
vec3 bcFloatingNightSky(vec3 direction){return bcNightSkyField(direction,true);}`;

export class SkySpectacle {
  readonly uniforms={bcSkyStars:{value:0},bcSkyGalaxy:{value:0},bcSkyAurora:{value:0},bcSkyTime:{value:0},bcSkyDensity:{value:1},bcSkyMeteor:{value:-1},bcSkyColdDirection:{value:new THREE.Vector3(0,0,-1)},bcSkyGalaxyNormal:{value:new THREE.Vector3(.82,.22,-.52)}};
  constructor(floatingBackdrop=false){
    // Frame the same continuous field across the floating island's backdrop,
    // rather than leaving only an off-screen edge of the Milky Way visible.
    if(floatingBackdrop)this.uniforms.bcSkyGalaxyNormal.value.set(-.27,.925,-.27);
  }
  private elapsed=0; private last:number|null=null; private reduced=false;
  private patched=new WeakSet<THREE.Material>();
  update(state:SunState,weather:WeatherState,coldRegion:boolean,reducedMotion:boolean,density:number){
    const v=nightSkyVisibility(state,weather,coldRegion);this.uniforms.bcSkyStars.value=v.stars;this.uniforms.bcSkyGalaxy.value=v.galaxy;this.uniforms.bcSkyAurora.value=v.aurora;this.uniforms.bcSkyDensity.value=density;this.reduced=reducedMotion;
  }
  tick(now:number,visible:boolean){
    const active=visible&&!this.reduced&&this.uniforms.bcSkyStars.value>.01;
    if(active&&this.last!==null)this.elapsed+=Math.max(0,Math.min(2,(now-this.last)/1000));
    this.last=active?now:null;this.uniforms.bcSkyTime.value=this.elapsed;
    const slot=this.elapsed%48;this.uniforms.bcSkyMeteor.value=active&&slot>=12&&slot<13.6?(slot-12)/1.6:-1;
    return active;
  }
  patchSky(material:THREE.Material,floatingBackdrop=false){this.patch(material,true,1,floatingBackdrop);}
  patchReflection(material:THREE.MeshStandardMaterial,gain=1){this.patch(material,false,gain);}
  private patch(material:THREE.Material,sky:boolean,gain=1,floatingBackdrop=false){
    if(this.patched.has(material))return;this.patched.add(material);
    const before=material.onBeforeCompile,key=material.customProgramCacheKey();
    material.onBeforeCompile=(shader,renderer)=>{
      before.call(material,shader,renderer);Object.assign(shader.uniforms,this.uniforms);
      if(!sky)shader.uniforms.bcSkyReflectionGain={value:gain};
      const declaration=`varying vec3 vBcSkyDirection;`;
      shader.vertexShader=shader.vertexShader.replace('#include <common>',`#include <common>\n${declaration}`)
        .replace('#include <project_vertex>', sky?'#include <project_vertex>\nvBcSkyDirection = position;':`#include <project_vertex>
vec4 bcWorldPos=vec4(transformed,1.0);
#ifdef USE_BATCHING
bcWorldPos=batchingMatrix*bcWorldPos;
#endif
#ifdef USE_INSTANCING
bcWorldPos=instanceMatrix*bcWorldPos;
#endif
vBcSkyDirection=(modelMatrix*bcWorldPos).xyz;`);
      shader.fragmentShader=shader.fragmentShader.replace('#include <common>',`#include <common>\n${declaration}\n${sky?'':'uniform float bcSkyReflectionGain;'}\n${NIGHT_SKY_GLSL}`)
        .replace('#include <opaque_fragment>',sky?`outgoingLight += ${floatingBackdrop?'bcFloatingNightSky':'bcNightSky'}(vBcSkyDirection);\n#include <opaque_fragment>`:`
float bcReflective=(1.0-smoothstep(.34,.6,roughnessFactor));
if(bcReflective>0.001){
vec3 bcWorldNormal=inverseTransformDirection(normal,viewMatrix);
vec3 bcIncident=normalize(vBcSkyDirection-cameraPosition);
vec3 bcReflected=reflect(bcIncident,bcWorldNormal);
float bcFresnel=.18+.82*pow(1.0-abs(dot(-bcIncident,bcWorldNormal)),3.0);
outgoingLight += bcNightSky(bcReflected)*bcReflective*bcFresnel*1.8*bcSkyReflectionGain;
}
#include <opaque_fragment>`);
    };material.customProgramCacheKey=()=>`${key}|bc-night-field-v6:${sky}:${floatingBackdrop}`;material.needsUpdate=true;
  }
}
