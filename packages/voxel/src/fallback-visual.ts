import type { BlueprintVoxel } from "./blueprint";
import { ORIGINAL_BLOCK_STYLE_PRESETS } from "./original-block-styles";
import { materialResponseForVoxel, type MaterialResponseKind } from "./material-response";
import {
  isOriginalMaterialPattern,
  originalPatternForBlockId,
  type OriginalMaterialPattern,
} from "./original-materials";

export interface FallbackVisualStyle {
  key: string;
  color: number;
  response: MaterialResponseKind;
  pattern: OriginalMaterialPattern;
  transparent: boolean;
  opacity: number;
}

const BASE_COLORS: Readonly<Record<string, number>> = {
  stone: 0x7f8b84,
  wood: 0x6f4e35,
  plank: 0xa9865d,
  roof: 0x6e3e32,
  glass: 0x8eb4b7,
  accent: 0xc3b18d,
};

const DYE_COLORS: Readonly<Record<string, number>> = {
  white: 0xf9fffe, orange: 0xf9801d, magenta: 0xc74ebd, light_blue: 0x3ab3da,
  yellow: 0xfed83d, lime: 0x80c71f, pink: 0xed8dac, gray: 0x474f52,
  light_gray: 0x9d9d97, cyan: 0x169c9c, purple: 0x8932b8, blue: 0x3c44aa,
  brown: 0x835432, green: 0x5e7c16, red: 0xb02e26, black: 0x1d1d21,
};

const WOOD_COLORS: Readonly<Record<string, number>> = {
  pale_oak: 0xd6c6a5, dark_oak: 0x5d402b, mangrove: 0x8e3c50, cherry: 0xf8c8c0,
  spruce: 0x76553c, birch: 0xd8c18b, jungle: 0xa97c55, acacia: 0xa85b36,
  bamboo: 0xc5a746, crimson: 0x6d2635, warped: 0x2d7d78, oak: 0xb68c55, poplar: 0xb3a497,
};

const TERRACOTTA_COLORS:Readonly<Record<string,number>>={white:0xd3b59e,orange:0xa95827,magenta:0x95576c,light_blue:0x716c89,yellow:0xba8524,lime:0x677532,pink:0xa14f4f,gray:0x3d2e29,light_gray:0x876b62,cyan:0x565b5b,purple:0x764556,blue:0x4a3b5b,brown:0x4d3326,green:0x4c542b,red:0x913e2c,black:0x251810};

const CORAL_COLORS: Readonly<Record<string, number>> = {
  tube: 0x3c66cb, brain: 0xd969aa, bubble: 0xa348c6, fire: 0xce493e, horn: 0xe5cb4b,
};

export function fallbackVisualStyleForVoxel(
  voxel: Pick<BlueprintVoxel, "materialId" | "sourceBlockId">,
): FallbackVisualStyle {
  const path = voxel.sourceBlockId?.toLowerCase().split(":").pop() ?? "";
  const namespace = voxel.sourceBlockId?.includes(":") ? voxel.sourceBlockId.toLowerCase().split(":")[0] : "minecraft";
  const curated = namespace === "minecraft" ? ORIGINAL_BLOCK_STYLE_PRESETS.get(path) : undefined;
  if (curated) return fallbackStyle(curated.color, curated.response, curated.pattern, curated.transparent === true);
  const componentPath = path === "stone_button" || path === "stone_pressure_plate"
    || path === "polished_blackstone_button" || path === "polished_blackstone_pressure_plate"
    || path === "light_weighted_pressure_plate" || path === "heavy_weighted_pressure_plate";
  const componentColor = path === "stone_button" || path === "stone_pressure_plate" ? 0x7d8581
    : path === "polished_blackstone_button" || path === "polished_blackstone_pressure_plate" ? 0x4d5655
      : path === "light_weighted_pressure_plate" ? 0xd6ad3f
        : path === "heavy_weighted_pressure_plate" ? 0xb7b9b2 : undefined;
  const dyed = Object.entries(DYE_COLORS).find(([name]) => path === name || path.startsWith(`${name}_`));
  const wood = Object.entries(WOOD_COLORS).find(([name]) => path === name || path.startsWith(`${name}_`));
  const coral = /^(dead_)?(tube|brain|bubble|fire|horn)_coral(?:_block|_fan|_wall_fan)?$/.exec(path);
  let color = BASE_COLORS[voxel.materialId] ?? 0xc3b18d;
  let response = materialResponseForVoxel(voxel);
  const pattern = originalPatternForBlockId(voxel.sourceBlockId, voxel.materialId);
  let transparent = voxel.materialId === "glass";

  if ((componentPath || coral || path === "sea_pickle") && namespace !== "minecraft") {
    // Unknown/modded component IDs retain the semantic material fallback.
  } else if (coral) {
    color = coral[1] ? 0x8a8b81 : CORAL_COLORS[coral[2]!]!;
  } else if (path === "sea_pickle") {
    color = 0x809f48;
  } else if (componentColor !== undefined) {
    color = componentColor;
  } else if (dyed && /(?:wool|carpet|concrete|terracotta|glazed_terracotta|glass|glass_pane|bed|banner|candle|cushion|shulker_box)/.test(path)) {
    color = path.endsWith('_terracotta')&&!path.endsWith('_glazed_terracotta')?TERRACOTTA_COLORS[dyed[0]]!:dyed[1];
  } else if (wood && /(?:planks|log|wood|stem|hyphae|bamboo|shelf|bookshelf|door|trapdoor|fence|gate|sign|button|pressure_plate|stairs|slab)/.test(path)) {
    color = wood[1];
    response = "wood";
  } else if (/(?:^|_)ore(?:_|$)/.test(path)) {
    color = oreColor(path);
  } else if (path.includes("copper")) {
    color = path.includes("oxidized") ? 0x51a68c
      : path.includes("weathered") ? 0x7c9b89
        : path.includes("exposed") ? 0xc27a4e
          : 0xb8673e;
    response = "metal";
  } else if (path.includes("resin")) {
    color = 0xd97845;
  } else if (path.includes("pale_moss")) {
    color = 0x72845d;
  } else if (/^(?:red|orange|yellow)_poplar_leaves$/.test(path)) {
    color = path.startsWith("red_") ? 0xb64d49 : path.startsWith("orange_") ? 0xd27b3c : 0xd4b84c;
  } else if (path === "red_shrub") {
    color = 0xb74d3e;
  } else if (path.includes("shelf_mushroom")) {
    color = 0x9c634a;
  } else if (path === "red_mushroom" || path === "red_mushroom_block") {
    color = 0xb94f3f;
  } else if (path === "brown_mushroom" || path === "brown_mushroom_block") {
    color = 0x886348;
  } else if (path === "straw_bed" || path === "hay_block") {
    color = 0xc4a64c;
  } else if (path.includes("sculk")) {
    color = 0x165c63;
  } else if (path.includes("sulfur")) {
    color = 0xd6c653;
  } else if (path.includes("cinnabar")) {
    color = 0xa24b3d;
  } else if (path.includes("deepslate") || path.includes("blackstone") || path.includes("basalt")) {
    color = 0x4d5655;
  } else if (path.includes("tuff")) {
    color = 0x65756c;
  } else if (path.includes("granite")) {
    color = 0x9b6a5b;
  } else if (path.includes("diorite") || path.includes("calcite") || path.includes("quartz")) {
    color = 0xc9cbc3;
  } else if (path.includes("red_sandstone")) {
    color = 0xba7042;
  } else if (path.includes("sandstone") || path === "sand" || path.includes("end_stone")) {
    color = 0xcbb887;
  } else if (path.includes("andesite") || path.includes("stone") || path.includes("cobble")) {
    color = 0x7d8581;
  } else if (path.includes("nether_brick") || path.includes("netherrack")) {
    color = 0x74413f;
  } else if (path.includes("mud_brick") || path.includes("mud")) {
    color = 0x776453;
  } else if (path === "bricks" || path.includes("brick_block")) {
    color = 0x9d5c4c;
  } else if (path.includes("prismarine")) {
    color = 0x59988d;
  } else if (path.includes("purpur")) {
    color = 0x9d6d9d;
  } else if (path.includes("obsidian")) {
    color = 0x3d334c;
  } else if (path.includes("iron")) {
    color = 0xb7b9b2;
  } else if (path.includes("gold")) {
    color = 0xd6ad3f;
  } else if (path.includes("netherite")) {
    color = 0x4e474b;
  } else if (path === "cherry_leaves" || path === "flowering_azalea_leaves") {
    color = 0xe8a8c4;
  } else if (path.includes("spruce_leaves")) {
    color = 0x4d6e4e;
  } else if (path.includes("birch_leaves")) {
    color = 0x7d9449;
  } else if (path.includes("mangrove_leaves") || path.includes("jungle_leaves") || path.includes("dark_oak_leaves")) {
    color = 0x3f6b3f;
  } else if (/(?:grass|moss|leaves|vine|azalea|fern)/.test(path)) {
    color = 0x638453;
  } else if (/(?:dirt|podzol|mycelium|soul_soil|farmland)/.test(path)) {
    color = 0x79634e;
  } else if (/(?:sand|gravel)/.test(path)) {
    color = path.includes("red_") ? 0xb66c42 : 0xc7b88b;
  } else if (path.includes("snow")) {
    color = 0xe5ece8;
  }

  if (/(?:^|_)glass(?:_|$)|(?:^|_)ice(?:_|$)/.test(path)) {
    transparent = true;
    response = "glass";
  }
  return fallbackStyle(color, response, pattern, transparent);
}

function fallbackStyle(color: number, response: MaterialResponseKind, pattern: OriginalMaterialPattern,
  transparent: boolean): FallbackVisualStyle {
  return {
    key: `fallback:${color.toString(16).padStart(6, "0")}:${response}:${pattern}:${transparent ? "t" : "o"}`,
    color,
    response,
    pattern,
    transparent,
    opacity: transparent ? 0.44 : 1,
  };
}

/** Narrow material palette for the private multi-part original shapes. */
export function fallbackVisualStyleForOriginalComponent(
  voxel: Pick<BlueprintVoxel, "sourceBlockId" | "sourceBlockState" | "materialId">,
  componentKey: string,
): FallbackVisualStyle {
  const path = voxel.sourceBlockId?.toLowerCase().split(":").pop() ?? "";
  const namespace = voxel.sourceBlockId?.includes(":") ? voxel.sourceBlockId.toLowerCase().split(":")[0] : "minecraft";
  if (namespace === "minecraft" && componentKey === "carpet") {
    const moss = path === "moss_carpet";
    const dye = Object.entries(DYE_COLORS).find(([name]) => path === `${name}_carpet`);
    return componentStyle(moss ? 0x74895f : dye?.[1] ?? 0x74895f, "default", moss ? "foliage" : "fabric");
  }
  if (namespace === "minecraft" && path === "pale_moss_carpet") {
    if (componentKey === "pale-moss-base") return componentStyle(0x72845d, "default", "foliage");
    if (componentKey.startsWith("pale-moss-")) return componentStyle(0x667954, "default", "foliage");
  }
  if (namespace === "minecraft" && path === "lever") {
    if (componentKey === "lever-base") return componentStyle(0x7d8581, "stone", "stone");
    if (componentKey === "lever-handle") return componentStyle(0x8b6745, "wood", "bark");
  }
  if (namespace === "minecraft" && (path === "lantern" || path === "soul_lantern")) {
    if (componentKey === "lantern-frame") return componentStyle(0x525a57, "metal", "metal");
    if (componentKey === "lantern-core-warm") return componentStyle(0xffc66a, "default", "emissive");
    if (componentKey === "lantern-core-soul") return componentStyle(0x65cfe3, "default", "emissive");
  }
  if (namespace === "minecraft" && (path === "candle" || Object.keys(DYE_COLORS).some((dye) => path === `${dye}_candle`))) {
    if (componentKey === "candle-wax") return componentStyle(fallbackVisualStyleForVoxel(voxel).color, "default", "smooth");
    if (componentKey === "candle-wick") return componentStyle(voxel.sourceBlockState?.lit === "true" ? 0xffbb63 : 0x3d352e,
      "default", voxel.sourceBlockState?.lit === "true" ? "emissive" : "smooth");
  }
  if (namespace === "minecraft" && (path === "straw_bed" || Object.keys(DYE_COLORS).some((dye) => path === `${dye}_bed`))) {
    if (componentKey === "bed-cover") return componentStyle(fallbackVisualStyleForVoxel(voxel).color, "default", "fabric");
    if (componentKey === "bed-legs") return componentStyle(0x87643f, "wood", "bark");
    if (componentKey === "bed-pillow") return componentStyle(0xeae6d8, "default", "fabric");
    if (componentKey === "bed-straw-base") return componentStyle(0xc4a64c, "default", "straw");
    if (componentKey === "bed-straw-pillow") return componentStyle(0xe0cf91, "default", "straw");
  }
  return fallbackVisualStyleForVoxel(voxel);
}

function componentStyle(color: number, response: MaterialResponseKind, pattern: OriginalMaterialPattern): FallbackVisualStyle {
  return {
    key: `fallback:${color.toString(16).padStart(6, "0")}:${response}:${pattern}:o`,
    color,
    response,
    pattern,
    transparent: false,
    opacity: 1,
  };
}

export function parseFallbackVisualKey(key: string): FallbackVisualStyle | undefined {
  const match = /^fallback:([0-9a-f]{6}):(default|stone|wood|metal|glass):([^:]+):(t|o)$/.exec(key);
  if (!match || !isOriginalMaterialPattern(match[3]!)) return undefined;
  const transparent = match[4] === "t";
  return {
    key,
    color: Number.parseInt(match[1]!, 16),
    response: match[2] as MaterialResponseKind,
    pattern: match[3],
    transparent,
    opacity: transparent ? 0.44 : 1,
  };
}

function oreColor(path: string): number {
  if (path.includes("coal")) return 0x5f625f;
  if (path.includes("iron")) return 0xa8927d;
  if (path.includes("gold")) return 0xc5a344;
  if (path.includes("redstone")) return 0x9f4d46;
  if (path.includes("diamond")) return 0x5ca6a1;
  if (path.includes("emerald")) return 0x57966b;
  if (path.includes("lapis")) return 0x526f9f;
  if (path.includes("copper")) return 0xa86e55;
  if (path.includes("quartz")) return 0xbda99a;
  return 0x7f827c;
}

export type StaticFluidKind = "water" | "lava";

export function staticFluidKind(voxel: Pick<BlueprintVoxel, "sourceBlockId">): StaticFluidKind | undefined {
  const id = voxel.sourceBlockId?.toLowerCase();
  return id === "minecraft:water" || id === "minecraft:bubble_column" ? "water"
    : id === "minecraft:lava" ? "lava"
      : undefined;
}

export function staticFluidHeight(voxel: Pick<BlueprintVoxel, "sourceBlockState">): number {
  const rawLevel = Number(voxel.sourceBlockState?.level ?? "0");
  const level = Number.isInteger(rawLevel) && rawLevel >= 0 && rawLevel <= 15 ? rawLevel : 0;
  // Java 26.3 LiquidBlock maps levels 0..7 to source/flow amounts 8..1 and
  // levels 8..15 to falling fluid with amount 8; FlowingFluid own height is
  // amount / 9. Adjacent same-fluid cells above are handled by the resource
  // fluid planner, which promotes the lower cell to full height.
  return (level >= 8 ? 8 : 8 - level) / 9;
}
