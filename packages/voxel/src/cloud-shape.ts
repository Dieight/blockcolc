import type { CloudKind } from './cloud-layout';

export interface CloudVoxel { x: number; y: number; z: number }
type Lobe = readonly [x: number, y: number, z: number, rx: number, ry: number, rz: number];

export const CLOUD_CELL_STEP = 0.75;

/** Sample overlapping volumes on a cubic lattice and keep only the exterior. */
export function cloudVoxels(kind: CloudKind, variant: number): CloudVoxel[] {
  let seed = variant | 0;
  const random = () => {
    seed = Math.imul(seed, 1664525) + 1013904223 | 0;
    return (seed >>> 0) / 4294967296;
  };
  const lobes: Lobe[] = [];
  const lobe = (...volume: Lobe) => lobes.push(volume);
  switch (kind) {
    case 'cirrus':
      for (let i = 0; i < 9; i++) {
        const tip = Math.max(0, i - 5);
        lobe(-5.6 + i * 1.3, .25 + i * .07 + tip * tip * .08, Math.sin(i * .38) * .85 - .6,
          1.9 - i * .1, .7 - i * .025, 1 - i * .04);
      }
      for (let i = 0; i < 4; i++) {
        lobe(-2 + i * 1.2, .15 + i * .04, .65 + i * .45, 1.45, .56, .72);
      }
      break;
    case 'altocumulus':
      for (let row = 0; row < 2; row++) {
        const count = 4 - row;
        for (let i = 0; i < count; i++) {
          const x = (i - (count - 1) / 2) * 3.2 + (random() - .5) * .4;
          const z = (row - .5) * 3.4 + (random() - .5) * .55;
          const radius = .95 + random() * .45;
          lobe(x, .45, z, radius + .25, .64, radius);
          lobe(x - .3, 1.0 + random() * .45, z - .18, radius, .7 + random() * .45, radius);
        }
      }
      break;
    case 'stratus':
    case 'bank': {
      const bank = kind === 'bank';
      const count = bank ? 7 : 5;
      for (let i = 0; i < count; i++) {
        const x = (i - (count - 1) / 2) * (bank ? 2.55 : 2);
        const z = Math.sin(i * .82) * (bank ? 1.45 : .75);
        lobe(x, .4 + random() * .35, z, 2.05 + random() * .45, .67 + random() * .45, bank ? 1.75 : 2.45);
        lobe(x + .6, .18 + random() * .45, z + (i % 2 === 0 ? 1.45 : -1.55),
          1.7, .58 + random() * .3, 1.35);
      }
      if (bank) lobe(-3.75, .2, -3.75, 3.2, .47, .68);
      break;
    }
    case 'cumulus':
    case 'storm':
      lobe(-.25, .42, .1, 4.55, .82, 2.65);
      for (let i = 0; i < 5; i++) {
        const height = 1.25 + (2 - Math.abs(i - 2)) * .52 + random() * .6;
        lobe((i - 2) * 1.62, height, (random() - .5) * 1.9, 1.45 + random() * .55, 1.35 + random() * .7, 1.75);
      }
      if (kind === 'storm') {
        lobe(-1.15, 4.05, -.2, 2.5, 3.55, 2.12);
        lobe(-.32, 6.25, 0, 2.6, 1.7, 2.5);
        lobe(1.5, 6.75, .17, 3.25, 1.12, 2.12);
        lobe(3.85, 6.53, .45, 2.3, .79, 1.52);
      }
      break;
  }

  const step = CLOUD_CELL_STEP;
  const minX = Math.ceil(Math.min(...lobes.map(([x, , , rx]) => x - rx)) / step);
  const maxX = Math.floor(Math.max(...lobes.map(([x, , , rx]) => x + rx)) / step);
  const minY = Math.ceil(Math.min(...lobes.map(([, y, , , ry]) => y - ry)) / step);
  const maxY = Math.floor(Math.max(...lobes.map(([, y, , , ry]) => y + ry)) / step);
  const minZ = Math.ceil(Math.min(...lobes.map(([, , z, , , rz]) => z - rz)) / step);
  const maxZ = Math.floor(Math.max(...lobes.map(([, , z, , , rz]) => z + rz)) / step);
  const width = maxX - minX + 1, depth = maxZ - minZ + 1;
  const occupied = new Uint8Array(width * depth * (maxY - minY + 1));
  const index = (x: number, y: number, z: number) => ((y - minY) * depth + z - minZ) * width + x - minX;
  for (const [cx, cy, cz, rx, ry, rz] of lobes) {
    for (let y = Math.ceil((cy - ry) / step); y <= Math.floor((cy + ry) / step); y++) {
      const dy = (y * step - cy) / ry;
      for (let z = Math.ceil((cz - rz) / step); z <= Math.floor((cz + rz) / step); z++) {
        const dz = (z * step - cz) / rz;
        for (let x = Math.ceil((cx - rx) / step); x <= Math.floor((cx + rx) / step); x++) {
          const dx = (x * step - cx) / rx;
          if (dx * dx + dy * dy + dz * dz <= 1) occupied[index(x, y, z)] = 1;
        }
      }
    }
  }
  const has = (x: number, y: number, z: number) =>
    x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ && occupied[index(x, y, z)];
  const cells: CloudVoxel[] = [];
  for (let y = minY; y <= maxY; y++) {
    for (let z = minZ; z <= maxZ; z++) {
      for (let x = minX; x <= maxX; x++) {
        if (has(x, y, z) && (!has(x + 1, y, z) || !has(x - 1, y, z)
          || !has(x, y + 1, z) || !has(x, y - 1, z) || !has(x, y, z + 1) || !has(x, y, z - 1))) {
          cells.push({ x, y, z });
        }
      }
    }
  }
  return cells;
}
