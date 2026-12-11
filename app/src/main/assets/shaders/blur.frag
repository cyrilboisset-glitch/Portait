#version 300 es
// Flou de type disque, avec rayon proportionnel à l'écart de profondeur, sans halo autour du sujet.
// Transcription GPU de core/.../blur/DiskBlurReference.kt (référence testée sur JVM) : garder les deux alignés.
precision highp float;
precision highp int;
precision highp sampler2D;

uniform sampler2D uImage;   // photo sRGB 8 bits, avec mipmaps
uniform sampler2D uDepth;   // profondeur 0..1 (1 = proche), R16F
uniform vec2  uSize;        // taille de sortie en pixels (= taille de uImage)
uniform vec2  uDepthSize;   // taille de la carte de profondeur en pixels
uniform float uFocus;       // profondeur du plan net
uniform float uScale;       // rayon (px) pour un écart de profondeur de 1
uniform float uDead;        // épaisseur du plan net (zone morte)
uniform float uMaxR;        // rayon maximal (px)
uniform float uHighlight;   // poids supplémentaire des hautes lumières
uniform int   uSamples;     // nombre d'échantillons du disque (≤ 256)
uniform int   uShowDepth;   // 1 = visualisation de la carte de profondeur

in vec2 vUv;
out vec4 outColor;

const float GOLDEN = 2.39996323;
const float GAMMA  = 2.2;

float coc(float d) {
    return min(uMaxR, max(abs(d - uFocus) - uDead, 0.0) * uScale);
}
vec3 toLinear(vec3 c) { return pow(max(c, vec3(0.0)), vec3(GAMMA)); }
vec3 toSrgb(vec3 c)   { return pow(max(c, vec3(0.0)), vec3(1.0 / GAMMA)); }
// Lectures « au plus proche » (sans interpolation) : près d'un contour, une interpolation mélangerait
// sujet et fond dans un même échantillon et recréerait le halo qu'on veut éviter.
float depthAt(vec2 uv) {
    ivec2 p = clamp(ivec2(uv * uDepthSize), ivec2(0), ivec2(uDepthSize) - 1);
    return texelFetch(uDepth, p, 0).r;
}
vec3 colorAt(vec2 uv, float lod) {
    if (lod < 0.5) {
        return texelFetch(uImage, clamp(ivec2(uv * uSize), ivec2(0), ivec2(uSize) - 1), 0).rgb;
    }
    return textureLod(uImage, uv, lod).rgb;
}
// Bruit « interleaved gradient noise » : transforme le crénelage du disque en grain fin.
float ign(vec2 p) { return fract(52.9829189 * fract(dot(p, vec2(0.06711056, 0.00583715)))); }

void main() {
    float d0 = texture(uDepth, vUv).r;
    if (uShowDepth == 1) {
        float inFocus = abs(d0 - uFocus) < uDead ? 0.55 : 0.0;
        outColor = vec4(mix(vec3(d0), vec3(1.0, 0.25, 0.25), inFocus), 1.0);
        return;
    }
    vec3 base = texture(uImage, vUv).rgb;
    float r0 = coc(d0);
    if (r0 < 0.6) {                // plan net : pixel conservé tel quel
        outColor = vec4(base, 1.0);
        return;
    }

    vec2 px = 1.0 / uSize;
    float n = float(uSamples);
    float rot = ign(gl_FragCoord.xy) * 6.2831853;
    // Les échantillons lisent un niveau de mipmap proportionnel à leur espacement : disque lisse
    // sans multiplier les échantillons ; légèrement sous-filtré pour limiter les débordements.
    float lod = max(log2(max(r0 * 1.77 / sqrt(n), 1.0)) - 1.0, 0.0);   // 0 = lecture exacte

    vec3 acc = vec3(0.0);
    float wsum = 0.0;
    for (int i = 0; i < 256; i++) {
        if (i >= uSamples) break;
        float rr = 0.0;
        vec2 off = vec2(0.0);
        if (i > 0) {
            float fi = float(i) + 0.5;
            rr = sqrt(fi / n);
            float th = fi * GOLDEN + rot;
            off = rr * vec2(cos(th), sin(th)) * r0;
        }
        vec2 suv = vUv + off * px;
        float rq = coc(depthAt(suv));
        float dist = rr * r0;
        // Anti-halo : l'échantillon ne compte que si SON disque de flou atteint le pixel courant.
        // Un sujet net (rq ≈ 0) ne contamine donc jamais le fond flou.
        float cover = clamp(rq * 1.15 + 1.0 - dist, 0.0, 1.0);
        if (cover <= 0.0) continue;
        vec3 col = toLinear(colorAt(suv, lod));
        float lum = dot(col, vec3(0.2126, 0.7152, 0.0722));
        float w = cover * (1.0 + uHighlight * smoothstep(0.6, 1.0, lum));
        acc += col * w;
        wsum += w;
    }
    outColor = vec4(wsum > 0.0 ? toSrgb(acc / wsum) : base, 1.0);
}
