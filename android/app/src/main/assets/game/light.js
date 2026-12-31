// Light for the character: a bright soft studio that shows up as reflections, a warm lamp and a cool edge behind.
import * as T from './three.module.js';

export function studio(renderer, scene, span = 4.5, fine = 2048) {
  renderer.shadowMap.enabled = true; renderer.shadowMap.type = T.PCFSoftShadowMap; renderer.toneMapping = T.ACESFilmicToneMapping; renderer.toneMappingExposure = 1.12;
  const room = new T.Scene(), glow = (color, power) => new T.MeshBasicMaterial({ color: new T.Color(color).multiplyScalar(power), side: T.DoubleSide }), panel = (w, h, m, x, y, z) => { const p = new T.Mesh(new T.PlaneGeometry(w, h), m); p.position.set(x, y, z); p.lookAt(0, 0, 0); room.add(p); };
  const dome = new T.SphereGeometry(10, 32, 24), at = dome.attributes.position, colors = [], c = new T.Color(), low = new T.Color('#a88aa8'), mid = new T.Color('#efe6ec'), high = new T.Color('#ffffff');
  for (let i = 0; i < at.count; i++) { const h = at.getY(i) / 10; c.copy(mid).lerp(h > 0 ? high : low, Math.min(1, Math.abs(h) * 1.4)).multiplyScalar(0.62); colors.push(c.r, c.g, c.b); }
  dome.setAttribute('color', new T.Float32BufferAttribute(colors, 3)); room.add(new T.Mesh(dome, new T.MeshBasicMaterial({ vertexColors: true, side: T.BackSide })));
  panel(5, 4, glow('#fff4e2', 7), -5, 6, 5); panel(2, 6, glow('#dfe8ff', 4), 7, 2, 2); panel(5, 2, glow('#ffd9ec', 2.5), 0, 4, -7);
  const maker = new T.PMREMGenerator(renderer), env = maker.fromScene(room, 0.03); maker.dispose(); scene.environment = env.texture; scene.environmentIntensity = 0.62;
  const sky = new T.HemisphereLight('#ffffff', '#b59cc8', 0.55), sun = new T.DirectionalLight('#fff0da', 2.5), rim = new T.DirectionalLight('#a9bcff', 1.7), kiss = new T.DirectionalLight('#ffb3d1', 0.5);
  sun.position.set(-3.6, 8, 5.4); sun.castShadow = true; sun.shadow.mapSize.set(fine, fine); sun.shadow.radius = 5; sun.shadow.bias = -0.0004; sun.shadow.normalBias = 0.022; Object.assign(sun.shadow.camera, { left: -span, right: span, top: span + 0.5, bottom: -span, near: 1, far: 20 });
  rim.position.set(4, 4, -6); kiss.position.set(-5, 2, -4); scene.add(sky, sun, rim, kiss); return env;
}
