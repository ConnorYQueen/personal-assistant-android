// Photographs the character from above, in every pose it needs over other apps. The app plays the pictures back, which costs the phone far less than drawing in 3D over whatever the owner is doing.
// Sprites in Buddy.kt reads these in the same order, so change both together.
import * as T from './three.module.js';
import { Character } from './character.js';
import { studio } from './light.js';

export const STILL = [300, 350, 8, 7], RUN = [192, 224, 12, 8], ACT = [300, 350, 8, 8], TURNS = 12, STEPS = 8;
const TALL = 2.9, GROUND = 0.84, HIGH = 0.62;

const max = Math.max;
// What it does on the home screen. Life.kt reads these in the same order. Turns count in twelfths, so 3 faces right.
const SIT = { drop: -0.25, legs: [[-1.42, 0.2], [-1.42, 0.2]] }, LEAN = { drop: -0.25, lean: 0.05, legs: [[-1.32, 0.16], [-1.05, 0.12]] };
const roast = (held, more) => ({ turn: 2, held, act: { ...LEAN, arms: [[-0.3, 0.42, 0.3], [0.2, 0.56, 0.52]] }, ...more }), dance = (k) => { const s = Math.sin(k * Math.PI / 3), c = Math.cos(k * Math.PI / 3); return { up: 1, yaw: s * 0.3, mouth: c > 0 ? 0.6 : 0.2, act: { drop: Math.abs(s) * 0.07, roll: s * 0.16, twist: s * 0.35, legs: [[-0.1 - max(0, s) * 0.5, 0.15 + max(0, s) * 0.35, max(0, s) * 0.12], [-0.1 - max(0, -s) * 0.5, 0.15 + max(0, -s) * 0.35, max(0, -s) * 0.12]], arms: [[-0.62, 0.95 + s * 0.42, 0.2], [0.62, 0.95 - s * 0.42, 0.2]] } }; };
export const ACTS = [
  { act: SIT }, { act: SIT, closed: 1 }, { act: SIT, up: 1 }, { act: { ...SIT, lean: 0.12 }, closed: 1, nod: 0.35 },
  roast('white'), roast('white', { closed: 1 }), roast('gold'), roast('black', { mood: 'oops' }),
  { turn: 1, held: 'bite', mouth: 0.9, act: { ...LEAN, arms: [[-0.3, 0.42, 0.3], [0.13, 0.99, 0.56]] } }, { turn: 1, up: 1, closed: 1, mouth: 0.3, act: { ...LEAN, arms: [[-0.12, 0.78, 0.42], [0.12, 0.78, 0.42]] } },
  { turn: 3, act: { lean: 0.12, twist: 0.35, legs: [[0.12, 0.05], [1.0, 0.05, 0.06]], arms: [[-0.45, 0.72, 0.35], [0.45, 0.6, -0.3]] } }, { turn: 3, mouth: 0.7, act: { lean: -0.24, twist: -0.25, legs: [[0.16, 0.05], [-1.35, 0.05, 0.1]], arms: [[-0.5, 0.85, -0.25], [0.5, 0.95, 0.35]] } }, { turn: 3, mouth: 0.4, act: { lean: -0.1, twist: -0.1, legs: [[0.08, 0.05], [-0.7, 0.05, 0.05]], arms: [[-0.5, 0.7, 0], [0.5, 0.8, 0.2]] } }, { turn: 3 },
  { up: 1, mouth: 0.35, act: { lean: 0.12, legs: [[0, 0.05], [0, 0.05]], arms: [[-0.4, 0.86, 0.46], [0.4, 0.86, 0.46]] } }, { up: 1, mouth: 0.5, act: { lean: 0.2, roll: -0.2, legs: [[0, 0.1], [-1.25, 0.75, 0.22]], arms: [[-0.42, 0.72, 0.5], [0.4, 0.72, 0.5]] } }, { up: 1, mouth: 0.3, act: { drop: -0.16, lean: 0.24, legs: [[-0.95, 0.42, 0.06], [-0.95, 0.42, 0.06]], arms: [[-0.3, 0.42, 0.52], [0.3, 0.42, 0.52]] } }, { up: 1, mouth: 1, act: { lean: -0.05, legs: [[-0.5, 0.45, 0.06], [0.35, 0.45, 0.06]], arms: [[-0.72, 1.3, 0.15], [0.72, 1.3, 0.15]] } },
  ...[0, 1, 2, 3, 4, 5].map(dance),
  { turn: 1, held: 'wand', mouth: 0.3, act: { lean: -0.04, arms: [null, [0.14, 1.02, 0.66]] } }, { turn: 1, held: 'wand', mouth: 0.12, closed: 1, act: { lean: 0.14, arms: [null, [0.14, 1.02, 0.7]] } },
  { up: 1, mouth: 0.6, act: { roll: 0.08, legs: [[0, 0.06], [-0.3, 0.2, 0.08]], arms: [[-0.4, 0.55, 0.2], [0.42, 1.55, 0.35]] } }, { up: 1, mouth: 0.8, act: { legs: [[-0.15, 0.2], [0.15, 0.2]], arms: [[-0.2, 1.62, 0.42], [0.2, 1.62, 0.42]] } },
  { turn: 6, act: { lean: 0.08, arms: [null, [0.36, 0.78, 0.6]] } }, { turn: 5, up: 1, mouth: 0.6, act: { twist: 0.4, arms: [null, [0.72, 1.3, 0.05]] } },
  { up: 1, mood: 'oops', act: { roll: 0.14, legs: [[0, 0.05], [-1.2, 0.35, 0.12]], arms: [[-0.6, 1.0, 0.15], [0.32, 0.46, 0.5]] } }, { up: 1, closed: 1, mouth: 1, act: { ...SIT, lean: -0.12, arms: [[-0.2, 0.6, 0.38], [0.2, 0.6, 0.38]] } },
  { turn: 3, act: { drop: 0.2, twist: 0.5, legs: [[0.12, 0.05], [0.75, 0.05, 0]], arms: [[-0.62, 0.8, 0.1], [0.62, 0.75, 0.15]] }, held: 'board' }, { turn: 3, mouth: 0.8, act: { drop: 0.12, lean: 0.16, twist: 0.9, legs: [[-0.55, 0.22, 0.05], [0.1, 0.3, 0.05]], arms: [[-0.72, 0.95, 0], [0.7, 0.85, 0.15]] }, held: 'board' },
  { turn: 2, held: 'plane', act: { lean: -0.1, twist: -0.4, legs: [[0.25, 0.05], [-0.25, 0.05]], arms: [[-0.45, 0.8, 0.3], [0.5, 1.2, -0.05]] } }, { turn: 2, mouth: 0.6, act: { lean: 0.2, twist: 0.3, legs: [[-0.35, 0.05], [0.4, 0.05]], arms: [[-0.45, 0.5, -0.2], [0.3, 1.1, 0.68]] } },
  { turn: 2, held: 'rod', act: { ...LEAN, arms: [[0.02, 0.5, 0.42], [0.2, 0.56, 0.5]] } }, { turn: 2, held: 'tug', mouth: 0.6, act: { ...LEAN, lean: -0.22, arms: [[0.02, 0.62, 0.42], [0.2, 0.7, 0.46]] } }, { up: 1, held: 'fish', mouth: 1, act: { roll: 0.05, arms: [[-0.5, 0.85, 0.25], [0.45, 1.2, 0.4]] } },
  { turn: 2, held: 'can', act: { lean: 0.1, arms: [[-0.42, 0.5, 0.2], [0.22, 0.74, 0.58]] } }, { turn: 2, held: 'pour', act: { lean: 0.16, arms: [[-0.42, 0.55, 0.15], [0.22, 0.86, 0.6]] } },
  { turn: 2, act: { lean: 0.18, arms: [[-0.05, 0.92, 0.6], [0.22, 0.9, 0.62]] } }, { turn: 1, mouth: 0.7, act: { lean: -0.14, arms: [[-0.42, 0.45, 0.15], [0.34, 1.42, 0.42]] } },
  { up: 1, held: 'mug', act: { arms: [[-0.12, 0.72, 0.46], [0.12, 0.72, 0.46]] } }, { up: 1, held: 'mug', closed: 1, act: { lean: -0.06, arms: [[-0.1, 0.92, 0.54], [0.1, 0.92, 0.54]] } },
  { held: 'umbrella', act: { arms: [null, [0.56, 1.12, -0.2]] } }, { up: 1, held: 'umbrella', mouth: 0.4, act: { roll: -0.06, arms: [[-0.62, 0.88, 0.3], [0.56, 1.18, -0.2]] } },
  { mood: 'lose', since: 1, act: { drop: -0.03, lean: 0.24, legs: [[0, 0.04], [0, 0.04]], arms: [[-0.33, 0.28, 0.22], [0.33, 0.28, 0.22]] } }, { closed: 1, mouth: 1, nod: -0.25, act: { lean: -0.08, arms: [[-0.4, 0.42, 0.12], [0.12, 0.98, 0.52]] } }, { turn: 2, held: 'plug', act: { lean: 0.2, arms: [[-0.4, 0.45, 0.1], [0.22, 0.6, 0.66]] } }, { closed: 1, nod: 0.25, act: { ...SIT, arms: [[-0.16, 0.42, 0.36], [0.16, 0.42, 0.36]] } },
  { up: 1, closed: 1, mouth: 1, act: { lean: -0.1, arms: [[-0.52, 1.5, 0.05], [0.52, 1.5, 0.05]] } }, { up: 1, closed: 1, act: { roll: 0.06, arms: [null, [0.2, 1.24, 0.5]] } }, { up: 1, held: 'teddy', act: { roll: -0.05, arms: [[-0.05, 0.62, 0.42], [0.22, 0.58, 0.42]] } }, { up: 1, held: 'teddy', closed: 1, act: { roll: 0.1, arms: [[-0.05, 0.66, 0.42], [0.22, 0.62, 0.42]] } },
  { up: 1, mouth: 0.8, act: { roll: 0.1, legs: [[-0.7, 0.2, 0.05], [0.35, 0.2]], arms: [[0.0, 1.72, 0.3], [0.03, 1.52, 0.42]] } }, { turn: 3, mouth: 0.9, act: { lean: -0.3, legs: [[-1.0, 0.12], [-0.6, 0.12]], arms: [[-0.06, 1.62, 0.5], [0.06, 1.46, 0.5]] } }, { turn: 6, act: { lean: -0.32, legs: [[-1.15, 0.28], [-0.8, 0.28]], arms: [[-0.03, 1.4, 0.46], [0.1, 0.62, 0.42]] } },
  { held: 'book', act: { ...SIT, arms: [[-0.17, 0.62, 0.46], [0.17, 0.62, 0.46]] } }, { up: 1, held: 'glass', mouth: 0.6, act: { roll: 0.05, arms: [[-0.4, 0.5, 0.2], [0.34, 1.12, 0.52]] } },
  { held: 'flasks', mouth: 0.2, act: { lean: 0.06, arms: [[-0.2, 0.72, 0.5], [0.2, 0.92, 0.5]] } }, { up: 1, held: 'poof', mood: 'oops', act: { lean: -0.14, arms: [[-0.42, 0.72, 0.42], [0.42, 0.8, 0.42]] } },
  { turn: 3, mouth: 0.8, back: 0.62, act: { drop: 0.3, lean: 1.3, legs: [[0.25, 0.25], [-0.15, 0.25]], arms: [[-0.62, 1.12, 0.05], [0.62, 1.12, 0.05]] } }, { mouth: 0.4, closed: 1, act: { lean: 0.62, legs: [[-0.55, 0.05], [-0.62, 0.05]], arms: [[-0.62, 0.95, -0.15], [0.12, 0.6, 0.36]] } },
];

/** What it holds: a stick with a marshmallow, the marshmallow itself, or a wand for blowing bubbles. */
function things(scene) {
  const all = new T.Group(), stick = new T.Group(), wand = new T.Group(), puff = new T.MeshPhysicalMaterial({ roughness: 0.8 }), wood = new T.MeshStandardMaterial({ color: '#8a5a34', roughness: 0.85 }), pink = new T.MeshPhysicalMaterial({ color: '#ff6fae', roughness: 0.3, clearcoat: 0.6 }); let kind = null;
  const add = (to, shape, material, y) => { const m = new T.Mesh(shape, material); m.position.y = y; m.castShadow = true; to.add(m); return m; };
  const soft = () => { const g = new T.CapsuleGeometry(0.095, 0.07, 10, 28); g.scale(1, 0.92, 1); return g; };
  add(stick, new T.CylinderGeometry(0.014, 0.02, 0.74, 10), wood, 0.25); add(stick, soft(), puff, 0.6); const bite = add(all, soft(), puff, 0); add(wand, new T.CylinderGeometry(0.014, 0.014, 0.24, 10), pink, 0.05); add(wand, new T.TorusGeometry(0.07, 0.016, 10, 30), pink, 0.23);
  // Everything else is one small group each, standing where the hand is and turned the way the character faces.
  const clay = (color, rough = 0.5) => new T.MeshPhysicalMaterial({ color, roughness: rough, clearcoat: 0.4, side: T.DoubleSide }), part = (to, shape, color, x = 0, y = 0, z = 0, rx = 0, ry = 0, rz = 0) => { const m = new T.Mesh(shape, typeof color === 'string' ? clay(color) : color); m.position.set(x, y, z); m.rotation.set(rx, ry, rz); m.castShadow = true; to.add(m); return m; }, H = Math.PI / 2;
  const make = {
    board(g) { const deck = new T.CapsuleGeometry(0.17, 0.62, 10, 30); deck.scale(1, 1, 0.16); part(g, deck, '#ff5f8f', 0, 0.15, 0, H, 0, 0); for (const z of [-0.27, 0.27]) for (const x of [-0.12, 0.12]) part(g, new T.CylinderGeometry(0.065, 0.065, 0.06, 24), '#ffe59a', x, 0.065, z, 0, 0, H); },
    plane(g) { const f = new T.BufferGeometry(); f.setAttribute('position', new T.Float32BufferAttribute([0, 0, 0.3, -0.2, 0.06, -0.2, 0, 0, -0.2, 0, 0, 0.3, 0, 0, -0.2, 0.2, 0.06, -0.2, 0, 0, 0.3, 0, 0, -0.2, 0, -0.11, -0.18], 3)); f.computeVertexNormals(); part(g, f, clay('#ffffff', 0.8), 0, 0.12, 0.05, -0.2); },
    rod(g) { part(g, new T.CylinderGeometry(0.008, 0.022, 0.95, 10), '#8a5a34', 0, 0.3, 0.32, 0.85); part(g, new T.CylinderGeometry(0.028, 0.028, 0.2, 14), '#2b2f3a', 0, 0, 0, 0.85); part(g, new T.CylinderGeometry(0.05, 0.05, 0.05, 20), '#ffc93c', 0.03, 0.02, 0.05, 0, 0, H); },
    tug(g) { const c = new T.CatmullRomCurve3([[0, 0, 0], [0, 0.35, 0.14], [0, 0.62, 0.36], [0, 0.64, 0.62]].map((q) => new T.Vector3(...q))); part(g, new T.TubeGeometry(c, 24, 0.014, 8), '#8a5a34'); part(g, new T.CylinderGeometry(0.028, 0.028, 0.2, 14), '#2b2f3a'); part(g, new T.CylinderGeometry(0.05, 0.05, 0.05, 20), '#ffc93c', 0.03, 0.06, 0.03, 0, 0, H); },
    fish(g) { const b = part(g, new T.SphereGeometry(0.13, 28, 20), '#ff9a4d', 0, -0.2, 0.08); b.scale.set(0.62, 1.25, 0.45); const t = part(g, new T.ConeGeometry(0.1, 0.14, 20), '#ff7a3d', 0, -0.4, 0.08); t.scale.z = 0.3; for (const x of [-0.032, 0.032]) { part(g, new T.SphereGeometry(0.024, 14, 10), '#ffffff', x, -0.12, 0.13); part(g, new T.SphereGeometry(0.012, 12, 8), '#1c1630', x, -0.118, 0.152); } part(g, new T.CylinderGeometry(0.004, 0.004, 0.1, 6), '#ffffff', 0, -0.02, 0.08); },
    can(g, tip = 0) { const c = new T.Group(); c.rotation.x = tip; g.add(c); part(c, new T.CylinderGeometry(0.115, 0.13, 0.22, 30), '#35c4e8', 0, -0.13, 0.05); part(c, new T.TorusGeometry(0.085, 0.017, 10, 28, Math.PI), '#ffc93c', 0, -0.03, 0.03, 0, H, 0); part(c, new T.CylinderGeometry(0.02, 0.032, 0.27, 14), '#35c4e8', 0, -0.07, 0.25, 0.95); part(c, new T.CylinderGeometry(0.055, 0.03, 0.045, 18), '#ffc93c', 0, 0.02, 0.37, 0.95); },
    pour(g) { make.can(g, 0.65); for (let i = 0; i < 9; i++) part(g, new T.SphereGeometry(0.016, 10, 8), '#a9e4ff', (i % 3 - 1) * 0.035, -0.3 - Math.floor(i / 3) * 0.12 - (i % 3) * 0.03, 0.36 + (i % 2) * 0.03).scale.y = 1.5; },
    mug(g) { g.userData.middle = 1; part(g, new T.CylinderGeometry(0.095, 0.085, 0.17, 30, 1, true), '#fff6e8', 0, 0.03, 0.06); part(g, new T.CircleGeometry(0.09, 30), '#6b3f22', 0, 0.09, 0.06, -H); part(g, new T.TorusGeometry(0.095, 0.012, 10, 34), '#fff6e8', 0, 0.115, 0.06, H); const heart = part(g, new T.SphereGeometry(0.03, 14, 10), '#ff6f8f', 0, 0.02, 0.15); heart.scale.z = 0.4; },
    umbrella(g) { g.rotation.z = 0.2; part(g, new T.CylinderGeometry(0.014, 0.014, 1.15, 10), '#8a5a34', 0, 0.45, 0); part(g, new T.TorusGeometry(0.05, 0.015, 8, 20, Math.PI), '#8a5a34', 0.05, -0.12, 0, 0, 0, Math.PI); for (let i = 0; i < 8; i++) part(g, new T.SphereGeometry(0.72, 10, 14, i * H / 2, H / 2, 0, 1.12), i % 2 ? '#ffc93c' : '#ff6f8f', 0, 0.38, 0).scale.y = 0.92; part(g, new T.SphereGeometry(0.03, 14, 10), '#fff6e8', 0, 1.04, 0); },
    plug(g) { part(g, new T.CapsuleGeometry(0.06, 0.07, 8, 20), '#fff6e8', 0, 0, 0.1, H); for (const x of [-0.028, 0.028]) part(g, new T.CylinderGeometry(0.011, 0.011, 0.09, 10), '#ffc93c', x, 0, 0.22, H); const c = new T.CatmullRomCurve3([[0, 0, 0.03], [0.04, -0.2, -0.1], [0.22, -0.52, -0.2], [0.1, -0.5, -0.45]].map((q) => new T.Vector3(...q))); part(g, new T.TubeGeometry(c, 30, 0.018, 8), '#2b2f3a'); },
    teddy(g) { g.userData.middle = 1; const fur = clay('#b9804f', 0.95), pale = clay('#f0d2a8', 0.95), dark = '#2c1c22', o = new T.Group(); o.position.set(0, 0.02, 0.1); o.rotation.z = 0.12; g.add(o); part(o, new T.SphereGeometry(0.12, 24, 18), fur, 0, -0.08, 0); part(o, new T.SphereGeometry(0.115, 24, 18), fur, 0, 0.1, 0.02); for (const x of [-1, 1]) { part(o, new T.SphereGeometry(0.045, 16, 12), fur, x * 0.085, 0.19, 0.01); part(o, new T.SphereGeometry(0.05, 16, 12), fur, x * 0.08, -0.17, 0.07); part(o, new T.SphereGeometry(0.043, 16, 12), fur, x * 0.12, -0.02, 0.05); part(o, new T.SphereGeometry(0.014, 12, 8), dark, x * 0.042, 0.125, 0.125); } part(o, new T.SphereGeometry(0.048, 16, 12), pale, 0, 0.075, 0.115); part(o, new T.SphereGeometry(0.017, 12, 8), dark, 0, 0.09, 0.16); part(o, new T.SphereGeometry(0.075, 18, 14), pale, 0, -0.08, 0.07); },
    book(g) { g.userData.middle = 1; for (const x of [-1, 1]) { part(g, new T.BoxGeometry(0.25, 0.3, 0.02), '#5a3324', x * 0.12, 0.1, 0.1, -0.35, x * -0.28, 0); part(g, new T.BoxGeometry(0.22, 0.27, 0.035), '#fff9ec', x * 0.112, 0.105, 0.078, -0.35, x * -0.28, 0); } part(g, new T.BoxGeometry(0.13, 0.018, 0.012), '#d9b46a', 0.125, 0.16, 0.128, -0.35, -0.28, 0); part(g, new T.BoxGeometry(0.09, 0.012, 0.012), '#d9b46a', 0.125, 0.12, 0.142, -0.35, -0.28, 0); },
    glass(g) { part(g, new T.CylinderGeometry(0.02, 0.024, 0.18, 12), '#8a5a34', 0, 0.02, 0.06); part(g, new T.TorusGeometry(0.11, 0.02, 12, 36), '#ffc93c', 0, 0.21, 0.06); part(g, new T.CircleGeometry(0.105, 32), new T.MeshPhysicalMaterial({ color: '#d5f1ff', transparent: true, opacity: 0.5, roughness: 0.05, side: T.DoubleSide }), 0, 0.21, 0.06); },
    flasks(g) { g.userData.middle = 1; const one = (x, y, c, tip) => { const f = new T.Group(); f.position.set(x, y, 0.1); f.rotation.z = tip; g.add(f); const pane = new T.MeshPhysicalMaterial({ color: '#e8f8ff', transparent: true, opacity: 0.45, roughness: 0.05, side: T.DoubleSide }); part(f, new T.ConeGeometry(0.105, 0.17, 28), c, 0, 0, 0); part(f, new T.CylinderGeometry(0.034, 0.12, 0.2, 28, 1, true), pane, 0, 0.015, 0); part(f, new T.CylinderGeometry(0.034, 0.034, 0.1, 20, 1, true), pane, 0, 0.16, 0); part(f, new T.TorusGeometry(0.036, 0.009, 8, 22), '#ffffff', 0, 0.21, 0, H); }; one(-0.2, -0.06, '#5dea8a', 0); one(0.17, 0.12, '#ff7eb6', 0.75); for (const [x, y, r] of [[-0.2, 0.25, 0.022], [-0.24, 0.33, 0.016], [-0.17, 0.39, 0.028]]) part(g, new T.SphereGeometry(r, 14, 10), '#a5ffc4', x, y, 0.1); },
    poof(g) { g.userData.middle = 1; for (const [x, y, r, c] of [[0, 0.1, 0.17, '#7c8296'], [-0.16, 0.04, 0.12, '#9aa0b4'], [0.17, 0.06, 0.13, '#8b90a6'], [0.05, 0.28, 0.13, '#b0b4c4'], [-0.08, 0.24, 0.1, '#9aa0b4']]) part(g, new T.SphereGeometry(r, 24, 18), clay(c, 1), x, y, 0.16); for (const [x, y] of [[-0.3, 0.2], [0.32, 0.24], [0.2, 0.42]]) part(g, new T.OctahedronGeometry(0.035), '#ffd257', x, y, 0.2); },
  }, groups = Object.fromEntries(Object.entries(make).map(([name, build]) => { const g = new T.Group(); build(g); g.visible = false; all.add(g); return [name, g]; }));
  all.add(stick, wand); scene.add(all); const up = new T.Vector3(0, 1, 0);
  return {
    show(next) { kind = next; stick.visible = ['white', 'gold', 'black'].includes(next); bite.visible = next === 'bite'; wand.visible = next === 'wand'; for (const [name, g] of Object.entries(groups)) g.visible = name === next; puff.color.set({ white: '#fff8f0', gold: '#e8a552', bite: '#e8a552', black: '#3a2a26' }[next] || '#ffffff'); },
    place(who) { if (!kind) return; const g = groups[kind]; if (g) { if (kind === 'board') g.position.set(0, 0, 0); else if (g.userData.middle) g.position.copy(who.hand(0)).add(who.hand(1)).multiplyScalar(0.5); else g.position.copy(who.hand(1)); g.rotation.y = who.root.rotation.y; return; }
      const at = who.hand(1), way = new T.Vector3(Math.sin(who.root.rotation.y), 0, Math.cos(who.root.rotation.y)); if (kind === 'bite') { bite.position.copy(at).addScaledVector(way, 0.1); return; } if (kind === 'wand') { wand.position.copy(at); wand.rotation.y = who.root.rotation.y; return; } stick.position.copy(at); stick.quaternion.setFromUnitVectors(up, way.clone().setY(0.1).normalize()); },
    free() { scene.remove(all); all.traverse((o) => o.isMesh && o.geometry.dispose()); },
  };
}

/** One camera for the life of the page, because the phone allows only a few. */
let kit = null, queue = Promise.resolve();
function gear() {
  if (kit && !kit.renderer.getContext().isContextLost()) return kit;
  kit?.env.dispose(); kit?.renderer.dispose(); kit = null;
  const canvas = document.createElement('canvas'), renderer = new T.WebGLRenderer({ canvas, antialias: true, alpha: true, preserveDrawingBuffer: true }), scene = new T.Scene();
  kit = { canvas, renderer, scene, env: studio(renderer, scene, 2.2, 1024) }; return kit;
}

/** Gives the two books of pictures, or null when they're no longer wanted. One set is taken at a time. */
export function photograph(look, wanted = () => true, acts = false) { const job = queue.then(() => wanted() ? take(look, wanted, acts) : null); queue = job.catch(() => {}); return job; }

/** acts: only the last book, for checking it by eye. */
async function take(look, wanted, acts) {
  const { canvas, renderer, scene } = gear(), who = new Character(look); scene.add(who.root); who.still = true;
  // A camera that was cut off gives empty pictures without a word, and those must never be kept.
  const check = () => { if (renderer.getContext().isContextLost()) throw new Error('The camera was cut off'); };
  const wide = TALL * STILL[0] / STILL[1] / 2, camera = new T.OrthographicCamera(-wide, wide, TALL * GROUND, -TALL * (1 - GROUND), 0.1, 40), eye = new T.Vector3(0, Math.sin(HIGH), Math.cos(HIGH)).multiplyScalar(12); camera.position.copy(eye); camera.lookAt(0, 0, 0);
  const held = things(scene);
  // A message is delivered even while the page is out of sight, when timers are held back.
  const line = new MessageChannel(), rest = () => new Promise((go) => { line.port1.onmessage = go; line.port2.postMessage(0); });
  const shoot = (to, size, at, pose) => {
    who.speed = pose.run === undefined ? 0 : 1; who.stride = pose.run || 0; who.mood = pose.mood || 'idle'; who.since = pose.since || 0; who.time = pose.time || 0.4; who.mouth = pose.mouth || 0; who.closed = !!pose.closed; who.yaw = pose.yaw || 0; who.nod = pose.nod || 0; who.aim = !!pose.aim; who.stillFire = pose.fire || 0; who.root.position.x = -(pose.back || 0); who.act = pose.act || null; held.show(pose.held);
    const turn = (pose.turn || 0) * 2 * Math.PI / TURNS; who.root.rotation.y = turn; if (pose.up) who.gaze.copy(eye).multiplyScalar(0.7); else who.gaze.set(Math.sin(turn) * 6, 2.1, Math.cos(turn) * 6);
    who.update(0); who.update(0); held.place(who); renderer.render(scene, camera); to.drawImage(canvas, (at % size[2]) * size[0], Math.floor(at / size[2]) * size[1]);
  };
  const book = (size) => { const c = document.createElement('canvas'); c.width = size[0] * size[2]; c.height = size[1] * size[3]; renderer.setPixelRatio(1); renderer.setSize(size[0], size[1], false); return c.getContext('2d'); };
  try {
    const all = Array.from({ length: TURNS }, (_, i) => i), still = [...all.map((turn) => ({ turn })), ...all.map((turn) => ({ turn, up: 1 })),
      ...[0, 1, 2, 3].map((i) => ({ up: 1, mood: 'wave', since: i * Math.PI / 22 })), { up: 1, closed: 1 }, { closed: 1 }, { up: 1, mouth: 0.35 }, { up: 1, mouth: 0.9 }, ...all.map((turn) => ({ turn, aim: 1 })),
      ...[0, 1, 2].map((i) => ({ up: 1, mood: 'win', since: 0.1 + i * 0.13, time: 0.4 + i * 0.05, fire: 0.75 + i * 0.12 })), { mood: 'lose', since: 1 }, { closed: 1, nod: 0.3 }, { up: 1, mood: 'listen' }, { up: 1, mood: 'listen', closed: 1 }, { up: 1, mood: 'think' }, { up: 1, yaw: -0.5 }, { up: 1, yaw: 0.5 }, { yaw: -0.5 }, { yaw: 0.5 }];
    const one = book(STILL); if (!acts) for (const [i, pose] of still.entries()) { shoot(one, STILL, i, pose); if (i % 2) await rest(); check(); if (!wanted()) return null; }
    const two = book(RUN); if (!acts) for (let i = 0; i < TURNS * STEPS; i++) { shoot(two, RUN, Math.floor(i / STEPS) + (i % STEPS) * TURNS, { turn: Math.floor(i / STEPS), run: (i % STEPS) * 2 * Math.PI / STEPS + 0.0001 }); if (i % 4 === 3) await rest(); check(); if (!wanted()) return null; }
    const three = book(ACT); for (const [i, pose] of ACTS.entries()) { shoot(three, ACT, i, pose); if (i % 2) await rest(); check(); if (!wanted()) return null; }
    return [one.canvas.toDataURL('image/webp', 0.9), two.canvas.toDataURL('image/webp', 0.86), three.canvas.toDataURL('image/webp', 0.9)];
  } finally { scene.remove(who.root); who.free(); held.free(); line.port1.close(); }
}
