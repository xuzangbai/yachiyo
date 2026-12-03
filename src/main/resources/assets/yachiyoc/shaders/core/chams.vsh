#version 330
#moj_import <minecraft:dynamictransforms.glsl>
#moj_import <minecraft:projection.glsl>

in vec3 Position;
in vec4 Color;
in vec3 Normal;
out vec4 tint;

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
    float light = 0.7 + 0.3 * abs(dot(normalize(Normal), normalize(vec3(0.25, 0.9, 0.35))));
    tint = vec4(Color.rgb * light, Color.a);
}
