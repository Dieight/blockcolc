import type { MaterialResponseKind } from "./material-response";
import type { OriginalMaterialPattern } from "./original-materials";

export interface OriginalBlockStylePreset {
  readonly color: number;
  readonly pattern: OriginalMaterialPattern;
  readonly response: MaterialResponseKind;
  readonly transparent?: true;
}

const presets = new Map<string, OriginalBlockStylePreset>();

function add(ids: readonly string[], color: number, pattern: OriginalMaterialPattern,
  response: MaterialResponseKind = "stone", transparent?: true): void {
  const style = { color, pattern, response, ...(transparent ? { transparent } : {}) };
  for (const id of ids) {
    if (presets.has(id)) throw new Error("Duplicate original material for " + id);
    presets.set(id, style);
  }
}

function masonry(prefix: string): string[] {
  return [prefix + "s", prefix + "_slab", prefix + "_stairs", prefix + "_wall"];
}

add(["calcite", "calcite_pillar", "calcite_slab", "calcite_stairs", "calcite_wall"], 0xeeeee8, "mineral-grain");
add(["polished_calcite", "polished_calcite_slab", "polished_calcite_stairs", "polished_calcite_wall"], 0xecece7, "smooth");
add(masonry("polished_calcite_brick"), 0xe8eae7, "cut-masonry");
add([...masonry("packed_ice_brick"), "chiseled_packed_ice"], 0x98b7f2, "ice-facets");
add(masonry("snow_brick"), 0xf7ffff, "snow-masonry");
add(["snow", "snow_block"], 0xf5fafb, "mineral-grain");
add(["ice", "frosted_ice", "brittle_ice"], 0x9bc0f6, "ice-facets", "glass", true);
add(["ice_crystal", "icicle"], 0xc3d9ff, "ice-facets", "glass", true);
add(["packed_ice"], 0xa2c0fb, "ice-facets", "glass");
add(["blue_ice"], 0x82b1ff, "ice-facets", "glass");

add(["chiseled_soulshale"], 0x345759, "cut-masonry");
add(["amethyst_block", "budding_amethyst"], 0x9c7bd2, "mineral-grain");
add(["quartz_block", "chiseled_quartz_block", "quartz_pillar", "quartz_slab", "quartz_stairs",
  "smooth_quartz", "smooth_quartz_slab", "smooth_quartz_stairs"], 0xf5eee7, "mineral-grain");
add(["quartz_bricks"], 0xf4ede6, "cut-masonry");
add(["diorite", "diorite_slab", "diorite_stairs", "diorite_wall"], 0xcbcac8, "mineral-grain");
add(["polished_diorite", "polished_diorite_slab", "polished_diorite_stairs"], 0xd8d8d8, "cut-masonry");
add(masonry("end_stone_brick"), 0xe7e4bf, "cut-masonry");
add(["prismarine_bricks", "prismarine_brick_slab", "prismarine_brick_stairs"], 0x74b7a7, "cut-masonry");
add(["polished_deepslate", "polished_deepslate_slab", "polished_deepslate_stairs", "polished_deepslate_wall"],
  0x545454, "cut-masonry");

const strippedWoodColors = {
  acacia: 0xb77350, birch: 0xd1bd8a, cherry: 0xe6b0ad, dark_oak: 0x513e28,
  jungle: 0xb58b65, mangrove: 0x894640, oak: 0xbe9e65, pale_oak: 0xf3ebe8,
  poplar: 0xb3a798, spruce: 0x8e7048, crimson: 0x9a4e6b, warped: 0x53a096,
};
for (const [wood, color] of Object.entries(strippedWoodColors)) {
  const ends = wood === "crimson" || wood === "warped" ? ["stem", "hyphae"] : ["log", "wood"];
  add(ends.map((end) => "stripped_" + wood + "_" + end), color, "stripped-wood", "wood");
}
add(["stripped_bamboo_block"], 0xd6c685, "stripped-wood", "wood");
add(["cherry_log"], 0x987372, "bark", "wood");
add(["cherry_wood"], 0x432a37, "bark", "wood");
add(["poplar_log"], 0x7b6a5c, "bark", "wood");
add(["poplar_wood"], 0x5e4933, "bark", "wood");
add(["note_block"], 0x795232, "planks", "wood");

add(["tinted_glass"], 0x514858, "glass", "glass", true);
add(["hopper", "iron_chain", "chain"], 0x4b515b, "cast-metal", "metal");
add(["iron_block"], 0xebebeb, "cast-metal", "metal");
add(["gold_block"], 0xf9d158, "cast-metal", "metal");
add(["diamond_block"], 0x82e9e3, "cut-masonry");
add(["emerald_block"], 0x4bd878, "cut-masonry");
add(["lapis_block"], 0x315799, "cut-masonry");
add(["ochre_froglight"], 0xfff3cb, "emissive", "default");
add(["pearlescent_froglight"], 0xfdf0f0, "emissive", "default");
add(["verdant_froglight"], 0xe7f7df, "emissive", "default");
add(masonry("nether_brick"), 0x4d313c, "brick");
add(["red_nether_bricks", "red_nether_brick_slab", "red_nether_brick_stairs", "red_nether_brick_wall"], 0x742c2c, "brick");

const copperColors = { "": 0xd07d5d, exposed_: 0xb38a73, weathered_: 0x7aa886, oxidized_: 0x61b28f };
for (const [oxidation, color] of Object.entries(copperColors)) {
  for (const wax of ["", "waxed_"]) {
    const prefix = wax + oxidation;
    const block = oxidation ? prefix + "copper" : prefix + "copper_block";
    add([block, prefix + "cut_copper", prefix + "cut_copper_slab", prefix + "cut_copper_stairs",
      prefix + "chiseled_copper"], color, "cast-metal", "metal");
  }
}

/** Only exact vanilla block IDs receive a curated override. */
export const ORIGINAL_BLOCK_STYLE_PRESETS: ReadonlyMap<string, OriginalBlockStylePreset> = presets;
