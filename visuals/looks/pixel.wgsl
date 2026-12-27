// @shader name("Pixel")
// @about("Each house is a piece of the spectrum, lows in the middle. The sun swells with the bass, the cat runs on the beat, and a drop brings fireworks.")
struct Params {
  // @range(48, 200) step(4) default(108) label("Pixels high")
  rows: f32,
  // @color default(#100a2e) label("Night")
  night: vec3f,
  // @color default(#b52a86) label("Dusk")
  dusk: vec3f,
  // @color default(#ffb35c) label("Sun")
  sun: vec3f,
  // @color default(#39e6e0) label("Lights")
  neon: vec3f,
  // @bool default(true) label("Cat")
  cat: u32,
}

// The cat, a bit for each pixel: three poses to run in, and one to sit in when it is quiet.
fn cat_row(pose: i32, y: i32) -> u32 {
  if (pose == 0) {
    if (y == 0) { return 0x00000u; }
    if (y == 1) { return 0x48000u; }
    if (y == 2) { return 0x78001u; }
    if (y == 3) { return 0xd8003u; }
    if (y == 4) { return 0xfffc6u; }
    if (y == 5) { return 0x7fffcu; }
    if (y == 6) { return 0x3fff8u; }
    if (y == 7) { return 0x1fff8u; }
    if (y == 8) { return 0x1e03cu; }
    if (y == 9) { return 0x3000eu; }
    if (y == 10) { return 0x60003u; }
  }
  if (pose == 1) {
    if (y == 0) { return 0x00000u; }
    if (y == 1) { return 0x48000u; }
    if (y == 2) { return 0x78003u; }
    if (y == 3) { return 0xd8006u; }
    if (y == 4) { return 0xfffccu; }
    if (y == 5) { return 0x7fffcu; }
    if (y == 6) { return 0x3fff8u; }
    if (y == 7) { return 0x1fff0u; }
    if (y == 8) { return 0x079e0u; }
    if (y == 9) { return 0x06060u; }
    if (y == 10) { return 0x030c0u; }
  }
  if (pose == 2) {
    if (y == 0) { return 0x48000u; }
    if (y == 1) { return 0x78006u; }
    if (y == 2) { return 0xd8003u; }
    if (y == 3) { return 0xfffe1u; }
    if (y == 4) { return 0x7fffeu; }
    if (y == 5) { return 0x3fffcu; }
    if (y == 6) { return 0x1fff8u; }
    if (y == 7) { return 0x07de0u; }
    if (y == 8) { return 0x01bc0u; }
    if (y == 9) { return 0x03d80u; }
    if (y == 10) { return 0x006c0u; }
  }
  if (pose == 3) {
    if (y == 0) { return 0x09000u; }
    if (y == 1) { return 0x0f000u; }
    if (y == 2) { return 0x1b000u; }
    if (y == 3) { return 0x0f000u; }
    if (y == 4) { return 0x0f800u; }
    if (y == 5) { return 0x0fc00u; }
    if (y == 6) { return 0x0fe00u; }
    if (y == 7) { return 0x0fe01u; }
    if (y == 8) { return 0x0ff03u; }
    if (y == 9) { return 0x0ff82u; }
    if (y == 10) { return 0x0fffcu; }
  }
  return 0u;
}

fn cat_at(pose: i32, k: vec2i) -> bool {
  if (k.x < 0 || k.x > 19 || k.y < 0 || k.y > 10) { return false; }
  return ((cat_row(pose, k.y) >> u32(k.x)) & 1u) == 1u;
}

// Night to dusk to sun, in a few steps only.
fn ramp(step_: f32) -> vec3f {
  let k = clamp(floor(step_), 0.0, 8.0);
  if (k < 5.0) { return mix_oklab(params.night, params.dusk, k / 5.0); }
  return mix_oklab(params.dusk, params.sun, (k - 5.0) / 3.0);
}

// Between two steps the pixels take turns, as when colours were few.
fn dithered(v: f32, cell: vec2f) -> f32 {
  return floor(v + grid(cell));
}

fn grid(cell: vec2f) -> f32 {
  return bayer4(cell + 4096.0);
}

// Hills: a rough line, `far` picks which.
fn hills(x: f32, far: f32) -> f32 {
  return floor((0.5 + gnoise(vec2f(x * 0.021 + far * 40.0, far)) * 0.75 + 0.22 * gnoise(vec2f(x * 0.083, far + 7.0))) * 20.0);
}

// Everything above the water. `c` is a big pixel, x from the middle, y up from the waterline; `sky` is how high the sky is.
// `clear` is 1 in the air and less in the water.
fn world(c: vec2f, sky: f32, wide: f32, clear: f32) -> vec3f {
  let tick = floor(frame.time * 12.0);
  let up = c.y / sky;

  // The sky.
  let warm = 0.55 + 0.45 * sound.loudness * sound.alive + sound.drop * 1.2;
  var col = ramp(dithered((1.0 - pow(clamp(up, 0.0, 1.0), 0.75)) * 6.4 * warm - 0.4, c));

  // Stars, which twinkle with the highs.
  let star = hash32(c + vec2f(500.0, 0.0));
  if (star.x > 0.988 && up > 0.25) {
    let on = 0.35 + 0.65 * step(0.55, fract(star.y * 7.0 + tick * 0.08 * (0.3 + star.z)));
    col = mix(col, vec3f(1.0, 0.95, 0.85), clamp((on * 0.6 + sound.high * step(0.5, star.z)) * up, 0.0, 1.0));
  }

  // The sun, with gaps that sink, swelling with the bass.
  let r = floor(sky * (0.27 + 0.035 * sound.bass + 0.10 * sound.drop));
  let at = vec2f(0.0, floor(sky * 0.40));
  let q = c - at;
  let ray = length(q);
  if (ray < r + 0.4) {
    let low = (at.y + r - c.y) / (2.0 * r);
    let gap = fract((q.y + sound.beats * 2.0) / 7.0);
    if (low < 0.45 || gap > (low - 0.42) * 1.1) { col = ramp(dithered(8.6 - low * 4.2 + sound.beat * 0.8, c)); }
  } else if (ray < r + 3.0 + 9.0 * sound.bass_slow) {
    // Its glow is only a denser pattern.
    if (grid(c) < 0.34 - (ray - r) * 0.025) { col = ramp(6.0); }
  }

  // Fireworks from the drop on, one a beat.
  for (var i = 0; i < 3; i++) {
    let n = floor(sound.beats) - f32(i);
    let age = sound.beats - n;
    let seat = hash22(vec2f(n * 3.0, 11.0));
    let mid = vec2f(floor((seat.x - 0.5) * wide * 0.85), floor(sky * (0.62 + 0.3 * seat.y)));
    let d = c - mid;
    let far = length(d + vec2f(0.0, age * age * 1.6));
    let size = sky * 0.22 * (1.0 - exp(-age * 1.9));
    let spoke = fract((atan2(d.y + age * age * 1.6, d.x) / TAU + seat.x) * 14.0);
    let lit = clamp(sound.drop * 1.6, 0.0, 1.0) * (1.0 - age / 3.0);
    if (lit > 0.05 && far < size && far > size * 0.55 && abs(spoke - 0.5) < 0.5 / (1.0 + far * 0.35) + 0.08 && grid(c + vec2f(tick, 0.0)) < lit * 1.5) {
      col = mix(select(params.neon, params.sun, seat.y > 0.5), vec3f(1.0), smoothstep(0.7, 1.0, far / size) * 0.6);
    }
  }

  // Two rows of hills go by, the near one faster.
  let walk = sound.beats * 1.0 + frame.time * 0.5;
  if (c.y < hills(c.x + floor(walk * 0.5) + 900.0, 1.0) * sky / 70.0) { col = ramp(dithered(2.6 + 1.2 * (1.0 - up * 4.0), c)); }
  if (c.y < (hills(c.x + floor(walk * 1.5) + 2000.0, 2.0) - 6.0) * sky / 70.0) { col = ramp(1.0); }

  // The city: each house is a piece of the spectrum, the lows in the middle.
  let block = 7.0;
  let house = floor((c.x + block * 0.5) / block);
  let inx = c.x + block * 0.5 - house * block;
  let most = floor(wide * 0.5 / block);
  let part = abs(house) / max(most, 1.0);
  let tall = sky * (0.62 - 0.2 * part);
  let base_ = 5.0 + floor(hash11(house + 70.0) * 9.0);
  let now = spectrum(0.03 + part * 0.9);
  let h = floor(base_ * sky / 70.0 + now * now * tall);
  if (inx < block - 1.0 && c.y < h) {
    // The wall, lighter to one side; the windows light up from below.
    let tone = hash11(house + 31.0);
    col = select(params.night * (0.42 + 0.35 * tone), mix(params.night, params.dusk, 0.2 + 0.25 * tone), inx >= block - 2.0);
    let wx = i32(inx);
    let wy = i32(c.y) % 3;
    if ((wx == 1 || wx == 3) && wy == 1 && c.y < h - 2.0) {
      let lamp = hash12(vec2f(house * 9.0 + inx, floor(c.y / 3.0)));
      let warm2 = step(0.62, lamp);
      col = mix(col, select(params.neon, params.sun, lamp > 0.32), 0.25 * clear + 0.75 * step(lamp, 0.35 + now * 0.7) * (0.35 + 0.65 * sound.alive) * (1.0 - 0.4 * warm2) * clear);
    }
  }
  // Over each roof hangs the highest it was in the last half second, sinking.
  var peak = 0.0;
  for (var i = 1; i < 9; i++) {
    let ago = f32(i) * 0.09;
    let v = past(0.03 + part * 0.9, ago) - ago * ago * 0.9;
    peak = max(peak, v);
  }
  let cap = floor(base_ * sky / 70.0 + peak * peak * tall) + 2.0;
  if (inx < block - 1.0 && c.y >= cap && c.y < cap + 1.0 && sound.alive > 0.3) { col = mix(params.neon, vec3f(1.0), 0.25); }
  return col;
}

fn shade(uv: vec2f, px: vec2f) -> vec4f {
  let res = frame.resolution;
  let big = max(floor(min(res.x, res.y) / params.rows), 1.0);
  let count = floor(res / big);
  let c = vec2f(floor((px.x - res.x * 0.5) / big), floor((res.y - px.y) / big));
  let tick = floor(frame.time * 12.0);
  let pier = floor(count.y * 0.085) + 3.0;
  let line = pier + floor(count.y * 0.20);
  let sky = count.y - line;

  var col = vec3f(0.0);
  if (c.y >= line) {
    col = world(vec2f(c.x, c.y - line), sky, count.x, 1.0);
  } else {
    // The water: the world upside down, torn into rows by the waves.
    let deep = line - c.y;
    let wave = sin(deep * 1.3 + tick * 0.55) + 0.7 * sin(deep * 0.57 - tick * 0.31);
    let shift = floor(wave * (0.4 + deep * 0.07) * (0.6 + 1.6 * sound.bass_slow) + 0.5);
    col = world(vec2f(c.x + shift, floor(deep * 1.5)), sky, count.x, 0.35);
    let dark = grid(vec2f(c.x + shift, c.y)) + deep * 0.012;
    col = mix(col, params.night, select(0.34, 0.62, dark > 0.55));
    // Glitter.
    if (hash12(vec2f(floor((c.x + shift) / 3.0), c.y + floor(tick * 0.5) * 61.0)) > 0.965 - 0.03 * sound.high) { col = mix(col, params.sun, 0.55); }
  }

  // The pier, going by, and the cat on it.
  let step_ = sound.beats * 12.0;
  let along = c.x + floor(step_);
  if (c.y < pier) {
    let plank = i32(along + 100000.0) % 9;
    col = mix(params.night, params.dusk, 0.16) * 0.8;
    if (c.y == pier - 1.0) { col = mix(params.dusk, params.sun, 0.35) * 0.75; }
    else if (plank == 0) { col = params.night * 0.45; }
    else if (hash12(vec2f(floor((along) / 4.0), c.y)) > 0.8) { col *= 0.8; }
  } else if (i32(along + 100000.0) % 27 < 2 && c.y < pier + 5.0) {
    // Posts, each with a lamp that takes its turn on the beat.
    col = params.night * 0.45;
    if (c.y >= pier + 4.0) { col = mix(params.neon * 0.5, mix(params.neon, vec3f(1.0), 0.4), sound.beat * sound.alive); }
  }
  if (params.cat == 1u) {
    let sits = sound.alive < 0.35 || sound.loudness < 0.08;
    let gait = i32(floor(sound.beats * 4.0)) % 4;
    var pose = 3;
    var jump = 0.0;
    if (!sits) {
      pose = select(select(1, 2, gait == 1 || gait == 3), 0, gait == 0);
      jump = floor(4.0 * sin(PI * clamp(sound.phase * 1.4, 0.0, 1.0)) * smoothstep(0.4, 0.8, sound.bass_slow) + 9.0 * sin(PI * clamp((1.0 - sound.drop) * 1.6, 0.0, 1.0)) * step(0.05, sound.drop));
    }
    let k = vec2i(vec2f(c.x + floor(count.x * 0.22), pier + 10.0 + jump - c.y));
    // A light cat with a dark line around it, its belly in the shade.
    if (k.x >= -1 && k.x <= 20 && k.y >= -1 && k.y <= 11) {
      let here = cat_at(pose, k);
      let around = cat_at(pose, k + vec2i(1, 0)) || cat_at(pose, k - vec2i(1, 0)) || cat_at(pose, k + vec2i(0, 1)) || cat_at(pose, k - vec2i(0, 1));
      if (here) {
        let lit = !cat_at(pose, k - vec2i(0, 1)) || !cat_at(pose, k - vec2i(0, 2));
        let stripe = (k.x * 2 + k.y) % 7 == 0 && k.y > 3 && k.x < 14 && pose != 3;
        col = mix(params.sun, vec3f(1.0), select(0.12, 0.62, lit));
        if (!lit && k.y > 6) { col = mix(params.sun, params.dusk, 0.45); }
        if (stripe) { col = mix(params.sun, params.dusk, 0.35); }
      } else if (around && c.y >= pier) { col = params.night * 0.35; }
      let eye = select(vec2i(17, select(3, 2, pose == 2)), vec2i(14, 2), pose == 3);
      let blink = i32(tick) % 40 == 0;
      if (k.x == eye.x && k.y == eye.y && !blink) { col = params.night * 0.3; }
    }
  }
  return vec4f(clamp(col, vec3f(0.0), vec3f(1.0)), 1.0);
}
