#version 330

#moj_import <minecraft:dynamictransforms.glsl>

uniform sampler2D Sampler0;
in vec4 vertexColor;
in vec2 texCoord0;
out vec4 fragColor;

// Average the glyph over the screen pixel. Bias each bilinear sample toward
// its texel center when enlarged, keeping interiors sharp and edges continuous.
float coverage(vec2 pos, vec2 footprint, vec2 atlas) {
    vec2 edge = floor(pos + 0.5);
    vec2 uv = edge + clamp((pos - edge) / footprint, -0.5, 0.5);
    return texture(Sampler0, uv / atlas).r;
}

void main() {
    vec2 atlas = vec2(textureSize(Sampler0, 0));
    vec2 pos = texCoord0 * atlas;
    vec2 span = max(fwidth(pos), vec2(0.001));
#ifdef MOON_RGBA
    // Unihex has black transparent texels. Integrate premultiplied colors so
    // the transparent neighbors cannot darken a thin stroke. A footprint up
    // to two texels wide needs at most three source columns and rows.
    span = min(span, vec2(2.0));
    vec2 lo = pos - span * 0.5;
    vec2 hi = pos + span * 0.5;
    vec4 sum = vec4(0.0);
    for (int y = -1; y <= 1; ++y) {
        for (int x = -1; x <= 1; ++x) {
            vec2 p = floor(pos) + vec2(x, y);
            vec2 overlap = max(vec2(0.0), min(p + 1.0, hi) - max(p, lo));
            vec4 s = texelFetch(Sampler0, ivec2(clamp(p, vec2(0.0), atlas - 1.0)), 0);
            sum += vec4(s.rgb, 1.0) * (s.a * overlap.x * overlap.y);
        }
    }
    fragColor = vertexColor * ColorModulator
              * vec4(sum.rgb / max(sum.a, 0.00001), sum.a / (span.x * span.y));
#else
    float alpha;
    if (max(span.x, span.y) <= 1.0) {
        alpha = coverage(pos, span, atlas);
    } else {
        vec2 d = span * 0.25;
        vec2 halfSpan = min(span * 0.5, vec2(1.0));
        alpha = 0.25 * (coverage(pos - d, halfSpan, atlas)
                      + coverage(pos + d, halfSpan, atlas)
                      + coverage(pos + vec2(d.x, -d.y), halfSpan, atlas)
                      + coverage(pos + vec2(-d.x, d.y), halfSpan, atlas));
    }
    fragColor = vertexColor * ColorModulator;
    fragColor.a *= alpha;
#endif
}
