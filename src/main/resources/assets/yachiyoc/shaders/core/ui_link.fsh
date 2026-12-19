#version 330

uniform sampler2D Sampler0;
in vec2 texCoord0;
in vec4 vertexColor;
out vec4 fragColor;

void main() {
    float rise = floor(texCoord0.x * 0.5 + 0.25);
    float t = texCoord0.x - 2.0 * rise;
    float delta = texCoord0.y - rise * smoothstep(0.0, 1.0, t);
    // Convert the vertical error to perpendicular screen pixels, even on steep segments.
    float distancePx = abs(delta) / max(length(vec2(dFdx(delta), dFdy(delta))), 0.0001);
    float radiusPx = 0.95 / max(fwidth(texCoord0.y), 0.0001);
    float coverage = 1.0 - smoothstep(radiusPx - 0.65, radiusPx + 0.65, distancePx);
    fragColor = vec4(vertexColor.rgb, vertexColor.a * coverage) * texture(Sampler0, vec2(0.5));
}
