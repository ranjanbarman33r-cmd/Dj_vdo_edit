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
  // "Extend edges" off (blur kinds 6, 7, 9, 45; parameter 15): picture outside the frame is black instead of a stretched border.
  if (uP[3].w > 0.5 && (abs(uKind - 6.0) < 0.5 || abs(uKind - 7.0) < 0.5 || abs(uKind - 9.0) < 0.5 || abs(uKind - 45.0) < 0.5) &&
      (p.x < 0.0 || p.x > 1.0 || p.y < 0.0 || p.y > 1.0)) {
    return vec3(0.0);
  }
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

vec3 hsv2rgb(vec3 c) {
  vec3 p = abs(fract(c.xxx + vec3(1.0, 2.0 / 3.0, 1.0 / 3.0)) * 6.0 - 3.0);
  return c.z * mix(vec3(1.0), clamp(p - 1.0, 0.0, 1.0), c.y);
}

float vnoise(vec2 p) {
  vec2 i = floor(p);
  vec2 f = fract(p);
  f = f * f * (3.0 - 2.0 * f);
  return mix(mix(hash(i), hash(i + vec2(1.0, 0.0)), f.x), mix(hash(i + vec2(0.0, 1.0)), hash(i + vec2(1.0, 1.0)), f.x), f.y);
}

vec2 hash2(vec2 p) {
  return vec2(hash(p), hash(p + vec2(17.3, 41.7)));
}

// Golden-angle disc sample offset (i of n), radius 1, aspect-corrected by the caller.
vec2 disc(float i, float n) {
  float a = i * 2.39996323;
  float r = sqrt((i + 0.5) / n);
  return vec2(cos(a), sin(a)) * r;
}

vec3 swapChannels(vec3 c, float m) {
  if (m < 0.5) return c;
  if (m < 1.5) return c.rbg;
  if (m < 2.5) return c.grb;
  if (m < 3.5) return c.gbr;
  if (m < 4.5) return c.brg;
  return c.bgr;
}

float hatchLine(vec2 q, float ang, float density) {
  float x = rot2(q, ang).x * density;
  return smoothstep(0.38, 0.5, abs(fract(x) - 0.5));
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
  if (uAmt <= 0.001) {
    gl_FragColor = src4;
    return;
  }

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
  }
  if (k >= 1.5 && k < 2.5) {
    // 2 DUOTONE: p0 dark colour, p1 light colour, p2.x contrast
    float l = clamp((luma(c) - 0.5) * uP2.x + 0.5, 0.0, 1.0);
    c = mix(uP0.rgb, uP1.rgb, l);
  }
  if (k >= 2.5 && k < 3.5) {
    // 3 GRADIENT MAP: three colour stops dark -> mid -> light
    float l = luma(c);
    c = l < 0.5 ? mix(uP0.rgb, uP1.rgb, l * 2.0) : mix(uP1.rgb, uP2.rgb, (l - 0.5) * 2.0);
  }
  if (k >= 3.5 && k < 4.5) {
    // 4 VIGNETTE: p0 = strength, radius, softness; p1 = colour
    float v = smoothstep(uP0.y, uP0.y + uP0.z, length(uv - 0.5) * 1.4142);
    c = mix(c, uP1.rgb, v * uP0.x);
  }
  if (k >= 4.5 && k < 5.5) {
    // 5 GRAIN: p0 = amount, cells along the height, mono(1)/colour(0)
    vec2 g = floor(uv * vec2(uP0.y * asp, uP0.y));
    float f = floor(uTime * 24.0);
    float n = hash(g + f);
    vec3 noise = uP0.z > 0.5 ? vec3(n) : vec3(n, hash(g * 1.7 + f + 3.1), hash(g * 2.3 + f + 7.9));
    c += (noise - 0.5) * uP0.x;
  }
  if (k >= 5.5 && k < 6.5) {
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
  }
  if (k >= 6.5 && k < 7.5) {
    // 7 ZOOM BLUR: p0 = centre xy, strength
    vec2 dir = (uv - uP0.xy) * uP0.z;
    vec3 acc = vec3(0.0);
    for (int i = 0; i < 14; i++) {
      acc += tex(uv - dir * (float(i) / 14.0));
    }
    c = acc / 14.0;
  }
  if (k >= 7.5 && k < 8.5) {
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
  }
  if (k >= 8.5 && k < 9.5) {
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
  }
  if (k >= 9.5 && k < 10.5) {
    // 10 PIXELATE: p0.x = cells along the height
    vec2 cells = vec2(uP0.x * asp, uP0.x);
    uv2 = (floor(uv * cells) + 0.5) / cells;
    resample = true;
  }
  if (k >= 10.5 && k < 11.5) {
    // 11 HALFTONE: p0 = cells along the height, mono(1)/colour(0)
    vec2 cells = vec2(uP0.x * asp, uP0.x);
    vec2 id = floor(uv * cells);
    vec2 f = fract(uv * cells) - 0.5;
    vec3 s = tex((id + 0.5) / cells);
    float r = sqrt(luma(s)) * 0.75;
    float m = smoothstep(r, r - 0.12, length(f));
    c = uP0.y > 0.5 ? vec3(m) : s * m;
  }
  if (k >= 11.5 && k < 12.5) {
    // 12 THRESHOLD: p0.x level, p1 dark colour, p2 light colour
    c = luma(c) > uP0.x ? uP2.rgb : uP1.rgb;
  }
  if (k >= 12.5 && k < 13.5) {
    // 13 CHROMATIC ABERRATION: p0 = amount (uv), angle (turns)
    float a = uP0.y * 6.2831853;
    vec2 d = vec2(cos(a) / asp, sin(a)) * uP0.x;
    c = vec3(tex(uv + d).r, tex(uv).g, tex(uv - d).b);
  }
  if (k >= 13.5 && k < 14.5) {
    // 14 GLITCH: p0 = intensity, bands, speed
    float t = floor(uTime * uP0.z * 12.0);
    float band = floor(uv.y * uP0.y);
    float r = hash(vec2(band, t));
    float on = step(1.0 - uP0.x * 0.5, r);
    float off = (hash(vec2(band, t + 7.0)) - 0.5) * 0.25 * uP0.x * on;
    vec2 u = vec2(uv.x + off, uv.y);
    float split = 0.012 * uP0.x * (0.3 + on);
    c = vec3(tex(u + vec2(split, 0.0)).r, tex(u).g, tex(u - vec2(split, 0.0)).b);
  }
  if (k >= 14.5 && k < 15.5) {
    // 15 SHAKE: p0 = amplitude (uv), speed
    float f = floor(uTime * uP0.y * 30.0);
    vec2 o = (vec2(hash(vec2(f, 1.0)), hash(vec2(f, 2.0))) - 0.5) * 2.0 * uP0.x;
    uv2 = (uv - 0.5) / (1.0 + uP0.x * 2.5) + 0.5 + o;
    resample = true;
  }
  if (k >= 15.5 && k < 16.5) {
    // 16 ZOOM PULSE: p0 = depth, speed (Hz)
    float z = 1.0 + uP0.x * (0.5 + 0.5 * sin(uTime * uP0.y * 6.2831853));
    uv2 = (uv - 0.5) / z + 0.5;
    resample = true;
  }
  if (k >= 16.5 && k < 17.5) {
    // 17 WAVE: p0 = amplitude, frequency, speed, orientation (0 = sideways ripple, 1 = vertical)
    float w = sin(uv.y * uP0.y * 6.2831853 + uTime * uP0.z * 6.2831853) * uP0.x;
    float w2 = sin(uv.x * uP0.y * 6.2831853 + uTime * uP0.z * 6.2831853) * uP0.x;
    uv2 = uP0.w < 0.5 ? uv + vec2(w, 0.0) : uv + vec2(0.0, w2);
    resample = true;
  }
  if (k >= 17.5 && k < 18.5) {
    // 18 RIPPLE: p0 = amplitude, frequency, speed
    vec2 p = (uv - 0.5) * vec2(asp, 1.0);
    float d = length(p);
    float w = sin(d * uP0.y * 6.2831853 - uTime * uP0.z * 6.2831853) * uP0.x;
    vec2 n = p / (d + 1.0e-4);
    uv2 = uv + n * w * vec2(1.0 / asp, 1.0);
    resample = true;
  }
  if (k >= 18.5 && k < 19.5) {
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
  }
  if (k >= 19.5 && k < 20.5) {
    // 20 KALEIDOSCOPE: p0 = segments, rotation speed, base angle (turns)
    vec2 p = (uv - 0.5) * vec2(asp, 1.0);
    float r = length(p);
    float a = atan(p.y, p.x) + uP0.z * 6.2831853 + uTime * uP0.y;
    float seg = 6.2831853 / uP0.x;
    a = abs(mod(a, seg) - seg * 0.5);
    uv2 = vec2(cos(a), sin(a)) * r / vec2(asp, 1.0) + 0.5;
    resample = true;
  }
  if (k >= 20.5 && k < 21.5) {
    // 21 LENS: p0.x strength (positive = bulge, negative = pinch)
    vec2 d = uv - 0.5;
    uv2 = 0.5 + d * (1.0 + uP0.x * dot(d, d) * 4.0);
    resample = true;
  }
  if (k >= 21.5 && k < 22.5) {
    // 22 SWIRL: p0 = turns at the centre, radius
    vec2 p = (uv - 0.5) * vec2(asp, 1.0);
    float f = smoothstep(uP0.y, 0.0, length(p));
    p = rot2(p, f * f * uP0.x * 6.2831853);
    uv2 = p / vec2(asp, 1.0) + 0.5;
    resample = true;
  }
  if (k >= 22.5 && k < 23.5) {
    // 23 CRT: p0 = lines, scanline strength, curvature
    vec2 d = uv - 0.5;
    uv2 = uv + d * dot(d, d) * uP0.z;
    float s = 0.5 + 0.5 * sin(uv2.y * uP0.x * 6.2831853);
    c = tex(uv2) * (1.0 - uP0.y * (1.0 - s));
    c *= 1.0 + 0.08 * sin(uv2.x * uRes.x * 2.0944);
    if (uv2.x < 0.0 || uv2.x > 1.0 || uv2.y < 0.0 || uv2.y > 1.0) c = vec3(0.0);
  }
  if (k >= 23.5 && k < 24.5) {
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
  }
  if (k >= 24.5 && k < 25.5) {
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
  }
  if (k >= 25.5 && k < 26.5) {
    // 26 EMBOSS: p0 = angle (turns), strength
    float a = uP0.x * 6.2831853;
    vec2 o = vec2(cos(a), sin(a)) * px * 1.5;
    float e = luma(tex(uv + o)) - luma(tex(uv - o));
    c = mix(c, vec3(0.5 + e * uP0.y), 0.85);
  }
  if (k >= 26.5 && k < 27.5) {
    // 27 POSTERIZE: p0 = levels, saturation boost
    float l = luma(c);
    c = mix(vec3(l), c, uP0.y);
    c = floor(c * uP0.x + 0.5) / uP0.x;
  }
  if (k >= 27.5 && k < 28.5) {
    // 28 INVERT / SOLARIZE: p0 = mode (0 invert, 1 solarize), solarize threshold
    c = uP0.x < 0.5 ? 1.0 - c : mix(c, 1.0 - c, step(uP0.y, c));
  }
  if (k >= 28.5 && k < 29.5) {
    // 29 SHARPEN: p0.x amount
    vec3 b = (tex(uv + vec2(px.x, 0.0)) + tex(uv - vec2(px.x, 0.0)) + tex(uv + vec2(0.0, px.y)) + tex(uv - vec2(0.0, px.y))) * 0.25;
    c = c + (c - b) * uP0.x;
  }
  if (k >= 29.5 && k < 30.5) {
    // 30 GLOW: p0 = threshold, radius, intensity; p1 = tint
    vec3 acc = vec3(0.0);
    for (int i = 0; i < 12; i++) {
      float a = float(i) * 0.5235988;
      vec2 d = vec2(cos(a) / asp, sin(a));
      acc += max(tex(uv + d * uP0.y) - uP0.x, 0.0);
      acc += max(tex(uv + d * uP0.y * 2.0) - uP0.x, 0.0);
    }
    c += acc / 24.0 * uP0.z * 2.0 * uP1.rgb;
  }
  if (k >= 30.5 && k < 31.5) {
    // 31 STROBE: p0 = speed (Hz), intensity; p1 = flash colour
    float f = pow(0.5 + 0.5 * sin(uTime * uP0.x * 6.2831853), 6.0);
    c = mix(c, uP1.rgb, f * uP0.y);
  }
  if (k >= 31.5 && k < 32.5) {
    // 32 FLICKER: p0 = amount, rate (per second)
    c *= 1.0 + (hash(vec2(floor(uTime * uP0.y), 3.0)) - 0.5) * uP0.x;
  }
  if (k >= 32.5 && k < 33.5) {
    // 33 LIGHT LEAK: p0 = centre xy, size, speed; p1 = colour
    vec2 cp = uP0.xy + 0.12 * vec2(sin(uTime * uP0.w * 6.2831853), cos(uTime * uP0.w * 4.0));
    float d = length((uv - cp) * vec2(asp, 1.0));
    float g = exp(-d * d / (uP0.z * uP0.z));
    c = 1.0 - (1.0 - c) * (1.0 - uP1.rgb * g);
  }
  if (k >= 33.5 && k < 34.5) {
    // 34 TILE: p0 = columns, mirrored(1)/repeat(0)
    vec2 t = uv * uP0.x;
    if (uP0.y > 0.5) {
      t = abs(mod(t, 2.0) - 1.0);
      uv2 = t;
    } else {
      uv2 = fract(t);
    }
    resample = true;
  }
  if (k >= 34.5 && k < 35.5) {
    // 35 OLD FILM: p0 = flicker, scratches, grain, sepia
    float f = floor(uTime * 12.0);
    float l = luma(c);
    c = mix(c, vec3(l) * vec3(1.12, 0.96, 0.78), uP0.w);
    c *= 1.0 + (hash(vec2(f, 5.0)) - 0.5) * uP0.x;
    float sc = step(0.996 - 0.01 * uP0.y, hash(vec2(floor(uv.x * 240.0), f)));
    c = mix(c, vec3(0.9), sc * 0.7 * step(0.0001, uP0.y));
    c += (hash(floor(uv * vec2(asp, 1.0) * 360.0) + f) - 0.5) * uP0.z;
    c *= 1.0 - 0.6 * smoothstep(0.45, 1.0, length(uv - 0.5) * 1.4142);
  }
  if (k >= 35.5 && k < 36.5) {
    // 36 NIGHT VISION: p0 = gain, noise
    float l = luma(c) * uP0.x + (hash(uv * uRes + uTime) - 0.5) * uP0.y;
    c = vec3(0.1, 1.0, 0.25) * l;
    c *= 0.9 + 0.1 * sin(uv.y * 400.0);
    c *= 1.0 - 0.7 * smoothstep(0.5, 1.0, length(uv - 0.5) * 1.4142);
  }
  if (k >= 36.5 && k < 37.5) {
    // 37 HUE CYCLE: p0 = speed (turns/s), saturation
    c = hueRot(c, uTime * uP0.x);
    float l = luma(c);
    c = mix(vec3(l), c, uP0.y);
  }
  if (k >= 37.5 && k < 38.5) {
    // 38 STATIC NOISE: p0 = amount, roll speed
    float roll = fract(uv.y + uTime * uP0.y);
    vec2 u = vec2(uv.x + 0.03 * uP0.x * step(0.98, hash(vec2(floor(roll * 60.0), floor(uTime * 15.0)))), uv.y);
    c = mix(tex(u), vec3(hash(uv * uRes + uTime)), uP0.x * 0.5);
  }
  if (k >= 38.5 && k < 39.5) {
    // 39 CINEMA BARS: p0.x = target aspect, p1 = bar colour
    float h = min(asp / uP0.x, 1.0);
    float b = (1.0 - h) * 0.5;
    if (uv.y < b || uv.y > 1.0 - b) c = uP1.rgb;
  }
  if (k >= 39.5 && k < 40.5) {
    // 40 FLIP: p0.x = 0 horizontal, 1 vertical, 2 both
    uv2 = vec2(uP0.x > 1.5 || uP0.x < 0.5 ? 1.0 - uv.x : uv.x, uP0.x > 0.5 ? 1.0 - uv.y : uv.y);
    resample = true;
  }
  if (k >= 40.5 && k < 41.5) {
    // 41 ROTATE / ZOOM: p0 = angle (turns), zoom
    vec2 p = (uv - 0.5) * vec2(asp, 1.0);
    p = rot2(p, uP0.x * 6.2831853) / uP0.y;
    uv2 = p / vec2(asp, 1.0) + 0.5;
    resample = true;
  }
  if (k >= 41.5 && k < 42.5) {
    // 42 SLOW ZOOM (Ken Burns): p0 = start zoom, end zoom, duration (s), pan x
    float t = clamp(uTime / uP0.z, 0.0, 1.0);
    float z = mix(uP0.x, uP0.y, t);
    uv2 = (uv - 0.5) / z + 0.5 + vec2(uP0.w * t * 0.05, 0.0);
    resample = true;
  }
  if (k >= 42.5 && k < 43.5) {
    // 43 COLOUR SPLASH: p0 = hue (turns) kept, width
    vec3 h = rgb2hsv(c);
    float dh = abs(h.x - uP0.x);
    dh = min(dh, 1.0 - dh);
    float keep = smoothstep(uP0.y + 0.05, uP0.y, dh) * smoothstep(0.1, 0.3, h.y);
    c = mix(vec3(luma(c)), c, keep);
  }
  if (k >= 43.5 && k < 44.5) {
    // 44 BRIGHTNESS PULSE: p0 = depth, speed
    c *= 1.0 + uP0.x * sin(uTime * uP0.y * 6.2831853);
  }
  if (k >= 44.5 && k < 45.5) {
    // 45 SPIN BLUR: p0 = centre xy, sweep angle (turns)
    vec2 p = (uv - uP0.xy) * vec2(asp, 1.0);
    vec3 acc = vec3(0.0);
    for (int i = 0; i < 13; i++) {
      float a = (float(i) / 12.0 - 0.5) * uP0.z * 6.2831853;
      acc += tex(rot2(p, a) / vec2(asp, 1.0) + uP0.xy);
    }
    c = acc / 13.0;
  }
  if (k >= 45.5 && k < 46.5) {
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
  }
  if (k >= 46.5 && k < 47.5) {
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
  }
  if (k >= 47.5 && k < 48.5) {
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
  }
  if (k >= 48.5 && k < 49.5) {
    // 49 SLICE SHIFT: p0 = slices, max shift (uv), speed
    float t = floor(uTime * uP0.z * 8.0);
    float band = floor(uv.y * uP0.x);
    float r = hash(vec2(band, t)) - 0.5;
    uv2 = vec2(uv.x + r * uP0.y, uv.y);
    resample = true;
  }
  if (k >= 49.5 && k < 50.5) {
    // 50 ECHO: p0 = offset xy (uv), zoom of the ghost
    vec2 g = (uv - 0.5) / uP0.w + 0.5 + uP0.xy;
    c = max(c * 0.8, tex(g) * 0.75);
  }
  if (k >= 50.5 && k < 51.5) {
    // 51 DITHER: p0 = levels, cell size in pixels
    vec2 cell = floor(uv * uRes / uP0.y);
    float b = mod(cell.x + 2.0 * cell.y, 4.0);
    float th = (b * 0.25 + hash(cell) * 0.2) - 0.35;
    c = floor(c * uP0.x + th + 0.5) / uP0.x;
  }
  if (k >= 51.5 && k < 52.5) {
    // 52 ENGRAVING: p0 = lines across, angle (turns), contrast; p1 = ink rgb; p2 = paper rgb
    vec2 q = rot2((uv - 0.5) * vec2(asp, 1.0), uP0.y * 6.2831853);
    float w = clamp((1.0 - luma(c)) * uP0.z, 0.0, 1.0);
    float s = abs(fract(q.y * uP0.x) - 0.5) * 2.0;
    float ink = 1.0 - smoothstep(w - 0.1, w + 0.1, s);
    c = mix(uP2.rgb, uP1.rgb, ink);
  }
  if (k >= 52.5 && k < 53.5) {
    // 53 CROSSHATCH: p0 = line density, ink strength, colour kept; p1 = ink rgb
    vec2 q = (uv - 0.5) * vec2(asp, 1.0);
    float l = luma(c);
    float ink = 0.0;
    if (l < 0.85) ink = max(ink, hatchLine(q, 0.125, uP0.x));
    if (l < 0.65) ink = max(ink, hatchLine(q, 0.875, uP0.x));
    if (l < 0.45) ink = max(ink, hatchLine(q, 0.0, uP0.x * 1.1));
    if (l < 0.25) ink = max(ink, hatchLine(q, 0.25, uP0.x * 1.1));
    vec3 paper = mix(vec3(0.96), c * 1.15, uP0.z);
    c = mix(paper, uP1.rgb, ink * uP0.y);
  }
  if (k >= 53.5 && k < 54.5) {
    // 54 FOCUS BLUR: p0 = centre xy, sharp radius, softness; p1.x = blur radius
    vec2 d = (uv - uP0.xy) * vec2(asp, 1.0);
    float m = smoothstep(uP0.z, uP0.z + uP0.w, length(d));
    vec3 acc = vec3(0.0);
    for (int i = 0; i < 16; i++) {
      vec2 o = disc(float(i), 16.0) * uP1.x * m;
      acc += tex(uv + vec2(o.x / asp, o.y));
    }
    c = acc / 16.0;
  }
  if (k >= 54.5 && k < 55.5) {
    // 55 ANAMORPHIC STREAK: p0 = threshold, length (uv), strength; p1 = streak rgb
    vec3 acc = vec3(0.0);
    for (int i = -8; i <= 8; i++) {
      float f = float(i) / 8.0;
      vec3 s = tex(uv + vec2(f * uP0.y, 0.0));
      acc += max(s - uP0.x, 0.0) * (1.0 - abs(f));
    }
    c = src + acc / 6.0 * uP1.rgb * uP0.z;
  }
  if (k >= 55.5 && k < 56.5) {
    // 56 BOKEH: p0 = radius (uv), highlight boost
    vec3 acc = vec3(0.0);
    float wsum = 0.0;
    for (int i = 0; i < 24; i++) {
      vec2 o = disc(float(i), 24.0) * uP0.x;
      vec3 s = tex(uv + vec2(o.x / asp, o.y));
      float w = 1.0 + max(luma(s) - 0.65, 0.0) * uP0.y * 4.0;
      acc += s * w;
      wsum += w;
    }
    c = acc / wsum;
  }
  if (k >= 56.5 && k < 57.5) {
    // 57 HEX PIXELS: p0 = cells across
    vec2 p = vec2(uv.x * asp, uv.y) * uP0.x;
    vec2 h = vec2(1.0, 1.7320508);
    vec2 a = mod(p, h) - h * 0.5;
    vec2 b = mod(p - h * 0.5, h) - h * 0.5;
    vec2 g = dot(a, a) < dot(b, b) ? a : b;
    vec2 centre = (p - g) / uP0.x;
    c = tex(vec2(centre.x / asp, centre.y));
  }
  if (k >= 57.5 && k < 58.5) {
    // 58 STAINED GLASS: p0 = cells across, edge width, saturation boost
    vec2 g = vec2(uv.x * asp, uv.y) * uP0.x;
    vec2 ip = floor(g);
    vec2 fp = fract(g);
    float d1 = 8.0;
    float d2 = 8.0;
    vec2 best = vec2(0.0);
    for (int y = -1; y <= 1; y++) {
      for (int x = -1; x <= 1; x++) {
        vec2 cell = vec2(float(x), float(y));
        vec2 pt = cell + hash2(ip + cell);
        float d = length(pt - fp);
        if (d < d1) { d2 = d1; d1 = d; best = ip + pt; }
        else if (d < d2) { d2 = d; }
      }
    }
    vec2 cp = best / uP0.x;
    vec3 col = tex(vec2(cp.x / asp, cp.y));
    float l = luma(col);
    col = mix(vec3(l), col, uP0.z);
    c = mix(vec3(0.03), col, smoothstep(0.0, uP0.y, d2 - d1));
  }
  if (k >= 58.5 && k < 59.5) {
    // 59 THERMAL: p0 = contrast, invert (0/1)
    float l = clamp((luma(c) - 0.5) * uP0.x + 0.5, 0.0, 1.0);
    if (uP0.y > 0.5) l = 1.0 - l;
    vec3 t = mix(vec3(0.0, 0.0, 0.15), vec3(0.1, 0.0, 0.7), smoothstep(0.0, 0.25, l));
    t = mix(t, vec3(0.8, 0.0, 0.4), smoothstep(0.25, 0.5, l));
    t = mix(t, vec3(1.0, 0.55, 0.0), smoothstep(0.5, 0.72, l));
    t = mix(t, vec3(1.0, 1.0, 0.2), smoothstep(0.72, 0.88, l));
    c = mix(t, vec3(1.0), smoothstep(0.88, 1.0, l));
  }
  if (k >= 59.5 && k < 60.5) {
    // 60 X-RAY: p0 = contrast, glow; p1 = tint rgb
    float l = luma(c);
    float v = clamp((1.0 - l - 0.5) * uP0.x + 0.5, 0.0, 1.0);
    vec3 b = tex(uv + vec2(px.x * 3.0, 0.0)) + tex(uv - vec2(px.x * 3.0, 0.0));
    float edge = abs(l - luma(b) * 0.5) * 4.0;
    c = uP1.rgb * (v + edge * uP0.y);
  }
  if (k >= 60.5 && k < 61.5) {
    // 61 INFRARED: p0 = foliage brightness, hue shift (turns)
    vec3 ir = vec3(src.g * uP0.x + src.r * 0.15, src.g * 0.8 + src.r * 0.2, src.b * 0.7 + src.g * 0.3);
    c = hueRot(ir, uP0.y);
  }
  if (k >= 61.5 && k < 62.5) {
    // 62 CHANNEL SWAP: p0 = mode (0 RGB, 1 RBG, 2 GRB, 3 GBR, 4 BRG, 5 BGR)
    c = swapChannels(c, uP0.x);
  }
  if (k >= 62.5 && k < 63.5) {
    // 63 CLARITY: p0 = amount, radius (uv)
    vec3 bl = vec3(0.0);
    for (int i = 0; i < 12; i++) {
      vec2 o = disc(float(i), 12.0) * uP0.y;
      bl += tex(uv + vec2(o.x / asp, o.y));
    }
    bl /= 12.0;
    float mid = 1.0 - abs(luma(src) - 0.5) * 1.4;
    c = src + (src - bl) * uP0.x * mid;
  }
  if (k >= 63.5 && k < 64.5) {
    // 64 SHADOWS / HIGHLIGHTS: p0 = shadows lift, highlights recover, blacks, whites
    float l = luma(c);
    c += uP0.x * (1.0 - l) * (1.0 - l) * 0.5;
    c -= uP0.y * l * l * 0.5;
    float b = uP0.z * 0.2;
    float w = 1.0 - uP0.w * 0.2;
    c = (c - b) / max(w - b, 0.1);
  }
  if (k >= 64.5 && k < 65.5) {
    // 65 TEMPERATURE / TINT: p0 = temperature, tint, exposure, gamma
    c *= vec3(1.0 + uP0.x * 0.25 + uP0.y * 0.1, 1.0 - uP0.y * 0.2, 1.0 - uP0.x * 0.25 + uP0.y * 0.1);
    c *= exp2(uP0.z);
    c = pow(max(c, 0.0), vec3(1.0 / max(uP0.w, 0.1)));
  }
  if (k >= 65.5 && k < 66.5) {
    // 66 LIFT GAMMA GAIN: p0.rgb = lift, p1.rgb = gamma, p2.rgb = gain
    c = pow(max(c * uP2.rgb + uP0.rgb * (1.0 - c), 0.0), 1.0 / max(uP1.rgb, vec3(0.1)));
  }
  if (k >= 66.5 && k < 67.5) {
    // 67 SELECTIVE COLOUR: p0 = hue centre (turns), width, hue shift (turns), saturation x
    vec3 h = rgb2hsv(c);
    float dh = abs(h.x - uP0.x);
    dh = min(dh, 1.0 - dh);
    float w = (1.0 - smoothstep(uP0.y * 0.5, uP0.y, dh)) * smoothstep(0.05, 0.2, h.y);
    h.x = fract(h.x + uP0.z * w + 1.0);
    h.y = clamp(h.y * mix(1.0, uP0.w, w), 0.0, 1.0);
    c = hsv2rgb(h);
  }
  if (k >= 67.5 && k < 68.5) {
    // 68 FILM FADE: p0 = black lift, white level, contrast, desaturate
    c = mix(c, vec3(luma(c)), uP0.w);
    c = (c - 0.5) * uP0.z + 0.5;
    c = uP0.x + c * (uP0.y - uP0.x);
  }
  if (k >= 68.5 && k < 69.5) {
    // 69 BLEACH BYPASS: p0 = amount, contrast, desaturate
    float l = luma(c);
    vec3 o = mix(2.0 * c * l, 1.0 - 2.0 * (1.0 - c) * (1.0 - l), step(0.5, c));
    c = mix(c, o, uP0.x);
    c = (c - 0.5) * uP0.y + 0.5;
    c = mix(c, vec3(luma(c)), uP0.z);
  }
  if (k >= 69.5 && k < 70.5) {
    // 70 CROSS PROCESS: p0 = red curve, green curve, blue lift
    vec3 s = c * c * (3.0 - 2.0 * c);
    c.r = mix(c.r, s.r, uP0.x);
    c.g = mix(c.g, s.g, uP0.y);
    c.b = mix(c.b, 0.22 + c.b * 0.65, uP0.z);
    c.g += 0.04 * uP0.z;
  }
  if (k >= 70.5 && k < 71.5) {
    // 71 WAVE WARP: p0 = amount (uv), waves, speed
    float t = uTime * uP0.z;
    uv2 = uv + uP0.x * vec2(sin(uv.y * uP0.y * 6.2831853 + t), cos(uv.x * uP0.y * 6.2831853 * asp + t * 1.3));
    resample = true;
  }
  if (k >= 71.5 && k < 72.5) {
    // 72 LENS DISTORT: p0 = k1, k2, zoom
    vec2 p = (uv - 0.5) * vec2(asp, 1.0);
    float r2 = dot(p, p);
    p *= (1.0 + uP0.x * r2 + uP0.y * r2 * r2) / uP0.z;
    uv2 = p / vec2(asp, 1.0) + 0.5;
    c = tex(uv2) * step(0.0, uv2.x) * step(uv2.x, 1.0) * step(0.0, uv2.y) * step(uv2.y, 1.0);
  }
  if (k >= 72.5 && k < 73.5) {
    // 73 POLAR (little planet): p0 = zoom, rotation (turns), radius
    vec2 p = (uv - 0.5) * vec2(asp, 1.0) * uP0.x;
    float r = length(p);
    float a = atan(p.y, p.x) / 6.2831853 + 0.5 + uP0.y;
    uv2 = vec2(fract(a), clamp(r * uP0.z, 0.0, 1.0));
    resample = true;
  }
  if (k >= 73.5 && k < 74.5) {
    // 74 SHEAR: p0 = shear x, shear y
    uv2 = uv + vec2(uP0.x * (uv.y - 0.5), uP0.y * (uv.x - 0.5));
    resample = true;
  }
  if (k >= 74.5 && k < 75.5) {
    // 75 PERSPECTIVE TILT: p0 = tilt x, tilt y, zoom
    vec2 p = uv - 0.5;
    float w = 1.0 + p.y * uP0.y + p.x * uP0.x;
    uv2 = p / max(w, 0.2) / uP0.z + 0.5;
    c = tex(uv2) * step(0.0, uv2.x) * step(uv2.x, 1.0) * step(0.0, uv2.y) * step(uv2.y, 1.0);
  }
  if (k >= 75.5 && k < 76.5) {
    // 76 ROUNDED FRAME: p0 = corner radius, border width (uv); p1 = frame rgb
    vec2 p = (uv - 0.5) * vec2(asp, 1.0);
    vec2 hb = vec2(asp, 1.0) * 0.5 - uP0.y;
    float r = min(uP0.x, min(hb.x, hb.y));
    vec2 q = abs(p) - hb + r;
    float d = length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
    c = mix(c, uP1.rgb, smoothstep(0.0, 0.004, d));
  }
  if (k >= 76.5 && k < 77.5) {
    // 77 POLAROID: p0 = side border, bottom border (uv); p1 = paper rgb
    vec2 lo = vec2(uP0.x, uP0.y);
    vec2 hi = vec2(1.0 - uP0.x, 1.0 - uP0.x * asp * 0.8);
    vec2 t = (uv - lo) / (hi - lo);
    float inside = step(0.0, t.x) * step(t.x, 1.0) * step(0.0, t.y) * step(t.y, 1.0);
    c = mix(uP1.rgb, tex(t), inside);
  }
  if (k >= 77.5 && k < 78.5) {
    // 78 FILM STRIP: p0 = bar width (uv), holes per side
    float bar = uP0.x;
    float edge = min(uv.x, 1.0 - uv.x);
    if (edge < bar) {
      vec2 f = vec2(edge / bar, fract(uv.y * uP0.y));
      float hole = step(0.28, f.x) * step(f.x, 0.72) * step(0.25, f.y) * step(f.y, 0.75);
      c = mix(vec3(0.04), vec3(0.88), hole);
    }
  }
  if (k >= 78.5 && k < 79.5) {
    // 79 LIGHT LEAK: p0 = strength, speed, size; p1 = colour A rgb; p2 = colour B rgb
    float t = uTime * uP0.y;
    vec2 a = vec2(0.5 + 0.55 * sin(t * 0.7), 0.5 + 0.45 * cos(t * 0.5));
    vec2 b = vec2(0.5 + 0.5 * cos(t * 0.4 + 1.7), 0.5 + 0.5 * sin(t * 0.9 + 0.6));
    float ga = exp(-dot(uv - a, uv - a) / (uP0.z * uP0.z));
    float gb = exp(-dot(uv - b, uv - b) / (uP0.z * uP0.z * 0.7));
    vec3 leak = (uP1.rgb * ga + uP2.rgb * gb) * uP0.x;
    c = 1.0 - (1.0 - c) * (1.0 - leak);
  }
  if (k >= 79.5 && k < 80.5) {
    // 80 GOD RAYS: p0 = source xy, strength, threshold; p1 = ray rgb
    vec3 acc = vec3(0.0);
    for (int i = 0; i < 20; i++) {
      float f = float(i) / 20.0;
      vec3 s = tex(mix(uv, uP0.xy, f * 0.6));
      acc += max(s - uP0.w, 0.0) * (1.0 - f);
    }
    c = src + acc / 8.0 * uP1.rgb * uP0.z;
  }
  if (k >= 80.5 && k < 81.5) {
    // 81 SNOW: p0 = amount, flake size, fall speed, wind
    float acc = 0.0;
    for (int i = 0; i < 3; i++) {
      float fi = float(i);
      float scale = 10.0 + fi * 9.0;
      vec2 g = vec2(uv.x * asp + uP0.w * uTime * (0.2 + 0.1 * fi), uv.y + uTime * uP0.z * (0.18 + 0.1 * fi)) * scale;
      vec2 cell = floor(g);
      vec2 f = fract(g) - 0.5;
      vec2 off = (hash2(cell + fi * 13.0) - 0.5) * 0.6;
      float d = length(f - off);
      float flake = smoothstep(0.14 * uP0.y, 0.02 * uP0.y, d) * step(hash(cell + 3.3 + fi), uP0.x);
      acc = max(acc, flake);
    }
    c = mix(c, vec3(1.0), acc);
  }
  if (k >= 81.5 && k < 82.5) {
    // 82 COLOUR BLEED: p0 = smear length (uv)
    vec3 s = vec3(0.0);
    for (int i = 0; i < 10; i++) s += tex(uv - vec2(float(i) * uP0.x / 10.0, 0.0));
    s /= 10.0;
    c = vec3(luma(src)) + (s - luma(s));
  }
  if (k >= 82.5 && k < 83.5) {
    // 83 HALATION: p0 = threshold, radius (uv), strength; p1 = glow rgb
    vec3 acc = vec3(0.0);
    for (int i = 0; i < 16; i++) {
      vec2 o = disc(float(i), 16.0) * uP0.y;
      acc += max(tex(uv + vec2(o.x / asp, o.y)) - uP0.x, 0.0);
    }
    c = src + acc / 16.0 * uP1.rgb * uP0.z * 4.0;
  }
  if (k >= 83.5 && k < 84.5) {
    // 84 PAPER: p0 = amount, scale, fibre
    vec2 q = uv * vec2(asp, 1.0) * uP0.y;
    float n = vnoise(q) * 0.5 + vnoise(q * 2.3) * 0.3 + vnoise(q * 5.1) * 0.2;
    float fibre = vnoise(vec2(q.x * 0.15, q.y * 3.0));
    float t = mix(n, fibre, uP0.z);
    c *= mix(1.0, 0.7 + 0.5 * t, uP0.x);
  }
  if (k >= 84.5 && k < 85.5) {
    // 85 FROSTED GLASS: p0 = scatter (uv)
    vec2 r = vec2(hash(uv * uRes), hash(uv * uRes + 3.1)) - 0.5;
    uv2 = uv + r * uP0.x;
    resample = true;
  }
  if (k >= 85.5 && k < 86.5) {
    // 86 PIXEL STRETCH: p0 = position, direction (0 right, 1 left, 2 up, 3 down)
    uv2 = uv;
    float d = uP0.y;
    if (d < 0.5) { if (uv.x > uP0.x) uv2.x = uP0.x; }
    else if (d < 1.5) { if (uv.x < uP0.x) uv2.x = uP0.x; }
    else if (d < 2.5) { if (uv.y > uP0.x) uv2.y = uP0.x; }
    else { if (uv.y < uP0.x) uv2.y = uP0.x; }
    resample = true;
  }
  if (k >= 86.5 && k < 87.5) {
    // 87 MOSAIC SHIFT: p0 = tiles across, shift (uv), speed
    vec2 cell = floor(vec2(uv.x * asp, uv.y) * uP0.x);
    float t = floor(uTime * uP0.z * 3.0);
    uv2 = uv + (hash2(cell + t) - 0.5) * uP0.y;
    resample = true;
  }
  if (k >= 87.5 && k < 88.5) {
    // 88 CONTOUR LINES: p0 = levels, line width (px), image kept; p1 = line rgb; p2 = background rgb
    float l = luma(c);
    vec2 o = px * uP0.y;
    float la = luma(tex(uv + vec2(o.x, 0.0)));
    float lb = luma(tex(uv + vec2(0.0, o.y)));
    float line = max(abs(floor(l * uP0.x) - floor(la * uP0.x)), abs(floor(l * uP0.x) - floor(lb * uP0.x)));
    vec3 base = mix(uP2.rgb, c, uP0.z);
    c = mix(base, uP1.rgb, clamp(line, 0.0, 1.0));
  }
  if (k >= 88.5 && k < 89.5) {
    // 89 TEXT MODE: p0 = cell size (px), colour kept, contrast; p1 = ink rgb
    vec2 cs = floor(uv * uRes / uP0.x);
    vec2 centre = (cs + 0.5) * uP0.x / uRes;
    vec3 cell = tex(centre);
    float l = clamp((luma(cell) - 0.5) * uP0.z + 0.5, 0.0, 1.0);
    vec2 f = fract(uv * uRes / uP0.x) - 0.5;
    float g = 0.0;
    if (l > 0.12) g = step(length(f), 0.12);
    if (l > 0.3) g = step(abs(f.y), 0.07) * step(abs(f.x), 0.32);
    if (l > 0.5) g = max(step(abs(f.y), 0.07) * step(abs(f.x), 0.3), step(abs(f.x), 0.07) * step(abs(f.y), 0.3));
    if (l > 0.7) g = max(step(abs(abs(f.x) - 0.16), 0.05), step(abs(abs(f.y) - 0.16), 0.05)) * step(abs(f.x), 0.4) * step(abs(f.y), 0.4);
    if (l > 0.88) g = step(abs(f.x), 0.42) * step(abs(f.y), 0.42);
    c = mix(vec3(0.02), mix(uP1.rgb, cell * 1.3, uP0.y), g);
  }
  if (k >= 89.5 && k < 90.5) {
    // 90 HEAT SHIMMER: p0 = amount (uv), scale, speed
    float t = uTime * uP0.z;
    float n = vnoise(vec2(uv.x * uP0.y * asp, uv.y * uP0.y * 3.0 - t));
    float n2 = vnoise(vec2(uv.x * uP0.y * asp + 9.0, uv.y * uP0.y * 3.0 - t * 1.3));
    uv2 = uv + (vec2(n, n2) - 0.5) * uP0.x;
    resample = true;
  }
  if (k >= 90.5 && k < 91.5) {
    // 91 WATER REFLECTION: p0 = horizon (0..1 from bottom), ripple, darken; p1 = water rgb
    if (uv.y < uP0.x) {
      float ry = 2.0 * uP0.x - uv.y;
      float t = uTime * 2.0;
      vec2 s = vec2(uv.x + sin(uv.y * 90.0 + t) * uP0.y * 0.5, ry + sin(uv.y * 60.0 - t * 1.4) * uP0.y * 0.4);
      c = mix(tex(s) * (1.0 - uP0.z), uP1.rgb * 0.4, 0.15);
    }
  }
  if (k >= 91.5 && k < 92.5) {
    // 92 TUNNEL: p0 = repeat, speed, spiral
    vec2 p = (uv - 0.5) * vec2(asp, 1.0);
    float r = length(p);
    float a = atan(p.y, p.x) / 6.2831853 + 0.5;
    float t = uTime * uP0.y;
    uv2 = vec2(fract(a + uP0.z * log(r + 0.02)), fract(-log(r + 0.02) * uP0.x * 0.35 + t));
    c = tex(uv2) * smoothstep(0.0, 0.12, r);
  }
  if (k >= 92.5 && k < 93.5) {
    // 93 VENETIAN BLINDS: p0 = count, open fraction, angle (turns); p1 = blind rgb
    float q = rot2((uv - 0.5) * vec2(asp, 1.0), uP0.z * 6.2831853).y * uP0.x;
    c = mix(uP1.rgb, c, step(fract(q), uP0.y));
  }
  if (k >= 93.5 && k < 94.5) {
    // 94 GRID OVERLAY: p0 = cells (vertical), line width (px), opacity; p1 = line rgb
    vec2 g = vec2(uv.x * asp, uv.y) * uP0.x;
    vec2 f = abs(fract(g) - 0.5);
    float hw = uP0.y * 0.5 * uP0.x / uRes.y;
    float line = max(step(0.5 - hw, f.x), step(0.5 - hw, f.y));
    c = mix(c, uP1.rgb, line * uP0.z);
  }
  if (k >= 94.5 && k < 95.5) {
    // 95 SOFT FOCUS: p0 = blur radius (uv), strength
    vec3 bl = vec3(0.0);
    for (int i = 0; i < 16; i++) {
      vec2 o = disc(float(i), 16.0) * uP0.x;
      bl += tex(uv + vec2(o.x / asp, o.y));
    }
    bl /= 16.0;
    c = mix(src, 1.0 - (1.0 - src) * (1.0 - bl), uP0.y);
  }
  if (k >= 95.5) {
    // 96 SKIN SMOOTH: p0 = radius (uv), edge sensitivity, detail kept
    vec3 acc = vec3(0.0);
    float wsum = 0.0;
    for (int i = 0; i < 16; i++) {
      vec2 o = disc(float(i), 16.0) * uP0.x;
      vec3 s = tex(uv + vec2(o.x / asp, o.y));
      vec3 d = s - src;
      float w = exp(-dot(d, d) / (uP0.y * uP0.y + 0.0001));
      acc += s * w;
      wsum += w;
    }
    c = mix(acc / wsum, src, uP0.z);
  }

  if (resample) c = tex(uv2);
  gl_FragColor = vec4(mix(src, clamp(c, 0.0, 1.0), uAmt), src4.a);
}
