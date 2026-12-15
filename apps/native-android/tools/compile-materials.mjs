import {mkdir,mkdtemp,readFile,writeFile} from 'node:fs/promises';
import {rmSync} from 'node:fs';
import {execFileSync} from 'node:child_process';
import path from 'node:path';
import {fileURLToPath} from 'node:url';
import {createHash} from 'node:crypto';
let compiler=process.argv[2];
const output=process.argv[3];if(!compiler||!output)throw Error('matc and output directory required');
const root=fileURLToPath(new URL('../',import.meta.url));
const getVersion=()=>execFileSync(compiler,['--version'],{encoding:'utf8'}).trim();
let version=getVersion();
// The protected signing workflow bootstraps matc using its main checkout.
// For its known legacy compiler only, resolve this source's pinned version.
const runnerTemp=process.env.RUNNER_TEMP;
if(version==='56' && process.platform==='linux' && process.arch==='x64' &&
    process.env.GITHUB_ACTIONS==='true' && runnerTemp &&
    path.resolve(compiler)===path.join(runnerTemp,'filament/bin/matc')) {
  const stage=await mkdtemp(path.join(runnerTemp,'blockcolc-matc57-'));
  process.on('exit',()=>rmSync(stage,{recursive:true,force:true}));
  const archive=path.join(stage,'filament.tgz');
  execFileSync('curl',['--fail','--location','--silent','--show-error','--retry','3',
    'https://github.com/google/filament/releases/download/v1.57.1/filament-v1.57.1-linux.tgz','--output',archive]);
  const hash=createHash('sha256').update(await readFile(archive)).digest('hex');
  if(hash!=='93de08b02136d7e518b20317fd0b8a5e507d2952e3125e136bf310e6ea055904')throw Error('Filament 1.57.1 archive checksum mismatch');
  execFileSync('tar',['-xzf',archive,'-C',stage,'filament/bin/matc']);
  compiler=path.join(stage,'filament/bin/matc');
  version=getVersion();
}
if(version!=='57')throw Error('Filament 1.57.1 requires matc 57, got '+version);
const compilerSha256=createHash('sha256').update(await readFile(compiler)).digest('hex');
const template=await readFile(path.join(root,'world-filament/src/main/materials/instanced.mat.in'),'utf8');
const sourceColor=await readFile(path.join(root,'world-filament/src/main/materials/source-color.glsl.in'),'utf8');
const directionalShading=await readFile(path.join(root,'world-filament/src/main/materials/directional-shadow.glsl.in'),'utf8');
const surfaceWeather=await readFile(path.join(root,'world-filament/src/main/materials/surface-weather.glsl.in'),'utf8');
let field=await readFile(path.join(root,'world-filament/src/main/materials/night-field.glsl.in'),'utf8');
field=field.replace(/^uniform .*;\r?\n/gm,'');
for(const [source,target] of Object.entries({bcSkyStars:'skyStars',bcSkyGalaxy:'skyGalaxy',bcSkyAurora:'skyAurora',bcSkyDensity:'skyDensity',bcSkyColdDirection:'skyColdDirection',bcSkyGalaxyNormal:'skyGalaxyNormal'}))
  field=field.replaceAll(source,'materialParams.'+target);
field=field.replace(/\bmaterialParams\.(skyStars|skyGalaxy|skyAurora)\b/g,(_,name)=>
  'bcFrameStars().'+({skyStars:'x',skyGalaxy:'y',skyAurora:'z'})[name]);
field=field.replaceAll('bcSkyTime','sourceSkyTime()').replaceAll('bcSkyMeteor','sourceSkyMeteor()');
await mkdir(output,{recursive:true});
for(const program of ['lit','unlit','lit-cached-shadow'])for(const blending of ['opaque','masked','transparent','additive']) {
  const cachedShadow = program === 'lit-cached-shadow';
  const shading = cachedShadow ? 'lit' : program;
  if(shading==='lit'&&blending==='additive')continue; // No source lit-additive material has been reviewed.
  const name=program+'-'+blending;
  // Preserve texture in dark bricks without turning true black gray. This
  // bounded pigment curve precedes lighting/shadows, not the whole display.
  // It is absent from sky, glass, additives and unlit material variants.
  const nightDetail=shading==='lit' && blending!=='transparent' ? `
        if (materialParams.nativeSkyData[0].w == 0.0 && bcFrameNight() > 0.0
                && !materialParams.fluidSurface && all(equal(materialParams.emissive, float3(0.0)))) {
            highp float3 pigment = material.baseColor.rgb;
            highp float peak = max(pigment.r, max(pigment.g, pigment.b));
            highp float luma = dot(pigment, float3(0.2126, 0.7152, 0.0722));
            highp float toe = max(0.0, 1.0 - max(peak, 8.0 * luma));
            material.baseColor.rgb *= 1.0 + 1.6 * bcFrameNight() * toe * toe;
        }` : '';
  // Three NormalBlending attenuates diffuse, specular and emissive by alpha.
  // Filament transparent leaves specular unattenuated; fade matches that source.
  const code=template.replaceAll('@NAME@',name).replaceAll('@SHADING@',shading).replaceAll('@BLENDING@',blending==='transparent'?'fade':blending==='additive'?'add':blending)
    .replaceAll('@CUSTOM_SHADING@',cachedShadow?'customSurfaceShading : true,':'')
    .replaceAll('@CACHED_SHADOW_DEFINE@',cachedShadow?'#define BLOCKCOLC_CACHED_SHADOW':'')
    .replaceAll('@DIRECTIONAL_SHADING@',cachedShadow?directionalShading:'')
    .replaceAll('@SURFACE_WEATHER@',surfaceWeather)
    .replaceAll('@LIGHT_PARAMETERS@',cachedShadow?`
        ,{ type : sampler2d, name : directionalDepth, precision : high }`:`
        ,{ type : mat4, name : lambertHemisphere, precision : high }
        ,{ type : float3, name : lambertDirection, precision : high }
        ,{ type : float3, name : lambertDirect, precision : high }`)
    .replaceAll('@STORM_COLOR@','float3(0.693871761,0.799102738,1.0)')
    .replaceAll('@NIGHT_FIELD@',field)
    .replaceAll('@SOURCE_COLOR@',sourceColor)
    .replaceAll('@SOURCE_NORMAL@','material.sourceNormal = float4(getCustom0().xyz, 0.0);')
    .replaceAll('@ALPHA@',['transparent','additive'].includes(blending)?'base.rgb *= base.a;':'')
    .replaceAll('@NORMAL@',shading==='lit'?`
        // Bit 8 = identity 3x3 (terrain, roads, unrotated batches);
        // Bit 16 = orthonormal rotation (90-deg buildings/cohorts).
        if ((materialParams.vertexFlags & 8) != 0) {
            material.worldNormal = normalize(material.worldNormal) * materialParams.normalSign;
        } else if ((materialParams.vertexFlags & 16) != 0) {
            material.worldNormal = normalize(mat3(transform) * material.worldNormal) * materialParams.normalSign;
        } else {
            material.worldNormal = normalize(transpose(inverse(mat3(transform))) * material.worldNormal) * materialParams.normalSign;
        }`:'')
    .replaceAll('@FOG_VARIANT_BEGIN@',shading==='lit'?'#if defined(VARIANT_HAS_DIRECTIONAL_LIGHTING) || defined(VARIANT_HAS_DYNAMIC_LIGHTING)':'')
    .replaceAll('@FOG_VARIANT_END@',shading==='lit'?'#endif':'')
    .replaceAll('@FOG_EVALUATION@',shading==='lit'?`
            float4 lit = evaluateMaterial(material);
            #ifdef BLOCKCOLC_CACHED_SHADOW
            bcFogEvaluated = true;
            #endif
            float alpha = ${blending==='transparent'?'lit.a':'1.0'};
            float3 fogged = sourceFinish(lit.rgb * multiplier, alpha, fogFactor);
            // Make the outer engine evaluation emission-only, not a second
            // contribution from its BRDF. addEmissive supplies alpha once.
            material.baseColor = float4(0.0,0.0,0.0,alpha);
            material.reflectance = 0.0; material.metallic = 0.0;
            material.emissive = float4(fogged / max(alpha, 0.000001), 0.0);`:`
            material.baseColor.rgb = sourceFinish(material.baseColor.rgb * multiplier, ${['transparent','additive'].includes(blending)?'base.a':'1.0'}, fogFactor);`)
    .replaceAll('@LIGHTING@',shading==='lit'?`${nightDetail}
        material.roughness = materialParams.roughness; material.metallic = materialParams.metallic;
        if (materialParams.motionKind == 6) {
            float r = variable_sourceAtlas.w;
            material.roughness = mix(1.0, r < 0.5 ? 0.9 : r < 1.5 ? 0.96 : r < 2.5 ? 0.82 : r < 3.5 ? 0.5 : 0.16, materialParams.motionData[1].z);
            material.metallic = r > 2.5 && r < 3.5 ? 0.32 : 0.0;
        }
        material.roughness = mix(material.roughness, 0.36, weather.wet * 0.78);
        material.roughness = mix(material.roughness, 0.92, weather.snow);
        material.metallic *= 1.0 - weather.snow;
        // The public view-vector getter returns mediump on mobile. Half-float
        // quantization turns the fine directional star field into large blobs.
        float3 incident = normalize(getWorldPosition() - getWorldCameraPosition());
        float3 reflection = sourceReflection(material.roughness, incident, getWorldNormalVector());
        // Filament addEmissive applies alpha once; do not premultiply it twice.
        material.emissive = float4((materialParams.emissive + reflection)${blending==='additive'?' * base.a':''}, 0.0);`:'');
  const source=path.join(output,name+'.mat');await writeFile(source,code);
  execFileSync(compiler,['-p','mobile','-a','opengl','-a','vulkan','--optimize-size','-o',path.join(output,name+'.filamat'),source],{stdio:'inherit'});
}
for(const name of ['terminal-color','color-probe','bloom-bright','bloom-blur','glass-blur','glass-compose']) {
  const source=path.join(output,name+'.mat');
  await writeFile(source,(await readFile(path.join(root,'world-filament/src/main/materials',name+'.mat'),'utf8')).replaceAll('@SOURCE_COLOR@',sourceColor));
  execFileSync(compiler,['-p','mobile','-a','opengl','-a','vulkan','--optimize-size','-o',path.join(output,name+'.filamat'),source],{stdio:'inherit'});
}
const paper=await readFile(path.join(root,'world-filament/src/main/materials/paper.mat.in'),'utf8');
for(const blend of ['opaque','fade']) {
  const source=path.join(output,'paper-'+blend+'.mat');
  await writeFile(source,paper.replaceAll('@BLEND@',blend).replaceAll('@DEPTH@',String(blend==='opaque')).replaceAll('@SURFACE_WEATHER@',surfaceWeather));
  execFileSync(compiler,['-p','mobile','-a','opengl','-a','vulkan','--optimize-size','-o',path.join(output,'paper-'+blend+'.filamat'),source],{stdio:'inherit'});
}
await writeFile(path.join(output,'compiler.json'),JSON.stringify({filament:'1.57.1',version,compilerSha256,backends:['opengl','vulkan']},null,2));
