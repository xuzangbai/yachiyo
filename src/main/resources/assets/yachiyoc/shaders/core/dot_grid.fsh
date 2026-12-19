#version 330

uniform sampler2D Sampler0;
in vec2 texCoord0;
in vec4 vertexColor;
out vec4 fragColor;

void main() {
    float d = length(fract(texCoord0) - 0.5);
    float aa = 0.6 * fwidth(texCoord0.x);
    float coverage = 1.0 - smoothstep(0.055 - aa, 0.055 + aa, d);
    fragColor = vec4(vertexColor.rgb, vertexColor.a * coverage) * texture(Sampler0, vec2(0.5));
}
