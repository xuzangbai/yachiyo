#version 330
#moj_import <minecraft:dynamictransforms.glsl>

in vec3 skyDirection;
out vec4 fragColor;

float hash(vec2 grid) {
    return fract(sin(dot(grid, vec2(127.1, 311.7))) * 43758.5453);
}

void main() {
    vec3 ray = normalize(skyDirection);
    float height = smoothstep(0.0, 0.8, ray.y);
    vec3 color = mix(ColorModulator.rgb, ModelOffset, height);
#ifdef CUSTOM_STARS
    vec2 field = vec2(atan(ray.z, ray.x), asin(clamp(ray.y, -1.0, 1.0))) * 140.0;
    float density = hash(floor(field));
    vec2 point = vec2(hash(floor(field) + 1.5), hash(floor(field) + 8.7)) * 0.7 + 0.15;
    float star = (1.0 - smoothstep(0.02, 0.16, length(fract(field) - point))) * step(0.96, density);
    color += vec3(0.72, 0.76, 0.90) * star * (0.28 + 0.72 * height);
#endif
    fragColor = vec4(clamp(color, 0.0, 1.0), 1.0);
}
