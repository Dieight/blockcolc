#version 330
#moj_import <minecraft:projection.glsl>
#moj_import <minecraft:dynamictransforms.glsl>
in vec3 Position;
out vec3 skyDirection;
void main() {
    skyDirection = Position;
    vec4 clip = ModelViewMat * vec4(Position, 1.0);
    gl_Position = vec4(clip.xy, 0.0, clip.w);
}
