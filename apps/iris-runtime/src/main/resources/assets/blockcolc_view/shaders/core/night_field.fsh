#version 330
#moj_import <minecraft:dynamictransforms.glsl>
#define bcSkyStars ColorModulator.x
#define bcSkyGalaxy ColorModulator.y
#define bcSkyAurora ColorModulator.z
#define bcSkyDensity ColorModulator.w
#define bcSkyTime ModelOffset.x
#define bcSkyMeteor ModelOffset.y
#define bcSkyColdDirection TextureMat[0].xyz
#define bcSkyGalaxyNormal TextureMat[1].xyz
#moj_import <blockcolc_view:night_field.glsl>
in vec3 skyDirection;
out vec4 fragColor;
void main() {
    // MC 26.2 clears world depth to zero (reverse Z).
    gl_FragDepth = 0.0;
    vec3 radiance = bcNightSkyField(skyDirection, ModelOffset.z > 0.5);
    fragColor = vec4(TextureMat[2].x * radiance, 1.0);
}
