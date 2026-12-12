import { applyNightReadability } from "./night-readability";
import { moonIlluminationAt } from './astronomy';
import type { BlueprintVoxel } from "./blueprint";

export type DayPhase = "night" | "astronomical-twilight" | "nautical-twilight" | "civil-twilight" | "dawn" | "day" | "dusk";

export interface SunState {
  phase: DayPhase;
  position: readonly [number, number, number];
  sunPosition: readonly [number, number, number];
  moonPosition: readonly [number, number, number];
  sunVisibility: number;
  /** Strength of direct solar illumination after apparent-disc visibility. */
  directSunIntensity?: number;
  moonVisibility: number;
  starVisibility: number;
  intensity: number;
  color: number;
  skyColor: number;
  skyZenithColor: number;
  skyHorizonColor: number;
  skyLowerColor: number;
  cloudColor: number;
  fogColor: number;
  hemisphereSkyColor: number;
  hemisphereGroundColor: number;
  hemisphereIntensity: number;
  exposure: number;
  nightFactor: number;
  sunAzimuthDeg?: number;
  sunAltitudeDeg?: number;
  moonAzimuthDeg?: number;
  moonAltitudeDeg?: number;
  moonIllumination?: number;
  moonPhase?: number;
  moonWaxing?: boolean;
  moonBrightLimbAngleDeg?: number;
}

export interface EmissivePoint {
  x: number;
  y: number;
  z: number;
  intensity: number;
}

/** Effective renderer identity keeps legacy kind-only emission distinct from an explicit zero. */
export interface EffectiveEmissionIdentity {
  readonly kind: string;
  readonly level: number;
}

export function effectiveEmissionIdentity(
  voxel: Pick<BlueprintVoxel, "emissiveKind" | "emissiveLevel">,
  projection?: { readonly kind?: string; readonly level?: number },
): EffectiveEmissionIdentity {
  if (projection !== undefined) {
    const kind = projection.kind ?? "";
    return { kind, level: projection.level ?? (kind ? 15 : 0) };
  }
  const kind = voxel.emissiveKind ?? "";
  return { kind, level: voxel.emissiveLevel ?? (kind ? 15 : 0) };
}

/** Private renderer/test seam. The map contains every admitted light point,
 * with source-state colors overriding the warm legacy/default projection. */
export function emissiveColorForPoint(point: EmissivePoint, colors: ReadonlyMap<string, number>): number {
  const exact = colors.get(`${point.x}:${point.y}:${point.z}`);
  if (exact !== undefined) return exact;
  let nearestColor = 0xffb45f;
  let nearestDistance = Number.POSITIVE_INFINITY;
  for (const [key, color] of colors) {
    const [x, y, z] = key.split(":").map(Number);
    const distance = (x! - point.x) ** 2 + (y! - point.y) ** 2 + (z! - point.z) ** 2;
    if (distance < nearestDistance) { nearestDistance = distance; nearestColor = color; }
  }
  return nearestColor;
}

/** Registers the complete lamp-point domain before exact/nearest color projection. */
export function registerEmissivePoint(
  points: EmissivePoint[],
  colors: Map<string, number>,
  point: EmissivePoint,
  color = 0xffb45f,
): void {
  points.push(point);
  colors.set(`${point.x}:${point.y}:${point.z}`, color);
}

export interface SourceLanternEmission {
  readonly kind: "lantern" | "soul-lantern" | string;
  readonly level: number;
  readonly color: number;
}

/** Explicit persisted emission facts win; exact lantern states are only a render projection. */
export function sourceLanternEmissionForVoxel(
  voxel: Pick<BlueprintVoxel, "sourceBlockId" | "sourceBlockState" | "emissiveKind" | "emissiveLevel">,
): SourceLanternEmission | undefined {
  if (voxel.emissiveLevel === 0) return undefined;
  if (voxel.emissiveKind !== undefined || (voxel.emissiveLevel ?? 0) > 0) {
    const kind = voxel.emissiveKind ?? "light";
    return { kind, level: voxel.emissiveLevel ?? 15, color: kind === "ice_crystal" ? 0xb0dad3 : /soul/i.test(kind) ? 0x65cfe3 : /redstone/i.test(kind) ? 0xe94b35 : 0xffb45f };
  }
  const rawId = voxel.sourceBlockId?.trim().toLowerCase();
  if (rawId !== "minecraft:lantern" && rawId !== "minecraft:soul_lantern") return undefined;
  const state = voxel.sourceBlockState;
  if (!state || typeof state !== "object" || Array.isArray(state)
    || Object.keys(state).length !== 2
    || Object.keys(state).some((key) => key !== "hanging" && key !== "waterlogged")
    || (state.hanging !== "true" && state.hanging !== "false")
    || (state.waterlogged !== "true" && state.waterlogged !== "false")) return undefined;
  const soul = rawId === "minecraft:soul_lantern";
  return { kind: soul ? "soul-lantern" : "lantern", level: soul ? 10 : 15, color: soul ? 0x65cfe3 : 0xffb45f };
}

/** Java 26.3 candle light levels are 3, 6, 9 and 12 by candle count. */
export function sourceCandleEmissionForVoxel(
  voxel: Pick<BlueprintVoxel, "sourceBlockId" | "sourceBlockState" | "emissiveKind" | "emissiveLevel">,
): SourceLanternEmission | undefined {
  // Caller first projects explicit persisted emission; zero must not be raised
  // back to a source-derived light by this fallback.
  if (voxel.emissiveKind !== undefined || voxel.emissiveLevel !== undefined) return undefined;
  const rawId = voxel.sourceBlockId?.trim().toLowerCase();
  if (!rawId || !/^minecraft:(?:candle|(?:black|blue|brown|cyan|gray|green|light_blue|light_gray|lime|magenta|orange|pink|purple|red|white|yellow)_candle)$/.test(rawId)) return undefined;
  const state = voxel.sourceBlockState;
  if (!state || typeof state !== "object" || Array.isArray(state)
    || Object.keys(state).length !== 3
    || Object.keys(state).some((key) => key !== "candles" && key !== "lit" && key !== "waterlogged")
    || !/^[1-4]$/.test(state.candles ?? "")
    || state.waterlogged !== "true" && state.waterlogged !== "false"
    || state.lit !== "true") return undefined;
  return { kind: "candle", level: Number(state.candles) * 3, color: 0xffb45f };
}

export type LightingVector = readonly [number, number, number];

export interface DirectionalLightingProjection {
  source: "sun" | "moon" | "none";
  position: LightingVector;
  intensity: number;
  color: number;
}

/** Reuse one shadow map for the dominant visible celestial light. Ambient
 * readability is separate: a hidden/new moon must not invent a night sun. */
export function directionalLightingForState(state: SunState): DirectionalLightingProjection {
  const unit = (value: number): number => Number.isFinite(value) ? Math.max(0, Math.min(1, value)) : 0;
  // sunVisibility already includes apparent-disc direct strength, and is the
  // shared interpolated value when switching synthetic/astronomical sources.
  const sunlight = unit(state.sunVisibility);
  const solarIntensity = (Number.isFinite(state.intensity) ? Math.max(0, state.intensity) : 0) * sunlight;
  const moonAboveHorizon = state.moonPosition.every(Number.isFinite) && state.moonPosition[1] > 0;
  // A perceptual lift makes lunar relief legible in the brightened voxel night;
  // phase/visibility still own whether moonlight exists. Synthetic nights use
  // the same full-disc convention as the existing moon sprite.
  const lunarIntensity = moonAboveHorizon
    ? 0.55 * unit(state.moonVisibility) * Math.sqrt(unit(state.moonIllumination ?? 1)) * (1 - sunlight)
    : 0;
  if (lunarIntensity > solarIntensity) return {
    source: "moon", position: state.moonPosition, intensity: lunarIntensity, color: 0xb3c7e3,
  };
  return { source: solarIntensity > 0 ? "sun" : "none", position: state.position,
    intensity: solarIntensity, color: state.color };
}

/**
 * Returns the direction a directional shadow ray travels from the light source
 * toward the world. Keeping this derived from the same source position used by
 * the renderer makes time/lighting diagnostics prove a real direction change,
 * rather than merely a color or intensity change.
 */
export function shadowDirectionFromPosition(position: LightingVector): LightingVector {
  const length = Math.max(1e-6, Math.hypot(position[0], position[1], position[2]));
  return [-position[0] / length, -position[1] / length, -position[2] / length];
}

/** Put the directional-light camera behind the whole settlement shadow volume.
 * The sun/moon sprites keep their astronomical positions; only the depth-map
 * camera's source is moved, without changing the direction of the rays. */
export function shadowLightPositionForExtent(position: LightingVector, halfExtent: number): LightingVector {
  const length = Math.max(1e-6, Math.hypot(position[0], position[1], position[2]));
  const radius = Math.max(48, Math.max(1, halfExtent) * 2.4);
  return [position[0] / length * radius, position[1] / length * radius, position[2] / length * radius];
}

export function lightingDirectionFingerprint(state: Pick<SunState, "position" | "sunPosition" | "moonPosition">): string {
  return [...state.position, ...state.sunPosition, ...state.moonPosition]
    .map((value) => value.toFixed(4))
    .join(",");
}

export function sunStateForLocalTime(date: Date): SunState {
  const hour = date.getHours() + date.getMinutes() / 60 + date.getSeconds() / 3600;
  const solarProgress = (hour - 6) / 12;
  const elevation = Math.sin(solarProgress * Math.PI);
  const dayFactor = smoothstep(-0.08, 0.2, elevation);
  const horizonWarmth = Math.max(0, 1 - Math.abs(elevation) / 0.42) * dayFactor;
  const nightFactor = 1 - dayFactor;
  const azimuth = (hour / 24) * Math.PI * 2 - Math.PI / 2;
  const daylight = elevation >= 0;
  const radius = 18;
  const sunPosition: readonly [number, number, number] = [
    Math.cos(azimuth) * radius,
    elevation * radius,
    Math.sin(azimuth) * radius,
  ];
  const moonPosition: readonly [number, number, number] = [-sunPosition[0], -sunPosition[1], -sunPosition[2]];
  const directionScale = daylight ? 1 : -1;
  const position: readonly [number, number, number] = [
    Math.cos(azimuth) * radius * directionScale,
    daylight ? 4 + elevation * 15 : 5 + (-elevation) * 7,
    Math.sin(azimuth) * radius * directionScale,
  ];
  const phase: DayPhase = dayFactor < 0.15 ? "night" : hour < 9 ? "dawn" : hour > 16.5 ? "dusk" : "day";
  const sunVisibility = smoothstep(-0.06, 0.08, elevation);
  const moonVisibility = smoothstep(-0.08, 0.12, -elevation);
  const starVisibility = smoothstep(0.12, 0.5, -elevation);
  const skyColor = mixColor(mixColor(0x17243a, 0xb9cddd, dayFactor), 0xd98969, horizonWarmth * 0.62);
  const skyZenithColor = mixColor(mixColor(0x0d1930, 0x669cc3, dayFactor), 0x765f83, horizonWarmth * 0.2);
  const skyHorizonColor = mixColor(skyColor, 0xe49a75, horizonWarmth * 0.42);
  const skyLowerColor = mixColor(mixColor(0x182536, 0xc8d5d2, dayFactor), 0xc77b68, horizonWarmth * 0.3);
  const cloudColor = mixColor(mixColor(0x344256, 0xe7ece8, dayFactor), 0xf0b28e, horizonWarmth * 0.3);
  const lunar=moonIlluminationAt(date);

  const state: SunState = {
    phase,
    position,
    sunPosition,
    moonPosition,
    sunVisibility,
    moonVisibility,
    ...(lunar?{moonIllumination:lunar.fraction,moonPhase:lunar.phase,moonWaxing:lunar.waxing,moonBrightLimbAngleDeg:lunar.angleDeg}:{}),
    starVisibility,
    intensity: mix(0.92, 1.48 + Math.max(0, elevation) * 0.9, dayFactor),
    color: mixColor(mixColor(0x9db7d9, 0xfff1ce, dayFactor), 0xffae68, horizonWarmth * 0.72),
    skyColor,
    skyZenithColor,
    skyHorizonColor,
    skyLowerColor,
    cloudColor,
    fogColor: mixColor(mixColor(0x263444, 0xadc1b8, dayFactor), 0xc98269, horizonWarmth * 0.42),
    hemisphereSkyColor: mixColor(0x7895b5, 0xf4f0dc, dayFactor),
    hemisphereGroundColor: mixColor(0x24382d, 0x4d6659, dayFactor),
    hemisphereIntensity: mix(1.24, 1.12, dayFactor),
    exposure: mix(1.28, 1.22, dayFactor),
    nightFactor,
  };
  return applyNightReadability(state);
}

export function clusterEmissivePoints(points: readonly EmissivePoint[], maximum: number): EmissivePoint[] {
  if (maximum <= 0 || points.length === 0) return [];
  if (points.length <= maximum) return points.map((point) => ({ ...point }));
  const sorted = [...points].sort((left, right) => right.intensity - left.intensity || left.x - right.x || left.z - right.z || left.y - right.y);
  const centers: EmissivePoint[] = [{ ...sorted[0]! }];
  while (centers.length < maximum) {
    const next = sorted.reduce((best, point) => {
      const distance = Math.min(...centers.map((center) => squaredDistance(point, center)));
      return distance > best.distance ? { point, distance } : best;
    }, { point: sorted[0]!, distance: -1 });
    centers.push({ ...next.point });
  }
  for (let iteration = 0; iteration < 5; iteration += 1) {
    const groups = centers.map(() => [] as EmissivePoint[]);
    for (const point of points) {
      let nearest = 0;
      let nearestDistance = squaredDistance(point, centers[0]!);
      for (let index = 1; index < centers.length; index += 1) {
        const distance = squaredDistance(point, centers[index]!);
        if (distance < nearestDistance) { nearest = index; nearestDistance = distance; }
      }
      groups[nearest]!.push(point);
    }
    groups.forEach((group, index) => {
      if (group.length === 0) return;
      const weight = group.reduce((sum, point) => sum + Math.max(1, point.intensity), 0);
      centers[index] = {
        x: group.reduce((sum, point) => sum + point.x * Math.max(1, point.intensity), 0) / weight,
        y: group.reduce((sum, point) => sum + point.y * Math.max(1, point.intensity), 0) / weight,
        z: group.reduce((sum, point) => sum + point.z * Math.max(1, point.intensity), 0) / weight,
        intensity: Math.max(...group.map((point) => point.intensity)),
      };
    });
  }
  return centers;
}

/**
 * Chooses visual glow anchors from real emissive blocks. Unlike clustered
 * point lights, these anchors must never be weighted centroids: a sprite at a
 * centroid can visibly float away from the lamp that emits it.
 */
export function selectEmissiveVisualPoints(points: readonly EmissivePoint[], maximum: number): EmissivePoint[] {
  if (maximum <= 0 || points.length === 0) return [];
  const seenCoordinates = new Set<string>();
  const sorted = [...points]
    .sort((left, right) => right.intensity - left.intensity
      || left.x - right.x || left.z - right.z || left.y - right.y)
    .filter((point) => {
      const key = `${point.x}:${point.y}:${point.z}`;
      if (seenCoordinates.has(key)) return false;
      seenCoordinates.add(key);
      return true;
    });
  if (sorted.length <= maximum) return sorted.map((point) => ({ ...point }));
  const selected: EmissivePoint[] = [{ ...sorted[0]! }];
  while (selected.length < maximum) {
    const next = sorted.reduce((best, point) => {
      if (selected.some((entry) => entry.x === point.x && entry.y === point.y && entry.z === point.z)) return best;
      const distance = Math.min(...selected.map((entry) => squaredDistance(point, entry)));
      if (distance > best.distance) return { point, distance };
      if (distance === best.distance && point.intensity > best.point.intensity) return { point, distance };
      return best;
    }, { point: sorted[0]!, distance: -1 });
    selected.push({ ...next.point });
  }
  return selected;
}

function squaredDistance(left: EmissivePoint, right: EmissivePoint): number {
  return (left.x - right.x) ** 2 + (left.y - right.y) ** 2 + (left.z - right.z) ** 2;
}

function smoothstep(edge0: number, edge1: number, value: number): number {
  const amount = Math.max(0, Math.min(1, (value - edge0) / (edge1 - edge0)));
  return amount * amount * (3 - 2 * amount);
}

function mix(from: number, to: number, amount: number): number {
  return from + (to - from) * amount;
}

function mixColor(from: number, to: number, amount: number): number {
  const clamped = Math.max(0, Math.min(1, amount));
  const fromR = (from >> 16) & 0xff; const fromG = (from >> 8) & 0xff; const fromB = from & 0xff;
  const toR = (to >> 16) & 0xff; const toG = (to >> 8) & 0xff; const toB = to & 0xff;
  return (Math.round(mix(fromR, toR, clamped)) << 16)
    | (Math.round(mix(fromG, toG, clamped)) << 8)
    | Math.round(mix(fromB, toB, clamped));
}
