#version 330

uniform sampler2D InSampler;
layout(std140) uniform SamplerInfo { vec2 OutSize; vec2 InSize; };
layout(std140) uniform StyleConfig { float Radius; float Fill; float Gradient; };
in vec2 texCoord;
out vec4 fragColor;

void main() {
    vec4 center = texture(InSampler, texCoord);
    vec3 color = center.rgb * center.a;
    float weight = center.a;
    float edge = 0.0;
    for (int ring = 1; ring <= 2; ++ring) {
        float distance = float(ring) * Radius * 0.5;
        for (int i = 0; i < 8; ++i) {
            float angle = float(i) * 0.78539816;
            vec2 offset = vec2(cos(angle), sin(angle)) * distance / InSize;
            vec4 sampleColor = texture(InSampler, texCoord + offset);
            float strength = sampleColor.a * (ring == 1 ? 0.92 : 0.42);
            color += sampleColor.rgb * strength;
            weight += strength;
            edge = max(edge, abs(center.a - sampleColor.a) * (ring == 1 ? 0.92 : 0.42));
        }
    }
    vec3 tint = color / max(weight, 0.001);
    float gradient = mix(1.0, 0.58 + 0.42 * (0.5 + 0.5 * cos(texCoord.y * 48.0)), Gradient);
    float alpha = clamp(max(edge, Fill * center.a * gradient), 0.0, 1.0);
    fragColor = vec4(tint * gradient, alpha);
}
