import {s,textures,models,sourceHashes} from './export-resource-special-models.mjs';
import {build} from 'esbuild';import {readFileSync,writeFileSync,mkdirSync} from 'node:fs';import path from 'node:path';import {fileURLToPath} from 'node:url';import {createHash} from 'node:crypto';import {zipSync,zlibSync,strToU8} from 'fflate';
import {bakeAtlasVertex} from './atlas-source.mjs';
const root=fileURLToPath(new URL('../../../',import.meta.url)),out=process.argv[2],sha=b=>createHash('sha256').update(b).digest('hex');
const built=await build({stdin:{contents:`export * from './packages/resource-pack/src/index';export * from './packages/voxel/src/resource-textures';export * from './packages/voxel/src/resource-fluids';`,resolveDir:root},bundle:true,write:false,platform:'node',format:'esm',metafile:true});
const api=await import('data:text/javascript;base64,'+Buffer.from(built.outputFiles[0].text).toString('base64'));
function crc(b){let c=0xffffffff;for(const v of b){c^=v;for(let i=0;i<8;i++)c=(c>>>1)^((c&1)?0xedb88320:0);}return(c^0xffffffff)>>>0;}
function chunk(name,b){const v=Buffer.alloc(b.length+12);v.writeUInt32BE(b.length);v.write(name,4);v.set(b,8);v.writeUInt32BE(crc(v.subarray(4,v.length-4)),v.length-4);return v;}
function png(w,h=w){const header=Buffer.alloc(13);header.writeUInt32BE(w);header.writeUInt32BE(h,4);header[8]=8;header[9]=6;const raw=Buffer.alloc((w*4+1)*h);for(let y=0;y<h;y++)for(let x=0;x<w;x++){const i=y*(w*4+1)+1+x*4;raw[i]=x*7;raw[i+1]=y*11;raw[i+2]=x+y;raw[i+3]=255;}return Buffer.concat([Buffer.from([137,80,78,71,13,10,26,10]),chunk('IHDR',header),chunk('IDAT',zlibSync(raw)),chunk('IEND',Buffer.alloc(0))]);}
const files={'pack.mcmeta':strToU8(JSON.stringify({pack:{pack_format:97,description:'synthetic special route source oracle'}}))};
for(const t of textures.values())files['assets/'+t.resourceId.replace(':','/textures/')+'.png']=png(64,32);
for(const id of ['water_still','water_flow','lava_still','lava_flow']){files['assets/minecraft/textures/block/'+id+'.png']=png(16,32);files['assets/minecraft/textures/block/'+id+'.png.mcmeta']=strToU8(JSON.stringify({animation:{interpolate:true,frametime:3,frames:[1,0]}}));}
const zipped=zipSync(files),cases=[];
const v=(id,state={})=>({x:0,y:0,z:0,materialId:'stone',buildOrder:0,sourceBlockId:id,sourceBlockState:state});
const geometryHash=g=>{const buffers=['position','normal','uv'].map(n=>Buffer.from(Float32Array.from(g.getAttribute(n).array,v=>v===0?0:v).buffer));if(g.index)buffers.push(Buffer.from(Uint32Array.from(g.index.array).buffer));return sha(Buffer.concat(buffers));};
function record(id,state={},missing){const voxel=v(id,state),root=new s.THREE.Group();let handled=false;const available=[...textures.values()].filter(t=>t.resourceId!==missing);for(const route of [s.portals.addResourceSpecialPortals,s.boxes.addResourceSpecialBoxes,s.figures.addResourceSpecialFigures,s.decor.addResourceSpecialDecor])if(!handled)handled=route(root,[voxel],available).has(voxel);
 cases.push({id,state,missing:missing??null,handled,parts:root.children.map(mesh=>{const m=mesh.material,t=m.map;const matrix=new s.THREE.Matrix4();mesh.getMatrixAt(0,matrix);return {geometry:geometryHash(mesh.geometry),texture:t.name.replace(/^blockcolc-special-/,'').replace(/^blockcolc-/, '')||'minecraft:entity/end_portal/end_portal',matrix:matrix.elements,color:[m.color.r,m.color.g,m.color.b],roughness:m.roughness??1,alpha:m.alphaTest,transparent:m.transparent,side:m.side,unlit:m.isMeshBasicMaterial===true,flipY:t.flipY,cast:mesh.castShadow,receive:mesh.receiveShadow};})});}
for(const id of s.boxes.chestTextureForBlock.keys())for(const wax of ['', 'waxed_'])for(const type of [undefined,'single','left','right','bad'])for(const facing of [undefined,'north','south','east','west','up','bad'])record('minecraft:'+wax+id,{...(type===undefined?{}:{type}),...(facing===undefined?{}:{facing})});
for(const dye of ['',...s.boxes.DYE_COLORS])for(const facing of [undefined,'north','south','east','west','up','down','bad'])record('minecraft:'+(dye?dye+'_':'')+'shulker_box',facing?{facing}:{});
for(const id of Object.keys(s.figures.SKULL_TEXTURES))if(id.includes('wall'))for(const facing of [undefined,'north','east','south','west','up','bad'])record(id,facing?{facing}:{});else for(const rotation of [undefined,'0','1','15','16','-1','bad','0xf','1.5',''])record(id,rotation===undefined?{}:{rotation});
for(const [id]of s.figures.COPPER_IDS)for(const pose of [undefined,'standing','running','sitting','star','bad'])for(const facing of [undefined,'north','east','south','west','bad'])record(id,{...(pose===undefined?{}:{pose}),...(facing===undefined?{}:{facing})});
for(const dye of Object.keys(s.decor.DYE_RGB)){for(const rotation of [undefined,'0','1','15','16','bad','0xf'])record('minecraft:'+dye+'_banner',rotation===undefined?{}:{rotation});for(const facing of [undefined,'north','east','south','west','bad'])record('minecraft:'+dye+'_wall_banner',facing?{facing}:{});}
for(const id of ['decorated_pot','conduit','end_portal','end_gateway','oak_sign','campfire','red_bed'])for(const facing of [undefined,'north','east','south','west','bad'])record('minecraft:'+id,facing?{facing}:{});
for(const dye of Object.keys(s.decor.DYE_RGB))for(const part of ['head','foot'])for(const facing of ['north','east','south','west'])record('minecraft:'+dye+'_bed',{part,facing});
for(const [id,state]of [['chest',{type:'left'}],['white_banner',{}],['decorated_pot',{}],['skeleton_skull',{}],['end_portal',{}]])for(const texture of textures.keys())if(/chest|banner|pot|skeleton|end_portal/.test(texture))record('minecraft:'+id,state,texture);
const nativeAtlas=api.buildJava16xTextureAtlas(api.parseJava16xResourcePack(zipped));const atlas={pages:nativeAtlas.pages,tiles:new Map(nativeAtlas.entries.map(e=>[e.resourceId,e]))};
const fluid=[];for(let level=0;level<9;level++)for(const waterlogged of [false,true])for(const kind of ['water','lava']){
 const voxels=[v('minecraft:'+(waterlogged?'oak_slab':kind),waterlogged?{waterlogged:'true'}:{level:String(level)}),{...v('minecraft:'+kind,{level:'4'}),x:1}];
 const plan=waterlogged?api.planResourceWaterloggedFluidBatches(voxels,atlas):api.planResourceFluidBatches(voxels,atlas);
 for(const batch of plan.batches)for(const entry of batch.entries){const g=api.createTexturedBoxGeometry([entry]);const inset=waterlogged?.985:.995;g.scale(inset/.97,1/.97,inset/.97);const expanded=g.toNonIndexed();const page=nativeAtlas.pages[batch.page];
  const definition={shape:false,size:[page.width,page.height],columns:page.columns,cell:page.textureSize+nativeAtlas.gutter*2,padding:nativeAtlas.gutter,matrix:[1,0,0,0,1,0,0,0,1],vertexColors:false,tints:[[1,1,1],[1,1,1],[1,1,1],new s.THREE.Color(0x3f76e4).toArray()]};
  const appearance={tiles:entry.faceTiles,uvA:entry.faceUvWordsA,uvB:entry.faceUvWordsB,tint:entry.faceTintWord,flow:api.encodeFluidSurfaceMetadata(entry.fluidSurface)};
  const vertex=[];for(let i=0;i<expanded.getAttribute('position').count;i++){const attr=(n,k)=>Array.from({length:k},(_,j)=>expanded.getAttribute(n).array[i*k+j]);const position=attr('position',3),normal=attr('normal',3),uv=attr('uv',2);const baked=bakeAtlasVertex({position,normal,uv},appearance,definition);vertex.push(...[...position,...normal,...baked.uv,...baked.color].map(Math.fround));}
  fluid.push({voxels,waterlogged,member:voxels.indexOf(entry.voxel),page:batch.page,mask:batch.faceMask,alpha:batch.alphaMode,vertex});
 }
}
const real=[];const paths=process.argv.slice(3);
// Resolve the same logical assets as the formal reader. A physical ZIP
// can contain old or superseded overlays at other format numbers.
for (const file of paths) {
  const raw = readFileSync(file);
  const pack = api.parseJava16xResourcePack(raw);
  const fluids = pack.textures.filter(({ texturePath }) => /^(water|lava)_(still|flow)$/.test(texturePath));
  const textures = [...(pack.specialTextures ?? []), ...fluids].map(({ archivePath, png }) => {
    const image = api.decodePngRgba(png, { maxWidth: 1024, maxHeight: 1024, maxPixels: 1048576, maxDecodedBytes: 4194304 });
    return { path: archivePath, width: image.width, height: image.height, rgbaSha256: sha(image.rgba) };
  });
  real.push({ file, sha256: sha(raw), textures });
}
mkdirSync(out,{recursive:true});writeFileSync(path.join(out,'resource-special-oracle.json'),JSON.stringify({schema:1,sourceHashes,cases,fluid,zip:Buffer.from(zipped).toString('base64'),real}));console.log(JSON.stringify({stateCases:cases.length,fluidGeometryCases:fluid.length,realArchives:real.length,realTextures:real.reduce((n,r)=>n+r.textures.length,0)}));
