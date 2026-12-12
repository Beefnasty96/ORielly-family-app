// Marble Drop — 3D stick-pulling marble game.
// Rendering: three.js. Physics: cannon-es. Runs inside the app's WebView.
// The Kotlin side owns the shared game state (Firestore) and calls window.applyState(state).
// When the local player pulls a stick, this page simulates it and calls Android.submitMove(json).

import * as THREE from 'three';
import * as CANNON from 'cannon-es';
import { OrbitControls } from 'three/examples/jsm/controls/OrbitControls.js';
import { RoomEnvironment } from 'three/examples/jsm/environments/RoomEnvironment.js';

// ---------- constants ----------
const TUBE_R = 1.0;
const TUBE_H = 5.2;
const MARBLE_R = 0.15;
const MARBLE_COUNT = 30;
const STICK_COUNT = 34;
const STICK_R = 0.045;
const STICK_LEN = 3.0;
const STICK_BAND = [2.25, 2.85];
const FALLEN_Y = 1.6;             // below the sticks = in the tray
const PULL_SPEED = 3.2;           // units/s
const STEP = 1 / 120;
const REC_FPS = 20;
const MAX_SETTLE_S = 6;
const STICK_COLORS = [0x2f6fdf, 0xe4572e, 0xf2b705];
const MARBLE_COLORS = [0x2a2d34, 0x2a2d34, 0x3f7fd9, 0x2e9e5b, 0xe85d9c, 0x8e5bd0, 0xf1f1f1, 0x1fa6a6];

// Talk to the app. Errors and "ready" also go to the console, which the app watches as a backup.
const bridge = {
  submitMove: (j) => window.Android ? window.Android.submitMove(j) : console.log('BRIDGE:nomove'),
  ready: () => { console.log('BRIDGE:ready'); if (window.Android) window.Android.ready(); },
  error: (m) => { console.error('BRIDGE:error ' + m); if (window.Android && window.Android.error) window.Android.error(String(m)); },
  status: (j) => { if (window.Android && window.Android.status) window.Android.status(j); },
};
window.addEventListener('error', (e) => bridge.error((e.message || 'error') + ' @' + (e.lineno || '?')));
window.addEventListener('unhandledrejection', (e) => bridge.error('promise: ' + (e.reason && e.reason.message || e.reason)));

// ---------- seeded random ----------
function rng(seed) {
  let a = seed >>> 0;
  return () => {
    a = (a + 0x6D2B79F5) >>> 0;
    let t = a;
    t = Math.imul(t ^ (t >>> 15), t | 1);
    t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

/** Stick layout from the seed (identical on both phones). Each stick is placed where it
 *  covers the most remaining gaps, so marbles start out fully supported. */
function stickLayout(seed) {
  const r = rng(seed);
  const grid = [];
  for (let x = -0.86; x <= 0.86; x += 0.06) for (let z = -0.86; z <= 0.86; z += 0.06) {
    if (x * x + z * z <= 0.86 * 0.86) grid.push([x, z, 0]);
  }
  const reach = MARBLE_R * 0.75;
  const out = [];
  for (let i = 0; i < STICK_COUNT; i++) {
    let best = null, bestScore = -1;
    for (let c = 0; c < 14; c++) {
      const angle = r() * Math.PI;
      const offset = (r() * 2 - 1) * 0.84;
      const dx = Math.cos(angle), dz = Math.sin(angle);
      const px = -dz * offset, pz = dx * offset;
      let score = 0;
      for (const g of grid) {
        if (Math.abs((g[0] - px) * dz - (g[1] - pz) * dx) < reach) score += g[2] === 0 ? 3 : g[2] === 1 ? 1 : 0;
      }
      score += r() * 0.5;
      if (score > bestScore) { bestScore = score; best = { angle, offset, dx, dz, px, pz }; }
    }
    for (const g of grid) {
      if (Math.abs((g[0] - best.px) * best.dz - (g[1] - best.pz) * best.dx) < reach) g[2]++;
    }
    const y = STICK_BAND[0] + ((i % 5) / 4) * (STICK_BAND[1] - STICK_BAND[0]) + (r() - 0.5) * 0.04;
    out.push({ id: i, angle: best.angle, offset: best.offset, y, color: STICK_COLORS[i % 3] });
  }
  return out;
}

function initialMarbles(seed) {
  const r = rng(seed ^ 0x9e3779b9);
  const pos = [];
  // Gently stacked layers just above the sticks
  const perLayer = 10;
  for (let i = 0; i < MARBLE_COUNT; i++) {
    const layer = Math.floor(i / perLayer);
    const k = i % perLayer;
    const ring = k < 3 ? 0.3 : 0.68;
    const n = k < 3 ? 3 : perLayer - 3;
    const a = ((k < 3 ? k : k - 3) / n) * Math.PI * 2 + layer * 0.5 + (r() - 0.5) * 0.2;
    pos.push([Math.cos(a) * ring, STICK_BAND[1] + 0.25 + layer * 0.34, Math.sin(a) * ring]);
  }
  return pos;
}

// ---------- renderer / scene ----------
const canvas = document.getElementById('c');
let renderer;
try {
  renderer = new THREE.WebGLRenderer({ canvas, antialias: true, powerPreference: 'high-performance' });
} catch (e) {
  bridge.error('3D graphics (WebGL) are not available: ' + e.message);
  throw e;
}
renderer.setPixelRatio(Math.min(window.devicePixelRatio, 2));
renderer.shadowMap.enabled = true;
renderer.shadowMap.type = THREE.PCFSoftShadowMap;
renderer.toneMapping = THREE.ACESFilmicToneMapping;

const params = new URLSearchParams(location.search);
const dark = params.has('dark')
  ? params.get('dark') === '1'
  : !!(window.matchMedia && window.matchMedia('(prefers-color-scheme: dark)').matches);
document.body.classList.toggle('dark', dark);
const scene = new THREE.Scene();
scene.background = new THREE.Color(dark ? 0x15161a : 0xf3eee9);
const pmrem = new THREE.PMREMGenerator(renderer);
scene.environment = pmrem.fromScene(new RoomEnvironment(), 0.04).texture;

const camera = new THREE.PerspectiveCamera(42, 1, 0.1, 100);
camera.position.set(5.4, 5.0, 6.6);
const controls = new OrbitControls(camera, canvas);
controls.target.set(0, 2.5, 0);
controls.enableDamping = true;
controls.enablePan = false;
controls.minDistance = 3.5;
controls.maxDistance = 13;
controls.maxPolarAngle = Math.PI * 0.62;
controls.update();

scene.add(new THREE.HemisphereLight(0xffffff, 0x8a7a6a, 0.6));
const sun = new THREE.DirectionalLight(0xffffff, 1.6);
sun.position.set(4, 9, 3);
sun.castShadow = true;
sun.shadow.mapSize.set(1024, 1024);
Object.assign(sun.shadow.camera, { left: -3, right: 3, top: 3, bottom: -3, near: 1, far: 20 });
scene.add(sun);

// Base / tray
const wood = new THREE.MeshStandardMaterial({ color: 0xb9824a, roughness: 0.7 });
const base = new THREE.Mesh(new THREE.CylinderGeometry(TUBE_R + 0.45, TUBE_R + 0.6, 0.35, 48), wood);
base.position.y = -0.175;
base.receiveShadow = true;
scene.add(base);
const trayFloor = new THREE.Mesh(
  new THREE.CircleGeometry(TUBE_R, 48),
  new THREE.MeshStandardMaterial({ color: 0xd6a46c, roughness: 0.8 })
);
trayFloor.rotation.x = -Math.PI / 2;
trayFloor.position.y = 0.002;
trayFloor.receiveShadow = true;
scene.add(trayFloor);
const ground = new THREE.Mesh(
  new THREE.CircleGeometry(9, 48),
  new THREE.ShadowMaterial({ opacity: dark ? 0.35 : 0.18 })
);
ground.rotation.x = -Math.PI / 2;
ground.position.y = -0.35;
ground.receiveShadow = true;
scene.add(ground);

// Clear tube
const tube = new THREE.Mesh(
  new THREE.CylinderGeometry(TUBE_R, TUBE_R, TUBE_H, 64, 1, true),
  new THREE.MeshPhysicalMaterial({
    color: 0xffffff, roughness: 0.05, metalness: 0, transparent: true, opacity: 0.16,
    side: THREE.DoubleSide, depthWrite: false, clearcoat: 1,
  })
);
tube.position.y = TUBE_H / 2;
tube.renderOrder = 2;
scene.add(tube);
for (const y of [0.02, TUBE_H]) {
  const ring = new THREE.Mesh(
    new THREE.TorusGeometry(TUBE_R, 0.025, 8, 64),
    new THREE.MeshStandardMaterial({ color: 0xffffff, roughness: 0.2, transparent: true, opacity: 0.6 })
  );
  ring.rotation.x = Math.PI / 2;
  ring.position.y = y;
  scene.add(ring);
}

// ---------- physics ----------
let world, marbleBodies = [], marbleMeshes = [], sticks = [];
const marbleGeo = new THREE.SphereGeometry(MARBLE_R, 24, 16);
const stickGeo = new THREE.CylinderGeometry(STICK_R, STICK_R, STICK_LEN, 10);
const hitGeo = new THREE.CylinderGeometry(STICK_R * 4, STICK_R * 4, STICK_LEN, 6);
const hitMat = new THREE.MeshBasicMaterial({ visible: false });
const marbleMats = MARBLE_COLORS.map((c) => new THREE.MeshPhysicalMaterial({
  color: c, roughness: 0.12, metalness: 0.05, clearcoat: 1, clearcoatRoughness: 0.05,
}));
const matMarble = new CANNON.Material('marble');
const matStatic = new CANNON.Material('static');
let group = new THREE.Group();
scene.add(group);

function buildWorld(seed) {
  scene.remove(group);
  group = new THREE.Group();
  scene.add(group);
  world = new CANNON.World({ gravity: new CANNON.Vec3(0, -28, 0) });
  world.allowSleep = true;
  world.broadphase = new CANNON.SAPBroadphase(world);
  world.defaultContactMaterial.friction = 0.3;
  world.addContactMaterial(new CANNON.ContactMaterial(matMarble, matStatic, { friction: 0.35, restitution: 0.15 }));
  world.addContactMaterial(new CANNON.ContactMaterial(matMarble, matMarble, { friction: 0.2, restitution: 0.2 }));

  // floor
  const floor = new CANNON.Body({ mass: 0, material: matStatic });
  floor.addShape(new CANNON.Plane());
  floor.quaternion.setFromEuler(-Math.PI / 2, 0, 0);
  world.addBody(floor);
  // tube wall as a ring of thin boxes
  const segs = 36;
  const w = (2 * Math.PI * TUBE_R) / segs * 1.15;
  for (let i = 0; i < segs; i++) {
    const a = (i / segs) * Math.PI * 2;
    const b = new CANNON.Body({ mass: 0, material: matStatic });
    b.addShape(new CANNON.Box(new CANNON.Vec3(w / 2, TUBE_H / 2, 0.06)));
    b.position.set(Math.cos(a) * (TUBE_R + 0.06), TUBE_H / 2, Math.sin(a) * (TUBE_R + 0.06));
    b.quaternion.setFromEuler(0, -a + Math.PI / 2, 0);
    world.addBody(b);
  }

  // sticks
  sticks = stickLayout(seed).map((s) => {
    const dir = new THREE.Vector3(Math.cos(s.angle), 0, Math.sin(s.angle));
    const perp = new THREE.Vector3(-dir.z, 0, dir.x);
    const center = perp.clone().multiplyScalar(s.offset).setY(s.y);
    const q = new THREE.Quaternion().setFromUnitVectors(new THREE.Vector3(0, 1, 0), dir);

    const mat = new THREE.MeshStandardMaterial({ color: s.color, roughness: 0.35, emissive: 0x000000 });
    const mesh = new THREE.Mesh(stickGeo, mat);
    mesh.castShadow = true;
    mesh.position.copy(center);
    mesh.quaternion.copy(q);
    const hit = new THREE.Mesh(hitGeo, hitMat);
    mesh.add(hit);
    hit.userData.stickId = s.id;
    group.add(mesh);

    const body = new CANNON.Body({ mass: 0, type: CANNON.Body.KINEMATIC, material: matStatic });
    body.addShape(new CANNON.Cylinder(STICK_R, STICK_R, STICK_LEN, 8));
    body.position.set(center.x, center.y, center.z);
    body.quaternion.set(q.x, q.y, q.z, q.w);
    world.addBody(body);
    return { ...s, dir, mesh, hit, body, removed: false };
  });

  // marbles
  marbleBodies = [];
  marbleMeshes = [];
  for (let i = 0; i < MARBLE_COUNT; i++) {
    const body = new CANNON.Body({
      mass: 0.1, material: matMarble, shape: new CANNON.Sphere(MARBLE_R),
      linearDamping: 0.12, angularDamping: 0.4,
      sleepSpeedLimit: 0.08, sleepTimeLimit: 0.4,
    });
    world.addBody(body);
    marbleBodies.push(body);
    const mesh = new THREE.Mesh(marbleGeo, marbleMats[i % marbleMats.length]);
    mesh.castShadow = true;
    group.add(mesh);
    marbleMeshes.push(mesh);
  }
}

function setMarbles(flat) {
  marbleBodies.forEach((b, i) => {
    b.position.set(flat[i * 3], flat[i * 3 + 1], flat[i * 3 + 2]);
    b.velocity.setZero();
    b.angularVelocity.setZero();
    b.sleep();
  });
}

function marbleFlat() {
  const out = [];
  marbleBodies.forEach((b) => out.push(round(b.position.x), round(b.position.y), round(b.position.z)));
  return out;
}
const round = (v) => Math.round(v * 1000) / 1000;

function removeStick(s) {
  if (s.removed) return;
  s.removed = true;
  group.remove(s.mesh);
  world.removeBody(s.body);
}

function syncMeshes() {
  marbleBodies.forEach((b, i) => {
    marbleMeshes[i].position.set(b.position.x, b.position.y, b.position.z);
    marbleMeshes[i].quaternion.set(b.quaternion.x, b.quaternion.y, b.quaternion.z, b.quaternion.w);
  });
}

function allResting() {
  return marbleBodies.every((b) => b.sleepState === CANNON.Body.SLEEPING || b.velocity.length() < 0.03);
}

function settleInstantly(seconds) {
  marbleBodies.forEach((b) => b.wakeUp());
  for (let t = 0; t < seconds; t += STEP / 2) {
    world.step(STEP / 2);
    if (t > 1 && allResting()) break;
  }
  marbleBodies.forEach((b) => { b.velocity.setZero(); b.angularVelocity.setZero(); b.sleep(); });
}

// ---------- game state ----------
let state = null;           // last state from the app
let seed = null;
let me = -1;
let busy = false;           // pulling or replaying
let selected = null;
let fallen = new Set();

const hud = document.getElementById('hud');
const pullBtn = document.getElementById('pull');
const cancelBtn = document.getElementById('cancel');

function myTurn() {
  return state && !state.over && state.turn === me && !busy;
}

function updateHud() {
  pullBtn.style.display = selected != null && myTurn() ? 'inline-block' : 'none';
  cancelBtn.style.display = selected != null && myTurn() ? 'inline-block' : 'none';
  if (!state) { hud.textContent = ''; return; }
  if (busy) hud.textContent = '';
  else if (state.over) hud.textContent = 'Spin the tube to look around';
  else if (myTurn()) hud.textContent = selected == null ? 'Tap a stick to choose it' : 'Pull it out?';
  else hud.textContent = 'Waiting for the other player…';
}

function highlight(s, on) {
  s.mesh.material.emissive.setHex(on ? 0xffffff : 0x000000);
  s.mesh.material.emissiveIntensity = on ? 0.55 : 0;
  s.mesh.scale.set(on ? 1.9 : 1, 1, on ? 1.9 : 1);
}

function select(id) {
  if (selected != null) highlight(sticks[selected], false);
  selected = id;
  if (id != null) highlight(sticks[id], true);
  updateHud();
}

function fallenNow() {
  const out = [];
  marbleBodies.forEach((b, i) => { if (b.position.y < FALLEN_Y) out.push(i); });
  return out;
}

window.applyState = function (st) {
  const prev = state;
  state = st;
  me = st.me;
  if (st.seed !== seed) {
    seed = st.seed;
    select(null);
    buildWorld(seed);
    if (st.marbles && st.marbles.length === MARBLE_COUNT * 3) setMarbles(st.marbles);
    else {
      initialMarbles(seed).forEach((p, i) => marbleBodies[i].position.set(p[0], p[1], p[2]));
      settleInstantly(5);
      // Any marble that slipped through goes back on top (setup only)
      for (let tries = 0; tries < 4; tries++) {
        const lost = fallenNow();
        if (!lost.length) break;
        lost.forEach((i, k) => {
          const a = k * 2.4;
          marbleBodies[i].position.set(Math.cos(a) * 0.4, STICK_BAND[1] + 1.2 + k * 0.32, Math.sin(a) * 0.4);
        });
        settleInstantly(4);
      }
    }
    (st.removed || []).forEach((id) => sticks[id] && removeStick(sticks[id]));
    syncMeshes();
    fallen = new Set(st.fallenIds || []);
    // Show the opponent's last move once, if this phone hasn't seen it yet
    const seenKey = 'seen-' + seed;
    let seen = -1;
    try { seen = parseInt(localStorage.getItem(seenKey) || '-1', 10); } catch (e) {}
    if (st.replay && st.lastBy !== st.meId && st.moves > seen && st.lastStick != null) {
      replay(st, true);
    }
    try { localStorage.setItem(seenKey, String(st.moves)); } catch (e) {}
    updateHud();
    tick(performance.now());
    return;
  }
  if (prev && st.moves > prev.moves && !busy) {
    if (st.lastBy !== st.meId && st.replay) replay(st, false);
    else finishState(st);
    try { localStorage.setItem('seen-' + seed, String(st.moves)); } catch (e) {}
  } else if (!busy) {
    finishState(st);
  }
  updateHud();
  tick(performance.now());
};

function finishState(st) {
  (st.removed || []).forEach((id) => sticks[id] && removeStick(sticks[id]));
  if (st.marbles && st.marbles.length === MARBLE_COUNT * 3) setMarbles(st.marbles);
  fallen = new Set(st.fallenIds || []);
  if (selected != null && sticks[selected].removed) select(null);
  syncMeshes();
}

// ---------- replaying the other player's move ----------
function replay(st, fromLoad) {
  const s = sticks[st.lastStick];
  if (!s) { finishState(st); return; }
  // When loading fresh, the board is already in the after state; rewind to the before state is
  // not stored, so put the stick back visually and play the recorded marble paths.
  const parts = String(st.replay).split('|');
  const ids = parts[0] ? parts[0].split(',').map(Number) : [];
  const frames = (parts[1] || '').split(';').filter(Boolean).map((f) => f.split(',').map((v) => Number(v) / 1000));
  if (s.removed) { s.removed = false; group.add(s.mesh); }
  const start = s.mesh.position.clone();
  busy = true;
  select(null);
  updateHud();
  const t0 = performance.now();
  const total = Math.max(frames.length / REC_FPS, (STICK_LEN / 2 + TUBE_R) / PULL_SPEED) + 0.3;
  if (frames.length) {
    ids.forEach((id, k) => marbleMeshes[id].position.set(frames[0][k * 3], frames[0][k * 3 + 1], frames[0][k * 3 + 2]));
  }
  animators.push((now) => {
    const t = Math.max(0, (now - t0) / 1000);
    const travel = Math.min(t * PULL_SPEED, STICK_LEN / 2 + TUBE_R + 0.6);
    s.mesh.position.copy(start).addScaledVector(s.dir, travel);
    if (frames.length) {
      const fi = Math.min(frames.length - 1, Math.floor(t * REC_FPS));
      const fj = Math.min(frames.length - 1, fi + 1);
      const k = t * REC_FPS - fi;
      ids.forEach((id, n) => {
        const a = frames[fi], b = frames[fj];
        marbleMeshes[id].position.set(
          a[n * 3] + (b[n * 3] - a[n * 3]) * k,
          a[n * 3 + 1] + (b[n * 3 + 1] - a[n * 3 + 1]) * k,
          a[n * 3 + 2] + (b[n * 3 + 2] - a[n * 3 + 2]) * k,
        );
      });
    }
    if (t >= total) {
      s.mesh.position.copy(start);
      s.removed = false;
      busy = false;
      finishState(state);
      updateHud();
      return true;
    }
    return false;
  });
}

// ---------- pulling a stick (local player) ----------
function pull() {
  if (!myTurn() || selected == null) return;
  const s = sticks[selected];
  const before = new Set(fallenNow());
  const startPos = marbleBodies.map((b) => b.position.clone());
  busy = true;
  select(null);
  updateHud();
  marbleBodies.forEach((b) => b.wakeUp());
  s.body.velocity.set(s.dir.x * PULL_SPEED, 0, s.dir.z * PULL_SPEED);
  const travelNeeded = STICK_LEN / 2 + TUBE_R + 0.1;
  const frames = [];
  let simT = 0, lastRec = -1, restFor = 0, acc = 0, last = performance.now();

  animators.push((now) => {
    acc += Math.min(0.05, Math.max(0, (now - last) / 1000));
    last = now;
    while (acc >= STEP) {
      world.step(STEP);
      acc -= STEP;
      simT += STEP;
      if (!s.removed) {
        s.mesh.position.set(s.body.position.x, s.body.position.y, s.body.position.z);
        if (simT * PULL_SPEED >= travelNeeded) { s.body.velocity.setZero(); removeStick(s); }
      }
      const fi = Math.floor(simT * REC_FPS);
      if (fi > lastRec) { lastRec = fi; frames.push(marbleBodies.map((b) => [b.position.x, b.position.y, b.position.z])); }
      restFor = s.removed && allResting() ? restFor + STEP : 0;
    }
    syncMeshes();
    if (restFor > 0.4 || simT > MAX_SETTLE_S) {
      marbleBodies.forEach((b) => { b.velocity.setZero(); b.angularVelocity.setZero(); b.sleep(); });
      removeStick(s);
      // Only marbles that moved go into the replay
      const moved = [];
      marbleBodies.forEach((b, i) => { if (b.position.distanceTo(startPos[i]) > 0.01) moved.push(i); });
      const replayStr = moved.join(',') + '|' + frames.map((f) =>
        moved.map((i) => f[i].map((v) => Math.round(v * 1000)).join(',')).join(',')).join(';');
      const newlyFallen = fallenNow().filter((i) => !before.has(i) && !fallen.has(i));
      newlyFallen.forEach((i) => fallen.add(i));
      busy = false;
      bridge.submitMove(JSON.stringify({
        stick: s.id,
        marbles: marbleFlat(),
        fallen: newlyFallen,
        replay: moved.length ? replayStr : '',
      }));
      updateHud();
      return true;
    }
    return false;
  });
}
pullBtn.addEventListener('click', pull);
cancelBtn.addEventListener('click', () => select(null));

// ---------- tapping sticks ----------
const ray = new THREE.Raycaster();
let down = null;
canvas.addEventListener('pointerdown', (e) => { down = { x: e.clientX, y: e.clientY, t: performance.now() }; });
canvas.addEventListener('pointerup', (e) => {
  if (!down) return;
  const moved = Math.hypot(e.clientX - down.x, e.clientY - down.y);
  const quick = performance.now() - down.t < 400;
  down = null;
  if (moved > 10 || !quick || !myTurn()) return;
  const rect = canvas.getBoundingClientRect();
  const p = new THREE.Vector2(((e.clientX - rect.left) / rect.width) * 2 - 1, -((e.clientY - rect.top) / rect.height) * 2 + 1);
  ray.setFromCamera(p, camera);
  const hits = ray.intersectObjects(sticks.filter((s) => !s.removed).map((s) => s.hit), false);
  if (hits.length) {
    const id = hits[0].object.userData.stickId;
    select(selected === id ? null : id);
  } else {
    select(null);
  }
});

// ---------- loop ----------
const animators = [];
function resize() {
  // If the page was given no height, size the canvas to the window ourselves
  if (!canvas.clientHeight && window.innerHeight) canvas.style.height = window.innerHeight + 'px';
  if (!canvas.clientWidth && window.innerWidth) canvas.style.width = window.innerWidth + 'px';
  const w = canvas.clientWidth || window.innerWidth, h = canvas.clientHeight || window.innerHeight;
  if (!w || !h) return;
  renderer.setSize(w, h, false);
  camera.aspect = w / h;
  camera.updateProjectionMatrix();
}
window.addEventListener('resize', resize);
if (window.ResizeObserver) new ResizeObserver(resize).observe(canvas);
resize();

// Drawing loop. Some phones' WebViews don't run requestAnimationFrame reliably,
// so a timer keeps drawing whenever it stalls.
let lastSize = '';
let lastTick = 0, rafCount = 0, timerCount = 0;
function tick(now) {
  lastTick = performance.now();
  const size = canvas.clientWidth + 'x' + canvas.clientHeight;
  if (size !== lastSize) { lastSize = size; resize(); }
  for (let i = animators.length - 1; i >= 0; i--) if (animators[i](now)) animators.splice(i, 1);
  controls.update();
  renderer.render(scene, camera);
}
function frame(now) {
  rafCount++;
  tick(now);
  requestAnimationFrame(frame);
}
requestAnimationFrame(frame);
setInterval(() => {
  if (performance.now() - lastTick > 120) { timerCount++; tick(performance.now()); }
}, 33);

// Status report (helps diagnose phones where the board doesn't appear).
// Also samples a few pixels right after drawing to see if anything reached the screen.
const dbg = document.getElementById('dbg');
let gpu = '?';
try {
  const g = renderer.getContext();
  const ext = g.getExtension('WEBGL_debug_renderer_info');
  gpu = ext ? g.getParameter(ext.UNMASKED_RENDERER_WEBGL) : g.getParameter(g.RENDERER);
} catch (e) {}
function samplePixels() {
  try {
    tick(performance.now());
    const g = renderer.getContext();
    const out = [];
    for (const [fx, fy] of [[0.5, 0.15], [0.5, 0.5], [0.3, 0.6]]) {
      const px = new Uint8Array(4);
      g.readPixels(Math.floor(canvas.width * fx), Math.floor(canvas.height * fy), 1, 1, g.RGBA, g.UNSIGNED_BYTE, px);
      out.push(px[0].toString(16).padStart(2, '0') + px[1].toString(16).padStart(2, '0') + px[2].toString(16).padStart(2, '0'));
    }
    return out.join(',');
  } catch (e) { return 'err'; }
}
setInterval(() => {
  const g = renderer.getContext();
  const lost = g && g.isContextLost && g.isContextLost();
  const line = `v2 ${renderer.capabilities.isWebGL2 ? 'GL2' : 'GL1'}${lost ? ' LOST' : ''} ` +
    `${canvas.clientWidth}x${canvas.clientHeight}/${canvas.width}x${canvas.height} ` +
    `f${rafCount} t${timerCount} s${sticks.length} m${marbleMeshes.length} d${dark ? 1 : 0} ` +
    `px ${samplePixels()} · ${gpu}`;
  if (dbg) dbg.textContent = line;
  bridge.status(line);
}, 1500);

// Test hooks
window.__game = { pull, select, sticks: () => sticks, fallenNow, busy: () => busy };

bridge.ready();
