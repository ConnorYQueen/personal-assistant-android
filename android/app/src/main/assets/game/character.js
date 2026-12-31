// The owner's character, sculpted in code: x is right, y is up, z is forward. The face is drawn on a canvas that wraps the head, so it can show any expression.
import * as T from './three.module.js';

const { sin, cos, abs, max, min, PI, exp, sqrt, atan2 } = Math;
const V = (x = 0, y = 0, z = 0) => new T.Vector3(x, y, z), clamp = T.MathUtils.clamp, step = T.MathUtils.smoothstep;
export const mix = (a, b, share) => '#' + new T.Color(a).lerp(new T.Color(b), share).getHexString();
const luma = (c) => { const k = new T.Color(c); return k.r * 0.3 + k.g * 0.6 + k.b * 0.1; };
/** The same color as light: bright and saturated, whatever it was. */
const neon = (c) => { const h = {}; new T.Color(c).getHSL(h); return '#' + (h.s < 0.2 ? new T.Color('#8ff6ff') : new T.Color().setHSL(h.h, 1, 0.72)).getHexString(); };

let weave = null;
/** A fine knit, so cloth and fur don't look like plastic. */
function cloth() {
  if (weave) return weave; const c = document.createElement('canvas'); c.width = c.height = 128; const g = c.getContext('2d'); g.fillStyle = '#808080'; g.fillRect(0, 0, 128, 128);
  let seed = 7; const dice = () => (seed = (seed * 16807) % 2147483647) / 2147483647;
  for (let i = 0; i < 2600; i++) { const v = dice() > 0.5 ? 255 : 0; g.strokeStyle = `rgba(${v},${v},${v},0.16)`; const x = dice() * 128, y = dice() * 128; g.beginPath(); g.moveTo(x, y); g.lineTo(x + dice() * 3 - 1.5, y + 2 + dice() * 3); g.stroke(); }
  weave = new T.CanvasTexture(c); weave.wrapS = weave.wrapT = T.RepeatWrapping; weave.repeat.set(7, 5); return weave;
}

const mats = new Map();
/** more.rim lights the edges, more.soft makes it cloth or fur. The rest goes to the material as it is. */
export function paint(color, rough = 0.55, more = {}) {
  const key = color + rough + JSON.stringify(more); if (mats.has(key)) return mats.get(key);
  const { rim = 0.3, soft, ...rest } = more, m = new T.MeshStandardMaterial({ color, roughness: rough, metalness: 0, ...rest });
  if (soft) { m.bumpMap = cloth(); m.bumpScale = soft; }
  m.onBeforeCompile = (s) => { s.uniforms.rim = { value: rim }; s.fragmentShader = 'uniform float rim;\n' + s.fragmentShader.replace('#include <opaque_fragment>', 'float edge = pow(1.0 - saturate(dot(normal, normalize(vViewPosition))), 2.6); outgoingLight += edge * rim * (diffuseColor.rgb * 0.75 + 0.25) * (0.55 + 0.45 * normal.y);\n#include <opaque_fragment>'); };
  m.customProgramCacheKey = () => 'rim'; mats.set(key, m); return m;
}

// ---- Clay

/** A ball pushed into shape. form(d) gives how far the surface is in direction d, or a whole point. tint(d) colors it. */
function clay(form, tint, wide = 72, high = 48) {
  const g = new T.SphereGeometry(1, wide, high), p = g.attributes.position, d = V(), paints = tint ? new Float32Array(p.count * 3) : null, c = new T.Color();
  for (let i = 0; i < p.count; i++) { d.fromBufferAttribute(p, i).normalize(); const f = form(d); if (paints) { c.set(tint(d)); c.toArray(paints, i * 3); } if (typeof f === 'number') p.setXYZ(i, d.x * f, d.y * f, d.z * f); else p.setXYZ(i, f.x, f.y, f.z); }
  if (paints) g.setAttribute('color', new T.BufferAttribute(paints, 3)); g.computeVertexNormals();
  // Joins the seam and the poles, where the ball's edges meet.
  const n = g.attributes.normal, row = wide + 1, v = V(), sum = V(), join = (list) => { sum.set(0, 0, 0); for (const i of list) sum.add(v.fromBufferAttribute(n, i)); sum.normalize(); for (const i of list) n.setXYZ(i, sum.x, sum.y, sum.z); };
  for (let y = 1; y < high; y++) join([y * row, y * row + wide]); join([...Array(row).keys()]); join([...Array(row).keys()].map((i) => high * row + i)); return g;
}
/** A box with very round corners. The higher the power, the squarer. */
const blob = (a, b, c, power = 2.5) => (d) => (abs(d.x / a) ** power + abs(d.y / b) ** power + abs(d.z / c) ** power) ** (-1 / power);
const near = (d, to, width) => exp(-(1 - d.dot(to)) / width);
const way = (x, y, z) => V(x, y, z).normalize();
/** A lock of hair, an ear or a tail: a tube along a curve, with its own thickness all the way. */
function lock(points, thick, flat = 1, profile = (t) => sqrt(max(0, 1 - t)) * (0.75 + 0.6 * sin(t * PI)), parts = 20) {
  const line = new T.CatmullRomCurve3(points.map((p) => V(...p))), g = new T.TubeGeometry(line, parts, 1, 14), p = g.attributes.position, n = g.attributes.normal, frames = line.computeFrenetFrames(parts), at = V(), out = V();
  for (let i = 0; i <= parts; i++) { line.getPointAt(i / parts, at); const r = max(0.001, profile(i / parts)) * thick; for (let j = 0; j <= 14; j++) { const k = i * 15 + j; out.fromBufferAttribute(n, k); const b = out.dot(frames.binormals[i]); out.addScaledVector(frames.binormals[i], b * (flat - 1)); p.setXYZ(k, at.x + out.x * r, at.y + out.y * r, at.z + out.z * r); } }
  g.computeVertexNormals(); return g;
}
const even = (t) => min(1, t * 8 + 0.3) * sqrt(max(0, 1 - max(0, (t - 0.86) / 0.14) ** 2));
const star = (r, deep = 0.03) => { const s = new T.Shape(); for (let i = 0; i < 10; i++) { const a = i * PI / 5, k = i % 2 ? r * 0.5 : r; s[i ? 'lineTo' : 'moveTo'](sin(a) * k, cos(a) * k); } s.closePath(); return new T.ExtrudeGeometry(s, { depth: deep, bevelSize: r * 0.12, bevelThickness: r * 0.12, bevelSegments: 3 }); };

/** How each kind's head is shaped, and where the face sits on it. Faces are measured in the same units as the head. */
const HEADS = {
  PERSON: { a: 0.51, b: 0.47, c: 0.475, power: 2.35, ex: 0.185, ey: -0.035, ew: 0.078, eh: 0.112, my: -0.235, brow: 0.165 },
  CAT: { a: 0.55, b: 0.445, c: 0.46, power: 2.3, ex: 0.215, ey: 0.01, ew: 0.075, eh: 0.1, my: -0.165, brow: 0.155, muzzle: [0.075, 0.075] },
  BEAR: { a: 0.54, b: 0.47, c: 0.47, power: 2.4, ex: 0.195, ey: 0.03, ew: 0.055, eh: 0.076, my: -0.185, brow: 0.135, muzzle: [0.125, 0.085] },
  BUNNY: { a: 0.5, b: 0.47, c: 0.47, power: 2.3, ex: 0.2, ey: 0.0, ew: 0.07, eh: 0.1, my: -0.18, brow: 0.155, muzzle: [0.07, 0.07] },
  FROG: { a: 0.57, b: 0.4, c: 0.47, power: 2.3, ex: 0.27, ey: 0.335, ew: 0.075, eh: 0.09, my: -0.06, brow: 0.12 },
  DINO: { a: 0.5, b: 0.45, c: 0.46, power: 2.3, ex: 0.225, ey: 0.115, ew: 0.07, eh: 0.095, my: -0.2, brow: 0.145, muzzle: [0.2, 0.17] },
  ROBOT: { a: 0.56, b: 0.44, c: 0.42, power: 4.2, ex: 0.165, ey: 0.015, ew: 0.068, eh: 0.1, my: -0.155, brow: 0.14 },
};
const IRIS = { PERSON: '#7a4a2c', CAT: '#58c46a', BEAR: '#6b3f22', BUNNY: '#d2557c', FROG: '#f0a020', DINO: '#ff9d2e' };

/** Where the curls of a puff sit. */
const puff = Array.from({ length: 90 }, (_, i) => { const y = 1 - 2 * (i + 0.5) / 90, r = sqrt(1 - y * y), a = i * 2.39996; return V(cos(a) * r, y, sin(a) * r); });
/** These cover the hair. */
const WRAPPED = ['HIJAB', 'TURBAN'];

/** The robe is a soft, light take on the outfit's color. */
const plush = (look) => mix(look.outfit, '#ffffff', luma(look.outfit) > 0.6 ? 0.1 : 0.42);

export class Character {
  constructor(look) {
    this.root = new T.Group(); this.mood = 'idle'; this.since = 0; this.time = 0; this.blink = 2; this.talk = 0;
    this.gaze = V(0, 1.4, 6); this.hands = [null, null]; this.turn = [0, 0]; this.fidget = 5; this.doing = null; this.sway = [0, 0, 0, 0];
    /** For the pictures used over other apps: how far along a running step it is, and how fast. still jumps straight to a pose. */
    this.stride = 0; this.speed = 0; this.still = false; this.stillFire = 0;
    /** A pose set by hand, for things like sitting or climbing: drop, lean, roll, twist, legs [[forward, out, up]] and arms [[x, y, z]] for its right and left as you see them. */
    this.act = null;
    this.wear(look);
  }

  set(mood) { if (mood !== this.mood) { this.mood = mood; this.since = 0; this.doing = null; } }
  /** Gives back the memory of everything it's made of. */
  free() { this.root.traverse((o) => { if (o.isMesh) o.geometry.dispose(); }); this.film?.dispose(); this.film2?.dispose(); this.decal?.dispose(); }

  wear(look) {
    this.free(); this.root.clear(); this.look = look; this.key = ''; this.robot = look.kind === 'ROBOT';
    const animal = look.kind !== 'PERSON'; this.skin = animal ? look.hair : mix(look.skin, '#e2854f', 0.2 * step(luma(look.skin), 0.1, 0.6)); this.h = HEADS[look.kind]; this.glow = neon(look.extra); this.flames = []; this.spin = []; this.bulb = null; this.antenna = null; this.cape = null; this.core = null; this.skirt = null;
    this.body = new T.Group(); this.head = new T.Group(); this.legs = []; this.root.add(this.body); this.body.add(this.head); this.head.position.set(0, 1.3, 0.01);
    const round = blob(this.h.a, this.h.b, this.h.c, this.h.power), nose = way(0, look.kind === 'DINO' ? -0.24 : -0.27, 1);
    const eyes = [way(-0.5, 0.72, 0.42), way(0.5, 0.72, 0.42)], tip = way(0, -0.16, 1), cheeks = [way(-0.72, -0.42, 0.62), way(0.72, -0.42, 0.62)];
    this.skull = (d) => { let r = round(d); const m = this.h.muzzle; if (m) r += m[0] * near(d, nose, m[1]);
      if (look.kind === 'FROG') r += 0.17 * max(near(d, eyes[0], 0.05), near(d, eyes[1], 0.05)); if (look.kind === 'PERSON') r += 0.03 * near(d, tip, 0.006); if (!this.robot) r += 0.018 * (near(d, cheeks[0], 0.09) + near(d, cheeks[1], 0.09)); return r; };
    this.robot ? this.#machine(look) : this.#clothes(look, animal);
    this.#skull(look); this.robot ? this.#helmet(look) : this.#features(look); if (look.kind === 'PERSON') { this.#hair(look); this.#beard(look); }
    if (look.wear === 'DRESS' && !look.robe) this.#dress(look); if (look.robe) this.#robe(look); this.#hat(look); this.#gear(look); this.#arms(look); this.#face(look);
    this.root.traverse((o) => { if (o.isMesh && !o.userData.plain) { o.castShadow = true; o.receiveShadow = true; } });
  }

  #put(to, shape, material, x = 0, y = 0, z = 0) { const m = new T.Mesh(shape, typeof material === 'string' ? paint(material) : material); m.position.set(x, y, z); to.add(m); return m; }
  #clay(to, material, form, x, y, z, tint, wide, high) { return this.#put(to, clay(form, tint, wide, high), material, x, y, z); }

  // ---- Bodies

  #clothes(look, animal) {
    const b = this.body, c = look.outfit, dark = mix(c, '#1a1430', 0.24), light = mix(c, '#ffffff', 0.2), wool = paint(c, 0.85, { soft: 0.7, rim: 0.35 }), rib = paint(dark, 0.9, { soft: 0.7 }), pale = luma(c) > 0.65;
    // A hoodie: rounder at the bottom, gathered at the hem, with a pocket pressed out of the front.
    const base = blob(0.315, 0.31, 0.265, 2.5), pocket = way(0, -0.3, 1);
    this.#clay(b, wool, (d) => { const r = base(d) * (1 - 0.1 * d.y), side = d.z > 0 ? step(0.52 - abs(d.x) - max(0, d.y + 0.12) * 0.9, 0, 0.05) * step(d.y, -0.72, -0.62) * (1 - step(d.y, -0.06, -0.01)) : 0; return r + side * 0.022 + 0.004 * sin(d.x * 21 + d.y * 9) * step(-d.y, -0.2, 0.7); }, 0, 0.6, 0, undefined, 110, 72);
    const ribbed = (r, tube, squash, y, z, many) => { const g = new T.TorusGeometry(r, tube, 14, 90), p = g.attributes.position; for (let i = 0; i < p.count; i++) { const a = atan2(p.getY(i), p.getX(i)), k = 1 + 0.018 * sin(a * many); p.setXYZ(i, p.getX(i) * k, p.getY(i) * k * squash, p.getZ(i) * 1.25); } g.computeVertexNormals(); const m = this.#put(b, g, rib, 0, y, z); m.rotation.x = PI / 2; return m; };
    ribbed(0.262, 0.05, 0.85, 0.36, 0, 40);
    // The hood lies on the shoulders, thick behind and open in front.
    const hood = new T.TorusGeometry(0.21, 0.085, 18, 60), hp = hood.attributes.position; for (let i = 0; i < hp.count; i++) { const x = hp.getX(i), y = hp.getY(i), back = step(-y, -0.15, 0.25); hp.setXYZ(i, x * 1.08, y * (1 + back * 0.3), hp.getZ(i) * (0.85 + back * 0.55) + back * -0.02 + step(y, 0.05, 0.25) * 0.05); } hood.computeVertexNormals();
    this.#put(b, hood, paint(light, 0.85, { soft: 0.7, rim: 0.35 }), 0, 0.865, 0.0).rotation.x = PI / 2;
    const cord = paint(pale ? '#5a5470' : '#fff7ea', 0.7); for (const s of [-1, 1]) { this.#put(b, lock([[0.075 * s, 0.83, 0.262], [0.085 * s, 0.76, 0.292], [0.08 * s, 0.66, 0.293]], 0.0135, 1, even), cord); this.#put(b, new T.CapsuleGeometry(0.018, 0.025, 6, 12), paint(look.extra, 0.4), 0.08 * s, 0.65, 0.295); }
    this.#put(b, star(0.036, 0.012), paint(look.extra, 0.5), -0.175, 0.71, 0.212).rotation.set(-0.12, -0.62, 0.15);
    // Legs swing from the hip.
    const fur = this.skin, jeans = mix(mix(c, '#27304f', 0.72), '#000000', 0.05);
    for (const s of [-1, 1]) {
      const leg = new T.Group(); leg.position.set(0.135 * s, 0.36, 0); b.add(leg); this.legs.push(leg);
      if (animal) {
        this.#clay(leg, paint(fur, 0.85, { soft: 0.8, rim: 0.4 }), blob(0.115, 0.2, 0.12, 2.4), 0, -0.13, 0); const paw = paint(mix(fur, '#ffffff', luma(fur) > 0.7 ? 0 : 0.35), 0.85, { soft: 0.8, rim: 0.4 });
        this.#clay(leg, paw, (d) => blob(0.13, 0.085, 0.185, 2.5)(d) + 0.022 * max(...[-1, 0, 1].map((i) => near(d, way(i * 0.42, 0, 1), 0.02))), 0.01 * s, -0.275, 0.055);
      } else {
        this.#clay(leg, paint(jeans, 0.85, { soft: 0.6 }), blob(0.118, 0.2, 0.125, 2.8), 0, -0.1, 0); const cuff = this.#put(leg, new T.TorusGeometry(0.095, 0.03, 12, 32), paint(mix(jeans, '#ffffff', 0.25), 0.85, { soft: 0.6 }), 0, -0.19, 0); cuff.rotation.x = PI / 2; cuff.scale.z = 1.3;
        this.#shoe(leg, look.extra, s);
      }
    }
    if (animal) this.#tail(look, fur);
  }

  #shoe(leg, color, s) {
    const sole = paint('#fffaf0', 0.55), up = paint(color, 0.5, { rim: 0.4 });
    this.#clay(leg, sole, blob(0.135, 0.042, 0.205, 3.2), 0.01 * s, -0.318, 0.06);
    this.#clay(leg, up, (d) => blob(0.122, 0.12, 0.185, 2.5)(d) * (d.y > 0 ? 1 - 0.32 * step(d.z, 0.0, 0.9) : 1), 0.01 * s, -0.262, 0.05); this.#clay(leg, sole, blob(0.106, 0.075, 0.08, 2.4), 0.01 * s, -0.285, 0.18);
    for (let i = 0; i < 3; i++) { const lace = this.#put(leg, new T.CapsuleGeometry(0.011, 0.075, 5, 10), '#ffffff', 0.01 * s, -0.168 - i * 0.021, 0.09 + i * 0.037); lace.rotation.z = PI / 2; }
  }

  #tail(look, fur) {
    const b = this.body, soft = paint(fur, 0.85, { soft: 0.8, rim: 0.45 }), tail = this.tail = new T.Group(); tail.position.set(0, 0.42, -0.22); b.add(tail);
    if (look.kind === 'CAT') { const dark = mix(fur, '#2a1626', luma(fur) < 0.08 ? 0 : 0.3), g = lock([[0, 0, 0], [0.06, -0.08, -0.2], [0.24, 0.04, -0.34], [0.33, 0.32, -0.32], [0.26, 0.56, -0.26], [0.32, 0.66, -0.2]], 0.075, 1, (t) => 0.8 + 0.3 * t - 1.1 * max(0, t - 0.9) * 8 * 0.9, 40), n = g.attributes.position.count, tints = new Float32Array(n * 3), k = new T.Color(); for (let i = 0; i < n; i++) { const t = Math.floor(i / 15) / 40; k.set(t > 0.84 ? mix(fur, '#ffffff', 0.7) : sin(t * 34) > 0.45 ? dark : fur).toArray(tints, i * 3); } g.setAttribute('color', new T.BufferAttribute(tints, 3)); this.#put(tail, g, paint('#ffffff', 0.85, { soft: 0.8, rim: 0.35, vertexColors: true })); }
    if (look.kind === 'DINO') { this.#put(tail, lock([[0, -0.02, 0.08], [0, -0.08, -0.14], [0.03, -0.16, -0.36], [0.12, -0.14, -0.58], [0.2, -0.04, -0.7]], 0.2, 0.9, (t) => 1 - t * 0.93, 26), paint(fur, 0.55, { rim: 0.4 })); for (let i = 0; i < 4; i++) this.#spike(tail, look.extra, V(i * i * 0.012, 0.13 - i * 0.06, -0.09 - i * 0.14), 0.075 - i * 0.011, -0.5 - i * 0.05); }
    if (look.kind === 'BUNNY' || look.kind === 'BEAR') { const big = look.kind === 'BUNNY' ? 0.13 : 0.085; this.#clay(tail, paint(look.kind === 'BUNNY' ? mix(fur, '#ffffff', 0.6) : fur, 0.95, { soft: 1, rim: 0.5 }), (d) => big * (1 + 0.07 * sin(d.x * 13) * sin(d.y * 12) * sin(d.z * 11)), 0, 0, -0.06); }
  }
  #spike(to, color, at, size, lean) { const m = this.#clay(to, paint(color, 0.5, { rim: 0.4 }), (d) => V(d.x * size * 0.5, d.y > 0 ? size * 1.5 * (1 - (1 - d.y) ** 0.62) : d.y * size * 0.5, d.z * size), at.x, at.y, at.z, undefined, 24, 18); m.rotation.x = lean; return m; }

  /** Hangs from the waist and flares out. Gives back the group, so a hem can be added. */
  #skirt(y, long, wide, deep, flare, folds, material) {
    const skirt = this.skirt = new T.Group(); skirt.position.y = y; this.body.add(skirt); const cone = new T.CylinderGeometry(1, 1, 1, 96, 12, true), p = cone.attributes.position; for (let i = 0; i < p.count; i++) { const t = 0.5 - p.getY(i), a = atan2(p.getX(i), p.getZ(i)), w = (1 + flare * t) * (1 + 0.045 * t * sin(a * folds)); p.setXYZ(i, sin(a) * wide * w, -t * long, cos(a) * deep * w); } cone.computeVertexNormals(); const cloth = material.clone(); cloth.onBeforeCompile = material.onBeforeCompile; cloth.customProgramCacheKey = material.customProgramCacheKey; cloth.side = T.DoubleSide; this.#put(skirt, cone, cloth); return skirt;
  }
  #dress(look) {
    const c = look.outfit, wide = this.robot ? 0.33 : 0.3, deep = this.robot ? 0.27 : 0.255, wool = paint(c, 0.8, { soft: 0.5, rim: 0.4 }), skirt = this.#skirt(0.52, 0.31, wide, deep, 0.42, 12, wool), hem = this.#put(skirt, new T.TorusGeometry(1, 0.055, 10, 90), paint(mix(c, '#ffffff', 0.55), 0.8, { soft: 0.5 }), 0, -0.305, 0); hem.rotation.x = PI / 2; hem.scale.set(wide * 1.42, deep * 1.42, 0.3);
    const sash = this.#put(this.body, new T.TorusGeometry(1, 0.1, 12, 80), paint(look.extra, 0.6, { soft: 0.4, rim: 0.4 }), 0, 0.525, 0); sash.rotation.x = PI / 2; sash.scale.set(wide, deep, 0.4);
  }

  /** For late at night: a plush bathrobe, tied with a sash, and slippers with bunny ears. */
  #robe(look) {
    const b = this.body, robot = this.robot, color = plush(look), wool = paint(color, 0.95, { soft: 1.1, rim: 0.5 }), trim = paint('#fff6e8', 0.95, { soft: 1.1, rim: 0.5 }), sash = paint(mix(look.outfit, '#ffffff', 0.12), 0.8, { soft: 0.7 }), wide = robot ? 0.365 : 0.345, deep = robot ? 0.305 : 0.3;
    this.#clay(b, wool, (d) => blob(wide, 0.31, deep, 2.9)(d) * (1 + 0.012 * sin(d.x * 9 + d.y * 7)), 0, 0.62, 0, undefined, 110, 72);
    const skirt = this.#skirt(0.55, 0.25, wide, deep, 0.2, 9, wool);
    const hem = this.#put(skirt, new T.TorusGeometry(1, 0.1, 12, 90), trim, 0, -0.245, 0); hem.rotation.x = PI / 2; hem.scale.set(wide * 1.2, deep * 1.2, 0.36);
    // The two sides cross in front.
    for (const s of [1, -1]) this.#put(b, lock([[0.2 * s, 0.93, 0.13], [0.17 * s, 0.84, deep * 0.92], [0.02 * s, 0.66, deep + 0.035], [-0.07 * s, 0.55, deep + 0.03]], 0.052, 0.7, even, 30), trim);
    const collar = this.#put(b, new T.TorusGeometry(0.215, 0.062, 14, 60), trim, 0, 0.92, -0.02); collar.rotation.x = PI / 2; collar.scale.y = 0.95;
    const belt = this.#put(b, new T.TorusGeometry(1, 0.13, 14, 90), sash, 0, 0.545, 0); belt.rotation.x = PI / 2; belt.scale.set(wide * 1.0, deep * 1.02, 0.36); const z = deep + 0.05; this.#clay(b, sash, blob(0.05, 0.042, 0.035, 2.5), -0.05, 0.545, z); for (const s of [-1, 1]) { this.#clay(b, sash, blob(0.078, 0.042, 0.026, 2.2), -0.05 + s * 0.095, 0.565, z - 0.008).rotation.z = s * 0.3; this.#put(b, lock([[-0.05, 0.54, z], [-0.05 + s * 0.05, 0.46, z + 0.02], [-0.05 + s * 0.07, 0.36, z + 0.035]], 0.022, 0.8, even), sash); }
    // Slippers.
    const fluff = paint('#ffc4dc', 0.95, { soft: 1.2, rim: 0.55 }), inner = paint('#fff2f7', 0.9), dot = paint('#4a3350', 0.3); this.legs.forEach((leg, i) => { const s = i ? 1 : -1, y = robot ? -0.262 : -0.265; for (const m of leg.children) if (m.position.y < -0.2) m.visible = false; this.#clay(leg, fluff, (d) => blob(0.165, 0.105, 0.235, 2.4)(d) * (1 + 0.02 * sin(d.x * 15) * sin(d.y * 13) * sin(d.z * 14)), 0.01 * s, y, 0.05); for (const e of [-1, 1]) { const ear = this.#clay(leg, fluff, blob(0.036, 0.105, 0.024, 2.2), 0.01 * s + e * 0.062, y + 0.17, 0.13); ear.rotation.set(-0.35, 0, -e * 0.22); const soft = this.#clay(leg, inner, blob(0.019, 0.07, 0.012, 2.2), 0.01 * s + e * 0.062, y + 0.172, 0.15); soft.rotation.set(-0.35, 0, -e * 0.22); this.#clay(leg, dot, blob(0.014, 0.017, 0.012, 2), 0.01 * s + e * 0.05, y + 0.045, 0.262); } this.#clay(leg, paint('#ff7eb6', 0.4), blob(0.016, 0.012, 0.012, 2), 0.01 * s, y + 0.012, 0.283); });
  }

  /** A friendly machine: painted shell, glowing heart, hose arms and big rocket boots. */
  #machine(look) {
    const dressed = look.wear === 'HOODIE' && !look.robe, b = this.body, shell = paint(this.skin, 0.3, { rim: 0.35, metalness: 0.05 }), panel = paint(look.outfit, 0.32, { rim: 0.35, metalness: 0.05 }), trim = paint(mix(this.skin, '#ffffff', 0.72), 0.35), metal = paint('#3b4258', 0.35, { metalness: 0.55 }), rubber = paint('#262b3d', 0.65), light = this.lamp = new T.MeshStandardMaterial({ color: mix(look.extra, '#000000', 0.35), emissive: mix(look.extra, this.glow, 0.25), emissiveIntensity: 1, roughness: 0.25 });
    const base = blob(0.315, 0.27, 0.25, 3.4); this.#clay(b, shell, (d) => base(d) * (1 + 0.07 * d.y), 0, 0.62, 0, undefined, 96, 64);
    // A second color runs round the waist like a belt, with a buckle.
    this.#clay(b, dressed ? shell : panel, (d) => { const r = blob(0.322, 0.2, 0.257, 3.2)(d); return d.y > 0.35 ? r * (1 - (d.y - 0.35) * 0.4) : r; }, 0, 0.485, 0, undefined, 96, 48); const band = this.#put(b, new T.TorusGeometry(0.305, 0.017, 10, 70), trim, 0, 0.585, 0); band.rotation.x = PI / 2; band.scale.y = 0.83;
    this.#put(b, new T.CylinderGeometry(0.15, 0.17, 0.12, 36), rubber, 0, 0.88, 0); for (let i = 0; i < 2; i++) this.#put(b, new T.TorusGeometry(0.162, 0.016, 8, 40), metal, 0, 0.865 + i * 0.04, 0).rotation.x = PI / 2;
    // The heart in its chest beats, faster when it's excited.
    this.#clay(b, trim, blob(0.125, 0.115, 0.03, 2.6), 0, 0.71, 0.245); this.#clay(b, paint('#141a2c', 0.15), blob(0.1, 0.091, 0.03, 2.6), 0, 0.71, 0.256);
    const h = new T.Shape(); h.moveTo(0, -0.055); h.bezierCurveTo(-0.09, 0.0, -0.06, 0.062, -0.022, 0.056); h.quadraticCurveTo(-0.006, 0.052, 0, 0.032); h.quadraticCurveTo(0.006, 0.052, 0.022, 0.056); h.bezierCurveTo(0.06, 0.062, 0.09, 0.0, 0, -0.055); this.core = this.#put(b, new T.ExtrudeGeometry(h, { depth: 0.008, bevelSize: 0.006, bevelThickness: 0.006, bevelSegments: 3, curveSegments: 18 }), light, 0, 0.71, 0.283);
    for (const s of [-1, 1]) for (const y of [0.42, 0.52]) this.#clay(b, metal, blob(0.018, 0.018, 0.01, 2), 0.2 * s, y, 0.222, undefined, 16, 12); for (let i = 0; i < 3; i++) this.#clay(b, i === 1 ? light : trim, blob(0.026, 0.02, 0.014, 2.6), (i - 1) * 0.075, 0.47, 0.254, undefined, 20, 14);
    for (const s of [-1, 1]) {
      const leg = new T.Group(); leg.position.set(0.15 * s, 0.38, 0); b.add(leg); this.legs.push(leg);
      this.#put(leg, new T.CylinderGeometry(0.062, 0.062, 0.2, 24), rubber, 0, -0.05, 0); for (let i = 0; i < 3; i++) this.#put(leg, new T.TorusGeometry(0.066, 0.015, 8, 28), metal, 0, -0.02 - i * 0.045, 0).rotation.x = PI / 2;
      // Chunky boots: a wide sole, a toe cap and a glowing stripe. The jets underneath light up when it jumps.
      this.#clay(leg, panel, (d) => { const r = blob(0.155, 0.135, 0.2, 3)(d); return d.y > 0 ? r * (1 - 0.3 * step(d.z, 0.1, 0.9)) : r; }, 0.012 * s, -0.235, 0.04, undefined, 64, 44); this.#clay(leg, rubber, blob(0.17, 0.042, 0.222, 4), 0.012 * s, -0.335, 0.045); this.#clay(leg, shell, blob(0.13, 0.088, 0.09, 2.6), 0.012 * s, -0.27, 0.172);
      const ring = this.#put(leg, new T.TorusGeometry(0.105, 0.028, 12, 36), trim, 0, -0.125, 0.0); ring.rotation.x = PI / 2; this.#clay(leg, light, blob(0.012, 0.022, 0.07, 3), 0.164 * s, -0.235, 0.0, undefined, 16, 12);
      const fire = this.#put(leg, clay((d) => V(d.x * 0.1 * (1 - 0.4 * max(0, -d.y)), d.y < 0 ? -0.42 * (1 - (1 + d.y) ** 0.7) : d.y * 0.03, d.z * 0.1), (d) => (d.y > -0.3 ? '#fff6c8' : d.y > -0.6 ? '#ffc23a' : '#ff6a2a'), 24, 24), new T.MeshBasicMaterial({ vertexColors: true, transparent: true, opacity: 0.85, depthWrite: false }), 0.012 * s, -0.37, 0.02); fire.visible = false; fire.userData.plain = true; this.flames.push(fire);
    }
    // A stubby little jet pack, unless it already carries something.
    if (dressed) this.#hoodie(look, light);
    if (look.gear === 'NONE' && !dressed) { this.#clay(b, trim, blob(0.13, 0.15, 0.07, 3), 0, 0.68, -0.26); for (const s of [-1, 1]) { this.#clay(b, panel, blob(0.075, 0.165, 0.075, 3), 0.1 * s, 0.66, -0.315); this.#put(b, new T.CylinderGeometry(0.045, 0.062, 0.06, 24), metal, 0.1 * s, 0.485, -0.315); } }
    this.tail = new T.Group(); b.add(this.tail);
  }

  // ---- Heads

  #skull(look) {
    const base = this.skin, h = this.h, pale = mix(base, '#fff6e8', luma(base) > 0.8 ? 0.35 : 0.72), kind = look.kind, dark = mix(base, '#2a1626', luma(base) < 0.08 ? 0 : 0.34); let tint = null;
    const blend = (a, b, k) => mix(a, b, clamp(k, 0, 1));
    if (h.muzzle && kind !== 'DINO') tint = (d) => { let c = base; if (d.z > 0) { const k = sqrt((d.x / 0.5) ** 2 + ((d.y + 0.33) / 0.27) ** 2); c = blend(base, pale, 1 - step(k, 0.82, 1.02)); }
      if (kind === 'CAT') { // Tabby stripes on its forehead and cheeks.
        const top = step(d.y, 0.42, 0.56) * step(d.z, -0.35, 0.1) * step(0.15 - abs(abs(d.x) - 0.2) * 1.6, 0.03, 0.08), mid = step(d.y, 0.36, 0.5) * step(d.z, -0.6, -0.1) * (1 - step(abs(d.x), 0.035, 0.07)), side = step(abs(d.x), 0.8, 0.88) * step(sin(d.y * 19 + 1.1), 0.35, 0.65) * step(0.5 - abs(d.y), 0, 0.15); c = blend(c, dark, max(top, mid, side)); } return c; };
    if (kind === 'BEAR' && look.hairIndex === 0) { const old = tint, patch = look.extra; tint = (d) => { const k = min(...[-1, 1].map((s) => { const x = d.x - 0.42 * s, y = d.y - 0.03; return sqrt(((x * 0.9 + y * 0.45 * s) / 0.2) ** 2 + ((y * 0.9 - x * 0.45 * s) / 0.26) ** 2); })); return d.z > 0 && k < 1.05 ? blend(patch, old(d), step(k, 0.85, 1.03)) : old(d); }; }
    if (kind === 'FROG') tint = (d) => blend(base, pale, step(-d.y - 0.12 * d.z, 0.05, 0.22) * step(d.z, -0.3, 0.2)); if (kind === 'DINO') tint = (d) => { let c = blend(base, pale, step(-d.y, 0.36, 0.52)); for (const [x, y, z, r] of [[-0.5, 0.68, 0.5, 0.013], [-0.68, 0.5, 0.45, 0.007], [0.52, 0.66, 0.5, 0.011], [0.68, 0.46, 0.5, 0.005], [0.6, 0.72, 0.05, 0.007], [-0.45, 0.8, 0.1, 0.009], [0.88, 0.22, 0.2, 0.006]]) c = blend(c, dark, 0.65 * (1 - step(1 - d.dot(way(x, y, z)), r, r * 1.7))); return c; };
    // A racing stripe over the robot's head.
    if (this.robot) { const stripe = this.look.outfit, edge = mix(base, '#ffffff', 0.72); const c = document.createElement('canvas'); c.width = 1024; c.height = 4; const g = c.getContext('2d'); for (const [color, w] of [[base, 1024], [edge, 226], [stripe, 176]]) { g.fillStyle = color; g.fillRect(512 - w / 2, 0, w, 4); } const map = new T.CanvasTexture(c); map.colorSpace = T.SRGBColorSpace; map.anisotropy = 8; const shape = clay(this.skull, null, 150, 104), p = shape.attributes.position, uv = shape.attributes.uv; for (let i = 0; i < p.count; i++) uv.setXY(i, p.getX(i) / 1.2 + 0.5, 0.5); const m = new T.MeshStandardMaterial({ map, roughness: 0.3, metalness: 0.05 }); m.onBeforeCompile = paint(base, 0.3).onBeforeCompile; m.customProgramCacheKey = () => 'rim'; this.film2 = map; this.#put(this.head, shape, m); return; }
    const more = this.robot ? { rim: 0.35, metalness: 0.05 } : kind === 'PERSON' ? { rim: 0.32, emissive: mix(base, '#ff4a20', 0.45), emissiveIntensity: 0.1 } : kind === 'FROG' || kind === 'DINO' ? { rim: 0.35 } : { soft: 0.8, rim: 0.42 }, rough = this.robot ? 0.3 : kind === 'PERSON' ? 0.62 : kind === 'FROG' ? 0.42 : kind === 'DINO' ? 0.55 : 0.88;
    this.#clay(this.head, paint(tint ? '#ffffff' : base, rough, { ...more, ...(tint ? { vertexColors: true } : {}) }), this.skull, 0, 0, 0, tint, 150, 104);
  }

  #features(look) {
    const h = this.head, base = this.skin, fur = paint(base, 0.88, { soft: 0.8, rim: 0.42 }), pink = paint('#ff9fb6', 0.75), kind = look.kind;
    for (const s of [-1, 1]) {
      if (kind === 'PERSON' && look.hat !== 'HIJAB') { const ear = this.#clay(h, paint(base, 0.62, { rim: 0.32 }), (d) => blob(0.05, 0.1, 0.08, 2.3)(d) * (1 - 0.35 * near(d, way(s, 0.05, 0.75), 0.12)), 0.505 * s, -0.045, -0.01, undefined, 36, 26); ear.rotation.y = -0.25 * s; }
      if (kind === 'CAT') { const ear = new T.Group(); ear.position.set(0.31 * s, 0.35, 0.02); ear.rotation.set(-0.08, 0.22 * s, -0.36 * s); h.add(ear); const cone = (w, t, deep) => (d) => V(d.x * w * (d.y > 0 ? (1 - d.y * 0.55) : 1), d.y > 0 ? t * (1 - (1 - d.y) ** 0.75) : d.y * 0.1, d.z * deep); this.#clay(ear, paint(base, 0.88, { soft: 0.8, rim: 0.42 }), cone(0.18, 0.31, 0.085), 0, 0, 0); this.#clay(ear, pink, cone(0.115, 0.215, 0.05), 0, 0.02, 0.055); this.#put(ear, lock([[-0.05 * s, -0.01, 0.09], [-0.03 * s, 0.07, 0.12], [0.01 * s, 0.13, 0.11]], 0.032, 0.5), paint(mix(base, '#ffffff', 0.75), 0.9)); }
      if (kind === 'BEAR') { const c = look.hairIndex === 0 ? look.extra : base; this.#clay(h, paint(c, 0.88, { soft: 0.8, rim: 0.42 }), blob(0.155, 0.15, 0.085, 2.2), 0.375 * s, 0.36, -0.02).rotation.z = -0.4 * s; this.#clay(h, paint(mix(c, '#ffd9b8', look.hairIndex === 0 ? 0.25 : 0.55), 0.85), blob(0.095, 0.09, 0.05, 2.2), 0.375 * s, 0.355, 0.045).rotation.z = -0.4 * s; }
      if (kind === 'BUNNY') { const ear = new T.Group(); ear.position.set(0.17 * s, 0.38, -0.02); h.add(ear); const flop = s > 0, shape = flop ? [[0, 0, 0], [0.05, 0.25, -0.02], [0.17, 0.42, 0.02], [0.32, 0.34, 0.1], [0.37, 0.17, 0.13]] : [[0, 0, 0], [-0.04, 0.25, -0.03], [-0.09, 0.48, -0.05], [-0.12, 0.66, -0.04]], fat = (t) => sin(min(1, t * 0.86 + 0.14) * PI) ** 0.62 + 0.02; this.#put(ear, lock(shape, 0.105, 1, fat, 30), fur); this.#put(ear, lock(shape.map(([x, y, z], i) => [x + (flop && i > 2 ? 0.022 : 0), y + (flop && i > 1 && i < 4 ? 0.012 : 0), z + 0.055]), 0.062, 1, fat, 30), pink); this.ears = (this.ears || []).filter((e) => e.parent === h).concat(ear); }
      if (kind === 'FROG') this.#clay(h, paint(mix(base, '#123a22', 0.55), 0.5), blob(0.012, 0.01, 0.008, 2), 0.045 * s, 0.06, 0.478, undefined, 12, 10);
      if (kind === 'DINO') this.#clay(h, paint(mix(base, '#10203a', 0.6), 0.5), blob(0.024, 0.016, 0.012, 2), 0.085 * s, -0.065, 0.6, undefined, 14, 10);
      if (['CAT', 'BUNNY'].includes(kind)) for (const k of [0, 1]) { const w = this.#put(h, lock([[0.2 * s, -0.13 - k * 0.055, 0.45], [0.36 * s, -0.12 - k * 0.075, 0.45], [0.55 * s, -0.09 - k * 0.12, 0.37]], 0.0065, 1, (t) => 1 - t * 0.8), paint(luma(base) > 0.5 ? '#8b7f92' : '#ffffff', 0.5)); w.userData.plain = true; }
    }
    if (kind === 'CAT' || kind === 'BUNNY') this.#clay(h, paint('#ff7f9f', 0.22, { rim: 0.2 }), (d) => V(d.x * (0.042 + 0.012 * d.y), d.y * 0.029, d.z * 0.026), 0, -0.095, kind === 'CAT' ? 0.528 : 0.532, undefined, 28, 20);
    if (kind === 'BEAR') this.#clay(h, paint('#2a1c26', 0.18, { rim: 0.2 }), (d) => V(d.x * (0.066 + 0.014 * d.y), d.y * 0.045, d.z * 0.035), 0, -0.085, 0.578, undefined, 28, 20);
    if (kind === 'BUNNY') { const t = this.#clay(h, paint('#ffffff', 0.3), blob(0.036, 0.036, 0.014, 4), 0, -0.222, 0.52, undefined, 24, 16); this.teeth = t; }
    if (kind === 'DINO') for (let i = 0; i < 6; i++) { const a = -0.42 + i * 0.47, r = this.skull(way(0, cos(a), -sin(a) || 0.0001)) - 0.015; this.#spike(h, look.extra, V(0, cos(a) * r, -sin(a) * r), 0.15 - abs(i - 1.6) * 0.017, -a); }
    if (kind === 'BEAR' || kind === 'CAT') for (let i = -1; i <= 1; i++) if (look.hat === 'NONE') this.#put(h, lock([[i * 0.04, 0.44, 0.08], [i * 0.075, 0.52, 0.12], [i * 0.12 + 0.02, 0.555, 0.19]], 0.042, 0.8), fur);
  }

  /** The robot's head: a dark screen for a face, dials for ears, and an antenna on a spring. */
  #helmet(look) {
    const h = this.head, trim = paint(mix(this.skin, '#ffffff', 0.72), 0.35), panel = paint(look.outfit, 0.32, { rim: 0.35 }), metal = paint('#3b4258', 0.35, { metalness: 0.55 });
    this.#clay(h, trim, blob(0.462, 0.325, 0.08, 4.4), 0, -0.01, 0.375, undefined, 90, 50); this.screen = (d) => blob(0.425, 0.288, 0.095, 4.2)(d); this.#clay(h, paint('#10162a', 0.12, { rim: 0.12 }), this.screen, 0, -0.01, 0.392, undefined, 90, 50);
    for (const s of [-1, 1]) {
      const ear = new T.Group(); ear.position.set(0.56 * s, -0.01, -0.02); h.add(ear); const disc = (r, w, m, x) => { const d = this.#clay(ear, m, (v) => blob(w, r, r, 3)({ x: v.x, y: v.y, z: v.z }), x * s, 0, 0, undefined, 48, 32); return d; }; disc(0.16, 0.055, panel, 0); disc(0.105, 0.03, trim, 0.05); disc(0.062, 0.022, this.lamp, 0.072);
      const fin = this.#clay(ear, panel, blob(0.02, 0.12, 0.045, 2.6), 0.03 * s, 0.17, -0.02, undefined, 24, 20); fin.rotation.x = -0.25; this.spin.push(fin);
      this.#clay(h, metal, blob(0.02, 0.02, 0.012, 2), 0.44 * s, 0.3, 0.375, undefined, 14, 10);
    }
    // A cooling grille behind, rivets, and a lightning bolt on each side, because it's fast.
    for (let i = -1; i <= 1; i++) this.#clay(h, paint('#262b3d', 0.6), blob(0.17 - abs(i) * 0.02, 0.022, 0.02, 4), 0, -0.06 + i * 0.07, -0.425, undefined, 40, 16); const zap = new T.Shape([[0.03, 0.1], [-0.05, -0.012], [-0.008, -0.012], [-0.03, -0.1], [0.05, 0.022], [0.008, 0.022]].map(([x, y]) => new T.Vector2(x, y))), bolt = new T.ExtrudeGeometry(zap, { depth: 0.006, bevelSize: 0.006, bevelThickness: 0.006, bevelSegments: 2 });
    for (const s of [-1, 1]) { const m = this.#put(h, bolt.clone(), trim, 0.549 * s, -0.02, -0.255); m.rotation.y = PI / 2 * s; m.scale.setScalar(1.05); }
    const mast = this.antenna = new T.Group(); mast.position.set(look.hat === 'NONE' ? 0 : 0.3, 0.42, -0.04); if (look.hat !== 'NONE') mast.rotation.z = -0.4; h.add(mast); this.lean = mast.rotation.z; this.#clay(mast, metal, blob(0.07, 0.035, 0.07, 2.4), 0, 0.02, 0, undefined, 28, 16);
    const coil = new T.CatmullRomCurve3(Array.from({ length: 49 }, (_, i) => V(sin(i * PI / 4) * 0.032, 0.04 + i * 0.0029, cos(i * PI / 4) * 0.032))); this.#put(mast, new T.TubeGeometry(coil, 130, 0.0095, 7), paint('#c9d2e6', 0.25, { metalness: 0.7 })); this.bulb = this.#clay(mast, this.lamp, (d) => 0.07, 0, 0.245, 0, undefined, 32, 24);
  }

  // ---- Hair

  #hair(look) {
    const named = look.style; if (named === 'BALD' || WRAPPED.includes(look.hat)) return;
    // Most of the newer styles start from the shape of an older one.
    const style = { STRAIGHT: 'LONG', PONYTAIL: 'BUN', BRAIDS: 'BUN', LOCS: 'BUN', PUFFS: 'BUN', AFRO: 'CURLY', COILS: 'CURLY', FADE: 'CURLY' }[named] || named, h = this.head, c = look.hair, under = ['CAP', 'BEANIE', 'WIZARD'].includes(look.hat), gloss = paint(c, 0.52, { rim: 0.5 });
    const thick = under ? 0.035 : { AFRO: 0.27, COILS: 0.05, FADE: 0.075, STRAIGHT: 0.06, PONYTAIL: 0.045, PUFFS: 0.04, BRAIDS: 0.045, LOCS: 0.05 }[named] ?? { SHORT: 0.06, MESSY: 0.085, LONG: 0.075, BUN: 0.055, CURLY: 0.12, SPIKY: 0.065 }[style], strands = { SHORT: 9, MESSY: 7, LONG: 11, BUN: 13, CURLY: 0, SPIKY: 8 }[style];
    // Where the hair starts, all the way round the head: high over the face, low behind, with points like a cut fringe.
    const saw = (x) => { const t = x - Math.floor(x); return t < 0.62 ? t / 0.62 : (1 - t) / 0.38; }, fringe = { STRAIGHT: 0.24, AFRO: 0.5, COILS: 0.54, FADE: 0.56 }[named] ?? { SHORT: 0.46, MESSY: 0.4, LONG: 0.4, BUN: 0.56, CURLY: 0.42, SPIKY: 0.52 }[style], teeth = { STRAIGHT: 0.035 }[named] ?? { SHORT: 0.1, MESSY: 0.2, LONG: 0.13, BUN: 0.03, CURLY: 0, SPIKY: 0.1 }[style], many = { SHORT: 1.1, MESSY: 1.55, LONG: 1.7, BUN: 0.9, CURLY: 1, SPIKY: 1.7 }[style];
    const line = (a) => { const x = abs(a), side = step(x, 0.75, 1.12), back = step(x, 1.45, 1.95), low = style === 'BUN' ? 0.05 : -0.18; return T.MathUtils.lerp(T.MathUtils.lerp(fringe - teeth * saw(a * many + (style === 'SHORT' ? 0.62 : 0.34)), low, side), style === 'CURLY' ? -0.62 : -0.66, back); };
    const count = { AFRO: 190, COILS: 330, FADE: 330 }[named] || 74, tight = { AFRO: 0.013, COILS: 0.0075, FADE: 0.0075 }[named] || 0.034, plump = { AFRO: 0.05, COILS: 0.032, FADE: 0.03 }[named] || 0.12;
    const curls = style === 'CURLY' ? Array.from({ length: count }, (_, i) => { const y = 1 - 2 * (i + 0.5) / count, r = sqrt(1 - y * y), a = i * 2.39996; return V(cos(a) * r, y, sin(a) * r); }) : null;
    this.#clay(h, gloss, (d) => {
      const a = atan2(d.x, d.z), cover = step(d.y, line(a) - 0.05, line(a) + 0.065), top = step(d.y, -0.1, 0.9); let r = this.skull(d) * (1 - 0.04 * (1 - cover)) + cover * thick * (named === 'FADE' ? 0.12 + 0.95 * step(d.y, 0.3, 0.62) : 0.72 + 0.4 * top);
      if (curls) { let k = 0; for (const p of curls) k = max(k, 1 - (1 - d.dot(p)) / tight); r += cover * (under ? 0.02 : plump * (named === 'FADE' ? step(d.y, 0.3, 0.6) : 1)) * sqrt(max(0, k)); }
      // Soft grooves between the locks, running from the crown.
      else r -= cover * 0.02 * abs(cos(a * (strands / 2) + d.y * 1.8)) ** 9 * step(1 - d.y, 0.04, 0.3); return under && d.y > (look.hat === 'WIZARD' ? 0.5 : 0.36) ? min(r, this.skull(d) * 0.98) : r;
    }, 0, 0, 0, undefined, 200, 140);
    const add = (points, size, flat = 0.62, fat = undefined, parts = 20) => this.#put(h, lock(points, size, flat, fat, parts), gloss);
    if (named === 'STRAIGHT') {
      this.#clay(h, gloss, (d) => { const r = blob(0.5, 0.7, 0.2, 5)(d); return V(d.x * r, d.y * r, d.z * r * (1 - 0.05 * abs(cos(d.x * 16)) ** 8)); }, 0, -0.24, -0.29, undefined, 110, 70);
      for (const s of [-1, 1]) { add([[0.44 * s, 0.2, 0.2], [0.535 * s, -0.08, 0.17], [0.535 * s, -0.42, 0.18], [0.52 * s, -0.74, 0.19]], 0.105, 0.62, even); add([[0.48 * s, 0.1, 0.0], [0.555 * s, -0.16, 0.0], [0.54 * s, -0.5, 0.0], [0.52 * s, -0.82, 0.0]], 0.12, 0.7, even); }
    }
    const bead = paint(look.extra, 0.35, { rim: 0.4 });
    if (named === 'BRAIDS' || named === 'LOCS') {
      const locs = named === 'LOCS', many = locs ? 19 : 25, rope = locs ? (t) => (0.92 + 0.13 * sin(t * 47)) * even(t) : (t) => (0.72 + 0.42 * abs(sin(t * 30))) * even(t);
      for (let row = 0; row < 2; row++) for (let i = 0; i < many; i++) { const a = 1.12 + (2 * PI - 2.24) * (i + row * 0.5) / many, x = sin(a), z = cos(a), y = row ? 0.28 : 0.06, r = this.skull(way(x, y * 2, z)) * (row ? 0.93 : 1.0), far = row ? 0.595 : 0.56, down = (locs ? -0.5 : -0.74) + 0.05 * sin(i * 2.4) + (row ? 0.05 : 0), deep = 0.93; add([[x * r * 0.92, y, z * r * 0.88], [x * far, y - 0.2, z * far * deep], [x * far * 0.99, down * 0.55, z * far * deep], [x * far * 0.95, down, z * far * deep]], locs ? 0.052 : 0.039, 1, rope, 34); if (!locs && i % 3 === 0) this.#clay(h, bead, blob(0.042, 0.032, 0.042, 2.6), x * far * 0.95, down + 0.02, z * far * deep, undefined, 16, 12); }
      if (locs && !under) for (const [x, z, s] of [[-0.2, 0.3, -1], [0.06, 0.34, 1], [0.27, 0.27, 1], [-0.34, 0.16, -1]]) add([[x * 0.5, 0.5, z * 0.4], [x, 0.545, z], [x + 0.14 * s, 0.42, z + 0.13], [x + 0.2 * s, 0.25, z + 0.14]], 0.056, 1, rope, 26);
    }
    if (named === 'PONYTAIL') { add([[0, 0.3, -0.4], [0.02, 0.36, -0.62], [0.1, 0.1, -0.76], [0.16, -0.26, -0.68], [0.24, -0.5, -0.7]], 0.17, 0.85, (t) => sin(min(1, t * 0.9 + 0.13) * PI) ** 0.7 + 0.03); const tie = this.#put(h, new T.TorusGeometry(0.085, 0.04, 12, 36), bead, 0.005, 0.325, -0.5); tie.rotation.x = -0.35; }
    if (style === 'LONG' && named !== 'STRAIGHT') {
      // Falls behind the shoulders in thick waves, with two locks in front.
      this.#clay(h, gloss, (d) => { const r = blob(0.5, 0.66, 0.21, 3.6)(d), a = d.x * 9; return V(d.x * r * (1 - 0.12 * d.y), d.y * r - (d.y < -0.3 ? 0.055 * abs(sin(d.x * 7.5)) : 0), d.z * r * (1 - 0.13 * abs(cos(a)) ** 6)); }, 0, -0.22, -0.3, undefined, 110, 70);
      for (const s of [-1, 1]) { add([[0.4 * s, 0.2, 0.25], [0.525 * s, -0.05, 0.22], [0.5 * s, -0.33, 0.25], [0.41 * s, -0.56, 0.3]], 0.098, 0.7); add([[0.47 * s, 0.1, 0.04], [0.56 * s, -0.16, 0.05], [0.53 * s, -0.46, 0.05], [0.44 * s, -0.7, 0.06]], 0.115, 0.7); }
    }
    if (under) return;
    if (style === 'MESSY') for (const [p, s] of [[[[0.05, 0.47, 0.14], [0.17, 0.6, 0.24], [0.33, 0.56, 0.36], [0.4, 0.42, 0.4]], 0.12], [[[-0.02, 0.48, 0.12], [-0.12, 0.6, 0.2], [-0.27, 0.56, 0.3], [-0.36, 0.43, 0.31]], 0.11], [[[0.02, 0.5, 0], [0.06, 0.66, 0.02], [0.18, 0.72, 0.06]], 0.095], [[[-0.06, 0.5, -0.06], [-0.13, 0.65, -0.1], [-0.27, 0.67, -0.12]], 0.095], [[[0.1, 0.48, -0.12], [0.24, 0.58, -0.2], [0.38, 0.55, -0.26]], 0.1], [[[0.38, 0.28, 0], [0.55, 0.27, 0.02], [0.64, 0.17, 0.05]], 0.1], [[[-0.38, 0.28, 0], [-0.55, 0.25, 0], [-0.63, 0.14, 0.03]], 0.1], [[[0, 0.38, -0.32], [0.02, 0.35, -0.52], [0.07, 0.22, -0.63]], 0.11], [[[0.45, -0.05, -0.12], [0.56, -0.15, -0.14], [0.57, -0.28, -0.1]], 0.085], [[[-0.45, -0.05, -0.12], [-0.56, -0.17, -0.14], [-0.56, -0.29, -0.1]], 0.085], [[[0.1, -0.2, -0.46], [0.12, -0.36, -0.52], [0.2, -0.44, -0.55]], 0.09], [[[-0.12, -0.2, -0.45], [-0.17, -0.35, -0.51], [-0.26, -0.42, -0.53]], 0.09]]) add(p, s);
    if (style === 'SHORT') { add([[-0.3, 0.41, 0.2], [-0.12, 0.56, 0.32], [0.14, 0.57, 0.36], [0.35, 0.42, 0.33]], 0.13, 0.72); add([[-0.26, 0.46, 0.08], [-0.03, 0.6, 0.17], [0.2, 0.57, 0.19], [0.39, 0.42, 0.16]], 0.13, 0.72); add([[-0.18, 0.49, -0.07], [0.02, 0.59, -0.04], [0.23, 0.53, -0.03], [0.4, 0.38, -0.03]], 0.13, 0.72); }
    if (named === 'PUFFS') for (const s of [-1, 1]) { this.#clay(h, gloss, (d) => { let k = 0; for (const p of puff) k = max(k, 1 - (1 - d.dot(p)) / 0.03); return 0.215 + 0.055 * sqrt(max(0, k)); }, 0.42 * s, 0.5, -0.06, undefined, 90, 64); const tie = this.#put(h, new T.TorusGeometry(0.115, 0.035, 12, 36), bead, 0.31 * s, 0.36, -0.04); tie.quaternion.setFromUnitVectors(V(0, 0, 1), way(0.62 * s, 0.75, -0.05)); }
    if (named === 'LONG') { add([[-0.03, 0.5, 0.05], [-0.2, 0.53, 0.25], [-0.38, 0.35, 0.36], [-0.47, 0.08, 0.32]], 0.115); add([[-0.03, 0.5, 0.05], [0.13, 0.56, 0.26], [0.33, 0.4, 0.4], [0.45, 0.12, 0.35]], 0.125); }
    if (named === 'BUN') { this.#clay(h, gloss, (d) => { const a = atan2(d.y, d.x); return blob(0.205, 0.175, 0.2, 2.2)(d) * (1 - 0.06 * abs(sin(a * 1.5 + atan2(d.z, 0.4) * 2.4)) ** 7); }, 0, 0.63, -0.12, undefined, 80, 56); const band = this.#put(h, new T.TorusGeometry(0.115, 0.035, 12, 40), paint(look.extra, 0.6, { rim: 0.4 }), 0, 0.5, -0.09); band.rotation.x = PI / 2 - 0.2; for (const s of [-1, 1]) add([[0.36 * s, 0.24, 0.27], [0.475 * s, 0.05, 0.27], [0.455 * s, -0.17, 0.3], [0.49 * s, -0.29, 0.29]], 0.042, 0.7); add([[0.05, 0.75, -0.12], [0.1, 0.87, -0.1], [0.2, 0.89, -0.06]], 0.04); }
    if (style === 'SPIKY') for (const [x, z, up, out, s] of [[0, 0.22, 0.36, 0.1, 0.15], [-0.18, 0.2, 0.3, 0.16, 0.14], [0.19, 0.2, 0.3, 0.17, 0.14], [-0.32, 0.02, 0.2, 0.25, 0.14], [0.33, 0.02, 0.2, 0.25, 0.14], [0, -0.02, 0.4, 0.02, 0.16], [-0.16, -0.16, 0.3, 0.15, 0.14], [0.17, -0.16, 0.3, 0.15, 0.14], [0, -0.3, 0.2, 0.05, 0.14]]) { const y = 0.47 * sqrt(max(0.05, 1 - (x / 0.5) ** 2 - (z / 0.47) ** 2)) - 0.03, sx = x === 0 ? 0 : Math.sign(x), back = z < -0.1 ? -0.2 : 0.02; add([[x, y, z], [x + sx * out * 0.35 + 0.02, y + up * 0.55, z + back * 0.4 + 0.03], [x + sx * out + 0.05, y + up, z + back + 0.0]], s, 0.85); }
  }

  // ---- Things to wear

  #hat(look) {
    if (look.hat === 'HIJAB') return this.#hijab(look);
    const h = this.head, c = look.extra, knit = paint(c, 0.92, { soft: 1.1, rim: 0.45 }), twill = paint(c, 0.8, { soft: 0.5, rim: 0.35 }), robot = this.robot, gold = paint('#ffc233', 0.24, { metalness: 0.55, rim: 0.35 }), lift = look.kind === 'FROG' ? 0.03 : 0;
    // Hats follow the head they sit on.
    const over = (d, extra) => blob(this.h.a, this.h.b + lift, this.h.c, robot ? 3.2 : 2.35)(d) + extra;
    if (look.hat === 'BEANIE') { const g = new T.Group(); g.rotation.x = -0.14; h.add(g); this.#clay(g, knit, (d) => (d.y > 0.12 ? over(d, 0.055 + 0.05 * d.y ** 3 + 0.007 * sin(atan2(d.x, d.z) * 34)) : 0.3), 0, 0.02, 0, undefined, 200, 70); const cuff = new T.TorusGeometry(1, 0.075, 16, 180), p = cuff.attributes.position; for (let i = 0; i < p.count; i++) { const a = atan2(p.getY(i), p.getX(i)), r = Math.hypot(p.getX(i), p.getY(i)) - 1, k = over(way(cos(a), 0.24, -sin(a)), 0.05) * 0.97 + r + 0.008 * sin(a * 40); p.setXYZ(i, cos(a) * k, sin(a) * k, p.getZ(i) * 1.15); } cuff.computeVertexNormals(); this.#put(g, cuff, paint(mix(c, '#ffffff', 0.25), 0.92, { soft: 1.1, rim: 0.45 }), 0, 0.15, 0).rotation.x = PI / 2; this.#clay(g, paint('#fffaf2', 1, { soft: 1.4, rim: 0.5 }), (d) => 0.125 * (1 + 0.09 * sin(d.x * 17) * sin(d.y * 16 + 1) * sin(d.z * 18)), 0, 0.66 + lift, 0, undefined, 60, 40); }
    if (look.hat === 'CAP') { const g = new T.Group(); g.rotation.set(-0.12, 0.12, 0); h.add(g); this.#clay(g, twill, (d) => (d.y > 0.16 ? over(d, 0.05 - 0.007 * abs(sin(atan2(d.x, d.z) * 3)) ** 0.25) : 0.3), 0, 0.02, 0, undefined, 120, 70); const brim = this.#clay(g, paint(mix(c, '#140a24', 0.22), 0.75, { soft: 0.5, rim: 0.35 }), (d) => { const r = blob(0.36, 0.024, 0.36, 2.6)(d), x = d.x * r, z = d.z * r; return V(x, d.y * r - x * x * 0.75 - max(0, z) * 0.12, z * 0.88); }, 0, 0.165, 0.5, undefined, 70, 36); brim.rotation.x = 0.06; this.#clay(g, paint('#ffffff', 0.6), blob(0.032, 0.02, 0.032, 2), 0, 0.545 + lift, 0, undefined, 20, 14); this.#put(g, star(0.085, 0.015), paint('#fff7ea', 0.6), 0, 0.33, this.h.c * 0.93).rotation.x = -0.5; }
    if (look.hat === 'CROWN') { const g = new T.Group(); g.position.set(look.kind === 'FROG' ? 0 : 0.07, (robot ? 0.44 : 0.43) - lift * 1.7, look.kind === 'FROG' ? -0.05 : 0.02); g.rotation.set(-0.08, 0, -0.16); h.add(g); const many = 7, band = new T.CylinderGeometry(0.29, 0.25, 0.2, 140, 8, true), p = band.attributes.position; for (let i = 0; i < p.count; i++) { const a = atan2(p.getX(i), p.getZ(i)), t = p.getY(i) / 0.2 + 0.5, tip = (abs(((a * many / (2 * PI)) % 1 + 1.5) % 1 - 0.5) * 2) ** 1.25; p.setY(i, t * (0.12 + 0.17 * tip)); } band.computeVertexNormals(); const m = paint('#ffc233', 0.24, { metalness: 0.55, rim: 0.35, side: T.DoubleSide }); this.#put(g, band, m); const inner = this.#put(g, band.clone(), m); inner.scale.set(0.93, 0.98, 0.93); const base = this.#put(g, new T.TorusGeometry(0.255, 0.03, 12, 60), gold, 0, 0.015, 0); base.rotation.x = PI / 2; for (let i = 0; i < many; i++) { const a = (i + 0.5) * 2 * PI / many; this.#clay(g, gold, () => 0.033, sin(a) * 0.295, 0.305, cos(a) * 0.295, undefined, 20, 14); const b = i * 2 * PI / many; this.#clay(g, paint(i % 2 ? c : mix(c, '#ffffff', 0.45), 0.1, { rim: 0.6 }), blob(0.032, 0.04, 0.02, 2), sin(b) * 0.272, 0.085, cos(b) * 0.272, undefined, 20, 14).rotation.y = b; } this.#clay(g, paint(mix(c, '#2a1030', 0.25), 0.95, { soft: 1 }), blob(0.24, 0.13, 0.24, 2.4), 0, 0.05, 0); }
    if (look.hat === 'WIZARD') { const g = new T.Group(); g.position.y = lift * 2; g.rotation.set(-0.13, 0, 0.04); h.add(g); this.#clay(g, twill, (d) => { const r = 0.74 * (1 + 0.03 * sin(atan2(d.x, d.z) * 3)), a = atan2(d.x, d.z), q = sqrt(d.x * d.x + d.z * d.z); return V(d.x * r, d.y * 0.03 + 0.045 * q * q * sin(a * 3 + 0.8), d.z * r); }, 0, 0.215, 0, undefined, 120, 30);
      const cone = new T.CylinderGeometry(0.02, 1, 1, 90, 40, true), p = cone.attributes.position; for (let i = 0; i < p.count; i++) { const t = p.getY(i) + 0.5, a = atan2(p.getX(i), p.getZ(i)), w = (1 - t) ** 0.86 * (this.h.a - 0.01) + 0.03 + 0.016 * sin(t * 26) * step(t, 0.25, 0.5) * (1 - t), bend = max(0, t - 0.42) ** 1.7; p.setXYZ(i, sin(a) * w + bend * 0.62, 0.2 + t * 0.92 - bend * 0.62, cos(a) * w * 0.94 - t * 0.12); } cone.computeVertexNormals(); this.#put(g, cone, paint(c, 0.8, { soft: 0.5, rim: 0.35, side: T.DoubleSide })); const band = this.#put(g, new T.TorusGeometry(this.h.a * 0.985, 0.045, 12, 80), paint(mix(c, '#140a24', 0.45), 0.7), 0, 0.27, -0.015); band.rotation.x = PI / 2; band.scale.set(1, 0.94, 1.3); const buckle = this.#put(g, new T.TorusGeometry(0.06, 0.017, 8, 4), gold, 0, 0.275, this.h.a * 0.93 + 0.03); buckle.rotation.z = PI / 4;
      for (const [x, y, s] of [[-0.2, 0.47, 0.062], [0.17, 0.54, 0.05], [-0.03, 0.7, 0.05], [0.24, 0.39, 0.035]]) { const w = (1 - (y - 0.2) / 0.92) ** 0.86 * this.h.a + 0.02, z = sqrt(max(0.01, w * w - x * x)) * 0.94 - (y - 0.2) * 0.13, m = this.#put(g, star(s, 0.008), gold, x, y, z); m.rotation.set(-0.5, atan2(x, z), 0.2); } this.#clay(g, gold, () => 0.045, 0.27, 0.872, -0.12, undefined, 20, 14); }
    if (look.hat === 'HEADPHONES') { const r = this.h.a + (look.kind === 'PERSON' ? 0.085 : 0.05), band = this.#put(h, new T.TorusGeometry(r, 0.042, 16, 60, PI), paint('#2c3042', 0.4, { rim: 0.4 })); band.scale.set(1, (this.h.b + 0.12 + lift * 5) / r, 1.25); const pad = this.#put(h, new T.TorusGeometry(r - 0.028, 0.034, 12, 40, PI * 0.42), paint(c, 0.7, { soft: 0.6 })); pad.rotation.z = PI * 0.29; pad.scale.copy(band.scale); for (const s of [-1, 1]) { const cup = (w, k, m, x) => this.#clay(h, m, blob(w, k, k, 3), x * s, -0.03, 0, undefined, 48, 34); cup(0.05, 0.15, paint('#2c3042', 0.7), r - 0.045); cup(0.05, 0.165, paint(c, 0.32, { rim: 0.4 }), r + 0.015); cup(0.02, 0.1, paint(mix(c, '#ffffff', 0.6), 0.3), r + 0.058); } }
    if (look.hat === 'TURBAN') { const fold = paint(c, 0.8, { soft: 0.6, rim: 0.4 }); this.#clay(h, fold, (d) => { const a = atan2(d.x, d.z), line = 0.3 - 0.36 * step(abs(a), 0.35, 1.7), on = step(d.y, line - 0.05, line + 0.03), wrap = abs(sin(d.y * 9.5 - (d.z > -0.3 ? 1 : -0.4) * abs(d.x) * 6.5)); return robot ? over(d, 0.03 + on * (0.07 + 0.035 * wrap)) * (on > 0.02 ? 1 : 0.8) : this.skull(d) * (on > 0.01 ? 1 : 0.94) + on * (0.075 + 0.075 * max(0, d.y) + 0.036 * wrap); }, 0, 0.015, 0, undefined, 200, 130); }
    if (look.hat === 'KIPPAH') { const g = new T.Group(); g.rotation.x = -0.38; h.add(g); this.#clay(g, twill, (d) => d.y > 0.9 ? over(d, { AFRO: 0.35, CURLY: 0.27, COILS: 0.1, FADE: 0.115, MESSY: 0.12 }[look.style] ?? 0.09) : 0.3, 0, 0.0, 0, undefined, 90, 90); }
    if (look.hat === 'BOW') { const g = new T.Group(); g.position.set(0.25, look.kind === 'FROG' ? 0.38 : 0.45, 0.17); g.rotation.set(-0.2, 0.2, -0.32); h.add(g); const silk = paint(c, 0.42, { rim: 0.5 }); for (const s of [-1, 1]) { this.#clay(g, silk, (d) => { const t = clamp(d.x * s * 0.5 + 0.5, 0, 1), w = 0.035 + 0.105 * t ** 0.8; return V(s * (t * 0.23) + 0, d.y * w * (1 - 0.18 * abs(cos(d.y * 4)) ** 6), d.z * (0.035 + 0.035 * t)); }, 0, 0, 0, undefined, 50, 36); const tail = this.#put(g, lock([[0.01 * s, -0.01, 0.01], [0.06 * s, -0.09, 0.03], [0.11 * s, -0.18, 0.03]], 0.042, 0.35, even), silk); tail.renderOrder = 0; } this.#clay(g, paint(mix(c, '#ffffff', 0.25), 0.42, { rim: 0.5 }), blob(0.047, 0.055, 0.05, 2.6), 0, 0, 0.02, undefined, 30, 22); }
  }

  /** A scarf that frames the face and falls softly over the shoulders. */
  #hijab(look) {
    const silk = paint(look.extra, 0.72, { soft: 0.35, rim: 0.45 }), robot = this.robot, form = blob(this.h.a, this.h.b, this.h.c, robot ? 3.4 : 2.35);
    this.#clay(this.head, silk, (d) => { const o = sqrt((d.x / 0.71) ** 2 + ((d.y + 0.07) / 0.66) ** 2), on = d.z > 0 ? step(o, 0.93, 1.05) : 1; return form(d) * (0.9 + 0.1 * on) + on * (0.085 + 0.012 * sin(o * 26 + d.x * 4) * step(o, 0.9, 1.3)); }, 0, 0.01, 0, undefined, 180, 120);
    this.#clay(this.body, silk, (d) => { const a = atan2(d.x, d.z), r = blob(0.375, 0.215, 0.335, 2.3)(d); return r * (1 + 0.028 * sin(a * 7 + d.y * 7) * step(-d.y, -0.4, 0.5)) + 0.06 * near(d, way(0.1, -0.5, 1), 0.12); }, 0, 0.845, 0, undefined, 130, 80);
    this.#put(this.body, lock([[-0.2, 0.93, 0.27], [0.0, 0.84, 0.36], [0.17, 0.83, 0.32], [0.3, 0.9, 0.16]], 0.05, 0.6, even, 26), silk);
  }

  /** A beard is hair pressed out of the lower face, with room left for the mouth. */
  #beard(look) {
    if (!look.beard || look.beard === 'NONE') return; const hair = paint(look.hair, 0.75, { soft: 0.7, rim: 0.4 }), full = look.beard === 'FULL', my = this.h.my;
    if (look.beard !== 'MUSTACHE') this.#clay(this.head, hair, (d) => { const base = this.skull(d), x = d.x * base, y = d.y * base, mouth = step(sqrt((x / 0.125) ** 2 + ((y - my + 0.012) / 0.072) ** 2), 0.95, 1.25), top = full ? -0.13 - 0.05 * cos(x * 9) + 0.17 * step(abs(x), 0.27, 0.42) : my + 0.06, side = full ? step(d.z, -0.16, -0.02) : 1 - step(abs(x), 0.13, 0.175), on = d.z < -0.2 ? 0 : full ? (1 - step(y, top - 0.03, top + 0.02)) * mouth * side : mouth * (1 - step(sqrt((x / 0.15) ** 2 + ((y - my + 0.075) / 0.15) ** 2), 0.8, 1.05)); return base * (0.985 + 0.015 * on) - 0.006 + on * (0.055 + (full ? 0.045 : 0.05) * near(d, way(0, -0.85, 0.75), 0.12) + 0.008 * sin(d.x * 31) * sin(d.y * 23 + d.x * 5)); }, 0, 0, 0, undefined, 190, 140);
    if (look.beard !== 'GOATEE') for (const s of [-1, 1]) this.#put(this.head, lock([[0.0, my + 0.068, 0.5], [0.06 * s, my + 0.072, 0.505], [0.12 * s, my + 0.05, 0.485], [0.175 * s, my + (full ? 0.02 : 0.055), 0.45]], 0.036, 0.75, (t) => (1 - t) ** 0.55 * 0.9 + 0.12), hair);
  }

  #gear(look) {
    const b = this.body, c = look.extra;
    if (look.gear === 'BACKPACK') { const bag = paint(c, 0.7, { soft: 0.6, rim: 0.4 }), dark = paint(mix(c, '#1a1030', 0.28), 0.75, { soft: 0.6 }), pale = paint(mix(c, '#ffffff', 0.35), 0.7, { soft: 0.6 }); this.#clay(b, bag, blob(0.235, 0.265, 0.125, 3), 0, 0.63, -0.33); this.#clay(b, dark, (d) => { const r = blob(0.243, 0.135, 0.135, 3)(d); return V(d.x * r, d.y * r, d.z * r); }, 0, 0.785, -0.33); this.#clay(b, pale, blob(0.165, 0.105, 0.06, 3), 0, 0.53, -0.45); this.#clay(b, paint('#ffd45c', 0.3, { metalness: 0.4 }), blob(0.022, 0.035, 0.015, 3), 0, 0.665, -0.463, undefined, 16, 12); this.#put(b, new T.TorusGeometry(0.05, 0.014, 8, 24, PI), dark, 0, 0.91, -0.33); for (const s of [-1, 1]) this.#put(b, lock([[0.17 * s, 0.86, -0.22], [0.205 * s, 0.9, -0.03], [0.205 * s, 0.8, 0.2], [0.225 * s, 0.6, 0.25], [0.29 * s, 0.45, 0.06]], 0.036, 1, () => 1, 30), dark); }
    if (look.gear === 'SCARF') { const wool = paint(c, 0.95, { soft: 1.2, rim: 0.45 }), g = new T.TorusGeometry(0.245, 0.093, 18, 110), p = g.attributes.position; for (let i = 0; i < p.count; i++) { const a = atan2(p.getY(i), p.getX(i)), k = 1 + 0.012 * sin(a * 44); p.setXYZ(i, p.getX(i) * k, p.getY(i) * k * 0.95, p.getZ(i) * 0.95 + 0.02 * sin(a * 2)); } g.computeVertexNormals(); this.#put(b, g, wool, 0, 0.875, 0.01).rotation.x = PI / 2 + 0.08; this.#clay(b, wool, blob(0.075, 0.07, 0.06, 2.5), 0.12, 0.84, 0.29); const pale = paint(mix(c, '#ffffff', 0.55), 0.95, { soft: 1.2 }); for (const [x, y, s] of [[0.165, 0.67, 1], [0.075, 0.71, 0.8]]) { this.#clay(b, wool, (d) => { const r = blob(0.066, 0.17 * s, 0.028, 3.5)(d); return V(d.x * r, d.y * r, d.z * r + 0.01 * d.y); }, x, y, 0.305).rotation.z = (x - 0.12) * 1.6; for (let i = -1; i <= 1; i++) this.#put(b, new T.CapsuleGeometry(0.013, 0.03, 4, 8), pale, x + i * 0.034 + (x - 0.12) * 0.25, y - 0.17 * s - 0.018, 0.3); } }
    if (look.gear === 'CAPE') { const g = this.cape = new T.Group(); g.position.set(0, 0.86, -0.1); b.add(g); const flow = new T.CylinderGeometry(1, 1, 1, 70, 16, true, PI * 0.5, PI), p = flow.attributes.position; for (let i = 0; i < p.count; i++) { const t = 0.5 - p.getY(i), a = atan2(p.getX(i), p.getZ(i)), fold = 0.028 * t * sin(a * 11), w = 0.22 + 0.27 * t ** 0.8; p.setXYZ(i, sin(a) * (w + fold), -t * 0.72 + 0.02 * t * cos(a * 11), cos(a) * (w * 0.62 + fold) - 0.02 - t * 0.12); } flow.computeVertexNormals(); this.#put(g, flow, paint(c, 0.7, { side: T.DoubleSide, rim: 0.45, soft: 0.4 })); const neck = this.#put(b, new T.TorusGeometry(0.225, 0.052, 14, 60), paint(mix(c, '#140a24', 0.18), 0.75, { soft: 0.5 }), 0, 0.895, 0.0); neck.rotation.x = PI / 2 + 0.05; const pin = this.#put(b, star(0.052, 0.012), paint('#ffc233', 0.24, { metalness: 0.55 }), 0, 0.86, 0.262); pin.rotation.x = -0.1; }
    if (look.eyes === 'GLASSES' && !this.robot) { const g = new T.Group(); this.head.add(g); const frame = paint(luma(this.skin) < 0.1 || (look.kind === 'PERSON' && luma(this.skin) < 0.16) ? '#f3d9a4' : '#2c2438', 0.25, { rim: 0.4 }), { ex, ey, ew } = this.h, r = ew * 1.75, face = (x, y) => { let z = 0.3; for (let i = 0; i < 12; i++) { const d = way(x, y, z), k = this.skull(d); z = sqrt(max(0.001, k * k - x * x - y * y)); } return z; }; for (const s of [-1, 1]) { const z = max(face((ex - r * 0.7) * s, ey), face(ex * s, ey - r * 0.6)) + 0.035, lens = new T.Group(); lens.position.set(ex * s, ey, z); lens.rotation.y = 0.24 * s; g.add(lens); this.#put(lens, new T.TorusGeometry(r, 0.0165, 12, 48), frame); const glass = this.#put(lens, new T.CircleGeometry(r, 40), new T.MeshStandardMaterial({ color: '#ffffff', transparent: true, opacity: 0.1, roughness: 0.05, depthWrite: false })); glass.userData.plain = true; this.#put(g, lock([[(ex + r * 0.95) * s, ey + 0.02, z - 0.04], [(this.h.a - 0.02) * s, ey + 0.03, z * 0.5], [(this.h.a - 0.02) * s, ey + 0.02, 0.0]], 0.013, 1, () => 1), frame); } const z = face(0, ey) + 0.035; this.#put(g, lock([[-(ex - r), ey + 0.02, z - 0.012], [0, ey + 0.045, z + 0.008], [ex - r, ey + 0.02, z - 0.012]], 0.0145, 1, () => 1), frame); }
  }

  // ---- Arms

  /** A robot's hoodie goes over its shell, and its heart shines through on the front. */
  #hoodie(look, light) {
    const b = this.body, c = look.outfit, pale = luma(c) > 0.65, wool = paint(c, 0.85, { soft: 0.7, rim: 0.35 }), rib = paint(mix(c, '#1a1430', 0.24), 0.9, { soft: 0.7 }), base = blob(0.362, 0.315, 0.302, 2.8);
    this.#clay(b, wool, (d) => { const side = d.z > 0 ? step(0.52 - abs(d.x) - max(0, d.y + 0.12) * 0.9, 0, 0.05) * step(d.y, -0.66, -0.56) * (1 - step(d.y, -0.2, -0.15)) : 0; return base(d) * (1 - 0.05 * d.y) + side * 0.024 + 0.004 * sin(d.x * 21 + d.y * 9) * step(-d.y, -0.2, 0.7); }, 0, 0.61, 0, undefined, 110, 72);
    const hem = new T.TorusGeometry(0.312, 0.052, 14, 100), p = hem.attributes.position; for (let i = 0; i < p.count; i++) { const k = 1 + 0.018 * sin(atan2(p.getY(i), p.getX(i)) * 44); p.setXYZ(i, p.getX(i) * k, p.getY(i) * k * 0.84, p.getZ(i) * 1.3); } hem.computeVertexNormals(); this.#put(b, hem, rib, 0, 0.365, 0).rotation.x = PI / 2;
    const hood = new T.TorusGeometry(0.225, 0.088, 18, 60), h = hood.attributes.position; for (let i = 0; i < h.count; i++) { const y = h.getY(i), back = step(-y, -0.15, 0.25); h.setXYZ(i, h.getX(i) * 1.1, y * (1 + back * 0.3), h.getZ(i) * (0.85 + back * 0.55) - back * 0.02 + step(y, 0.05, 0.25) * 0.05); } hood.computeVertexNormals(); this.#put(b, hood, paint(mix(c, '#ffffff', 0.2), 0.85, { soft: 0.7, rim: 0.35 }), 0, 0.885, 0).rotation.x = PI / 2;
    const cord = paint(pale ? '#5a5470' : '#fff7ea', 0.7); for (const s of [-1, 1]) { this.#put(b, lock([[0.12 * s, 0.85, 0.27], [0.135 * s, 0.78, 0.318], [0.135 * s, 0.67, 0.325]], 0.014, 1, even), cord); this.#put(b, new T.CapsuleGeometry(0.019, 0.026, 6, 12), paint(look.extra, 0.4), 0.135 * s, 0.655, 0.327); }
    if (this.core) { this.core.position.set(0, 0.72, 0.312); this.core.scale.setScalar(0.82); }
  }

  #arms(look) {
    const robot = this.robot, warm = robot && look.wear === 'HOODIE' && !look.robe, sleeve = look.robe ? paint(plush(look), 0.95, { soft: 1.1, rim: 0.5 }) : robot && !warm ? paint('#262b3d', 0.6, { rim: 0.4 }) : paint(look.outfit, 0.85, { soft: 0.7, rim: 0.35 }), hand = robot ? paint(look.outfit, 0.32, { rim: 0.35 }) : paint(this.skin, look.kind === 'PERSON' ? 0.62 : 0.85, { rim: 0.35, ...(look.kind === 'PERSON' ? {} : { soft: 0.8 }) }), cuff = robot && !warm ? paint(mix(this.skin, '#ffffff', 0.72), 0.35) : paint(mix(look.outfit, '#1a1430', 0.24), 0.9, { soft: 0.7 });
    this.arms = [-1, 1].map((side) => {
      const g = new T.BufferGeometry(), rings = 27, spokes = 17; g.setAttribute('position', new T.BufferAttribute(new Float32Array(rings * spokes * 3), 3)); g.setAttribute('normal', new T.BufferAttribute(new Float32Array(rings * spokes * 3), 3)); const uv = new Float32Array(rings * spokes * 2), index = []; for (let i = 0; i < rings; i++) for (let j = 0; j < spokes; j++) { uv.set([j / 16, i / 26], (i * spokes + j) * 2); if (i < rings - 1 && j < spokes - 1) { const a = i * spokes + j; index.push(a, a + spokes, a + 1, a + 1, a + spokes, a + spokes + 1); } } g.setAttribute('uv', new T.BufferAttribute(uv, 2)); g.setIndex(index);
      const tube = this.#put(this.body, g, sleeve); tube.frustumCulled = false;
      const palm = new T.Group(); this.body.add(palm); // y runs along the arm, x toward the thumb.
      if (robot) { this.#clay(palm, cuff, blob(0.1, 0.045, 0.1, 3), 0, -0.03, 0, undefined, 36, 24); this.#clay(palm, hand, blob(0.105, 0.085, 0.085, 2.8), 0, 0.065, 0, undefined, 40, 28); for (const x of [-0.055, 0.055]) this.#put(palm, new T.CapsuleGeometry(0.043, 0.06, 8, 16), hand, x, 0.155, 0); const t = this.#put(palm, new T.CapsuleGeometry(0.038, 0.055, 8, 16), hand, -side * 0.105, 0.085, 0.02); t.rotation.z = side * 0.75; }
      else { const ring = this.#put(palm, new T.TorusGeometry(0.066, 0.031, 12, 32), cuff, 0, -0.035, 0); ring.rotation.x = PI / 2; ring.scale.z = 1.3; this.#clay(palm, hand, (d) => blob(0.08, 0.1, 0.066, 2.4)(d) * (1 - 0.05 * step(d.y, 0.3, 0.9) * abs(cos(d.x * 6.5)) ** 8), 0, 0.055, 0, undefined, 48, 34); const t = this.#put(palm, new T.CapsuleGeometry(0.031, 0.04, 8, 16), hand, -side * 0.076, 0.045, 0.015); t.rotation.z = side * 0.7; }
      const shoulder = V((robot ? 0.325 : 0.245) * side, 0.755, 0); if (robot) this.#clay(this.body, warm ? sleeve : paint(this.skin, 0.3, { rim: 0.35 }), blob(0.105, 0.115, 0.115, 2.6), 0.33 * side, 0.765, 0, undefined, 44, 32); else this.#clay(this.body, sleeve, blob(0.125, 0.112, 0.112, 2.2), 0.225 * side, 0.765, 0, undefined, 36, 26);
      return { side, shoulder, at: V(0.42 * side, 0.45, 0.2), tube, palm, rings, spokes };
    });
  }

  /** Bends one arm so its hand gets to a point in the body's own space. It stretches a little like a cartoon when that's far. */
  #reach(arm, to) {
    const a = arm.shoulder, line = to.clone().sub(a), far = max(0.05, line.length()), bone = max(0.22, far * 0.52), bend = sqrt(max(0, bone * bone - far * far / 4)), pole = V(arm.side * 0.9, -0.55, -0.45); pole.addScaledVector(line, -pole.dot(line) / (far * far)).normalize();
    const mid = a.clone().addScaledVector(line, 0.5).addScaledVector(pole, bend * 1.75), wrist = to.clone(), end = to.clone().sub(mid).normalize(); wrist.addScaledVector(end, -0.05);
    const p = arm.tube.geometry.attributes.position, n = arm.tube.geometry.attributes.normal, at = V(), dir = V(), side = V(), up = V(), q = V(), ref = pole.clone();
    for (let i = 0; i < arm.rings; i++) {
      const t = i / (arm.rings - 1), u = 1 - t; at.set(0, 0, 0).addScaledVector(a, u * u).addScaledVector(mid, 2 * u * t).addScaledVector(wrist, t * t); dir.set(0, 0, 0).addScaledVector(a, -2 * u).addScaledVector(mid, 2 * (u - t)).addScaledVector(wrist, 2 * t).normalize(); side.crossVectors(dir, ref).normalize(); up.crossVectors(side, dir);
      const r = this.look.robe ? 0.1 + 0.03 * t : this.robot ? 0.056 + 0.013 * (i % 2) : 0.105 - 0.03 * t + 0.012 * sin(t * PI) + 0.004 * sin(t * 24);
      for (let j = 0; j < arm.spokes; j++) { const k = j / 16 * 2 * PI, m = i * arm.spokes + j; q.set(0, 0, 0).addScaledVector(side, cos(k)).addScaledVector(up, sin(k)); n.setXYZ(m, q.x, q.y, q.z); p.setXYZ(m, at.x + q.x * r, at.y + q.y * r, at.z + q.z * r); }
    }
    p.needsUpdate = n.needsUpdate = true; arm.palm.position.copy(to).addScaledVector(end, -0.045); const z = V(0, 0, 1).addScaledVector(end, -end.z); if (z.lengthSq() < 0.02) z.set(0, 1, 0).addScaledVector(end, -end.y); z.normalize(); arm.palm.quaternion.setFromRotationMatrix(new T.Matrix4().makeBasis(V().crossVectors(end, z), end, z));
  }

  // ---- The face

  #face(look) {
    const size = 768, c = this.sheet = document.createElement('canvas'); c.width = c.height = size; this.pen = c.getContext('2d'); this.film = new T.CanvasTexture(c); this.film.colorSpace = T.SRGBColorSpace; this.film.anisotropy = 4;
    const screen = this.robot, form = screen ? this.screen : this.skull, g = clay((d) => form(d) + 0.0035, null, 120, 84), p = g.attributes.position, uv = g.attributes.uv; for (let i = 0; i < p.count; i++) uv.setXY(i, p.getX(i) + 0.5, p.getY(i) + 0.5);
    // Only the front half carries the face.
    const keep = [], old = g.index.array; for (let i = 0; i < old.length; i += 3) if (p.getZ(old[i]) > 0.02 && p.getZ(old[i + 1]) > 0.02 && p.getZ(old[i + 2]) > 0.02) keep.push(old[i], old[i + 1], old[i + 2]); g.setIndex(keep);
    this.decal = screen ? new T.MeshBasicMaterial({ map: this.film, transparent: true, depthWrite: false, toneMapped: false, polygonOffset: true, polygonOffsetFactor: -2 }) : new T.MeshStandardMaterial({ map: this.film, transparent: true, depthWrite: false, roughness: 0.85, envMapIntensity: 0.55, polygonOffset: true, polygonOffsetFactor: -2 });
    const m = this.#put(this.head, g, this.decal, 0, screen ? -0.01 : 0, screen ? 0.392 : 0); m.userData.plain = true; m.castShadow = false; m.receiveShadow = !screen; m.renderOrder = 2; this.feel = { open: 1, joy: 0, gape: 0, x: 0, y: 0, brow: 0, sad: 0 }; this.#draw();
  }

  #draw() {
    const f = this.feel, state = this.mood + (this.doing || '') + [f.open, f.joy, f.gape, f.x, f.y, f.brow, f.sad].map((n) => Math.round(n * 14)).join(); const pulse = this.robot ? Math.floor(this.time * 12) % 24 : 0, key = state + (this.robot && (this.mood === 'think' || this.talk > 0) ? pulse : ''); if (key === this.key) return; this.key = key; this.film.needsUpdate = true;
    const g = this.pen, N = this.sheet.width; g.setTransform(1, 0, 0, 1, 0, 0); g.clearRect(0, 0, N, N); g.setTransform(N, 0, 0, -N, N / 2, N / 2); g.lineCap = g.lineJoin = 'round'; this.robot ? this.#screen(g, f, pulse) : this.#skinFace(g, f);
  }

  #skinFace(g, f) {
    const { ex, ey, ew, eh, my, brow } = this.h, kind = this.look.kind, sleepy = this.look.eyes === 'SLEEPY', k = this.look.eyes === 'BIG' ? 1.24 : 1, person = kind === 'PERSON', cut = person && this.look.shape || 'ROUND', w = ew * k * ({ ALMOND: 1.13, MONOLID: 1.14, HOODED: 1.06 }[cut] || 1), H = eh * k, h = H * ({ ALMOND: 0.84, MONOLID: 0.68, HOODED: 0.8 }[cut] || 1), slant = { ALMOND: 0.16, MONOLID: 0.1, HOODED: -0.08 }[cut] || 0, face = person ? this.look.face : 'PLAIN', lashes = face === 'LASHES' || face === 'MAKEUP', line = kind === 'PERSON' && luma(this.skin) < 0.05 ? '#1a0d12' : '#2b1a2c', iris = IRIS[kind], shock = this.mood === 'oops';
    // Cheeks first, so everything else sits on them.
    if (kind !== 'DINO') for (const s of [-1, 1]) { const x = (kind === 'FROG' ? 0.36 : ex + 0.115) * s, y = kind === 'FROG' ? -0.03 : ey - 0.135, r = 0.082, c = g.createRadialGradient(x, y, 0, x, y, r); c.addColorStop(0, `rgba(255,${kind === 'PERSON' && luma(this.skin) < 0.2 ? '80,70' : '95,120'},${0.5 + f.joy * 0.2})`); c.addColorStop(1, 'rgba(255,95,120,0)'); g.fillStyle = c; g.beginPath(); g.ellipse(x, y, r, r * 0.72, 0, 0, 7); g.fill(); }
    for (const s of [-1, 1]) {
      g.save(); g.translate(ex * s, ey); g.save(); g.rotate(slant * s); const wink = this.doing === 'wink' && s > 0, open = wink ? 0 : f.open;
      if (f.joy > 0.5 || wink) { g.strokeStyle = line; g.lineWidth = 0.027; g.beginPath(); g.moveTo(-w * 1.05, -h * 0.22); g.quadraticCurveTo(0, h * 1.05, w * 1.05, -h * 0.22); g.stroke(); }
      else if (open < 0.16) { g.strokeStyle = line; g.lineWidth = 0.022; g.beginPath(); g.moveTo(-w * 1.05, 0); g.quadraticCurveTo(0, -h * 0.35, w * 1.05, 0); g.stroke(); }
      else {
        g.save(); g.beginPath(); g.ellipse(0, 0, w * 1.14, h * 1.08, 0, 0, 7); g.clip(); g.fillStyle = '#ffffff'; g.fillRect(-1, -1, 2, 2);
        const small = shock ? 0.6 : 1.08, px = f.x * w * 0.34, py = f.y * h * 0.24, tall = kind === 'CAT' ? 0.98 : 0.94, c = g.createLinearGradient(0, h, 0, -h); c.addColorStop(0, '#1d1024'); c.addColorStop(0.42, mix(iris, '#1d1024', 0.62)); c.addColorStop(0.8, iris); c.addColorStop(1, mix(iris, '#fff2c8', 0.55));
        g.fillStyle = '#1d1024'; g.beginPath(); g.ellipse(px, py, w * small * 1.02, H * tall * small * 1.02, 0, 0, 7); g.fill(); g.fillStyle = c; g.beginPath(); g.ellipse(px, py - h * 0.03, w * small * 0.9, H * tall * small * 0.9, 0, 0, 7); g.fill();
        g.fillStyle = '#160b1c'; g.beginPath(); g.ellipse(px, py + h * 0.06, w * small * (kind === 'CAT' ? 0.32 : 0.46), H * small * (kind === 'CAT' ? 0.66 : 0.48), 0, 0, 7); g.fill();
        g.fillStyle = '#ffffff'; g.beginPath(); g.ellipse(px - w * 0.3, py + h * 0.4, w * 0.33, h * 0.27, 0.3, 0, 7); g.fill(); g.globalAlpha = 0.9; g.beginPath(); g.ellipse(px + w * 0.36, py - h * 0.42, w * 0.15, h * 0.12, 0, 0, 7); g.fill(); g.globalAlpha = 1;
        const sh = g.createLinearGradient(0, h, 0, h * 0.3); sh.addColorStop(0, 'rgba(40,15,50,0.45)'); sh.addColorStop(1, 'rgba(40,15,50,0)'); g.fillStyle = sh; g.fillRect(-1, -1, 2, 2);
        // The lid comes down over the eye in the color of the skin.
        const lid = 1 - open * (sleepy ? 0.62 : 1); if (lid > 0.02 || f.sad > 0.1) { g.fillStyle = kind === 'BEAR' && this.look.hairIndex === 0 ? this.look.extra : mix(this.skin, '#5a2a3a', 0.13); const y = h * (1.1 - 2.1 * lid), tilt = f.sad * h * 0.4 * s; g.beginPath(); g.moveTo(-w * 1.5, h * 2); g.lineTo(w * 1.5, h * 2); g.lineTo(w * 1.5, y - tilt); g.quadraticCurveTo(0, y + h * 0.18, -w * 1.5, y + tilt); g.fill(); } g.restore();
        // A thick upper line with a flick at the outer corner.
        const y = h * (1.1 - 2.1 * (1 - open * (sleepy ? 0.62 : 1))), top = min(h * 1.02, y + h * 0.1), e = w * 1.14 * sqrt(max(0.05, 1 - (max(0, y - h * 0.62) / (h * 1.1)) ** 2)); g.strokeStyle = line; g.lineWidth = 0.021; g.beginPath(); if (open > 0.85 && !sleepy) { g.ellipse(0, 0, w * 1.14, h * 1.08, 0, 0.3, PI - 0.3); g.stroke(); g.beginPath(); g.moveTo(w * 1.02 * s, h * 0.42); g.lineTo(w * 1.42 * s, h * 0.68); g.lineWidth = 0.017; if (kind === 'PERSON' || kind === 'CAT' || kind === 'BUNNY') g.stroke(); } else { g.moveTo(-e, y - h * 0.02 + f.sad * h * 0.35 * s); g.quadraticCurveTo(0, top + h * 0.08, e, y - h * 0.02 - f.sad * h * 0.35 * s); g.stroke(); }
      }
      if (face === 'MAKEUP' && !(f.joy > 0.5 || wink) && open > 0.16) { g.globalAlpha = 0.42; g.strokeStyle = '#c0508a'; g.lineWidth = 0.02; g.beginPath(); g.ellipse(0, 0, w * 1.2, h * 1.08 + 0.02, 0, 0.45, PI - 0.45); g.stroke(); g.globalAlpha = 1; }
      if (cut === 'HOODED' && open > 0.5 && f.joy < 0.5) { g.globalAlpha = 0.4; g.strokeStyle = mix(this.skin, '#3a1420', 0.5); g.lineWidth = 0.011; g.beginPath(); g.ellipse(0, 0, w * 1.12, h * 1.08 + 0.026, 0, 0.5, PI - 0.5); g.stroke(); g.globalAlpha = 1; }
      if (lashes) { const up = f.joy > 0.5 || wink || open < 0.16 ? -1 : 1; g.strokeStyle = line; g.lineWidth = 0.0125; for (const [a, l] of [[0.32, 0.05], [0.66, 0.046], [1.0, 0.036]]) { const x = cos(a) * w * 1.14 * s, y = up > 0 ? sin(a) * h * 1.08 : -h * 0.1 + sin(a) * h * (open < 0.16 && f.joy < 0.5 ? -0.2 : 0.5); g.beginPath(); g.moveTo(x, y); g.quadraticCurveTo(x + l * 0.6 * s, y + l * 0.35 * up, x + l * s * (1.05 - a * 0.35), y + l * (0.55 + a * 0.5) * (up > 0 || f.joy > 0.5 ? 1 : -1)); g.stroke(); } }
      g.restore();
      // Eyebrows carry most of the feeling.
      const lift = brow * (k > 1 ? 1.12 : 1) + f.brow * 0.035 + (this.mood === 'think' && s > 0 ? 0.035 : 0) + (f.joy > 0.5 ? 0.012 : 0), slope = f.sad * 0.055 + (this.mood === 'think' && s < 0 ? -0.022 : 0) + 0.008, color = kind === 'PERSON' ? (luma(this.look.hair) > 0.6 ? mix(this.look.hair, '#7a5030', 0.45) : mix(this.look.hair, '#1d1020', 0.25)) : mix(this.skin, '#22101f', luma(this.skin) < 0.06 ? 0 : 0.5);
      if (kind !== 'FROG' && !(kind === 'BEAR' && this.look.hairIndex === 0)) { g.strokeStyle = color; g.lineWidth = kind === 'PERSON' ? 0.025 : 0.02; g.globalAlpha = luma(this.skin) < 0.06 && kind !== 'PERSON' ? 0 : 1; g.beginPath(); g.moveTo(-0.052 * s, lift + slope); g.quadraticCurveTo(0.012 * s, lift + 0.024, 0.062 * s, lift - 0.012 - slope * 0.4); g.stroke(); g.globalAlpha = 1; } g.restore();
    }
    // Mouth.
    const fur = ['CAT', 'BEAR', 'BUNNY'].includes(kind), wide = kind === 'FROG' ? 0.2 : kind === 'DINO' ? 0.17 : fur ? 0.06 : 0.075, gape = f.gape; g.strokeStyle = line; g.lineWidth = 0.0185; g.save(); g.translate(0, my);
    if (kind === 'PERSON') { g.fillStyle = 'rgba(120,40,40,0.16)'; g.beginPath(); g.ellipse(0, 0.083, 0.03, 0.012, 0, 0, 7); g.fill();
      if (this.look.face === 'FRECKLES') { g.fillStyle = mix(this.skin, '#7a3418', 0.5); g.globalAlpha = 0.75; for (const s of [-1, 1]) for (const [x, y, r] of [[0.2, 0.09, 0.0085], [0.24, 0.115, 0.007], [0.27, 0.08, 0.008], [0.3, 0.11, 0.0065], [0.235, 0.062, 0.0065], [0.17, 0.112, 0.006], [0.05, 0.118, 0.006]]) { g.beginPath(); g.ellipse(x * s, y, r, r, 0, 0, 7); g.fill(); } g.globalAlpha = 1; }
      if (this.look.face === 'MAKEUP' && gape <= 0.08 && f.sad <= 0.4) { g.strokeStyle = mix(this.skin, '#c21f4a', 0.68); g.lineWidth = 0.036; g.beginPath(); g.moveTo(-wide * 0.82, 0.004); g.quadraticCurveTo(0, -0.05, wide * 0.82, 0.004); g.stroke(); g.strokeStyle = line; g.lineWidth = 0.0185; } }
    if (gape > 0.08) {
      const w = (shock ? 0.045 : wide * (0.75 + 0.25 * f.joy)), h = 0.03 + 0.105 * gape * (kind === 'FROG' ? 0.8 : 1); if (fur) { g.beginPath(); g.moveTo(-0.062, 0.018); g.quadraticCurveTo(-0.032, -0.022, 0, 0.022); g.quadraticCurveTo(0.032, -0.022, 0.062, 0.018); g.stroke(); g.translate(0, -0.012); }
      g.beginPath(); if (shock) g.ellipse(0, -h * 0.35, w, h * 0.62, 0, 0, 7); else { g.moveTo(-w, 0.012); g.quadraticCurveTo(0, 0.0, w, 0.012); g.bezierCurveTo(w * 0.95, -h * 0.75, w * 0.5, -h, 0, -h); g.bezierCurveTo(-w * 0.5, -h, -w * 0.95, -h * 0.75, -w, 0.012); } g.closePath(); g.lineWidth = 0.022; g.stroke(); g.fillStyle = '#6d1f35'; g.fill(); g.save(); g.clip(); g.fillStyle = '#ff7f93'; g.beginPath(); g.ellipse(0, -h * 1.02, w * 0.72, h * 0.48, 0, 0, 7); g.fill(); if (!shock && !fur && kind !== 'FROG' && gape > 0.3) { g.fillStyle = '#ffffff'; g.fillRect(-w, -0.014, w * 2, 0.05); } g.restore();
    } else if (f.sad > 0.4) { g.beginPath(); g.moveTo(-wide * 0.7, -0.03); g.quadraticCurveTo(0, 0.025, wide * 0.7, -0.03); g.stroke(); }
    else if (this.mood === 'think') { g.beginPath(); g.moveTo(-0.035, -0.012); g.quadraticCurveTo(0.012, 0.004, 0.045, 0.012); g.stroke(); }
    else if (fur) { g.beginPath(); g.moveTo(0, 0.045); g.lineTo(0, 0.022); g.moveTo(-0.075, 0.018); g.bezierCurveTo(-0.06, -0.026, -0.012, -0.022, 0, 0.022); g.bezierCurveTo(0.012, -0.022, 0.06, -0.026, 0.075, 0.018); g.stroke(); }
    else { const deep = kind === 'PERSON' ? 0.052 : 0.075; g.beginPath(); g.moveTo(-wide, 0.012); g.quadraticCurveTo(0, -deep, wide, 0.012); g.stroke(); g.lineWidth = 0.014; for (const s of [-1, 1]) { g.beginPath(); g.moveTo((wide - 0.006) * s, 0.02); g.quadraticCurveTo((wide + 0.012) * s, 0.016, (wide + 0.012) * s, 0.0); g.stroke(); } if (kind === 'DINO') { g.fillStyle = '#ffffff'; for (const s of [-1, 1]) { g.beginPath(); g.moveTo(0.1 * s, -0.012); g.lineTo(0.082 * s, -0.052); g.lineTo(0.064 * s, -0.018); g.fill(); } } }
    g.restore(); if (this.teeth) this.teeth.visible = gape < 0.1 && f.sad < 0.4;
  }

  /** The robot thinks out loud on its screen: every mood has its own picture. */
  #screen(g, f, pulse) {
    const { ex, ey, ew, eh, my } = this.h, k = this.look.eyes === 'BIG' ? 1.22 : 1, w = ew * k, h = eh * k, on = this.glow, warm = '#ff7fae', mood = this.mood; g.fillStyle = g.strokeStyle = on; g.shadowColor = on; g.shadowBlur = 26; g.lineWidth = 0.034;
    const pill = (x, y, a, b, r = a) => { g.beginPath(); g.roundRect(x - a, y - b, a * 2, b * 2, min(r, a, b)); g.fill(); }, heart = (x, y, s) => { g.beginPath(); g.moveTo(x, y - s); g.bezierCurveTo(x - s * 1.7, y + s * 0.1, x - s * 0.95, y + s * 1.25, x, y + s * 0.45); g.bezierCurveTo(x + s * 0.95, y + s * 1.25, x + s * 1.7, y + s * 0.1, x, y - s); g.fill(); };
    const hearts = this.doing === 'love', stars = mood === 'win';
    for (const s of [-1, 1]) {
      const x = ex * s + f.x * 0.045, y = ey + f.y * 0.035; if (hearts) { g.fillStyle = g.shadowColor = warm; heart(x, y - 0.005, 0.078); g.fillStyle = g.shadowColor = on; continue; }
      if (stars) { g.beginPath(); for (let i = 0; i < 10; i++) { const a = i * PI / 5 + sin(this.time * 5) * 0.15, r = i % 2 ? 0.052 : 0.112; g[i ? 'lineTo' : 'moveTo'](x + sin(a) * r, y + cos(a) * r); } g.closePath(); g.fillStyle = g.shadowColor = '#ffe27a'; g.fill(); g.fillStyle = g.shadowColor = on; continue; }
      if (mood === 'oops') { g.beginPath(); g.moveTo(x - 0.05 * s, y + 0.065); g.lineTo(x + 0.045 * -s, y); g.moveTo(x + 0.055 * s, y + 0.065); g.lineTo(x - 0.045 * s, y); g.lineTo(x + 0.055 * s, y - 0.065); g.stroke(); continue; }
      if (f.joy > 0.5 || (this.doing === 'wink' && s > 0)) { g.beginPath(); g.moveTo(x - w, y - 0.03); g.quadraticCurveTo(x, y + 0.11, x + w, y - 0.03); g.stroke(); continue; }
      const open = f.open * (this.look.eyes === 'SLEEPY' ? 0.5 : 1); if (open < 0.2) { pill(x, y, w * 1.05, 0.015); continue; }
      if (mood === 'think') { pill(x, y + (s > 0 ? 0.02 : 0), w * 0.9, h * (s > 0 ? 0.85 : 0.5)); continue; }
      pill(x, y, w, h * open, w * 0.85); if (f.sad > 0.3) { g.save(); g.shadowBlur = 0; g.globalCompositeOperation = 'destination-out'; g.beginPath(); g.moveTo(x - 0.15, y + 0.2); g.lineTo(x + 0.15, y + 0.2); g.lineTo(x + 0.15, y + 0.045 - 0.065 * s); g.lineTo(x - 0.15, y + 0.045 + 0.065 * s); g.fill(); g.restore(); }
      else { g.save(); g.shadowBlur = 0; g.fillStyle = 'rgba(255,255,255,0.85)'; g.beginPath(); g.ellipse(x - w * 0.32, y + h * open * 0.45, w * 0.26, h * open * 0.2, 0, 0, 7); g.fill(); g.restore(); }
      if (this.look.eyes === 'GLASSES') { g.save(); g.lineWidth = 0.014; g.beginPath(); g.ellipse(ex * s, ey, 0.128, 0.132, 0, 0, 7); g.stroke(); g.restore(); }
    }
    if (this.look.eyes === 'GLASSES') { g.save(); g.lineWidth = 0.014; g.beginPath(); g.moveTo(-0.037, ey); g.lineTo(0.037, ey); g.stroke(); g.restore(); }
    // Little pink lights for cheeks.
    g.save(); g.fillStyle = g.shadowColor = warm; g.globalAlpha = 0.75; for (const s of [-1, 1]) for (const i of [-1, 0, 1]) pill((0.315 + i * 0.026) * s, -0.115, 0.0075, 0.02); g.restore();
    g.lineWidth = 0.026; if (mood === 'think') { for (let i = 0; i < 3; i++) { g.globalAlpha = Math.floor(pulse / 4) % 3 === i ? 1 : 0.35; pill((i - 1) * 0.062, my, 0.018, 0.018); } g.globalAlpha = 1; }
    else if (mood === 'oops') { g.beginPath(); for (let i = 0; i <= 6; i++) g[i ? 'lineTo' : 'moveTo']((i - 3) * 0.028, my + (i % 2 ? 0.018 : -0.018)); g.lineWidth = 0.02; g.stroke(); }
    else if (stars || (f.gape > 0.08 && this.talk <= 0)) { g.beginPath(); g.moveTo(-0.08, my + 0.035); g.lineTo(0.08, my + 0.035); g.bezierCurveTo(0.08, my - 0.07, -0.08, my - 0.07, -0.08, my + 0.035); g.closePath(); g.fill(); }
    else if (this.talk > 0 || f.gape > 0.08) for (let i = -3; i <= 3; i++) pill(i * 0.034, my, 0.0105, 0.012 + 0.05 * f.gape * abs(sin(i * 1.9 + this.time * 17)) * (1 - abs(i) * 0.16));
    else if (f.sad > 0.4) { g.beginPath(); g.moveTo(-0.055, my - 0.02); g.quadraticCurveTo(0, my + 0.035, 0.055, my - 0.02); g.stroke(); }
    else { g.beginPath(); g.moveTo(-0.062, my + 0.02); g.quadraticCurveTo(0, my - 0.05, 0.062, my + 0.02); g.stroke(); }
    // Scan lines, very faint.
    g.save(); g.shadowBlur = 0; g.globalCompositeOperation = 'destination-out'; g.fillStyle = 'rgba(0,0,0,0.16)'; for (let y = -0.3; y < 0.3; y += 0.014) g.fillRect(-0.5, y, 1, 0.004); g.restore();
  }

  // ---- Movement

  update(dt) {
    this.time += dt; this.since += dt; const t = this.time, s = this.since, ease = this.still ? () => 1 : (rate) => 1 - exp(-rate * dt), mood = this.mood, robot = this.robot;
    const joy = mood === 'win', gloom = mood === 'lose', think = mood === 'think', wave = mood === 'wave', listen = mood === 'listen', busy = this.hands.some(Boolean), run = this.speed;
    // Now and then it does something of its own accord.
    this.fidget -= dt; if (this.fidget < 0) { if (this.doing) { this.doing = null; this.fidget = 3 + Math.random() * 5; } else if (mood === 'idle' && !busy && this.talk <= 0 && !this.still) { const all = robot ? ['wink', 'love', 'tilt', 'bounce', 'around'] : ['wink', 'tilt', 'bounce', 'around']; this.doing = all[Math.floor(Math.random() * all.length)]; this.fidget = this.doing === 'wink' ? 0.55 : 1.5; this.length = this.fidget; } else this.fidget = 1; }
    if (busy || this.talk > 0) this.doing = null; const part = this.doing ? 1 - this.fidget / (this.length || 1) : 0, doing = (n) => (this.doing === n ? sin(clamp(part, 0, 1) * PI) : 0);
    this.blink -= dt; if (this.blink < 0) this.blink = 1.8 + Math.random() * 3.2; const shut = !this.still && this.blink < 0.12 || this.closed, f = this.feel;
    f.open += ((shut ? 0 : this.look.robe && !joy ? 0.5 : gloom ? 0.72 : mood === 'oops' ? 1 : 1) - f.open) * ease(38); f.joy = joy || (wave && s < 1.2 && !robot && false) || this.happy ? 1 : 0; f.sad += ((gloom ? 1 : 0) - f.sad) * ease(9); f.brow += ((joy || wave || mood === 'oops' ? 1 : listen ? 0.7 : this.talk > 0 ? 0.35 + 0.35 * sin(t * 4) : 0) - f.brow) * ease(12);
    this.talk = max(0, this.talk - dt); const gape = joy ? 1 : wave ? 0.75 : this.mouth !== undefined ? this.mouth : this.talk > 0 ? 0.2 + 0.7 * abs(sin(t * 11)) * (0.6 + 0.4 * sin(t * 3.7)) : mood === 'oops' ? 0.7 : 0; f.gape += (gape - f.gape) * ease(30);
    // Weight: breathing, hopping when it wins, sinking when it loses, and a bounce in every running step.
    const hop = this.still ? 0 : joy ? abs(sin(s * 6)) * (robot ? 0.2 : 0.17) * exp(-s * 0.22) : abs(sin(part * PI * 2)) * 0.07 * (this.doing === 'bounce' ? 1 : 0), squash = joy ? max(0, 0.07 - hop * 0.6) : 0, bob = abs(cos(this.stride)) * 0.075 * run;
    this.body.position.y = hop + bob - (gloom ? 0.05 * min(1, s * 2) : 0); this.body.scale.set(1 + squash - bob * 0.2, 1 + sin(t * 2.2) * 0.008 - squash + bob * 0.25, 1 + squash - bob * 0.2);
    const lean = busy ? 0.16 : think ? 0.04 : gloom ? 0.09 : listen ? 0.08 : run * 0.2; this.body.rotation.x += (lean - this.body.rotation.x) * ease(7); this.body.rotation.z += ((joy ? sin(s * 6) * 0.09 : think ? 0.05 : wave ? -0.06 : 0) + sin(this.stride) * 0.05 * run - this.body.rotation.z) * ease(9); this.body.rotation.y = -sin(this.stride) * 0.16 * run;
    this.legs.forEach((leg, i) => { const side = i ? 1 : -1, go = sin(this.stride) * side * run, up = max(0, cos(this.stride) * side) * run; leg.rotation.x = -go * 0.95 + (joy ? max(0, hop - 0.05) * 1.5 * side : 0); leg.position.y = (robot ? 0.38 : 0.36) + up * 0.1; leg.position.z = go * 0.08; });
    const act = this.act; if (act) {
      this.body.position.y = act.drop || 0; this.body.rotation.set(act.lean || 0, act.twist || 0, act.roll || 0);
      if (act.legs) this.legs.forEach((leg, i) => { const [x, z, y] = act.legs[i]; leg.rotation.set(x, 0, z * (i ? 1 : -1)); leg.position.y = (robot ? 0.38 : 0.36) + (y || 0); });
    }
    if (this.skirt) { const sits = act && act.drop < -0.2; this.skirt.scale.set(1, sits ? 0.5 : 1, sits ? 1.18 : 1); }
    if (this.flames.length) { const burn = (joy ? min(1, hop * 9) : 0) + this.stillFire * 1; this.flames.forEach((m, i) => { m.visible = burn > 0.08; m.scale.set(1, burn * (0.85 + 0.25 * sin(t * 47 + i * 2)), 1); }); }
    // Things that hang or stand on it lag behind its movement.
    const [px, vx, pz, vz] = this.sway, tx = -(this.head.rotation.y * 0.4) + sin(t * 2.1) * 0.05 + doing('tilt') * 0.35, tz = -(hop + bob) * 1.6 + this.body.rotation.x * 0.8; if (!this.still) { const nvx = vx + ((tx - px) * 130 - vx * 7) * dt, nvz = vz + ((tz - pz) * 130 - vz * 7) * dt; this.sway = [px + nvx * dt, nvx, pz + nvz * dt, nvz]; } else this.sway = [sin(this.stride) * 0.15 * run, 0, -0.35 * run, 0];
    if (this.antenna) { this.antenna.rotation.z = this.lean + this.sway[0]; this.antenna.rotation.x = this.sway[2]; } if (this.tail) this.tail.rotation.y = sin(t * 2.6) * 0.28 + sin(this.stride) * 0.25 * run; if (this.cape) { this.cape.rotation.x = 0.1 + sin(t * 1.9) * 0.03 + hop * 0.9 + run * (0.75 + 0.1 * sin(this.stride * 2)); } if (this.ears) this.ears.forEach((e, i) => { e.rotation.x = -0.1 + this.sway[2] * 0.6 - run * 0.35; e.rotation.z = this.sway[0] * 0.5 * (i ? 1 : -1); });
    if (this.lamp) this.lamp.emissiveIntensity = this.still ? 0.8 : 0.72 + 0.28 * sin(t * (joy ? 11 : think ? 8 : 3)); if (this.core) { const beat = 1 + 0.13 * max(0, sin(t * (joy ? 12 : 4.2))) ** 4; this.core.scale.set(beat, beat, 1); } this.spin.forEach((m) => { m.rotation.x = -0.25 + (listen ? 0.45 * sin(t * 7) : think ? 0.25 * sin(t * 4) : 0) + this.sway[2] * 0.4; });
    // The eyes get to what it's looking at first, and the head follows softly.
    this.root.updateWorldMatrix(true, true); const look = this.body.worldToLocal(this.gaze.clone()).sub(this.head.position), yaw = clamp(atan2(look.x, look.z) + (this.yaw || 0), -0.9, 0.9) + doing('around') * 0.55 * sin(part * PI * 2), pitch = clamp(-atan2(look.y, Math.hypot(look.x, look.z)), -0.95, 0.35) + (gloom ? 0.28 : 0) + (think ? -0.12 : 0) + (this.nod || 0);
    f.x = clamp((yaw - this.turn[0]) * 2.2 + (think ? 0.55 : 0), -1, 1); f.y = clamp(-(pitch - this.turn[1]) * 2.2 + (think ? 0.8 : 0), -1, 1); this.turn[0] += (yaw - this.turn[0]) * ease(7); this.turn[1] += (pitch - this.turn[1]) * ease(7); this.head.rotation.set(this.turn[1], this.turn[0], (think ? 0.14 : listen ? 0.17 : wave ? 0.1 : sin(t * 1.3) * 0.02) + doing('tilt') * 0.2, 'YXZ');
    this.arms.forEach((arm, i) => {
      const side = arm.side, swing = sin(this.stride) * side * run, target = act?.arms?.[i] ? V(...act.arms[i]) : this.hands[i] ? this.body.worldToLocal(this.hands[i].clone()) : this.aim && side === 1 ? V(0.34, 0.8, 0.62) : joy ? V(0.7 * side, 1.32 + sin(s * 12 + i) * 0.07, 0.1) : think && side === 1 ? V(0.17, 0.83 + sin(t * 3) * 0.012, 0.5) : wave && side === 1 ? V(0.76 + sin(s * 11) * 0.11, 1.2 - abs(sin(s * 11)) * 0.03, 0.16) : listen && side === 1 ? V(0.7, 1.2, 0.12)
        : mood === 'oops' ? V(0.42 * side, 0.94, 0.42) : gloom ? V(0.35 * side, 0.33, 0.1) : this.rest ? V(0.36 * side, this.rest[0], this.rest[1]) : V((robot ? 0.49 : 0.41) * side, (robot ? 0.44 : 0.46) + sin(t * 2.2 + i) * 0.01 + abs(swing) * 0.12 + run * 0.06, 0.09 + swing * 0.36);
      arm.at.lerp(target, this.hands[i] ? 1 : ease(10)); this.#reach(arm, arm.at);
    });
    this.#draw(); if (wave && s > 1.7) this.set('idle'); if (mood === 'oops' && s > 1.3) { this.set(this.after || 'idle'); this.after = null; }
  }
  /** Where a hand is now, in the world. */
  hand(i) { return this.body.localToWorld(this.arms[i].at.clone()); }
}
