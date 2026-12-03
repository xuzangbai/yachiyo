#version 330

uniform sampler2D InSampler;
layout(std140) uniform SamplerInfo { vec2 OutSize; vec2 InSize; };
layout(std140) uniform FxaaConfig { float Threshold; };
in vec2 texCoord;
out vec4 fragColor;

float luminance(vec3 c) { return dot(c, vec3(0.299, 0.587, 0.114)); }

void main() {
    vec2 pixel = 1.0 / InSize;
    vec4 center = texture(InSampler, texCoord);
    float nw = luminance(texture(InSampler, texCoord + pixel * vec2(-1.0, -1.0)).rgb);
    float ne = luminance(texture(InSampler, texCoord + pixel * vec2(1.0, -1.0)).rgb);
    float sw = luminance(texture(InSampler, texCoord + pixel * vec2(-1.0, 1.0)).rgb);
    float se = luminance(texture(InSampler, texCoord + pixel).rgb);
    float lum = luminance(center.rgb);
    float low = min(lum, min(min(nw, ne), min(sw, se)));
    float high = max(lum, max(max(nw, ne), max(sw, se)));
    if (high - low < max(Threshold, high * 0.1)) {
        fragColor = center;
        return;
    }
    vec2 direction = vec2((sw + se) - (nw + ne), (nw + sw) - (ne + se));
    float reduction = max((nw + ne + sw + se) / 32.0, 0.0078125);
    direction = clamp(direction / (min(abs(direction.x), abs(direction.y)) + reduction), -8.0, 8.0) * pixel;
    vec3 inside = 0.5 * (texture(InSampler, texCoord - direction / 6.0).rgb
                        + texture(InSampler, texCoord + direction / 6.0).rgb);
    vec3 outside = inside * 0.5 + 0.25 * (texture(InSampler, texCoord - direction * 0.5).rgb
                                       + texture(InSampler, texCoord + direction * 0.5).rgb);
    float resultingLuma = luminance(outside);
    fragColor = vec4(resultingLuma < low || resultingLuma > high ? inside : outside, center.a);
}
