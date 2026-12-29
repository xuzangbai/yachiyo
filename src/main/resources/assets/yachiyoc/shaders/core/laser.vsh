#version 330
#moj_import <minecraft:dynamictransforms.glsl>
#moj_import <minecraft:projection.glsl>

in vec3 Position;
in vec4 Color;
in vec2 UV0;
in ivec2 UV1;
in ivec2 UV2;
in vec3 Normal;

out vec2 local;
out vec3 control;
flat out vec4 parameters;
flat out vec4 tint;

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
    local = UV0;
    control = Normal;
    parameters = vec4(float(UV1.x), float(UV1.y) * .001, float(UV2.x) * .005, float(UV2.y));
    tint = Color;
}
