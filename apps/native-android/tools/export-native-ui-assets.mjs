import {buildSync} from 'esbuild';
import {mkdirSync,readFileSync,writeFileSync} from 'node:fs';
import {createHash} from 'node:crypto';
import {fileURLToPath} from 'node:url';
import path from 'node:path';
import assert from 'node:assert/strict';

const root=fileURLToPath(new URL('../../../',import.meta.url)),output=process.argv[2];
if(!output)throw Error('Native UI output directory required');
const sourceHashes={};
function track(name){sourceHashes[name]=createHash('sha256').update(readFileSync(path.join(root,name))).digest('hex');}
async function load(name){
 const compiled=buildSync({absWorkingDir:root,entryPoints:[name],bundle:true,write:false,platform:'node',format:'esm',
  jsx:'automatic',metafile:true,preserveSymlinks:true});
 for(const file of Object.keys(compiled.metafile.inputs))track(file.replaceAll('\\','/'));
 return import('data:text/javascript;base64,'+Buffer.from(compiled.outputFiles[0].text).toString('base64'));
}
const {EN}=await load('apps/web/src/messages-en.ts');
const {PixelBrand,PixelIcon,PixelCalendar}=await load('apps/web/src/ui/PixelIcon.tsx');
const {ICON_MOTION_MS,iconPartMotion}=await load('apps/web/src/ui/button-icon-motion.ts');
track('apps/web/src/styles/navigation-motion.css');
const iconSource=readFileSync(path.join(root,'apps/web/src/ui/PixelIcon.tsx'),'utf8');
const literal=iconSource.match(/const glyphs = (\{[\s\S]*?\}) as const;/)?.[1];assert.ok(literal,'Formal glyph declaration changed');
const compiled=buildSync({stdin:{contents:`export default ${literal}`,loader:'ts'},write:false,platform:'node',format:'esm'});
const {default:icons}=await import('data:text/javascript;base64,'+Buffer.from(compiled.outputFiles[0].text).toString('base64'));
for(const [name,rows] of Object.entries(icons)){
 assert.match(name,/^[a-z]+$/);assert.equal(rows.length,12);assert.ok(rows.every(row=>/^[01]{12}$/.test(row)));
}
const brand=[];
function collect(element){
 if(element==null)return;if(Array.isArray(element)){element.forEach(collect);return;}
 const {type,props}=element;
 if(type==='path'){assert.match(props.fill,/^#[a-fA-F0-9]{6}$/);assert.equal(typeof props.d,'string');assert.match(props.d,/^[MmLlHhVvZz0-9 ,.\-]+$/);brand.push({fill:props.fill,path:props.d});}
 else {assert.ok(type==='svg'||type==='g');collect(props.children);}
}
collect(PixelBrand({size:16}));assert.ok(brand.length>=10);
// Finite layers and keyframes are taken from the actual React SVG and
// production motion function, not a second hand-maintained icon atlas.
const iconMotion={};
for(const name of Object.keys(icons)){
 const element=name==='calendar'?PixelCalendar({size:24}):PixelIcon({name,size:24});
 const layers=[];
 function walk(node,part=''){
  if(!node)return;if(Array.isArray(node)){node.forEach(n=>walk(n,part));return;}
  const {type,props}=node;const next=props['data-icon-part']??part;
  if(type==='path')layers.push({part:next,path:props.d,background:props.fill==='var(--app-bg)'});
  else {assert.ok(type==='svg'||type==='g');walk(props.children,next);}
 }
 walk(element);
 const motions={};for(const part of new Set(layers.map(p=>p.part))){const spec=iconPartMotion(name,part);if(spec)motions[part]=spec;}
 iconMotion[name]={viewBox:element.props.viewBox.split(/ +/).map(Number),layers,motions};
}
assert.equal(ICON_MOTION_MS,900);
const motionSource=readFileSync(path.join(root,'apps/web/src/ui/button-icon-motion.ts'),'utf8');
const closeLiteral=motionSource.match(/ghost\.animate\((\[[\s\S]*?\]),\{duration:(\d+),easing:'([^']+)'\}\)/);
assert.ok(closeLiteral,'Formal close receipt changed');
const closeSpec=buildSync({stdin:{contents:`export default ${closeLiteral[1]}`,loader:'ts'},write:false,platform:'node',format:'esm'});
const closeFrames=(await import('data:text/javascript;base64,'+Buffer.from(closeSpec.outputFiles[0].text).toString('base64'))).default;
iconMotion.close.motions['']={keyframes:closeFrames,origin:'50% 50%',delay:0,duration:Number(closeLiteral[2]),easing:closeLiteral[3]};
iconMotion.minus.motions['']={
 keyframes:[{transform:'scale(.65)'},{transform:'scale(1.12)',offset:.65},{transform:'scale(1)'}],
 origin:'50% 50%',delay:0,duration:ICON_MOTION_MS,easing:'ease-out',
};
// Date stepping and task reordering rotate this downward arrow at the call site.
// Disclosures draw the static glyph and follow their own panel transition.
iconMotion.chevron.motions['']={
 keyframes:[{transform:'none'},{transform:'translateY(1.5px)',offset:.38},{transform:'none'}],
 origin:'6px 6px',delay:0,duration:210,easing:'ease-out',
};
track('apps/native-android/tools/export-native-ui-assets.mjs');track('package-lock.json');
const assets=path.join(output,'assets'),res=path.join(output,'res/drawable');mkdirSync(assets,{recursive:true});mkdirSync(res,{recursive:true});
// Native-only controls and dedicated glyphs extend the shared atlas without changing Web.
const nativeIcons={
 rotate:['000011110000','001100001000','010000000100','000000000010','000000000010','011111101010','010000100111','010000100010','010000100000','010000100000','011111100000','000000000000'],
 study:['000000000000','011111111110','010000000010','010001000010','010001000010','011111111110','010001000010','010001000010','010001000010','011111111110','111111111111','000000000000'],
 back:['000000000000','000001000000','000010000000','000100000000','001000000000','011111111110','001000000000','000100000000','000010000000','000001000000','000000000000','000000000000'],
 info:['000111110000','001000001000','010001000100','100000000010','100001000010','100001000010','100001000010','100001000010','010000000100','001000001000','000111110000','000000000000'],
 eyeopen:['000000000000','000000000000','000011110000','001100001100','010000000010','100001100001','100001100001','010000000010','001100001100','000011110000','000000000000','000000000000'],
 eyeclosed:['000000000000','000000000000','000000000000','000000000000','100000000001','010000000010','001111111100','001001001100','010001000010','000000000000','000000000000','000000000000'],
 friends:['000000000000','001110001110','010001010001','001110001110','000000000000','001110001110','010001010001','100000100001','100000100001','100000100001','000000000000','000000000000'],
 search:['000000000000','001111000000','010000100000','100000010000','100000010000','100000010000','100000010000','010000100000','001111010000','000000001000','000000000100','000000000010'],
 copy:['000000000000','000011111110','000010000010','011111100010','010000100010','010000100010','010000100010','010000111110','010000100000','010000100000','011111100000','000000000000'],
 export:['000001000000','000010100000','000101010000','000001000000','000001000000','000001000000','010001000010','010000000010','010000000010','011111111110','000000000000','000000000000'],
 import:['000001000000','000001000000','000001000000','000101010000','000010100000','000001000000','010000000010','010000000010','010000000010','011111111110','000000000000','000000000000'],
 cloud:['000000000000','000000000000','000011110000','000100001000','011100000100','100000000010','100000000001','100000000001','011111111110','000000000000','000000000000','000000000000'],
 target:['000000000000','011111111110','010000000010','010111111010','010100001010','010101101010','010101101010','010100001010','010111111010','010000000010','011111111110','000000000000'],
 recent:['000000000000','000011110000','010100001100','011000000010','011101000001','000001000001','000001110001','000000000010','001000000010','000110001100','000001110000','000000000000'],
 medal:['000000000000','000111111000','001000000100','001001100100','001001100100','001000000100','000111111000','000010010000','000100001000','000101101000','000110011000','000000000000'],
 pause:['000000000000','000000000000','000110011000','000110011000','000110011000','000110011000','000110011000','000110011000','000110011000','000110011000','000000000000','000000000000'],
 audio:['000000000000','000011111100','000010000100','000011111100','000010000100','000010000100','000010000100','001110011100','010010100100','001100011000','000000000000','000000000000'],
 pan:['000001000000','000011100000','000001000000','000001000000','010001000100','111111111110','010001000100','000001000000','000001000000','000011100000','000001000000','000000000000'],
 undo:['000000000000','000000000000','000100000000','001000000000','011111111000','001000000100','000100000010','000000000010','000000000100','000011111000','000000000000','000000000000'],
 redo:['000000000000','000000000000','000000001000','000000000100','000111111110','001000000100','010000001000','010000000000','001000000000','000111110000','000000000000','000000000000'],
 compass:['000011110000','001100001100','010000000010','010000011010','100000111001','100001010001','100010100001','100111000001','010110000010','010000000010','001100001100','000011110000'],
 archive:['000000000000','000000000000','011110011110','100001100001','101101101101','100001100001','101101101101','100001100001','100001100001','011110011110','000000000000','000000000000'],
 texture:['000000000000','011111111110','010000101010','010000100110','010000101010','011111111110','010100100010','011010100010','010100100010','010000100010','011111111110','000000000000'],
 paste:['000011110000','001110011100','001011110100','001000000100','001011110100','001000000100','001011100100','001000000100','001011110100','001000000100','001111111100','000000000000'],
 trash:['000011110000','011111111110','001000000100','001010010100','001010010100','001010010100','001010010100','001010010100','001010010100','001000000100','000111111000','000000000000']
};
const nativeIconMotions={
 rotate:{keyframes:[{transform:'rotate(0deg)'},{transform:'rotate(52deg)',offset:.55},{transform:'rotate(0deg)'}],origin:'6px 6px',delay:0,duration:420,easing:'ease-out'},
 study:{keyframes:[{transform:'scale(1)'},{transform:'scale(1.12) translateY(-.5px)',offset:.45},{transform:'scale(1)'}],origin:'6px 6px',delay:0,duration:380,easing:'ease-out'},
 back:{keyframes:[{transform:'translateX(0px)'},{transform:'translateX(-1.5px)',offset:.45},{transform:'translateX(0px)'}],origin:'6px 6px',delay:0,duration:260,easing:'ease-out'},
 info:{keyframes:[{transform:'scale(1)'},{transform:'scale(1.12)',offset:.45},{transform:'scale(1)'}],origin:'6px 6px',delay:0,duration:320,easing:'ease-out'},
 friends:{keyframes:[{transform:'translateY(0px)'},{transform:'translateY(-1.2px)',offset:.42},{transform:'translateY(0px)'}],origin:'6px 6px',delay:0,duration:360,easing:'ease-out'},
 search:{keyframes:[{transform:'rotate(0deg)'},{transform:'rotate(-14deg) scale(1.08)',offset:.48},{transform:'rotate(0deg)'}],origin:'5px 5px',delay:0,duration:360,easing:'ease-out'},
 copy:{keyframes:[{transform:'translate(0px,0px)'},{transform:'translate(.8px,-.8px)',offset:.45},{transform:'translate(0px,0px)'}],origin:'6px 6px',delay:0,duration:300,easing:'ease-out'},
 export:{keyframes:[{transform:'translateY(0px)'},{transform:'translateY(-1.4px)',offset:.45},{transform:'translateY(0px)'}],origin:'6px 6px',delay:0,duration:320,easing:'ease-out'},
 import:{keyframes:[{transform:'translateY(0px)'},{transform:'translateY(1.4px)',offset:.45},{transform:'translateY(0px)'}],origin:'6px 6px',delay:0,duration:320,easing:'ease-out'},
 cloud:{keyframes:[{transform:'translateY(0px)'},{transform:'translateY(-1px)',offset:.5},{transform:'translateY(0px)'}],origin:'6px 6px',delay:0,duration:420,easing:'ease-out'},
 target:{keyframes:[{transform:'scale(1)'},{transform:'scale(1.14)',offset:.42},{transform:'scale(1)'}],origin:'6px 6px',delay:0,duration:360,easing:'ease-out'},
 recent:{keyframes:[{transform:'rotate(0deg)'},{transform:'rotate(-36deg)',offset:.5},{transform:'rotate(0deg)'}],origin:'6px 6px',delay:0,duration:380,easing:'ease-out'},
 medal:{keyframes:[{transform:'scale(1)'},{transform:'scale(1.14) rotate(6deg)',offset:.42},{transform:'scale(1.04) rotate(-5deg)',offset:.72},{transform:'scale(1)'}],origin:'6px 5px',delay:0,duration:480,easing:'ease-out'},
 audio:{keyframes:[{transform:'scale(1)'},{transform:'scale(1.1) translateY(-.8px)',offset:.45},{transform:'scale(1)'}],origin:'6px 6px',delay:0,duration:340,easing:'ease-out'},
 undo:{keyframes:[{transform:'rotate(0deg)'},{transform:'rotate(-24deg)',offset:.45},{transform:'rotate(0deg)'}],origin:'6px 6px',delay:0,duration:300,easing:'ease-out'},
 redo:{keyframes:[{transform:'rotate(0deg)'},{transform:'rotate(24deg)',offset:.45},{transform:'rotate(0deg)'}],origin:'6px 6px',delay:0,duration:300,easing:'ease-out'},
 compass:{keyframes:[{transform:'rotate(0deg)'},{transform:'rotate(32deg)',offset:.42},{transform:'rotate(-14deg)',offset:.72},{transform:'rotate(0deg)'}],origin:'6px 6px',delay:0,duration:460,easing:'ease-out'},
 trash:{keyframes:[{transform:'rotate(0deg)'},{transform:'rotate(-10deg)',offset:.3},{transform:'rotate(10deg)',offset:.62},{transform:'rotate(0deg)'}],origin:'6px 8px',delay:0,duration:360,easing:'ease-out'},
};
for(const [name,rows] of Object.entries(nativeIcons)){
 assert.match(name,/^[a-z]+$/);assert.equal(rows.length,12);assert.ok(rows.every(row=>/^[01]{12}$/.test(row)));
 icons[name]=rows;
 const d=rows.flatMap((row,y)=>[...row.matchAll(/1+/g)].map(m=>`M${m.index} ${y}h${m[0].length}v1h-${m[0].length}z`)).join('');
 const motion=nativeIconMotions[name]?{'':nativeIconMotions[name]}:(iconMotion[name]?.motions??{});
 iconMotion[name]={viewBox:[0,0,12,12],layers:[{part:'',path:d,background:false}],motions:motion};
}
writeFileSync(path.join(assets,'native-ui-assets.json'),JSON.stringify({schema:1,sourceHashes,en:EN,icons,brand,iconMotion}));
writeFileSync(path.join(res,'native_brand.xml'),'<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="32dp" android:height="32dp" android:viewportWidth="16" android:viewportHeight="16">\n'+brand.map(p=>`    <path android:fillColor="${p.fill}" android:pathData="${p.path}"/>`).join('\n')+'\n</vector>\n');
console.log(JSON.stringify({translations:Object.keys(EN).length,icons:Object.keys(icons).length,brandPaths:brand.length,sources:Object.keys(sourceHashes).length}));
