// Pictures of the things the character uses on the home screen: a door, a window, a campfire and a butterfly. They're the same for every look, so they're taken once here and come with the app.
// Life.kt reads them in this order. The camera is the one in assets/game/sheet.js.
import * as T from './three.module.js';
import { studio } from './light.js';
const SIZE = [300, 350, 8, 6], TALL = 2.9, GROUND = 0.84, HIGH = 0.62, PI = Math.PI;
const mat = (color, rough = 0.5, more = {}) => new T.MeshPhysicalMaterial({ color, roughness: rough, clearcoat: 0.35, clearcoatRoughness: 0.4, ...more }), glow = (color, power = 1) => new T.MeshBasicMaterial({ color: new T.Color(color).multiplyScalar(power), side: T.DoubleSide });
const BLUE = '#3f7bff', DEEP = '#2b57c9', ORANGE = '#ff8a3d', CREAM = '#fff3dc', GOLD = '#ffc93c', WOOD = '#9a6238';

function slab(w, h, d, r, m, hole) {
  const s = new T.Shape(), box = (p, x, y, w, h, r) => { p.moveTo(x + r, y); p.lineTo(x + w - r, y); p.quadraticCurveTo(x + w, y, x + w, y + r); p.lineTo(x + w, y + h - r); p.quadraticCurveTo(x + w, y + h, x + w - r, y + h); p.lineTo(x + r, y + h); p.quadraticCurveTo(x, y + h, x, y + h - r); p.lineTo(x, y + r); p.quadraticCurveTo(x, y, x + r, y); };
  box(s, -w / 2, -h / 2, w, h, r); if (hole) { const p = new T.Path(); hole(p, box); s.holes.push(p); }
  const e = 0.018, g = new T.ExtrudeGeometry(s, { depth: d - e * 2, bevelEnabled: true, bevelSize: e, bevelThickness: e, bevelSegments: 5, curveSegments: 24 }); g.translate(0, 0, -d / 2 + e); const o = new T.Mesh(g, m); o.castShadow = o.receiveShadow = true; return o;
}
/** An arch, the shape of the doorway. */
function arch(p, w, h) { p.moveTo(-w / 2, 0); p.lineTo(w / 2, 0); p.lineTo(w / 2, h - w / 2); p.absarc(0, h - w / 2, w / 2, 0, PI, false); p.lineTo(-w / 2, 0); return p; }
function cut(shape, d, m, z = 0, e = 0.018) { const g = new T.ExtrudeGeometry(shape, { depth: d, bevelEnabled: e > 0, bevelSize: e, bevelThickness: e, bevelSegments: 5, curveSegments: 40 }); const o = new T.Mesh(g, m); o.position.z = z; o.castShadow = o.receiveShadow = true; return o; }
const at = (o, x, y, z) => { o.position.set(x, y, z); return o; };
const ball = (r, m, x, y, z, sx = 1, sy = 1, sz = 1) => { const o = at(new T.Mesh(new T.SphereGeometry(r, 32, 24), m), x, y, z); o.scale.set(sx, sy, sz); o.castShadow = o.receiveShadow = true; return o; };

/** The other side: a warm little room with stars, which hides where the character goes. */
function inside(w, h, shape) {
  const c = document.createElement('canvas'); c.width = 300; c.height = 500; const g = c.getContext('2d'), sky = g.createLinearGradient(0, 0, 0, 500); sky.addColorStop(0, '#2a1f6b'); sky.addColorStop(0.55, '#7b4fd0'); sky.addColorStop(1, '#ffb07a'); g.fillStyle = sky; g.fillRect(0, 0, 300, 500);
  let seed = 7; const dice = () => (seed = seed * 16807 % 2147483647) / 2147483647; for (let i = 0; i < 46; i++) { const x = dice() * 300, y = dice() * 330, r = 1 + dice() * 3; g.globalAlpha = 0.5 + dice() * 0.5; g.fillStyle = '#fff6d8'; g.beginPath(); for (let k = 0; k < 8; k++) { const a = k * PI / 4, q = k % 2 ? r * 0.45 : r * 1.7; g.lineTo(x + Math.cos(a) * q, y + Math.sin(a) * q); } g.fill(); }
  g.globalAlpha = 1; const map = new T.CanvasTexture(c); map.colorSpace = T.SRGBColorSpace; const geo = new T.ShapeGeometry(shape, 40), p = geo.attributes.position, uv = geo.attributes.uv; for (let i = 0; i < p.count; i++) uv.setXY(i, p.getX(i) / w + 0.5, p.getY(i) / h); return new T.Mesh(geo, new T.MeshBasicMaterial({ map, toneMapped: false }));
}

const DW = 1.02, DH = 2.02;
const door = {
  back() { const g = new T.Group(); g.add(at(inside(DW, DH, arch(new T.Shape(), DW, DH)), 0, 0, -0.06)); return g; },
  frame() { const g = new T.Group(), s = arch(new T.Shape(), DW + 0.3, DH + 0.15); s.holes.push(arch(new T.Path(), DW, DH)); g.add(cut(s, 0.16, mat(ORANGE, 0.45), -0.08, 0.025)); g.add(at(slab(DW + 0.5, 0.07, 0.42, 0.03, mat(CREAM, 0.6)), 0, 0.02, 0.1)); g.add(ball(0.085, mat(GOLD, 0.25, { metalness: 0.3 }), 0, DH + 0.1, 0.12, 1, 1, 0.5)); return g; },
  leaf(angle) {
    const g = new T.Group(), swing = new T.Group(); swing.position.set(-DW / 2, 0, 0.06); swing.rotation.y = -angle; g.add(swing); const w = DW - 0.02, h = DH - 0.01, s = arch(new T.Shape(), w, h), eye = new T.Path(); eye.absarc(0, h - w / 2 - 0.04, 0.19, 0, 2 * PI); s.holes.push(eye);
    const leaf = cut(s, 0.05, mat(BLUE, 0.5), 0, 0.016); leaf.position.x = w / 2; swing.add(leaf); const add = (o) => { o.position.x += w / 2; swing.add(o); return o; };
    for (const z of [0.075, -0.02]) { const ring = at(new T.Mesh(new T.TorusGeometry(0.2, 0.035, 14, 48), mat(CREAM, 0.4)), 0, h - w / 2 - 0.04, z); ring.castShadow = true; add(ring); }
    add(at(new T.Mesh(new T.CircleGeometry(0.19, 40), mat('#ffe59a', 0.2, { emissive: '#ffd257', emissiveIntensity: 0.7, side: T.DoubleSide })), 0, h - w / 2 - 0.04, 0.03));
    for (const x of [-0.21, 0.21]) add(at(slab(0.3, 0.72, 0.04, 0.05, mat(DEEP, 0.5)), x, 0.62, 0.075)); add(ball(0.06, mat(GOLD, 0.2, { metalness: 0.4 }), w / 2 - 0.12, 0.98, 0.13)); add(ball(0.06, mat(GOLD, 0.2, { metalness: 0.4 }), w / 2 - 0.12, 0.98, -0.07));
    for (const y of [0.35, 1.35]) { const hinge = at(new T.Mesh(new T.CylinderGeometry(0.03, 0.03, 0.14, 16), mat(GOLD, 0.3, { metalness: 0.4 })), 0, y, 0.03); swing.add(hinge); } return g;
  },
};

// The window hangs in the air. Its sill is WY above the ground.
const WW = 1.3, WH = 1.2, WY = 0.75;
const pane = {
  shape(w = WW, h = WH) { const s = new T.Shape(); s.moveTo(-w / 2, 0); s.lineTo(w / 2, 0); s.lineTo(w / 2, h * 0.72); s.quadraticCurveTo(w / 2, h, 0, h); s.quadraticCurveTo(-w / 2, h, -w / 2, h * 0.72); s.lineTo(-w / 2, 0); return s; },
  back() { const g = new T.Group(); g.add(at(inside(WW, WH * 1.7, pane.shape()), 0, WY, -0.08)); return g; },
  frame() {
    const g = new T.Group(), s = pane.shape(WW + 0.26, WH + 0.14), p = new T.Path(); p.curves = pane.shape().curves; s.holes.push(p); g.add(at(cut(s, 0.14, mat(ORANGE, 0.45), -0.08, 0.025), 0, WY, -0.08));
    g.add(at(slab(WW + 0.46, 0.1, 0.34, 0.045, mat(CREAM, 0.55)), 0, WY - 0.03, 0.12)); // A flower box under the sill.
    g.add(at(slab(WW * 0.86, 0.17, 0.2, 0.06, mat(WOOD, 0.8)), 0, WY - 0.2, 0.2)); let k = 0; for (let x = -0.46; x <= 0.47; x += 0.184) { const y = WY - 0.09 + (k % 2) * 0.02; for (let i = 0; i < 3; i++) g.add(ball(0.055, mat('#3dbb6b', 0.7), x + (i - 1) * 0.055, y - 0.01, 0.27, 1, 0.7, 0.8)); const c = ['#ff7eb6', '#ffc93c', '#ffffff'][k++ % 3]; for (let i = 0; i < 5; i++) { const a = i * 2 * PI / 5; g.add(ball(0.03, mat(c, 0.6), x + Math.cos(a) * 0.036, y + 0.05 + Math.sin(a) * 0.036, 0.31, 1, 1, 0.6)); } g.add(ball(0.022, mat('#ff9a2e', 0.5), x, y + 0.05, 0.33)); } return g;
  },
  sashes(angle) {
    const g = new T.Group(); for (const side of [-1, 1]) { const swing = new T.Group(); swing.position.set(side * WW / 2, WY + 0.02, 0.06); swing.rotation.y = side * angle; g.add(swing); const w = WW / 2 - 0.015, h = WH, s = new T.Shape(), curve = (p, i) => { const a = i, b = w - i, top = (x) => { const u = 1 - x / (WW / 2); let t = 0.5; for (let n = 0; n < 24; n++) { const X = 1 - 2 * 0 - (1 - t) ** 0 * 0 - ((1 - t) ** 2 + 2 * (1 - t) * t); t += X < 1 - u - 0 ? 0 : 0; } return h * (0.72 + 0.28 * Math.sqrt(Math.max(0, 1 - (1 - x / (WW / 2)) ** 2.2))) - i; }; p.moveTo(-side * a, i); p.lineTo(-side * b, i); for (let n = 0; n <= 20; n++) { const x = b + (a - b) * n / 20; p.lineTo(-side * x, top(x)); } p.lineTo(-side * a, i); return p; };
      curve(s, 0); s.holes.push(curve(new T.Path(), 0.085)); swing.add(cut(s, 0.04, mat(CREAM, 0.45), 0, 0.012)); swing.add(at(cut(curve(new T.Shape(), 0.08), 0.004, new T.MeshPhysicalMaterial({ color: '#bfe6ff', roughness: 0.05, transparent: true, opacity: 0.42, side: T.DoubleSide }), 0.02, 0), 0, 0, 0.015)); swing.add(at(slab(0.035, h * 0.86, 0.04, 0.012, mat(CREAM, 0.45)), -side * w / 2, h * 0.47, 0.02)); swing.add(at(slab(w - 0.06, 0.035, 0.04, 0.012, mat(CREAM, 0.45)), -side * w / 2, h * 0.45, 0.02)); swing.add(ball(0.035, mat(GOLD, 0.25, { metalness: 0.4 }), -side * (w - 0.045), h * 0.4, 0.08)); } return g;
  },
};

function logs() {
  const g = new T.Group(); for (let i = 0; i < 10; i++) { const a = i * PI / 5 + 0.2, r = 0.1 + (i * 7 % 4) * 0.01; g.add(ball(r, mat(['#9aa0b4', '#7f869c', '#b0b4c4'][i % 3], 0.9, { clearcoat: 0 }), Math.cos(a) * 0.43, 0.055, Math.sin(a) * 0.43, 1.15, 0.8, 1)); }
  for (let i = 0; i < 5; i++) { const a = i * 2 * PI / 5 + 0.5, o = new T.Group(), bark = new T.Mesh(new T.CylinderGeometry(0.062, 0.072, 0.56, 18), mat(['#7a4a2b', '#8c5733'][i % 2], 0.9, { clearcoat: 0 })), end = new T.Mesh(new T.CylinderGeometry(0.052, 0.052, 0.566, 18), mat('#e6bd8a', 0.8)); bark.castShadow = true; o.add(bark, end); o.position.set(Math.cos(a) * 0.16, 0.2, Math.sin(a) * 0.16); o.quaternion.setFromUnitVectors(new T.Vector3(0, 1, 0), new T.Vector3(-Math.cos(a) * 0.62, 0.75, -Math.sin(a) * 0.62).normalize()); g.add(o); } return g;
}
function flame(t) {
  const g = new T.Group(), tongue = (x, z, high, wide, color, power, k) => { const n = 26, pts = []; for (let i = 0; i <= n; i++) { const u = i / n; pts.push(new T.Vector2(wide * Math.sin(PI * Math.min(1, u ** 0.62)) * (1 - u * 0.25) + 0.0005, u * high)); } const geo = new T.LatheGeometry(pts, 28), p = geo.attributes.position; for (let i = 0; i < p.count; i++) { const u = p.getY(i) / high; p.setX(i, p.getX(i) + Math.sin(u * 4.5 - t * 2 * PI + k) * 0.075 * u * (0.6 + u)); p.setZ(i, p.getZ(i) + Math.cos(u * 4 - t * 2 * PI + k * 2) * 0.04 * u); } g.add(at(new T.Mesh(geo, new T.MeshBasicMaterial({ color: new T.Color(color).multiplyScalar(power), toneMapped: false })), x, 0.12, z)); }, b = (k) => 1 + 0.12 * Math.sin(t * 2 * PI + k);
  tongue(0, -0.06, 0.98 * b(0), 0.25, '#ff5a1f', 1, 0); tongue(-0.17, 0, 0.62 * b(2), 0.15, '#ff6b22', 1, 2); tongue(0.18, -0.01, 0.7 * b(4), 0.15, '#ff6b22', 1, 4); tongue(0, 0.13, 0.7 * b(1), 0.185, '#ffa62b', 1, 0.6); tongue(-0.1, 0.17, 0.42 * b(3), 0.1, '#ffb52e', 1, 3); tongue(0.02, 0.26, 0.42 * b(5), 0.12, '#fff0a0', 1, 1); return g;
}
function butterfly(open) {
  const g = new T.Group(), one = new T.Group(); one.position.set(0, 0.62, 0); one.scale.setScalar(1.5); g.add(one); one.rotation.set(0.65, 0.5, 0); one.add(ball(0.035, mat('#3b2a52', 0.5), 0, 0, 0, 0.8, 0.8, 4)); one.add(ball(0.045, mat('#3b2a52', 0.5), 0, 0.01, 0.15));
  for (const s of [-1, 1]) { const w = new T.Group(); w.rotation.z = s * open; one.add(w); const wing = (r, l, x, z, turn, c, y) => { const m = new T.Mesh(new T.SphereGeometry(1, 30, 16), mat(c, 0.4)); m.scale.set(r, 0.012, l); m.position.set(s * x, y, z); m.rotation.y = s * turn; w.add(m); }; wing(0.17, 0.21, 0.17, 0.08, 0.7, '#ff7eb6', 0); wing(0.1, 0.13, 0.18, 0.09, 0.7, '#ffd0e6', 0.012); wing(0.12, 0.15, 0.13, -0.13, -0.6, '#9b6bff', 0); wing(0.06, 0.08, 0.13, -0.13, -0.6, '#ffc93c', 0.012); const feel = ball(0.008, mat('#3b2a52'), s * 0.03, 0.05, 0.21, 1, 1, 5); feel.rotation.x = -0.7; one.add(feel); one.add(ball(0.014, mat('#3b2a52'), s * 0.035, 0.08, 0.25)); } return g;
}
function seat() { const g = new T.Group(), o = new T.Mesh(new T.CylinderGeometry(0.17, 0.17, 1.05, 40), mat('#7a4a2b', 0.9, { clearcoat: 0 })); o.rotation.z = PI / 2; o.position.set(0, 0.17, 0); o.castShadow = o.receiveShadow = true; g.add(o); for (const s of [-1, 1]) for (const [r, c, d] of [[0.15, '#e6bd8a', 0.003], [0.105, '#cf9a62', 0.006], [0.085, '#e6bd8a', 0.009], [0.04, '#cf9a62', 0.012]]) { const m = new T.Mesh(new T.CircleGeometry(r, 40), mat(c, 0.85, { clearcoat: 0 })); m.rotation.y = s * PI / 2; m.position.set(s * (0.525 + d), 0.17, 0); g.add(m); } return g; }

/** A flower, from a sprout to full bloom. */
function flower(n) { const g = new T.Group(), high = [0.12, 0.3, 0.5, 0.62][n]; g.add(ball(0.2, mat('#7a4a2b', 0.95, { clearcoat: 0 }), 0, 0, 0, 1.2, 0.28, 0.9)); const stem = at(new T.Mesh(new T.CylinderGeometry(0.018, 0.024, high, 12), mat('#3dbb6b', 0.6)), 0, high / 2, 0); stem.castShadow = true; g.add(stem); for (const s of [-1, 1]) { const l = ball(0.1, mat('#52cf7d', 0.55), s * 0.1, n ? high * 0.4 : high, 0.02, 1, 0.22, 0.5); l.rotation.z = s * 0.5; g.add(l); } if (n === 2) g.add(ball(0.085, mat('#ff7eb6', 0.5), 0, high + 0.05, 0, 0.8, 1.25, 0.8)); if (n === 3) { for (let i = 0; i < 8; i++) { const a = i * PI / 4, m = ball(0.095, mat(i % 2 ? '#ff7eb6' : '#ff94c4', 0.5), Math.cos(a) * 0.14, high + 0.06 + Math.sin(a) * 0.14, 0.03, 1, 0.68, 0.4); m.rotation.z = a; g.add(m); } g.add(ball(0.09, mat(GOLD, 0.6), 0, high + 0.06, 0.07, 1, 1, 0.6)); } return g; }
function telescope() { const g = new T.Group(), tube = new T.Group(); for (let i = 0; i < 3; i++) { const a = i * 2 * PI / 3 + 0.5, leg = new T.Mesh(new T.CylinderGeometry(0.02, 0.026, 0.86, 12), mat(WOOD, 0.7)); leg.position.set(Math.cos(a) * 0.14, 0.4, Math.sin(a) * 0.14); leg.quaternion.setFromUnitVectors(new T.Vector3(0, 1, 0), new T.Vector3(-Math.cos(a) * 0.3, 0.8, -Math.sin(a) * 0.3).normalize()); leg.castShadow = true; g.add(leg); } tube.position.set(0, 0.86, 0); tube.rotation.z = -1.05; g.add(tube); const cyl = (r, q, h, c, y) => { const m = at(new T.Mesh(new T.CylinderGeometry(r, q, h, 32), mat(c, 0.35)), 0, y, 0); m.castShadow = true; tube.add(m); }; cyl(0.115, 0.095, 0.5, BLUE, 0.18); cyl(0.13, 0.13, 0.07, GOLD, 0.44); cyl(0.07, 0.07, 0.26, CREAM, -0.18); cyl(0.05, 0.05, 0.08, GOLD, -0.34); return g; }
function pond() { const g = new T.Group(), water = ball(0.62, new T.MeshPhysicalMaterial({ color: '#4fc3f0', roughness: 0.08, clearcoat: 1 }), 0, 0, 0, 1, 0.05, 0.72); water.castShadow = false; g.add(water); for (let i = 0; i < 17; i++) { const a = i * 2 * PI / 17; g.add(ball(0.085 + (i * 5 % 3) * 0.015, mat(['#9aa0b4', '#b0b4c4', '#868da3'][i % 3], 0.9, { clearcoat: 0 }), Math.cos(a) * 0.64, 0.03, Math.sin(a) * 0.47, 1.1, 0.7, 1)); } for (const [x, z, r] of [[-0.3, -0.12, 0.12], [0.28, -0.2, 0.09]]) g.add(ball(r, mat('#3dbb6b', 0.6), x, 0.035, z, 1, 0.1, 0.8)); g.add(ball(0.045, mat('#ff7eb6', 0.5), -0.3, 0.08, -0.12)); g.add(ball(0.05, mat('#ef4b4b', 0.3), 0, 0.06, 0.06)); g.add(ball(0.05, mat('#ffffff', 0.3), 0, 0.04, 0.06, 1.02, 0.6, 1.02)); return g; }
function glider(tip) { const g = new T.Group(), o = new T.Group(), f = new T.BufferGeometry(); f.setAttribute('position', new T.Float32BufferAttribute([0, 0, 0.42, -0.27, 0.08, -0.28, 0, 0, -0.28, 0, 0, 0.42, 0, 0, -0.28, 0.27, 0.08, -0.28, 0, 0, 0.42, 0, 0, -0.28, 0, -0.14, -0.26], 3)); f.computeVertexNormals(); const m = new T.Mesh(f, mat('#ffffff', 0.8, { side: T.DoubleSide, clearcoat: 0 })); o.add(m); o.position.y = 0.6; o.rotation.set(-0.15, PI / 2, tip, 'YXZ'); g.add(o); return g; }
/** A friendly charger. lit: how many of its bars glow. */
function charger(lit) { const g = new T.Group(), box = (w, h, d, c, x, y, z, r = 0.06, more) => g.add(at(slab(w, h, d, r, mat(c, 0.4, more)), x, y, z)); box(0.52, 0.8, 0.34, '#fff6e8', 0, 0.42, 0, 0.12); box(0.22, 0.1, 0.2, GOLD, 0, 0.86, 0, 0.04); box(0.4, 0.64, 0.04, '#2b2f3a', 0, 0.42, 0.18, 0.08); for (let i = 0; i < 4; i++) box(0.29, 0.1, 0.03, i < lit ? '#5dea8a' : '#4a5064', 0, 0.19 + i * 0.15, 0.215, 0.035, i < lit ? { emissive: '#3ddb70', emissiveIntensity: 0.7 } : {}); for (const s of [-1, 1]) g.add(ball(0.05, mat('#2b2f3a', 0.4), s * 0.27, 0.42, 0.02, 0.5, 1, 1)); return g; }
function cloud(dark) { const g = new T.Group(); for (const [x, y, r] of [[0, 0, 0.3], [-0.32, -0.06, 0.22], [0.33, -0.05, 0.23], [-0.14, 0.14, 0.24], [0.17, 0.15, 0.22]]) g.add(ball(r, mat(dark ? '#9fabc8' : '#ffffff', 0.95, { clearcoat: 0 }), x, 1 + y, 0, 1, 0.85, 0.8)); return g; }

/** A pillow fort: a blanket over two stacks of pillows, with little lights. The character sits between the two halves. */
const fort = {
  pillow(x, y, z, c, turn = 0, w = 0.3) { const o = ball(1, mat(c, 0.85, { clearcoat: 0 }), x, y, z), p = o.geometry.attributes.position; for (let i = 0; i < p.count; i++) { const f = (v) => Math.sign(v) * Math.abs(v) ** 0.6; p.setXYZ(i, f(p.getX(i)), p.getY(i), f(p.getZ(i))); } o.geometry.computeVertexNormals(); o.scale.set(w, 0.13, 0.26); o.rotation.y = turn; return o; },
  tent(w, h) { const s = new T.Shape(); s.moveTo(-w / 2, 0); s.quadraticCurveTo(-w * 0.44, h * 0.72, 0, h); s.quadraticCurveTo(w * 0.44, h * 0.72, w / 2, 0); s.lineTo(-w / 2, 0); return s; },
  arch(w, h, v, k) { const s = new T.Shape(); s.moveTo(-w / 2, 0); s.quadraticCurveTo(-w * 0.44, h * 0.72, 0, h); s.quadraticCurveTo(w * 0.44, h * 0.72, w / 2, 0); s.lineTo(v / 2, 0); s.quadraticCurveTo(v * 0.46, k * 0.86, 0, k); s.quadraticCurveTo(-v * 0.46, k * 0.86, -v / 2, 0); s.lineTo(-w / 2, 0); return s; },
  back() { const g = new T.Group(); g.add(at(new T.Mesh(new T.ShapeGeometry(fort.tent(1.8, 1.72), 40), new T.MeshBasicMaterial({ color: '#4a3580', toneMapped: false })), 0, 0, -0.35)); for (const [x, c] of [[-0.42, '#ff7eb6'], [0.05, '#ffc93c'], [0.46, '#6cc8f5']]) { const o = fort.pillow(x, 0.3, -0.25, c); o.rotation.x = 1.1; g.add(o); } g.add(ball(1, mat('#ffb38a', 0.95, { clearcoat: 0 }), 0, 0.0, 0.05, 0.85, 0.05, 0.45)); return g; },
  front() {
    const g = new T.Group(), s = fort.arch(2.06, 2.0, 1.46, 1.62); const cloth = cut(s, 0.4, mat('#8f7bff', 0.9, { clearcoat: 0 }), -0.32, 0.05); g.add(cloth);
    g.add(cut(fort.arch(1.6, 1.74, 1.46, 1.62), 0.06, mat('#fff3dc', 0.8, { clearcoat: 0 }), 0.1, 0.02));
    for (const side of [-1, 1]) for (const [i, c] of ['#ff7eb6', '#ffc93c', '#6cc8f5'].entries()) g.add(fort.pillow(side * (0.86 - i * 0.035), 0.12 + i * 0.22, 0.2, side > 0 ? c : ['#6cc8f5', '#7ddc9a', '#ff8a3d'][i], side * i * 0.12, 0.25));
    for (let i = 0; i < 9; i++) { const u = i / 8 * 2 - 1, y = 1.86 * (1 - Math.abs(u) ** 1.7), x = u * 0.88; if (y < 0.75) continue; g.add(at(new T.Mesh(new T.SphereGeometry(0.045, 20, 14), glow(['#ffe28a', '#ffb0d0', '#a8ecff'][i % 3], 1.25)), x, y - 0.03, 0.24)); }
    g.add(ball(0.09, mat('#ffc93c', 0.4), 0, 2.03, -0.08)); return g;
  },
};

export function props() {
  const canvas = document.createElement('canvas'), renderer = new T.WebGLRenderer({ canvas, antialias: true, alpha: true, preserveDrawingBuffer: true }), scene = new T.Scene(); studio(renderer, scene, 2.4, 2048); renderer.setPixelRatio(1); renderer.setSize(SIZE[0] * 2, SIZE[1] * 2, false);
  const wide = TALL * SIZE[0] / SIZE[1] / 2, camera = new T.OrthographicCamera(-wide, wide, TALL * GROUND, -TALL * (1 - GROUND), 0.1, 40); camera.position.set(0, Math.sin(HIGH), Math.cos(HIGH)).multiplyScalar(12); camera.lookAt(0, 0, 0);
  const out = document.createElement('canvas'); out.width = SIZE[0] * SIZE[2]; out.height = SIZE[1] * SIZE[3]; const pen = out.getContext('2d'); pen.imageSmoothingQuality = 'high';
  const fires = [0, 1, 2, 3, 4, 5].map((i) => () => { const g = logs(); g.add(flame(i / 6)); const l = new T.PointLight('#ff9a3d', 2.4, 3); l.position.set(0, 0.5, 0.2); g.add(l); return g; });
  const all = [door.back, door.frame, ...[0, 0.35, 0.75, 1.15, 1.5, 1.8].map((a) => () => door.leaf(a)), pane.back, pane.frame, ...[0, 0.45, 0.95, 1.45, 1.9].map((a) => () => pane.sashes(a)), ...fires, logs, ...[-0.15, 0.35, 0.8, 1.2].map((a) => () => butterfly(a)), seat, ...[0, 1, 2, 3].map((n) => () => flower(n)), telescope, pond, () => glider(0), () => glider(0.4), ...[0, 1, 2, 3, 4].map((n) => () => charger(n)), () => cloud(false), () => cloud(true), fort.back, fort.front];
  all.forEach((make, i) => { const g = make(); if (i < 8) g.position.set(0, 0.45 * Math.cos(HIGH), -0.45 * Math.sin(HIGH)); scene.add(g); renderer.render(scene, camera); pen.drawImage(canvas, (i % SIZE[2]) * SIZE[0], Math.floor(i / SIZE[2]) * SIZE[1], SIZE[0], SIZE[1]); scene.remove(g); }); return out;
}
