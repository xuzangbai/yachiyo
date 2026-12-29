#version 330
in vec2 local;
in vec3 control;
flat in vec4 parameters; // preset, time in seconds, length in blocks, beam seed
flat in vec4 tint;
out vec4 fragColor;

const float TAU = 6.28318530718;

float bell(float x) {
    return exp2(-x*x);
}

float noise1(float n) {
    n = fract(n * .1031);
    n *= n + 33.33;
    return fract(n * (n + n));
}

// Linear segments make sharp bends. Crossfade between two paths instead of flashing on/off.
float bolt(float x, float key) {
    float i = floor(x) + key * 59.0;
    return mix(noise1(i), noise1(i + 1.0), fract(x)) * 2.0 - 1.0;
}

float arc(float x, float key) {
    return 2.15 * bolt(x * 5.0, key) + .82 * bolt(x * 13.0, key + 17.0)
            + .34 * bolt(x * 31.0, key + 31.0);
}

float star(vec2 p) {
    vec2 d = abs(p);
    return bell(length(p) * 2.6) + bell(d.x * 8.0) * bell(d.y * .8)
            + bell(d.y * 8.0) * bell(d.x * .55);
}

vec4 flare(int mode, float t, float phase, float glow) {
    float r = length(local);
    float beat = .5 + .5 * cos(TAU * (t * 1.5 + phase));
    float radius = mode == 0 ? .55 : .72 + .18 * beat;
    float hot = bell(r / radius);
    float shine = 0.0;
    if (mode != 0) {
        shine = .65 * star(local * vec2(.48, 1.2));
        if (mode == 4) {
            float cycle = fract(t * 1.5 + phase);
            shine += .8 * bell((r - cycle * 4.4) * 5.0) * (1.0 - cycle);
        }
    }
    float a = hot * 1.6 + glow * (shine + .65 * bell(r * .5) + .18 * bell(r * .26));
    vec3 rgb = mix(tint.rgb, vec3(1.0), clamp(glow * (hot * 1.65 + shine), 0.0, 1.0));
    return vec4(rgb, tint.a * min(1.0, a) * (1.0 - smoothstep(5.0, 6.0, r)));
}

void main() {
    int mode = int(parameters.x);
    float t = parameters.y;
    float phase = fract(parameters.w * .618034);
    float glow = control.x;
    if (control.y < -.5) {
        fragColor = flare(mode, t, phase, glow);
        return;
    }

    // Along the beam in blocks, across in local widths. Fade fine detail before it aliases in perspective.
    float x = local.x;
    float y = local.y / max(control.z, .005);
    float r = abs(y);
    float aa = clamp(fwidth(y) * .55, .025, .85);
    float detail = 1.0 - smoothstep(.06, .42, fwidth(x));
    float core = 1.0 - smoothstep(.42 - aa, .52 + aa, r);
    float white = 1.0 - smoothstep(.14 - aa, .22 + aa, r);
    float aura = .72 * bell(y * .94) + .25 * bell(y * .43);
    float energy = 0.0;
    float accent = 0.0;
    vec3 secondary = vec3(1.0);

    if (mode == 1) {
        // Shooting highlights with a long wake and two shorter, staggered side streaks.
        float p = x * .80 - t * 1.75 + phase;
        float q = fract(p + .72) - .72;
        float head = bell(q * 13.0);
        float wake = bell(q * (q < 0.0 ? 4.1 : 12.0));
        float a = fract(p * 1.5 + .25) - .5;
        float b = fract(p * 2.0 + .9) - .5;
        energy = detail * (head + .62 * wake) * bell(y / (.46 + .87 * wake));
        float tail = bell(a * 5.2) * bell((y - 1.22 + a) * 4.6)
                   + bell(b * 6.2) * bell((y + 1.42 - b) * 5.0);
        accent = detail * (tail * 1.55 + wake * bell(y * 1.65) + .62 * head * bell(y));
        secondary = mix(tint.rgb, vec3(1.0, .90, .55), .78);
    } else if (mode == 2) {
        float stepTime = t * 8.0;
        float key = floor(stepTime);
        float next = mod(key + 1.0, 128.0);
        float k = smoothstep(.05, .95, fract(stepTime));
        float envelope = smoothstep(0.0, .23, min(x, parameters.z - x));
        float u = x + phase * 31.0;
        float mainArc = mix(arc(u, key), arc(u, next), k) * envelope;
        float fork = (y + mainArc * .73 - .68 * bolt(u * 12.0, 7.0) * envelope);
        float d = y - mainArc;
        accent = (1.4 * bell(d / (.145 + aa)) + .46 * bell(d * 2.4)
                + .84 * bell(fork / (.095 + aa)) * bell(sin(x * 5.0 - t * TAU) * 1.45)) * detail;
        energy = .55 * bell(d) * detail;
        secondary = vec3(.66, .89, 1.0);
    } else if (mode == 3) {
        // Two strands exchange front and back as the helix rotates.
        float angle = TAU * (x * .78 - t * 1.25 + phase);
        float ring = 1.65 * sin(angle) * smoothstep(0.0, .19, min(x, parameters.z - x));
        float front = .5 + .5 * cos(angle);
        float a = bell((y - ring) / (.21 + aa));
        float b = bell((y + ring) / (.21 + aa));
        accent = detail * (a * (.44 + front) + b * (1.44 - front));
        energy = detail * (a + b) * .75;
        secondary = mix(vec3(1.0, .62, .94), vec3(.49, .96, 1.0), front);
    } else if (mode == 4) {
        // Each cell carries an independently twinkling four-point star, plus smaller embers.
        float p = x * 1.85 - t * 2.0 + phase;
        float id = mod(floor(p), 32.0) + phase * 13.0;
        float offset = (noise1(id) - .5) * 5.4;
        vec2 point = vec2((fract(p) - .5) * 7.0, y - offset);
        float pulse = .68 + .32 * cos(TAU * (t * 2.5 + noise1(id + 5.0)));
        float spark = star(point / pulse);
        float ember = bell((fract(p * 2.0 + .1) - .5) * 20.0) * bell((y + offset) * 5.0);
        energy = detail * (bell(length(point) * .68) * pulse + .4 * ember);
        accent = detail * (spark * 1.45 + ember);
        secondary = vec3(1.0, .84, .43);
    }

    float highlight = clamp(glow * (white * 1.18 + energy * .55), 0.0, 1.0);
    vec3 rgb = mix(tint.rgb, vec3(1.0), highlight);
    rgb = mix(rgb, mix(secondary, vec3(1.0), smoothstep(.55, 1.5, accent)), min(accent, 1.0));
    float alpha = core + glow * (aura + energy * bell(y * .5)) + accent;
    alpha = min(1.0, alpha) * (1.0 - smoothstep(5.0, 6.0, r));
    if (control.y > .5) alpha *= smoothstep(0.0, min(.6, parameters.z * .45 + .001), x);
    fragColor = vec4(rgb, tint.a * alpha);
}
