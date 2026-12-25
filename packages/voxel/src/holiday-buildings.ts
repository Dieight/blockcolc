import type { BlueprintVoxel, MaterialId } from './blueprint-model';
/** Self-authored block keepsakes; downloaded textures are optional. */
export function holidayBuildingBlueprint(id:string,title:string) {
 if(id==='birthday')return birthdayBuildingBlueprint(title);
 const cells=new Map<string,BlueprintVoxel>();
 const lightProps=(b:string):Partial<BlueprintVoxel>=>{
  if(b==='lantern')return {sourceBlockState:{hanging:'true',waterlogged:'false'},emissiveKind:'lantern',emissiveLevel:15};
  if(b==='soul_lantern')return {sourceBlockState:{hanging:'true',waterlogged:'false'},emissiveKind:'soul_lantern',emissiveLevel:12};
  if(b==='glowstone'||b==='ochre_froglight'||b==='shroomlight')return {emissiveKind:'glowstone',emissiveLevel:15};
  if(b==='sea_lantern'||b==='pearlescent_froglight'||b==='end_rod')return {emissiveKind:'ice_crystal',emissiveLevel:14};
  if(b==='jack_o_lantern')return {emissiveKind:'jack_o_lantern',emissiveLevel:15};
  if(b==='redstone_lamp')return {emissiveKind:'redstone_lamp',emissiveLevel:14};
  if(b==='verdant_froglight')return {emissiveKind:'festive_green',emissiveLevel:14};
  if(b==='candle'||b.endsWith('_candle'))return {sourceBlockState:{candles:'1',lit:'true',waterlogged:'false'},emissiveKind:'candle',emissiveLevel:12};
  return {};
 };
 const put=(x:number,y:number,z:number,b:string,m:MaterialId='accent')=>cells.set(`${x}:${y}:${z}`,{x,y,z,materialId:m,buildOrder:0,sourceBlockId:`minecraft:${b}`,...lightProps(b)});
 const box=(x0:number,x1:number,y0:number,y1:number,z0:number,z1:number,b:string,m:MaterialId='accent')=>{for(let x=x0;x<=x1;x++)for(let y=y0;y<=y1;y++)for(let z=z0;z<=z1;z++)put(x,y,z,b,m);};
 box(-5,5,0,0,-4,4,'stone_bricks','stone');
 const garden=(flower:string)=>{for(const x of [-4,-3,3,4])for(let z=-3;z<=3;z++){put(x,1,z,'grass_block');if((x+z)%2===0)put(x,2,z,flower);}};
 const bench=()=>{box(-2,2,1,1,3,3,'oak_slab','plank');for(const x of [-2,2])put(x,2,3,'oak_fence','wood');};
 const pavilion=(a:string,b=a)=>{for(const x of [-3,3])for(const z of [-2,2])box(x,x,1,4,z,z,'oak_log','wood');for(let x=-4;x<=4;x++)for(let z=-3;z<=3;z++)put(x,5,z,(x+z)%2===0?a:b,'roof');};
 const lamps=()=>{for(const x of [-2,2])put(x,4,0,'lantern','glass');};
 const gifts=()=>{box(-4,-3,1,2,-3,-2,'red_concrete');box(3,4,1,2,2,3,'yellow_concrete');for(const x of [-4,-3])put(x,2,-2,'white_concrete');};
 const christmasCabinAndTree=()=>{
  // Snowy stone courtyard border
  for(let x=-5;x<=5;x++){put(x,0,-4,'snow_block','stone');put(x,0,4,'snow_block','stone');}
  for(let z=-3;z<=3;z++){put(-5,0,z,'snow_block','stone');put(5,0,z,'snow_block','stone');}
  // Cozy spruce-timber cabin on the left (x: -4..0, z: -3..1)
  for(const x of [-4,0])for(const z of [-3,1])box(x,x,1,4,z,z,'spruce_log','wood');
  box(-3,-1,1,4,-3,-3,'spruce_planks','plank');
  box(-4,-4,1,4,-2,0,'spruce_planks','plank');
  box(0,0,1,4,-2,0,'spruce_planks','plank');
  box(-3,-1,1,4,1,1,'spruce_planks','plank');
  // Doorway recess + glowing hearth windows + warm porch lantern
  put(-2,1,1,'dark_oak_planks','wood');put(-2,2,1,'dark_oak_planks','wood');
  put(-3,2,1,'ochre_froglight','glass');put(-1,2,1,'ochre_froglight','glass');
  put(-4,2,-1,'glowstone','glass');put(0,2,-1,'glowstone','glass');
  put(-2,3,2,'lantern','glass');
  // Warm pitched cabin roof with snowy ridge & cobblestone chimney
  for(let x=-5;x<=1;x++)for(let z=-4;z<=2;z++)put(x,5,z,'dark_oak_planks','roof');
  for(let x=-4;x<=0;x++)for(let z=-3;z<=1;z++)put(x,6,z,'snow_block','roof');
  for(let x=-3;x<=-1;x++)for(let z=-2;z<=0;z++)put(x,7,z,'snow_block','roof');
  box(-4,-4,5,8,-3,-3,'cobblestone','stone');put(-4,9,-3,'snow_block','stone');
  // Decorated spruce Christmas tree on the right (center x: 3, z: -1)
  box(3,3,1,8,-1,-1,'spruce_log','wood');
  for(let y=3;y<=9;y++){
   const r=y<=4?2:y<=7?1:0;
   for(let dx=-r;dx<=r;dx++)for(let dz=-r;dz<=r;dz++){
    if(r===2&&Math.abs(dx)===2&&Math.abs(dz)===2)continue;
    put(3+dx,y,-1+dz,'spruce_leaves','accent');
   }
  }
  // Glowing festive ornaments + snow tips + glowing star topper
  put(1,4,-1,'redstone_lamp','glass');put(5,4,-1,'sea_lantern','glass');put(3,4,1,'glowstone','glass');put(3,4,-3,'verdant_froglight','glass');
  put(2,6,0,'glowstone','glass');put(4,6,-2,'redstone_lamp','glass');put(2,6,-2,'sea_lantern','glass');put(4,6,0,'snow_block','stone');
  put(3,8,0,'snow_block','stone');put(3,10,-1,'glowstone','glass');
  // Festive gift pile beneath the tree and beside the cabin porch
  box(1,2,1,2,2,3,'red_concrete','accent');put(1,2,2,'yellow_concrete','accent');put(2,2,3,'white_concrete','accent');
  box(3,4,1,1,2,3,'yellow_concrete','accent');put(4,2,2,'green_concrete','accent');
  put(-4,1,2,'red_concrete','accent');put(-4,2,2,'white_concrete','accent');
  put(-3,1,3,'green_concrete','accent');put(0,1,3,'lantern','glass');
 };
 const sparks=(palette:readonly string[])=>{for(const [i,x]of [-3,3].entries()){box(x,x,1,5,0,0,'iron_bars','stone');for(const [dx,dy,dz]of [[0,2,0],[2,0,0],[-2,0,0],[0,-2,0],[0,0,2],[0,0,-2]])put(x+dx!,6+dy!,dz!,palette[i%palette.length]!);}};
 switch(id){
 case'new-year':sparks(['glowstone','sea_lantern']);gifts();put(-1,2,0,'lantern','glass');put(1,2,0,'lantern','glass');break;
 case'spring-festival':pavilion('red_terracotta','dark_oak_planks');lamps();bench();break;
 case'valentine':garden('rose_bush');box(0,0,1,3,0,0,'oak_fence','wood');box(-1,1,4,4,0,1,'red_concrete');put(0,4,2,'oak_trapdoor','wood');put(-2,3,0,'lantern','glass');put(2,3,0,'lantern','glass');bench();break;
 case'lantern':pavilion('red_concrete','yellow_concrete');for(const x of [-2,0,2]){put(x,3,0,'yellow_stained_glass','glass');put(x,2,0,'red_concrete');put(x,4,0,'lantern','glass');}break;
 case'women':garden('dandelion');box(-2,2,1,2,-3,-3,'bookshelf','plank');put(-2,3,-3,'lantern','glass');put(2,3,-3,'lantern','glass');bench();break;
 case'nowruz':for(const x of [-3,3])box(x,x,1,4,-2,2,'glass','glass');for(const z of [-2,2])box(-3,3,1,4,z,z,'glass','glass');box(-3,3,5,5,-2,2,'glass','glass');garden('poppy');put(0,1,0,'moss_block');put(0,2,0,'oak_sapling');put(-2,4,0,'lantern','glass');put(2,4,0,'lantern','glass');break;
 case'songkran':box(-4,0,1,1,-2,2,'water','glass');for(const [x,y]of [[2,1],[1,2],[3,2],[0,3],[4,3],[1,4],[3,4],[2,5]])put(x!,y!,0,'oak_planks','plank');box(2,2,2,4,0,0,'oak_log','wood');put(2,6,0,'sea_lantern','glass');garden('cornflower');break;
 case'labour':pavilion('spruce_planks');put(-2,1,0,'crafting_table','plank');put(2,1,0,'anvil','stone');put(2,1,-2,'barrel','wood');lamps();bench();break;
 case'africa':pavilion('oak_leaves');garden('oxeye_daisy');box(-2,2,1,1,-3,-3,'bookshelf','plank');lamps();bench();break;
 case'children':box(-2,2,1,4,-2,2,'yellow_concrete');box(-3,3,5,5,-3,3,'light_blue_concrete','roof');for(let i=-3;i<=3;i++){put(i,5,3,'white_concrete');put(0,5+i,3,'white_concrete');}put(0,5,4,'glowstone','glass');put(-2,4,3,'lantern','glass');put(2,4,3,'lantern','glass');gifts();break;
 case'dragon-boat':box(-4,4,1,1,-2,2,'light_blue_concrete');box(-4,4,2,2,-1,1,'oak_planks','plank');for(const x of [-4,4])box(x,x,3,3,-1,1,'oak_planks','plank');box(4,4,3,4,0,0,'lime_concrete');put(4,5,0,'glowstone','glass');put(-4,4,0,'lantern','glass');for(const x of [-2,0,2])for(const z of [-2,2])put(x,3,z,'oak_slab','wood');break;
 case'france':sparks(['redstone_lamp','sea_lantern']);box(-2,2,1,1,-2,2,'quartz_block','stone');box(-1,1,2,2,-1,1,'water','glass');put(0,3,0,'glowstone','glass');break;
 case'us-independence':pavilion('red_concrete','white_concrete');sparks(['sea_lantern','glowstone']);lamps();bench();break;
 case'china-national':pavilion('red_terracotta','yellow_concrete');lamps();bench();box(0,0,1,7,-3,-3,'iron_bars','stone');box(1,3,5,7,-3,-3,'red_concrete');put(1,6,-3,'glowstone','glass');break;
 case'mid-autumn':pavilion('dark_oak_planks');garden('dandelion');lamps();bench();break;
 case'oktoberfest':pavilion('blue_concrete','white_concrete');for(const x of [-2,0,2]){put(x,1,-1,'barrel','wood');put(x,2,-1,'wheat');}lamps();bench();break;
 case'halloween':box(-3,3,1,3,-2,-2,'orange_concrete');box(-3,-3,1,3,-1,2,'orange_concrete');box(3,3,1,3,-1,2,'orange_concrete');box(-3,3,4,4,-2,2,'dark_oak_planks','roof');put(-2,1,2,'jack_o_lantern','glass');put(2,1,2,'jack_o_lantern','glass');put(0,3,0,'soul_lantern','glass');gifts();break;
 case'day-of-dead':garden('orange_tulip');for(const x of [-2,2])box(x,x,1,4,0,0,'oak_fence','wood');for(let x=-2;x<=2;x++)put(x,5,0,['yellow_concrete','magenta_concrete','cyan_concrete','orange_concrete','lime_concrete'][x+2]!);lamps();bench();break;
 case'christmas':christmasCabinAndTree();break;
 case'carnival':pavilion('magenta_concrete','yellow_concrete');box(-2,2,1,1,-2,1,'note_block','wood');for(const x of [-2,2]){put(x,2,0,'brown_concrete');put(x,3,0,'white_concrete');}lamps();break;
 default:throw new Error('Unknown holiday building');
 }
 const ordered=[...cells.values()].sort((a,b)=>a.y-b.y||a.x-b.x||a.z-b.z),maxY=Math.max(...ordered.map(v=>v.y));
 return{schemaVersion:1 as const,id:`builtin-holiday-${id}-v1`,title,bounds:{minX:-5,maxX:5,minY:0,maxY,minZ:-4,maxZ:4},voxels:ordered.map((v,i)=>({...v,buildOrder:Math.floor(i*10000/ordered.length),stage:'details' as const}))};
}

export function birthdayBuildingBlueprint(title='生日小蛋糕') {
 const voxels:BlueprintVoxel[]=[];
 const put=(x:number,y:number,z:number,block:string,materialId:MaterialId='accent')=>voxels.push({x,y,z,materialId,sourceBlockId:`minecraft:${block}`,buildOrder:10000});
 for(let x=-3;x<=3;x++)for(let z=-3;z<=3;z++)put(x,0,z,'smooth_quartz','stone');
 for(let x=-2;x<=2;x++)for(let z=-2;z<=2;z++){
  put(x,1,z,'brown_terracotta');put(x,2,z,'white_wool');
  if((Math.abs(x)===2||Math.abs(z)===2)&&(x+z)%3===0)put(x,3,z,'white_wool');
 }
 for(const [x,z]of [[-1,-1],[1,-1],[-1,1],[1,1]])put(x!,3,z!,'red_wool');
 voxels.push({x:0,y:3,z:0,materialId:'accent',sourceBlockId:'minecraft:candle',sourceBlockState:{candles:'3',lit:'true',waterlogged:'false'},emissiveKind:'candle',emissiveLevel:12,buildOrder:10000});
 return{schemaVersion:1 as const,id:'builtin-birthday-cake-v1',title,bounds:{minX:-3,maxX:3,minY:0,maxY:3,minZ:-3,maxZ:3},voxels:voxels.map(voxel=>({...voxel,stage:'details' as const}))};
}
