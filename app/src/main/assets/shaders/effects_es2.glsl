#ifdef GL_FRAGMENT_PRECISION_HIGH
precision highp float;
#else
precision mediump float;
#endif
// DjVideoEditor effect uber-shader (GLSL ES 1.00). One program renders every effect preset:
// uKind selects the algorithm, uP0..uP3 carry the preset's parameters, uAmt is the user's intensity.
// All lengths are in uv units (fractions of the frame) so previews and exports look the same at any size.

varying vec2 vTexSamplingCoord;
uniform sampler2D uTexSampler;
uniform float uKind;
uniform float uAmt;
uniform float uTime;
uniform vec2 uRes;
// The 16 preset parameters travel as one mat4 (Media3's GlProgram has no vec4 uniform setter):
// column 0 = uP0, column 1 = uP1, ...
uniform mat4 uP;
#define uP0 uP[0]
#define uP1 uP[1]
#define uP2 uP[2]
#define uP3 uP[3]

vec3 tex(vec2 p) {
  return texture2D(uTexSampler, clamp(p, 0.0, 1.0)).rgb;
}

float luma(vec3 c) {
  return dot(c, vec3(0.2126, 0.7152, 0.0722));
}

float hash(vec2 p) {
  return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453);
}

vec3 hueRot(vec3 c, float t) {
  float a = t * 6.2831853;
  float s = sin(a);
  float co = cos(a);
  vec3 k = vec3(0.57735027);
  return c * co + cross(k, c) * s + k * dot(k, c) * (1.0 - co);
}

vec3 rgb2hsv(vec3 c) {
  vec4 K = vec4(0.0, -1.0 / 3.0, 2.0 / 3.0, -1.0);
  vec4 p = mix(vec4(c.bg, K.wz), vec4(c.gb, K.xy), step(c.b, c.g));
  vec4 q = mix(vec4(p.xyw, c.r), vec4(c.r, p.yzx), step(p.x, c.r));
  float d = q.x - min(q.w, q.y);
  float e = 1.0e-10;
  return vec3(abs(q.z + (q.w - q.y) / (6.0 * d + e)), d / (q.x + e), q.x);
}

vec2 rot2(vec2 p, float a) {
  float s = sin(a);
  float c = cos(a);
  return vec2(p.x * c - p.y * s, p.x * s + p.y * c);
}

void main() {
  vec2 uv = vTexSamplingCoord;
  vec4 src4 = texture2D(uTexSampler, uv);
  vec3 src = src4.rgb;
  vec3 c = src;
  float k = uKind;
  float asp = uRes.x / uRes.y;
  vec2 uv2 = uv;
  bool resample = false;
  vec2 px = 1.0 / uRes;

  if (k < 1.5) {
    // 1 GRADE: p0 = brightness, contrast, saturation, hue turns; p1 = tint rgb + amount;
    //          p2 = shadow tint rgb + amount; p3 = highlight tint rgb + amount
    c += uP0.x;
    c = (c - 0.5) * uP0.y + 0.5;
    float l = luma(c);
    c = mix(vec3(l), c, uP0.z);
    c = hueRot(c, uP0.w);
    c = mix(c, c * uP1.rgb, uP1.a);
    c += uP2.rgb * (1.0 - l) * uP2.a;
    c += uP3.rgb * l * uP3.a;
  } else if (k < 2.5) {
    // 2 DUOTONE: p0 dark colour, p1 light colour, p2.x contrast
    float l = clamp((luma(c) - 0.5) * uP2.x + 0.5, 0.0, 1.0);
    c = mix(uP0.rgb, uP1.rgb, l);
  } else if (k < 3.5) {
    // 3 GRADIENT MAP: three colour stops dark -> mid -> light
    float l = luma(c);
    c = l < 0.5 ? mix(uP0.rgb, uP1.rgb, l * 2.0) : mix(uP1.rgb, uP2.rgb, (l - 0.5) * 2.0);
  } else if (k < 4.5) {
    // 4 VIGNETTE: p0 = strength, radius, softness; p1 = colour
    float v = smoothstep(uP0.y, uP0.y + uP0.z, length(uv - 0.5) * 1.4142);
    c = mix(c, uP1.rgb, v * uP0.x);
  } else if (k < 5.5) {
    // 5 GRAIN: p0 = amount, cells along the height, mono(1)/colour(0)
    vec2 g = floor(uv * vec2(uP0.y * asp, uP0.y));
    float f = floor(uTime * 24.0);
    float n = hash(g + f);
    vec3 noise = uP0.z > 0.5 ? vec3(n) : vec3(n, hash(g * 1.7 + f + 3.1), hash(g * 2.3 + f + 7.9));
    c += (noise - 0.5) * uP0.x;
  } else if (k < 6.5) {
    // 6 BLUR: p0.x radius (fraction of the height)
    vec3 acc = vec3(0.0);
    float ws = 0.0;
    for (int i = -4; i <= 4; i++) {
      for (int j = -4; j <= 4; j++) {
        float w = exp(-float(i * i + j * j) / 8.0);
        vec2 o = vec2(float(i) / asp, float(j)) * uP0.x * 0.25;
        acc += tex(uv + o) * w;
        ws += w;
      }
    }
    c = acc / ws;
  } else if (k < 7.5) {
    // 7 ZOOM BLUR: p0 = centre xy, strength
    vec2 dir = (uv - uP0.xy) * uP0.z;
    vec3 acc = vec3(0.0);
    for (int i = 0; i < 14; i++) {
      acc += tex(uv - dir * (float(i) / 14.0));
    }
    c = acc / 14.0;
  } else if (k < 8.5) {
    // 8 TILT SHIFT: p0 = orientation(0 horizontal band / 1 vertical), centre, half width, max radius
    float coord = uP0.x < 0.5 ? uv.y : uv.x;
    float amount = smoothstep(uP0.z, uP0.z * 2.0 + 0.02, abs(coord - uP0.y)) * uP0.w;
    vec3 acc = vec3(0.0);
    for (int i = -2; i <= 2; i++) {
      for (int j = -2; j <= 2; j++) {
        acc += tex(uv + vec2(float(i) / asp, float(j)) * amount * 0.5);
      }
    }
    c = acc / 25.0;
  } else if (k < 9.5) {
    // 9 MOTION BLUR: p0 = angle (turns), length, trail(1) / centred(0)
    float a = uP0.x * 6.2831853;
    vec2 dir = vec2(cos(a) / asp, sin(a)) * uP0.y;
    vec3 acc = vec3(0.0);
    for (int i = -6; i <= 6; i++) {
      float o = float(i) / 12.0;
      if (uP0.z > 0.5) o += 0.5; // one-sided: a trail behind the motion
      acc += tex(uv + dir * o);
    }
    c = acc / 13.0;
  } else if (k < 10.5) {
    // 10 PIXELATE: p0.x = cells along the height
    vec2 cells = vec2(uP0.x * asp, uP0.x);
    uv2 = (floor(uv * cells) + 0.5) / cells;
    resample = true;
  } else if (k < 11.5) {
    // 11 HALFTONE: p0 = cells along the height, mono(1)/colour(0)
    vec2 cells = vec2(uP0.x * asp, uP0.x);
    vec2 id = floor(uv * cells);
    vec2 f = fract(uv * cells) - 0.5;
    vec3 s = tex((id + 0.5) / cells);
    float r = sqrt(luma(s)) * 0.75;
    float m = smoothstep(r, r - 0.12, length(f));
    c = uP0.y > 0.5 ? vec3(m) : s * m;
  } else if (k < 12.5) {
    // 12 THRESHOLD: p0.x level, p1 dark colour, p2 light colour
    c = luma(c) > uP0.x ? uP2.rgb : uP1.rgb;
  } else if (k < 13.5) {
    // 13 CHROMATIC ABERRATION: p0 = amount (uv), angle (turns)
    float a = uP0.y * 6.2831853;
    vec2 d = vec2(cos(a) / asp, sin(a)) * uP0.x;
    c = vec3(tex(uv + d).r, tex(uv).g, tex(uv - d).b);
  } else if (k < 14.5) {
    // 14 GLITCH: p0 = intensity, bands, speed
    float t = floor(uTime * uP0.z * 12.0);
    float band = floor(uv.y * uP0.y);
    float r = hash(vec2(band, t));
    float on = step(1.0 - uP0.x * 0.5, r);
    float off = (hash(vec2(band, t + 7.0)) - 0.5) * 0.25 * uP0.x * on;
    vec2 u = vec2(uv.x + off, uv.y);
    float split = 0.012 * uP0.x * (0.3 + on);
    c = vec3(tex(u + vec2(split, 0.0)).r, tex(u).g, tex(u - vec2(split, 0.0)).b);
  } else if (k < 15.5) {
    // 15 SHAKE: p0 = amplitude (uv), speed
    float f = floor(uTime * uP0.y * 30.0);
    vec2 o = (vec2(hash(vec2(f, 1.0)), hash(vec2(f, 2.0))) - 0.5) * 2.0 * uP0.x;
    uv2 = (uv - 0.5) / (1.0 + uP0.x * 2.5) + 0.5 + o;
    resample = true;
  } else if (k < 16.5) {
    // 16 ZOOM PULSE: p0 = depth, speed (Hz)
    float z = 1.0 + uP0.x * (0.5 + 0.5 * sin(uTime * uP0.y * 6.2831853));
    uv2 = (uv - 0.5) / z + 0.5;
    resample = true;
  } else if (k < 17.5) {
    // 17 WAVE: p0 = amplitude, frequency, speed, orientation (0 = sideways ripple, 1 = vertical)
    float w = sin(uv.y * uP0.y * 6.2831853 + uTime * uP0.z * 6.2831853) * uP0.x;
    float w2 = sin(uv.x * uP0.y * 6.2831853 + uTime * uP0.z * 6.2831853) * uP0.x;
    uv2 = uP0.w < 0.5 ? uv + vec2(w, 0.0) : uv + vec2(0.0, w2);
    resample = true;
  } else if (k < 18.5) {
    // 18 RIPPLE: p0 = amplitude, frequency, speed
    vec2 p = (uv - 0.5) * vec2(asp, 1.0);
    float d = length(p);
    float w = sin(d * uP0.y * 6.2831853 - uTime * uP0.z * 6.2831853) * uP0.x;
    vec2 n = p / (d + 1.0e-4);
    uv2 = uv + n * w * vec2(1.0 / asp, 1.0);
    resample = true;
  } else if (k < 19.5) {
    // 19 MIRROR: p0.x mode 0 = left->right, 1 = right->left, 2 = top->bottom, 3 = bottom->top, 4 = quad
    float m = uP0.x;
    if (m < 0.5) {
      uv2.x = uv.x > 0.5 ? 1.0 - uv.x : uv.x;
    } else if (m < 1.5) {
      uv2.x = uv.x < 0.5 ? 1.0 - uv.x : uv.x;
    } else if (m < 2.5) {
      uv2.y = uv.y > 0.5 ? 1.0 - uv.y : uv.y;
    } else if (m < 3.5) {
      uv2.y = uv.y < 0.5 ? 1.0 - uv.y : uv.y;
    } else {
      uv2 = vec2(uv.x > 0.5 ? 1.0 - uv.x : uv.x, uv.y > 0.5 ? 1.0 - uv.y : uv.y);
    }
    resample = true;
  } else if (k < 20.5) {
    // 20 KALEIDOSCOPE: p0 = segments, rotation speed, base angle (turns)
    vec2 p = (uv - 0.5) * vec2(asp, 1.0);
    float r = length(p);
    float a = atan(p.y, p.x) + uP0.z * 6.2831853 + uTime * uP0.y;
    float seg = 6.2831853 / uP0.x;
    a = abs(mod(a, seg) - seg * 0.5);
    uv2 = vec2(cos(a), sin(a)) * r / vec2(asp, 1.0) + 0.5;
    resample = true;
  } else if (k < 21.5) {
    // 21 LENS: p0.x strength (positive = bulge, negative = pinch)
    vec2 d = uv - 0.5;
    uv2 = 0.5 + d * (1.0 + uP0.x * dot(d, d) * 4.0);
    resample = true;
  } else if (k < 22.5) {
    // 22 SWIRL: p0 = turns at the centre, radius
    vec2 p = (uv - 0.5) * vec2(asp, 1.0);
    float f = smoothstep(uP0.y, 0.0, length(p));
    p = rot2(p, f * f * uP0.x * 6.2831853);
    uv2 = p / vec2(asp, 1.0) + 0.5;
    resample = true;
  } else if (k < 23.5) {
    // 23 CRT: p0 = lines, scanline strength, curvature
    vec2 d = uv - 0.5;
    uv2 = uv + d * dot(d, d) * uP0.z;
    float s = 0.5 + 0.5 * sin(uv2.y * uP0.x * 6.2831853);
    c = tex(uv2) * (1.0 - uP0.y * (1.0 - s));
    c *= 1.0 + 0.08 * sin(uv2.x * uRes.x * 2.0944);
    if (uv2.x < 0.0 || uv2.x > 1.0 || uv2.y < 0.0 || uv2.y > 1.0) c = vec3(0.0);
  } else if (k < 24.5) {
    // 24 VHS: p0 = wobble/chroma intensity, noise
    float t = uTime;
    float row = floor(uv.y * 90.0);
    float glitchRow = step(0.96, hash(vec2(row, floor(t * 8.0))));
    float wob = sin(uv.y * 40.0 + t * 8.0) * 0.0015 * uP0.x
              + (hash(vec2(row, floor(t * 20.0))) - 0.5) * 0.05 * uP0.x * glitchRow;
    vec2 u = vec2(uv.x + wob, uv.y);
    float ch = 0.004 * uP0.x;
    c = vec3(tex(u + vec2(ch, 0.0)).r, tex(u).g, tex(u - vec2(ch, 0.0)).b);
    c += (hash(uv * uRes + t) - 0.5) * 0.12 * uP0.y;
    c = mix(vec3(luma(c)), c, 0.85);
    c *= 0.92 + 0.08 * sin(uv.y * 300.0);
  } else if (k < 25.5) {
    // 25 EDGES (Sobel): p0 = strength, mode (0 white on black, 1 black on white, 2 colour on image, 3 neon on dark); p1 = colour
    float tl = luma(tex(uv + vec2(-px.x, -px.y)));
    float t0 = luma(tex(uv + vec2(0.0, -px.y)));
    float tr = luma(tex(uv + vec2(px.x, -px.y)));
    float l0 = luma(tex(uv + vec2(-px.x, 0.0)));
    float r0 = luma(tex(uv + vec2(px.x, 0.0)));
    float bl = luma(tex(uv + vec2(-px.x, px.y)));
    float b0 = luma(tex(uv + vec2(0.0, px.y)));
    float br = luma(tex(uv + vec2(px.x, px.y)));
    float gx = -tl - 2.0 * l0 - bl + tr + 2.0 * r0 + br;
    float gy = -tl - 2.0 * t0 - tr + bl + 2.0 * b0 + br;
    float e = clamp(length(vec2(gx, gy)) * uP0.x, 0.0, 1.0);
    float m = uP0.y;
    if (m < 0.5) {
      c = vec3(e);
    } else if (m < 1.5) {
      c = vec3(1.0 - e);
    } else if (m < 2.5) {
      c = mix(c, uP1.rgb, e);
    } else {
      c = uP1.rgb * e + c * 0.08;
    }
  } else if (k < 26.5) {
    // 26 EMBOSS: p0 = angle (turns), strength
    float a = uP0.x * 6.2831853;
    vec2 o = vec2(cos(a), sin(a)) * px * 1.5;
    float e = luma(tex(uv + o)) - luma(tex(uv - o));
    c = mix(c, vec3(0.5 + e * uP0.y), 0.85);
  } else if (k < 27.5) {
    // 27 POSTERIZE: p0 = levels, saturation boost
    float l = luma(c);
    c = mix(vec3(l), c, uP0.y);
    c = floor(c * uP0.x + 0.5) / uP0.x;
  } else if (k < 28.5) {
    // 28 INVERT / SOLARIZE: p0 = mode (0 invert, 1 solarize), solarize threshold
    c = uP0.x < 0.5 ? 1.0 - c : mix(c, 1.0 - c, step(uP0.y, c));
  } else if (k < 29.5) {
    // 29 SHARPEN: p0.x amount
    vec3 b = (tex(uv + vec2(px.x, 0.0)) + tex(uv - vec2(px.x, 0.0)) + tex(uv + vec2(0.0, px.y)) + tex(uv - vec2(0.0, px.y))) * 0.25;
    c = c + (c - b) * uP0.x;
  } else if (k < 30.5) {
    // 30 GLOW: p0 = threshold, radius, intensity; p1 = tint
    vec3 acc = vec3(0.0);
    for (int i = 0; i < 12; i++) {
      float a = float(i) * 0.5235988;
      vec2 d = vec2(cos(a) / asp, sin(a));
      acc += max(tex(uv + d * uP0.y) - uP0.x, 0.0);
      acc += max(tex(uv + d * uP0.y * 2.0) - uP0.x, 0.0);
    }
    c += acc / 24.0 * uP0.z * 2.0 * uP1.rgb;
  } else if (k < 31.5) {
    // 31 STROBE: p0 = speed (Hz), intensity; p1 = flash colour
    float f = pow(0.5 + 0.5 * sin(uTime * uP0.x * 6.2831853), 6.0);
    c = mix(c, uP1.rgb, f * uP0.y);
  } else if (k < 32.5) {
    // 32 FLICKER: p0 = amount, rate (per second)
    c *= 1.0 + (hash(vec2(floor(uTime * uP0.y), 3.0)) - 0.5) * uP0.x;
  } else if (k < 33.5) {
    // 33 LIGHT LEAK: p0 = centre xy, size, speed; p1 = colour
    vec2 cp = uP0.xy + 0.12 * vec2(sin(uTime * uP0.w * 6.2831853), cos(uTime * uP0.w * 4.0));
    float d = length((uv - cp) * vec2(asp, 1.0));
    float g = exp(-d * d / (uP0.z * uP0.z));
    c = 1.0 - (1.0 - c) * (1.0 - uP1.rgb * g);
  } else if (k < 34.5) {
    // 34 TILE: p0 = columns, mirrored(1)/repeat(0)
    vec2 t = uv * uP0.x;
    if (uP0.y > 0.5) {
      t = abs(mod(t, 2.0) - 1.0);
      uv2 = t;
    } else {
      uv2 = fract(t);
    }
    resample = true;
  } else if (k < 35.5) {
    // 35 OLD FILM: p0 = flicker, scratches, grain, sepia
    float f = floor(uTime * 12.0);
    float l = luma(c);
    c = mix(c, vec3(l) * vec3(1.12, 0.96, 0.78), uP0.w);
    c *= 1.0 + (hash(vec2(f, 5.0)) - 0.5) * uP0.x;
    float sc = step(0.996 - 0.01 * uP0.y, hash(vec2(floor(uv.x * 240.0), f)));
    c = mix(c, vec3(0.9), sc * 0.7 * step(0.0001, uP0.y));
    c += (hash(floor(uv * vec2(asp, 1.0) * 360.0) + f) - 0.5) * uP0.z;
    c *= 1.0 - 0.6 * smoothstep(0.45, 1.0, length(uv - 0.5) * 1.4142);
  } else if (k < 36.5) {
    // 36 NIGHT VISION: p0 = gain, noise
    float l = luma(c) * uP0.x + (hash(uv * uRes + uTime) - 0.5) * uP0.y;
    c = vec3(0.1, 1.0, 0.25) * l;
    c *= 0.9 + 0.1 * sin(uv.y * 400.0);
    c *= 1.0 - 0.7 * smoothstep(0.5, 1.0, length(uv - 0.5) * 1.4142);
  } else if (k < 37.5) {
    // 37 HUE CYCLE: p0 = speed (turns/s), saturation
    c = hueRot(c, uTime * uP0.x);
    float l = luma(c);
    c = mix(vec3(l), c, uP0.y);
  } else if (k < 38.5) {
    // 38 STATIC NOISE: p0 = amount, roll speed
    float roll = fract(uv.y + uTime * uP0.y);
    vec2 u = vec2(uv.x + 0.03 * uP0.x * step(0.98, hash(vec2(floor(roll * 60.0), floor(uTime * 15.0)))), uv.y);
    c = mix(tex(u), vec3(hash(uv * uRes + uTime)), uP0.x * 0.5);
  } else if (k < 39.5) {
    // 39 CINEMA BARS: p0.x = target aspect, p1 = bar colour
    float h = min(asp / uP0.x, 1.0);
    float b = (1.0 - h) * 0.5;
    if (uv.y < b || uv.y > 1.0 - b) c = uP1.rgb;
  } else if (k < 40.5) {
    // 40 FLIP: p0.x = 0 horizontal, 1 vertical, 2 both
    uv2 = vec2(uP0.x > 1.5 || uP0.x < 0.5 ? 1.0 - uv.x : uv.x, uP0.x > 0.5 ? 1.0 - uv.y : uv.y);
    resample = true;
  } else if (k < 41.5) {
    // 41 ROTATE / ZOOM: p0 = angle (turns), zoom
    vec2 p = (uv - 0.5) * vec2(asp, 1.0);
    p = rot2(p, uP0.x * 6.2831853) / uP0.y;
    uv2 = p / vec2(asp, 1.0) + 0.5;
    resample = true;
  } else if (k < 42.5) {
    // 42 SLOW ZOOM (Ken Burns): p0 = start zoom, end zoom, duration (s), pan x
    float t = clamp(uTime / uP0.z, 0.0, 1.0);
    float z = mix(uP0.x, uP0.y, t);
    uv2 = (uv - 0.5) / z + 0.5 + vec2(uP0.w * t * 0.05, 0.0);
    resample = true;
  } else if (k < 43.5) {
    // 43 COLOUR SPLASH: p0 = hue (turns) kept, width
    vec3 h = rgb2hsv(c);
    float dh = abs(h.x - uP0.x);
    dh = min(dh, 1.0 - dh);
    float keep = smoothstep(uP0.y + 0.05, uP0.y, dh) * smoothstep(0.1, 0.3, h.y);
    c = mix(vec3(luma(c)), c, keep);
  } else if (k < 44.5) {
    // 44 BRIGHTNESS PULSE: p0 = depth, speed
    c *= 1.0 + uP0.x * sin(uTime * uP0.y * 6.2831853);
  } else if (k < 45.5) {
    // 45 SPIN BLUR: p0 = centre xy, sweep angle (turns)
    vec2 p = (uv - uP0.xy) * vec2(asp, 1.0);
    vec3 acc = vec3(0.0);
    for (int i = 0; i < 13; i++) {
      float a = (float(i) / 12.0 - 0.5) * uP0.z * 6.2831853;
      acc += tex(rot2(p, a) / vec2(asp, 1.0) + uP0.xy);
    }
    c = acc / 13.0;
  } else if (k < 46.5) {
    // 46 CARTOON: p0 = colour levels, edge strength
    float tl = luma(tex(uv + vec2(-px.x, -px.y)));
    float t0 = luma(tex(uv + vec2(0.0, -px.y)));
    float tr = luma(tex(uv + vec2(px.x, -px.y)));
    float l0 = luma(tex(uv + vec2(-px.x, 0.0)));
    float r0 = luma(tex(uv + vec2(px.x, 0.0)));
    float bl = luma(tex(uv + vec2(-px.x, px.y)));
    float b0 = luma(tex(uv + vec2(0.0, px.y)));
    float br = luma(tex(uv + vec2(px.x, px.y)));
    float gx = -tl - 2.0 * l0 - bl + tr + 2.0 * r0 + br;
    float gy = -tl - 2.0 * t0 - tr + bl + 2.0 * b0 + br;
    float e = clamp(length(vec2(gx, gy)) * uP0.y, 0.0, 1.0);
    vec3 q = floor(c * uP0.x + 0.5) / uP0.x;
    c = mix(q, vec3(0.0), e);
  } else if (k < 47.5) {
    // 47 OIL PAINT (Kuwahara): p0.x = radius in pixels
    vec2 r = px * uP0.x;
    vec3 m0 = vec3(0.0); vec3 m1 = vec3(0.0); vec3 m2 = vec3(0.0); vec3 m3 = vec3(0.0);
    vec3 s0 = vec3(0.0); vec3 s1 = vec3(0.0); vec3 s2 = vec3(0.0); vec3 s3 = vec3(0.0);
    for (int i = 0; i <= 2; i++) {
      for (int j = 0; j <= 2; j++) {
        vec2 o = vec2(float(i), float(j)) * 0.5 * r;
        vec3 a = tex(uv + vec2(-o.x, -o.y)); m0 += a; s0 += a * a;
        vec3 b = tex(uv + vec2(o.x, -o.y));  m1 += b; s1 += b * b;
        vec3 d = tex(uv + vec2(-o.x, o.y));  m2 += d; s2 += d * d;
        vec3 e = tex(uv + vec2(o.x, o.y));   m3 += e; s3 += e * e;
      }
    }
    m0 /= 9.0; m1 /= 9.0; m2 /= 9.0; m3 /= 9.0;
    float v0 = dot(abs(s0 / 9.0 - m0 * m0), vec3(1.0));
    float v1 = dot(abs(s1 / 9.0 - m1 * m1), vec3(1.0));
    float v2 = dot(abs(s2 / 9.0 - m2 * m2), vec3(1.0));
    float v3 = dot(abs(s3 / 9.0 - m3 * m3), vec3(1.0));
    c = m0; float best = v0;
    if (v1 < best) { best = v1; c = m1; }
    if (v2 < best) { best = v2; c = m2; }
    if (v3 < best) { best = v3; c = m3; }
  } else if (k < 48.5) {
    // 48 PRISM: p0 = spread (uv), angle (turns)
    float a = uP0.y * 6.2831853;
    vec2 d = vec2(cos(a) / asp, sin(a)) * uP0.x;
    vec3 acc = vec3(0.0);
    acc += tex(uv - d * 2.0) * vec3(1.0, 0.0, 0.0);
    acc += tex(uv - d) * vec3(1.0, 0.8, 0.0);
    acc += tex(uv) * vec3(0.0, 1.0, 0.0) * 0.8;
    acc += tex(uv + d) * vec3(0.0, 0.6, 1.0);
    acc += tex(uv + d * 2.0) * vec3(0.7, 0.0, 1.0);
    c = mix(c, acc * 0.9, 0.85);
  } else if (k < 49.5) {
    // 49 SLICE SHIFT: p0 = slices, max shift (uv), speed
    float t = floor(uTime * uP0.z * 8.0);
    float band = floor(uv.y * uP0.x);
    float r = hash(vec2(band, t)) - 0.5;
    uv2 = vec2(uv.x + r * uP0.y, uv.y);
    resample = true;
  } else if (k < 50.5) {
    // 50 ECHO: p0 = offset xy (uv), zoom of the ghost
    vec2 g = (uv - 0.5) / uP0.w + 0.5 + uP0.xy;
    c = max(c * 0.8, tex(g) * 0.75);
  } else {
    // 51 DITHER: p0 = levels, cell size in pixels
    vec2 cell = floor(uv * uRes / uP0.y);
    float b = mod(cell.x + 2.0 * cell.y, 4.0);
    float th = (b * 0.25 + hash(cell) * 0.2) - 0.35;
    c = floor(c * uP0.x + th + 0.5) / uP0.x;
  }

  if (resample) c = tex(uv2);
  gl_FragColor = vec4(mix(src, clamp(c, 0.0, 1.0), uAmt), src4.a);
}
