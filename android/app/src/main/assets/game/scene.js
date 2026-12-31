// The game table in 3D. The app owns the rules: it sends the board, and this shows it and says which square was tapped.
import * as T from './three.module.js';
import { Character, paint } from './character.js';
import { studio } from './light.js';
import { photograph } from './sheet.js';

const canvas = document.getElementById('view'), testing = window.testing === true;
const renderer = new T.WebGLRenderer({ canvas, antialias: true, alpha: true, preserveDrawingBuffer: testing });
const scene = new T.Scene(), camera = new T.PerspectiveCamera(34, 1, 0.1, 60); studio(renderer, scene);

const LOOK = { kind: 'PERSON', skin: '#dda27a', hair: '#6b4028', outfit: '#3f7bff', extra: '#ef4b4b', style: 'MESSY', hat: 'NONE', gear: 'BACKPACK', eyes: 'ROUND' };
const friend = new Character(LOOK); scene.add(friend.root);
const table = new T.Group(), board = new T.Group(), marks = new T.Group(); scene.add(table); table.add(board, marks);
let state = null, pieces = new Map(), kind = '', flipped = false, night = false, fit = [];

// Movement. A newer board hurries the older one to its end, so nothing is ever left half way.
const tweens = new Set(); let round = 0, chain = Promise.resolve();
const soft = (t) => t * t * (3 - 2 * t), fall = (t) => { const n = 7.5625, d = 2.75; return t < 1 / d ? n * t * t : t < 2 / d ? n * (t -= 1.5 / d) * t + 0.75 : t < 2.5 / d ? n * (t -= 2.25 / d) * t + 0.9375 : n * (t -= 2.625 / d) * t + 0.984375; };
function tween(mine, seconds, step, ease = soft) {
  if (mine !== round) { step(1); return Promise.resolve(); }
  return new Promise((done) => tweens.add({ mine, seconds, at: 0, step, ease, done }));
}
function hurry() { for (const t of [...tweens]) { tweens.delete(t); t.step(1); t.done(); } }

// Where things are. Boards are 4 wide; the owner sits at +z and the character at -z.
const size = () => (kind === 'FOUR' ? 0.56 : kind === 'TICTACTOE' ? 1.2 : 0.5);
function place(square, up = 0) {
  const n = state.columns, rows = state.rows, s = size(); let x = square % n, y = Math.floor(square / n);
  if (kind === 'FOUR') return new T.Vector3((x - 3) * s, (rows - 1 - y) * s + s * 0.5 + 0.12 + up, 0);
  if (flipped) { x = n - 1 - x; y = rows - 1 - y; }
  return new T.Vector3((x - (n - 1) / 2) * s, up, (y - (rows - 1) / 2) * s);
}
const mesh = (shape, material, x = 0, y = 0, z = 0) => { const m = new T.Mesh(shape, material); m.position.set(x, y, z); m.castShadow = m.receiveShadow = true; return m; };
function slab(w, h, d, r) { const s = new T.Shape(), x = -w / 2, z = -d / 2; s.moveTo(x + r, z); s.lineTo(-x - r, z); s.quadraticCurveTo(-x, z, -x, z + r); s.lineTo(-x, -z - r); s.quadraticCurveTo(-x, -z, -x - r, -z); s.lineTo(x + r, -z); s.quadraticCurveTo(x, -z, x, -z - r); s.lineTo(x, z + r); s.quadraticCurveTo(x, z, x + r, z); const g = new T.ExtrudeGeometry(s, { depth: h - 0.06, bevelSize: 0.03, bevelThickness: 0.03, bevelSegments: 4, curveSegments: 10 }); g.rotateX(Math.PI / 2); g.translate(0, -0.03, 0); return g; }

const WOOD = '#c98f5a', DEEP = '#8a5a3a';
/** Empties the table and gives back the graphics memory. Anything shared is simply sent again when it's next drawn. */
function strip() { board.traverse((o) => { if (o.isMesh) { o.geometry.dispose(); [o.material].flat().forEach((m) => m.map?.dispose()); } }); board.clear(); }
function furnish() {
  strip(); pieces.clear();
  const top = mesh(new T.CylinderGeometry(3.7, 3.55, 0.24, 72), paint('#e9d6bd', 0.7), 0, -0.36, -0.1); board.add(top); board.add(mesh(new T.CylinderGeometry(3.73, 3.73, 0.08, 72), paint(WOOD, 0.6), 0, -0.38, -0.1));
  if (kind === 'CHESS' || kind === 'CHECKERS') {
    board.add(mesh(slab(4.62, 0.24, 4.62, 0.16), paint(DEEP, 0.5), 0, -0.01, 0));
    const c = document.createElement('canvas'); c.width = c.height = 1024; const g = c.getContext('2d'), m = 1024 * 0.31 / 4.62, s = (1024 - 2 * m) / 8; g.fillStyle = DEEP; g.fillRect(0, 0, 1024, 1024);
    for (let y = 0; y < 8; y++) for (let x = 0; x < 8; x++) { g.fillStyle = (x + y) % 2 ? (kind === 'CHESS' ? '#6f83c9' : '#7a4a35') : '#f4e9d6'; g.fillRect(m + x * s, m + y * s, s, s); }
    g.fillStyle = '#f8e3c4'; g.font = '700 42px sans-serif'; g.textAlign = 'center'; g.textBaseline = 'middle';
    for (let i = 0; i < 8; i++) { const j = flipped ? 7 - i : i; g.fillText('abcdefgh'[j], m + (i + 0.5) * s, 1024 - m / 2 + 2); g.fillText(String(8 - j), m / 2, m + (i + 0.5) * s); }
    const skin = new T.CanvasTexture(c); skin.colorSpace = T.SRGBColorSpace; skin.anisotropy = 8;
    const face = mesh(new T.PlaneGeometry(4.62, 4.62), new T.MeshStandardMaterial({ map: skin, roughness: 0.42 }), 0, 0.001, 0); face.rotation.x = -Math.PI / 2; face.castShadow = false; board.add(face);
  }
  if (kind === 'TICTACTOE') for (let i = 0; i < 9; i++) { const p = new T.Vector3((i % 3 - 1) * 1.2, -0.02, (Math.floor(i / 3) - 1) * 1.2); if (!i) board.add(mesh(slab(4, 0.2, 4, 0.3), paint('#5367d9', 0.5), 0, -0.06, 0)); board.add(mesh(slab(1.1, 0.12, 1.1, 0.18), paint('#f6f2ff', 0.6), p.x, 0.03, p.z)); }
  if (kind === 'FOUR') {
    const w = 7 * 0.56 + 0.2, h = 6 * 0.56 + 0.2, s = new T.Shape(); s.moveTo(-w / 2, 0); s.lineTo(w / 2, 0); s.lineTo(w / 2, h); s.lineTo(-w / 2, h); s.closePath();
    for (let y = 0; y < 6; y++) for (let x = 0; x < 7; x++) { const hole = new T.Path(); hole.absarc((x - 3) * 0.56, y * 0.56 + 0.38, 0.225, 0, Math.PI * 2); s.holes.push(hole); }
    const wall = new T.ExtrudeGeometry(s, { depth: 0.05, bevelSize: 0.012, bevelThickness: 0.012, bevelSegments: 3, curveSegments: 28 }), blue = paint('#3557e0', 0.35);
    board.add(mesh(wall, blue, 0, 0, 0.085)); board.add(mesh(wall, blue, 0, 0, -0.135));
    for (const x of [-1, 1]) { board.add(mesh(new T.CapsuleGeometry(0.1, h - 0.05, 8, 20), paint('#2741b8', 0.35), x * (w / 2 + 0.03), h / 2, 0)); board.add(mesh(slab(0.34, 0.16, 1.5, 0.14), paint('#2741b8', 0.35), x * (w / 2 + 0.03), -0.03, 0)); }
  }
  // Seat the character behind the board, tall enough to see over it.
  const four = kind === 'FOUR', scale = four ? 1.95 : 1.85; friend.root.scale.setScalar(scale); friend.root.position.set(0, four ? 2.5 : -0.95, four ? -1.5 : -3.05); friend.rest = four ? null : [0.56, 0.42];
  if (four) { board.add(mesh(new T.CylinderGeometry(0.95, 1.05, 2.65, 44), paint('#ff9a6b', 0.75), 0, 1.15, -1.5)); board.add(mesh(new T.CylinderGeometry(0.99, 0.99, 0.12, 44), paint('#ffd0b3', 0.8), 0, 2.44, -1.5)); }
  fit = four ? [[-2.2, 0, 0.8], [2.2, 0, 0.8], [-2.2, 3.5, 0], [2.2, 3.5, 0], [0, 5.85 + look.above * 1.95, -1.5]] : [[-2.33, -0.1, 2.33], [2.33, -0.1, 2.33], [-2.33, 0, -2.3], [2.33, 0, -2.3], [0, 2.56 + look.above * 1.85, -3.05]];
  frame();
}

const look = { above: 0.1 };
const lathe = (points) => new T.LatheGeometry(points.map(([x, y]) => new T.Vector2(x, y)), 36), shapes = new Map(), once = (name, make) => shapes.get(name) || shapes.set(name, make()).get(name);
const foot = [[0, 0], [0.19, 0], [0.195, 0.03], [0.175, 0.065], [0.15, 0.08], [0.148, 0.1]];
function make(letter) {
  const g = new T.Group(), first = letter === letter.toUpperCase(), low = letter.toLowerCase(), add = (shape, material, x, y, z) => { const m = mesh(shape, material, x, y, z); g.add(m); return m; };
  if (kind === 'TICTACTOE') {
    if (low === 'x') for (const way of [-1, 1]) { const bar = add(once('bar', () => new T.CapsuleGeometry(0.105, 0.72, 10, 22)), paint('#ff5a6e', 0.3), 0, 0.14, 0); bar.rotation.set(Math.PI / 2, 0, way * Math.PI / 4); }
    else add(once('ring', () => new T.TorusGeometry(0.31, 0.105, 22, 52)), paint('#22c3a6', 0.3), 0, 0.14, 0).rotation.x = Math.PI / 2;
    return g;
  }
  if (kind === 'FOUR') { const d = add(once('disc', () => new T.CylinderGeometry(0.262, 0.262, 0.13, 44)), paint(first ? '#ff4f5e' : '#ffd23f', 0.32)); d.rotation.x = Math.PI / 2; const r = add(once('rim', () => new T.TorusGeometry(0.17, 0.022, 10, 40)), paint(first ? '#ff7f89' : '#ffe285', 0.32), 0, 0, 0.065); r.castShadow = false; return g; }
  if (kind === 'CHECKERS') {
    const tint = paint(first ? '#e5453c' : '#2f3445', 0.35), puck = once('puck', () => lathe([[0, 0], [0.19, 0], [0.208, 0.02], [0.208, 0.085], [0.19, 0.105], [0.155, 0.105], [0.145, 0.088], [0.1, 0.088], [0.09, 0.1], [0, 0.1]]));
    add(puck, tint); if (low === 'k') { add(puck, tint, 0, 0.105, 0); add(once('crown', () => new T.CylinderGeometry(0.105, 0.085, 0.07, 28, 1, true)), paint('#ffc93c', 0.3, { metalness: 0.5, side: T.DoubleSide }), 0, 0.245, 0); for (let i = 0; i < 5; i++) add(once('tip', () => new T.ConeGeometry(0.035, 0.08, 12)), paint('#ffc93c', 0.3, { metalness: 0.5 }), Math.sin(i * 1.257) * 0.095, 0.31, Math.cos(i * 1.257) * 0.095); }
    return g;
  }
  const tint = paint(first ? '#fff6e6' : '#343a58', 0.32);
  const line = { p: [...foot, [0.085, 0.15], [0.07, 0.24], [0.105, 0.265], [0.07, 0.285], [0.1, 0.32], [0.112, 0.37], [0.095, 0.42], [0.055, 0.45], [0, 0.46]], r: [...foot, [0.12, 0.14], [0.108, 0.34], [0.15, 0.37], [0.16, 0.39], [0.16, 0.48], [0.12, 0.48], [0.12, 0.44], [0, 0.44]],
    b: [...foot, [0.09, 0.16], [0.068, 0.34], [0.12, 0.37], [0.07, 0.395], [0.105, 0.44], [0.115, 0.49], [0.085, 0.56], [0.035, 0.6], [0, 0.605]], q: [...foot, [0.105, 0.18], [0.075, 0.42], [0.135, 0.455], [0.085, 0.485], [0.115, 0.56], [0.155, 0.65], [0.125, 0.66], [0.06, 0.685], [0, 0.69]],
    k: [...foot, [0.11, 0.18], [0.082, 0.45], [0.145, 0.485], [0.09, 0.515], [0.115, 0.6], [0.14, 0.68], [0.1, 0.705], [0, 0.72]] }[low];
  if (line) add(once('c' + low, () => lathe(line)), tint);
  if (low === 'b') add(once('dot', () => new T.SphereGeometry(0.035, 16, 12)), tint, 0, 0.625, 0);
  if (low === 'r') for (let i = 0; i < 6; i++) add(once('merlon', () => new T.BoxGeometry(0.07, 0.06, 0.05)), tint, Math.sin(i * 1.047) * 0.135, 0.5, Math.cos(i * 1.047) * 0.135).rotation.y = i * 1.047;
  if (low === 'q') { for (let i = 0; i < 8; i++) add(once('pearl', () => new T.SphereGeometry(0.029, 14, 10)), tint, Math.sin(i * 0.785) * 0.145, 0.675, Math.cos(i * 0.785) * 0.145); add(once('top', () => new T.SphereGeometry(0.045, 16, 12)), paint('#ffc93c', 0.3), 0, 0.72, 0); }
  if (low === 'k') { const gold = paint('#ffc93c', 0.3); add(once('post', () => new T.BoxGeometry(0.045, 0.16, 0.045)), gold, 0, 0.79, 0); add(once('arm', () => new T.BoxGeometry(0.13, 0.042, 0.045)), gold, 0, 0.8, 0); }
  if (low === 'n') {
    add(once('nbase', () => lathe([...foot, [0.12, 0.14], [0, 0.15]])), tint);
    const horse = once('horse', () => { const s = new T.Shape(); s.moveTo(-0.13, 0); s.bezierCurveTo(-0.17, 0.16, -0.15, 0.32, -0.03, 0.42); s.lineTo(-0.015, 0.5); s.lineTo(0.035, 0.435); s.bezierCurveTo(0.1, 0.41, 0.14, 0.34, 0.2, 0.27); s.quadraticCurveTo(0.225, 0.22, 0.18, 0.19); s.quadraticCurveTo(0.12, 0.18, 0.06, 0.225); s.bezierCurveTo(0.05, 0.16, 0.13, 0.1, 0.125, 0); s.closePath(); const e = new T.ExtrudeGeometry(s, { depth: 0.07, bevelSize: 0.028, bevelThickness: 0.035, bevelSegments: 5, curveSegments: 16 }); e.translate(0, 0.12, -0.035); return e; });
    add(horse, tint); for (const z of [-1, 1]) add(once('eye', () => new T.SphereGeometry(0.018, 10, 8)), paint(first ? '#343a58' : '#fff6e6', 0.4), 0.06, 0.45, 0.068 * z); g.rotation.y = (first !== flipped ? 1 : -1) * Math.PI / 2 - 0.5 * (first !== flipped ? 1 : -1);
  }
  return g;
}

function put(square, letter) { const g = make(letter); g.letter = letter; g.position.copy(place(square, kind === 'TICTACTOE' ? 0.03 : 0)); board.add(g); pieces.set(square, g); return g; }
const ring = new T.TorusGeometry(0.2, 0.026, 10, 40), dot = new T.CylinderGeometry(0.075, 0.075, 0.025, 28);
function light() {
  marks.clear(); if (!state || kind === 'FOUR') return; const s = size() * 0.96, tile = new T.PlaneGeometry(s, s);
  const glow = (square, color, opacity) => { const m = new T.Mesh(tile, new T.MeshBasicMaterial({ color, transparent: true, opacity, depthWrite: false })); m.rotation.x = -Math.PI / 2; m.position.copy(place(square, kind === 'TICTACTOE' ? 0.035 : 0.006)); marks.add(m); };
  if (kind !== 'TICTACTOE') for (const square of state.recent || []) glow(square, '#ffd54a', 0.5);
  if (state.picked >= 0) glow(state.picked, '#ffb300', 0.75);
  for (const square of state.goals || []) { const m = new T.Mesh(pieces.has(square) ? ring : dot, new T.MeshStandardMaterial({ color: '#1fbf75', emissive: '#0f7a48', roughness: 0.4 })); m.position.copy(place(square, 0.02)); if (pieces.has(square)) m.rotation.x = Math.PI / 2; marks.add(m); }
}

/** Shows a new board. move: {from, to, over}. theirs: the character makes the move by hand. */
async function change(next, mine) {
  const old = state; state = next;
  if (!old || old.kind !== next.kind || next.fresh || flipped !== next.flipped) { kind = next.kind; flipped = next.flipped; furnish(); [...next.board].forEach((letter, square) => { if (letter !== ' ') put(square, letter); }); light(); aria(); friend.set(next.mood || 'wave'); return; }
  light(); aria();
  const move = next.move, want = next.board; if (move) await play(move, next.theirs, mine, want);
  // Whatever is still different changes at once: a taken-back move, the rook in castling, a new queen.
  const gone = [...pieces].filter(([square, p]) => want[square] !== p.letter), jobs = [];
  gone.forEach(([square]) => pieces.delete(square));
  [...want].forEach((letter, square) => { if (letter === ' ' || pieces.has(square)) return; const at = gone.findIndex(([, p]) => p.letter === letter); if (at < 0) { const p = put(square, letter); jobs.push(tween(mine, 0.22, (t) => p.scale.setScalar(Math.max(0.01, t)))); return; } const [[, p]] = gone.splice(at, 1), a = p.position.clone(), b = place(square, kind === 'TICTACTOE' ? 0.03 : 0); pieces.set(square, p); jobs.push(tween(mine, 0.3, (t) => { p.position.lerpVectors(a, b, t); p.position.y += Math.sin(t * Math.PI) * 0.25; })); });
  gone.forEach(([, p]) => jobs.push(tween(mine, 0.2, (t) => p.scale.setScalar(Math.max(0.01, 1 - t))).then(() => p.removeFromParent())));
  await Promise.all(jobs); light(); if (next.mood) { if (friend.mood === 'oops') friend.after = next.mood; else friend.set(next.mood); }
}

async function play(move, theirs, mine, want) {
  let piece = move.from >= 0 ? pieces.get(move.from) : null; const drop = kind === 'FOUR', lay = kind === 'TICTACTOE' ? 0.03 : 0, end = place(move.to, lay), fresh = !piece;
  if (fresh) { if (move.from >= 0) return; piece = put(move.to, want[move.to]); pieces.delete(move.to); }
  const side = theirs ? (end.x < 0 ? 0 : 1) : -1, grip = new T.Vector3(0, drop ? 0.27 : kind === 'CHESS' ? 0.5 : 0.24, 0), above = drop ? new T.Vector3(end.x, 3.95, 0) : null;
  const start = move.from >= 0 ? piece.position.clone() : theirs ? new T.Vector3(end.x < 0 ? -1.6 : 1.6, drop ? 3.7 : 0.2, drop ? -0.7 : -2.4) : drop ? above.clone() : end.clone().add(new T.Vector3(0, 1.4, 0.5));
  if (fresh) piece.position.copy(start);
  if (theirs) { friend.set('idle'); watch(start); const rest = friend.hand(side), to = start.clone().add(grip); await tween(mine, 0.32, (t) => { friend.hands[side] = new T.Vector3().lerpVectors(rest, to, t); friend.hands[side].y += Math.sin(t * Math.PI) * 0.3; }); }
  const follow = () => { if (theirs) { friend.hands[side] = piece.position.clone().add(grip); watch(piece.position); } };
  const hop = (a, b, time, high) => tween(mine, time, (t) => { piece.position.lerpVectors(a, b, t); piece.position.y += Math.sin(t * Math.PI) * high; follow(); });
  if (drop) {
    if (theirs) await hop(start, above, 0.38, 0.15); let hand = theirs ? friend.hand(side) : null;
    if (theirs) { const back = hand.clone().add(new T.Vector3(0, 0.25, -0.9)); tween(mine, 0.45, (t) => { friend.hands[side] = new T.Vector3().lerpVectors(hand, back, t); }).then(() => { friend.hands[side] = null; }); }
    await tween(mine, 0.3 + 0.07 * (3.95 - end.y), (t) => { piece.position.lerpVectors(above, end, t); if (theirs) watch(piece.position); }, fall);
  } else {
    let at = start; const taken = (square) => { const p = pieces.get(square); if (!p) return; pieces.delete(square); const a = p.position.clone(), out = new T.Vector3(a.x < 0 ? -3.2 : 3.2, 0.2, a.z); tween(mine, 0.42, (t) => { p.position.lerpVectors(a, out, t); p.position.y += Math.sin(t * Math.PI) * 0.8; p.rotation.z = t * 4; p.scale.setScalar(Math.max(0.01, 1 - t * t)); }).then(() => p.removeFromParent()); };
    if (move.from >= 0) pieces.delete(move.from);
    let square = move.from; for (const over of move.over || []) { square = square + 2 * (over - square); const b = place(square); await hop(at, b, 0.3, 0.42); taken(over); at = b; }
    if (!(move.over || []).length) { const hit = pieces.has(move.to); await hop(at, end, move.from < 0 && !theirs ? 0.28 : 0.42, move.from < 0 ? 0.1 : kind === 'CHESS' ? 0.55 : 0.25); if (hit) taken(move.to); if (hit && !theirs) friend.set('oops'); }
    else if (!theirs) friend.set('oops');
  }
  piece.position.copy(end); pieces.set(move.to, piece);
  if (theirs && !drop) { const from = friend.hand(side); await tween(mine, 0.2, (t) => { friend.hands[side] = from.clone().add(new T.Vector3(0, 0.35 * t, -0.4 * t)); }); friend.hands[side] = null; }
  if (theirs) glance();
}
/** It looks at you, and only half way down at a piece, so its face stays in view. */
function glance() { friend.gaze.copy(camera.position); }
function watch(at) { friend.gaze.copy(at).lerp(camera.position, 0.3); }

/** The camera moves back until the whole board and the character fit, whatever the shape of the screen. */
let swing = [0, 0]; const middle = new T.Vector3();
function frame() {
  const w = canvas.clientWidth || 1, h = canvas.clientHeight || 1; renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, 2)); renderer.setSize(w, h, false); camera.aspect = w / h;
  const only = kind === 'LOOK', tilt = (only ? 0.3 : kind === 'FOUR' ? 0.2 : 0.76) + swing[1], turn = swing[0]; middle.set(0, only ? 0.85 + look.above / 2 : kind === 'FOUR' ? 2.95 : 0.35, only ? 0 : kind === 'FOUR' ? -0.4 : -0.55);
  for (let far = 3; far < 26; far += 0.12) {
    camera.position.set(Math.sin(turn) * Math.cos(tilt), Math.sin(tilt), Math.cos(turn) * Math.cos(tilt)).multiplyScalar(far).add(middle); camera.lookAt(middle); camera.updateProjectionMatrix(); camera.updateMatrixWorld();
    if (fit.every((p) => { const v = new T.Vector3(...p).project(camera); return Math.abs(v.x) < 0.97 && Math.abs(v.y) < 0.95 && v.z < 1; })) break;
  }
  if (!only && friend.hands.every((x) => !x)) glance();
}

// Touch: a tap picks a square, a drag looks around.
const send = (what) => { if (window.app) window.app.tapped(what); else (window.taps ||= []).push(what); };
const ray = new T.Raycaster(); let down = null;
function squareAt(x, y) {
  if (!state) return -1; const box = canvas.getBoundingClientRect(); ray.setFromCamera(new T.Vector2(((x - box.left) / box.width) * 2 - 1, 1 - ((y - box.top) / box.height) * 2), camera);
  const hits = [...pieces].map(([square, p]) => [square, ray.intersectObject(p, true)[0]?.distance]).filter((h) => h[1] !== undefined).sort((a, b) => a[1] - b[1]); if (hits.length && kind !== 'FOUR') return hits[0][0];
  const at = new T.Vector3(); if (!ray.ray.intersectPlane(kind === 'FOUR' ? new T.Plane(new T.Vector3(0, 0, 1), -0.1) : new T.Plane(new T.Vector3(0, 1, 0), 0), at)) return -1;
  const s = size(); if (kind === 'FOUR') { const c = Math.floor(at.x / s + 3.5); return c >= 0 && c < 7 && at.y > -0.3 && at.y < 4.6 ? c : -1; }
  let c = Math.floor(at.x / s + state.columns / 2), r = Math.floor(at.z / s + state.rows / 2); if (c < 0 || r < 0 || c >= state.columns || r >= state.rows) return -1; if (flipped) { c = state.columns - 1 - c; r = state.rows - 1 - r; } return r * state.columns + c;
}
canvas.addEventListener('pointerdown', (e) => { down = { x: e.clientX, y: e.clientY, from: [...swing], moved: false }; });
canvas.addEventListener('pointermove', (e) => { if (!down) return; const dx = e.clientX - down.x, dy = e.clientY - down.y; if (Math.hypot(dx, dy) > 12) down.moved = true; if (down.moved) { const free = kind === 'LOOK' ? Math.PI * 4 : 0.6; swing = [T.MathUtils.clamp(down.from[0] - dx * 0.008, -free, free), T.MathUtils.clamp(down.from[1] + dy * 0.004, -0.16, 0.34)]; frame(); } });
canvas.addEventListener('pointerup', (e) => { if (down && !down.moved) { const square = kind === 'LOOK' ? 0 : squareAt(e.clientX, e.clientY); if (kind === 'LOOK') friend.set('wave'); if (square >= 0) send(square); } down = null; }); canvas.addEventListener('pointercancel', () => { down = null; });

// Buttons nobody sees, so a screen reader can play too.
function aria() { const box = document.getElementById('squares'); box.replaceChildren(...(state?.names || []).map((name, square) => { const b = document.createElement('button'); b.setAttribute('aria-label', name); const p = place(square).project(camera), w = canvas.clientWidth, h = canvas.clientHeight; b.style.cssText = `left:${(p.x + 1) * w / 2 - 20}px;top:${(1 - p.y) * h / 2 - 20}px;width:40px;height:40px`; b.onclick = () => send(square); return b; })); }

let wanted = '', taking = '';
const same = (a) => JSON.stringify(a);
window.game = {
  show(next) { const mine = ++round; hurry(); chain = chain.then(() => change(next, mine)).catch((e) => { console.error(e); }); return chain; },
  look(next) { if (same(next) !== same(friend.look)) { const mood = friend.mood; friend.wear(next); friend.mood = mood; } look.above = Math.max({ WIZARD: 0.66, BEANIE: 0.34, CROWN: 0.4 }[next.hat] || 0.12, { BUNNY: 0.58, ROBOT: 0.32, CAT: 0.24, DINO: 0.2 }[next.kind] || 0, next.kind === 'PERSON' && !['CAP', 'BEANIE', 'WIZARD'].includes(next.hat) ? { BUN: 0.45, SPIKY: 0.4, MESSY: 0.28, SHORT: 0.22, CURLY: 0.2 }[next.style] || 0.12 : 0); if (kind === 'LOOK') solo(); else if (state) furnishAgain(); },
  solo() { kind = 'LOOK'; state = null; solo(); friend.set('wave'); },
  mood(name) { friend.set(name); },
  /** Pictures of the character for use over other apps. */
  sheet(next, id) { if (id === taking) return; taking = id; return photograph(next, () => id === wanted).then((made) => { if (made && window.app) window.app.sheet(id, made[0], made[1], made[2]); return made; }, (e) => { console.error(e); }).finally(() => { if (taking === id) taking = ''; }); }, want(id) { wanted = id; }, talk(seconds) { friend.talk = seconds; if (friend.mood !== 'win' && friend.mood !== 'lose') glance(); },
};
function furnishAgain() { fit[4] = kind === 'FOUR' ? [0, 5.85 + look.above * 1.95, -1.5] : [0, 2.56 + look.above * 1.85, -3.05]; frame(); }
function solo() { strip(); marks.clear(); pieces.clear(); friend.root.position.set(0, 0, 0); friend.root.scale.setScalar(1); friend.rest = null; friend.gaze.set(0, 1.9, 6); board.add(mesh(new T.CylinderGeometry(0.8, 0.86, 0.12, 80), paint(friend.look.extra, 0.5), 0, -0.075, 0)); board.add(mesh(new T.CylinderGeometry(0.72, 0.72, 0.02, 80), paint('#fffaf2', 0.6), 0, -0.01, 0)); fit = [[-0.86, 0, 0.3], [0.86, 0, 0.3], [0, 1.8 + look.above, 0], [0, -0.15, 0.7]]; frame(); }

function tick(dt) { for (const t of [...tweens]) { t.at += dt; const done = t.at >= t.seconds; t.step(done ? 1 : t.ease(t.at / t.seconds)); if (done) { tweens.delete(t); t.done(); } } friend.update(dt); if (!testing) renderer.render(scene, camera); }
new ResizeObserver(frame).observe(canvas);
if (testing) { window.step = tick; window.draw = () => renderer.render(scene, camera); } else { let last = performance.now(); renderer.setAnimationLoop((now) => { const dt = Math.min(0.05, (now - last) / 1000); last = now; tick(dt); }); }
window.ready = true; if (window.app) window.app.ready();
