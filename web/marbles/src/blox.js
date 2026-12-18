// Block Battle — knock the other player's block buddies off their castle.
// three.js rendering + cannon-es physics, inside the app's WebView.
// The app calls window.applyState(state). When the local player fires, this page runs the
// physics and calls Android.submitMove(json) with the result and a replay for the other phone.

import * as THREE from 'three';
import * as CANNON from 'cannon-es';
import { OrbitControls } from 'three/examples/jsm/controls/OrbitControls.js';
import { RoomEnvironment } from 'three/examples/jsm/environments/RoomEnvironment.js';

// ---------- bridge ----------
const bridge = {
  submitMove: (j) => window.Android ? window.Android.submitMove(j) : console.log('move', j.length),
  ready: () => { console.log('BRIDGE:ready'); if (window.Android) window.Android.ready(); },
  error: (m) => { console.error('BRIDGE:error ' + m); if (window.Android && window.Android.error) window.Android.error(String(m)); },
};
window.addEventListener('error', (e) => bridge.error((e.message || 'error') + ' @' + (e.lineno || '?')));
const params = new URLSearchParams(location.search);
const dark = params.get('dark') === '1';
document.body.classList.toggle('dark', dark);

// ---------- constants ----------
const U = 0.7;                 // cube size
const PLAT_TOP = 0.6;
const CASTLE_Z = 9;            // castles at z = -9 (player 0) and +9 (player 1)
const LAUNCH_Z = 5.0;
const LAUNCH_Y = 1.5;
const G = 9.82;
const STEP = 1 / 120;
const REC_FPS = 15;
const MAX_SIM_S = 7;
const AMMO = {
  ball: { r: 0.3, mass: 4, color: 0xe9e4dc, label: 'Ball' },
  heavy: { r: 0.36, mass: 14, color: 0x3a3d44, label: 'Heavy' },
  bomb: { r: 0.33, mass: 3, color: 0x1d1f24, label: 'Bomb' },
};
let PLAYER_COLORS = [0x2f6fdf, 0xe4572e];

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
/** Wind for a given turn, identical on both phones: sideways push in m/s². */
function windFor(seed, moves) { return Math.round((rng(seed * 31 + moves * 7919 + 17)() - 0.5) * 70) / 10; }

// ---------- renderer / scene ----------
const canvas = document.getElementById('c');
let renderer;
try {
  renderer = new THREE.WebGLRenderer({ canvas, antialias: true });
} catch (e) {
  bridge.error('3D graphics (WebGL) are not available: ' + e.message);
  throw e;
}
renderer.setPixelRatio(Math.min(window.devicePixelRatio, 2));
renderer.shadowMap.enabled = true;
renderer.shadowMap.type = THREE.PCFSoftShadowMap;
renderer.toneMapping = THREE.ACESFilmicToneMapping;

const scene = new THREE.Scene();
scene.background = new THREE.Color(dark ? 0x1b2333 : 0xbfe3ff);
scene.fog = new THREE.Fog(scene.background, 30, 70);
const pmrem = new THREE.PMREMGenerator(renderer);
scene.environment = pmrem.fromScene(new RoomEnvironment(), 0.04).texture;

const camera = new THREE.PerspectiveCamera(50, 1, 0.1, 200);
const controls = new OrbitControls(camera, canvas);
controls.enablePan = false;
controls.enableDamping = true;
controls.minDistance = 6;
controls.maxDistance = 34;
controls.maxPolarAngle = 1.45;

scene.add(new THREE.HemisphereLight(0xffffff, 0x6b8f4e, 0.6));
const sun = new THREE.DirectionalLight(0xffffff, 1.8);
sun.position.set(8, 16, 4);
sun.castShadow = true;
sun.shadow.mapSize.set(2048, 2048);
Object.assign(sun.shadow.camera, { left: -16, right: 16, top: 16, bottom: -16, near: 1, far: 50 });
scene.add(sun);

const grass = new THREE.Mesh(new THREE.CircleGeometry(45, 64), new THREE.MeshStandardMaterial({ color: dark ? 0x3d5a35 : 0x7dbb5a, roughness: 0.95 }));
grass.rotation.x = -Math.PI / 2;
grass.receiveShadow = true;
scene.add(grass);

// ---------- materials ----------
function grainTexture(base, lines) {
  const c = document.createElement('canvas');
  c.width = 128; c.height = 128;
  const g = c.getContext('2d');
  g.fillStyle = base; g.fillRect(0, 0, 128, 128);
  for (let i = 0; i < 26; i++) {
    g.strokeStyle = lines; g.globalAlpha = 0.12 + (i % 5) * 0.03; g.lineWidth = 1 + (i % 3);
    g.beginPath(); const y = (i * 37) % 128; g.moveTo(0, y);
    for (let x = 0; x <= 128; x += 8) g.lineTo(x, y + Math.sin(x / 20 + i) * 3);
    g.stroke();
  }
  g.globalAlpha = 0.35; g.strokeStyle = '#000'; g.lineWidth = 3; g.strokeRect(1, 1, 126, 126);
  const t = new THREE.CanvasTexture(c); t.colorSpace = THREE.SRGBColorSpace; return t;
}
const woodMat = new THREE.MeshStandardMaterial({ map: grainTexture('#c98c4b', '#6b3d14'), roughness: 0.7 });
const stoneMat = new THREE.MeshStandardMaterial({ map: grainTexture('#9aa0a6', '#4a4f55'), roughness: 0.85 });
const platMat = new THREE.MeshStandardMaterial({ color: 0x8c8f93, roughness: 0.9 });
const cubeGeo = new THREE.BoxGeometry(U, U, U);
const buddyGeo = new THREE.BoxGeometry(0.62, 0.62, 0.62);

// ---------- physics world + castles ----------
let world;
let bodies = [];   // every movable block, in a fixed order (castle 0 then castle 1)
let meshes = [];
let buddyIdx = []; // indexes into bodies of the 6 buddies (3 per castle)
let castleOf = []; // which player's castle each body belongs to
const matBlock = new CANNON.Material('block');
const matGround = new CANNON.Material('ground');
let group = new THREE.Group();
scene.add(group);

/** Castle layout from the seed. Both castles use the same layout, mirrored, so it's fair. */
function castleLayout(seed) {
  const r = rng(seed);
  const items = []; // {x, y, z (local, +z faces the enemy), kind: 'stone'|'wood'|'buddy'}
  const frontH = 2 + Math.floor(r() * 2);   // 2-3 layers
  const sideH = 2 + Math.floor(r() * 2);
  const backH = 1 + Math.floor(r() * 2);
  const xs = [-1.4, -0.7, 0, 0.7, 1.4];
  const gap = 0.004;
  const y0 = PLAT_TOP + U / 2 + gap;
  const lay = (x, layer, z, kind) => items.push({ x, y: y0 + layer * (U + gap), z, kind });
  for (let l = 0; l < frontH; l++) xs.forEach((x) => lay(x, l, 1.05, l === 0 ? 'stone' : 'wood'));
  for (let l = 0; l < sideH; l++) for (const sx of [-2.1, 2.1]) for (const z of [0.35, -0.35, -1.05]) lay(sx, l, z, l === 0 ? 'stone' : 'wood');
  for (let l = 0; l < backH; l++) xs.forEach((x) => lay(x, l, -1.05, 'wood'));
  lay(0.35, 0, -0.35, 'wood');
  lay(0.35, 1, -0.35, 'wood');
  // buddies: one hiding behind the front wall, one on the inner pillar, one on top of the front wall
  const bud = (x, y, z) => items.push({ x, y, z, kind: 'buddy' });
  bud(-0.75, PLAT_TOP + 0.31 + gap, 0.2);
  bud(0.35, y0 + 2 * (U + gap) - U / 2 + 0.31, -0.35);
  bud(r() < 0.5 ? -0.35 : 0.35, y0 + frontH * (U + gap) - U / 2 + 0.31, 1.05);
  return items;
}

function buildWorld(seed) {
  scene.remove(group);
  group = new THREE.Group();
  scene.add(group);
  world = new CANNON.World({ gravity: new CANNON.Vec3(0, -G, 0) });
  world.allowSleep = true;
  world.broadphase = new CANNON.SAPBroadphase(world);
  world.solver.iterations = 14;
  world.defaultContactMaterial.friction = 0.5;
  world.defaultContactMaterial.restitution = 0.05;
  world.addContactMaterial(new CANNON.ContactMaterial(matBlock, matBlock, { friction: 0.55, restitution: 0.05 }));
  world.addContactMaterial(new CANNON.ContactMaterial(matBlock, matGround, { friction: 0.6, restitution: 0.05 }));

  const ground = new CANNON.Body({ mass: 0, material: matGround });
  ground.addShape(new CANNON.Plane());
  ground.quaternion.setFromEuler(-Math.PI / 2, 0, 0);
  world.addBody(ground);

  bodies = []; meshes = []; buddyIdx = []; castleOf = [];
  const layout = castleLayout(seed);
  for (const p of [0, 1]) {
    const cz = p === 0 ? -CASTLE_Z : CASTLE_Z;
    const facing = p === 0 ? 1 : -1; // local +z points at the enemy
    // static platform
    const plat = new CANNON.Body({ mass: 0, material: matGround });
    plat.addShape(new CANNON.Box(new CANNON.Vec3(2.6, PLAT_TOP / 2, 2.0)));
    plat.position.set(0, PLAT_TOP / 2, cz);
    world.addBody(plat);
    const platMesh = new THREE.Mesh(new THREE.BoxGeometry(5.2, PLAT_TOP, 4.0), platMat);
    platMesh.position.set(0, PLAT_TOP / 2, cz);
    platMesh.receiveShadow = true; platMesh.castShadow = true;
    group.add(platMesh);
    // a coloured flag so you know whose castle is whose
    const pole = new THREE.Mesh(new THREE.CylinderGeometry(0.04, 0.04, 2.6), new THREE.MeshStandardMaterial({ color: 0x444444 }));
    pole.position.set(-2.4, PLAT_TOP + 1.3, cz - 1.7 * facing);
    group.add(pole);
    const flag = new THREE.Mesh(new THREE.PlaneGeometry(0.9, 0.55), new THREE.MeshStandardMaterial({ color: PLAYER_COLORS[p], side: THREE.DoubleSide }));
    flag.position.set(-2.4 + 0.45, PLAT_TOP + 2.3, cz - 1.7 * facing);
    group.add(flag);

    for (const it of layout) {
      const isBuddy = it.kind === 'buddy';
      const half = isBuddy ? 0.31 : U / 2;
      const b = new CANNON.Body({
        mass: isBuddy ? 1.3 : it.kind === 'stone' ? 3 : 1,
        material: matBlock,
        shape: new CANNON.Box(new CANNON.Vec3(half, half, half)),
        linearDamping: 0.05, angularDamping: 0.1,
        sleepSpeedLimit: 0.12, sleepTimeLimit: 0.5,
      });
      b.position.set(it.x * facing, it.y, cz + it.z * facing);
      if (p === 1) b.quaternion.setFromEuler(0, Math.PI, 0);
      world.addBody(b);
      b.sleep();
      const mesh = isBuddy ? makeBuddy(p) : new THREE.Mesh(cubeGeo, it.kind === 'stone' ? stoneMat : woodMat);
      mesh.castShadow = true; mesh.receiveShadow = true;
      group.add(mesh);
      if (isBuddy) buddyIdx.push(bodies.length);
      bodies.push(b); meshes.push(mesh); castleOf.push(p);
    }
  }
  sync();
}

function makeBuddy(p) {
  const g = new THREE.Group();
  const body = new THREE.Mesh(buddyGeo, new THREE.MeshPhysicalMaterial({ color: PLAYER_COLORS[p], roughness: 0.35, clearcoat: 0.6 }));
  body.castShadow = true;
  g.add(body);
  for (const sx of [-0.14, 0.14]) {
    const white = new THREE.Mesh(new THREE.SphereGeometry(0.11, 16, 12), new THREE.MeshStandardMaterial({ color: 0xffffff, roughness: 0.2 }));
    white.scale.set(1, 1, 0.5);
    white.position.set(sx, 0.08, 0.31);
    g.add(white);
    const pupil = new THREE.Mesh(new THREE.SphereGeometry(0.05, 10, 8), new THREE.MeshBasicMaterial({ color: 0x111111 }));
    pupil.position.set(sx + (Math.random() - 0.5) * 0.04, 0.06, 0.36);
    g.add(pupil);
  }
  const mouth = new THREE.Mesh(new THREE.TorusGeometry(0.07, 0.018, 6, 12, Math.PI), new THREE.MeshBasicMaterial({ color: 0x111111 }));
  mouth.rotation.z = Math.PI;
  mouth.position.set(0, -0.1, 0.315);
  g.add(mouth);
  return g;
}

function sync() {
  bodies.forEach((b, i) => {
    meshes[i].position.set(b.position.x, b.position.y, b.position.z);
    meshes[i].quaternion.set(b.quaternion.x, b.quaternion.y, b.quaternion.z, b.quaternion.w);
  });
}

const q3 = (v) => Math.round(v * 1000);
function bodiesFlat() {
  const out = [];
  bodies.forEach((b) => out.push(q3(b.position.x) / 1000, q3(b.position.y) / 1000, q3(b.position.z) / 1000,
    q3(b.quaternion.x) / 1000, q3(b.quaternion.y) / 1000, q3(b.quaternion.z) / 1000, q3(b.quaternion.w) / 1000));
  return out;
}
function setBodies(flat) {
  bodies.forEach((b, i) => {
    const o = i * 7;
    b.position.set(flat[o], flat[o + 1], flat[o + 2]);
    b.quaternion.set(flat[o + 3], flat[o + 4], flat[o + 5], flat[o + 6]);
    b.quaternion.normalize();
    b.velocity.setZero(); b.angularVelocity.setZero();
    b.sleep();
  });
  sync();
}

/** A buddy is still in the game while it's on its castle's platform. */
function buddyAlive(i) {
  const b = bodies[i];
  const cz = castleOf[i] === 0 ? -CASTLE_Z : CASTLE_Z;
  return b.position.y > PLAT_TOP + 0.05 && Math.abs(b.position.x) < 2.75 && Math.abs(b.position.z - cz) < 2.15;
}
const aliveFlags = () => buddyIdx.map(buddyAlive);

// ---------- scenery: slingshots ----------
for (const p of [0, 1]) {
  const z = p === 0 ? -LAUNCH_Z : LAUNCH_Z;
  const s = new THREE.Group();
  const wood = new THREE.MeshStandardMaterial({ color: 0x7a4e26, roughness: 0.7 });
  const stem = new THREE.Mesh(new THREE.CylinderGeometry(0.08, 0.1, 1.0), wood);
  stem.position.y = 0.5;
  s.add(stem);
  for (const sx of [-1, 1]) {
    const arm = new THREE.Mesh(new THREE.CylinderGeometry(0.06, 0.08, 0.7), wood);
    arm.position.set(sx * 0.18, 1.2, 0);
    arm.rotation.z = -sx * 0.45;
    s.add(arm);
  }
  s.position.set(0, 0, z);
  s.traverse((m) => { if (m.isMesh) m.castShadow = true; });
  scene.add(s);
}

// ---------- camera ----------
let me = 0;
let viewing = 'enemy';
function placeCamera(which) {
  viewing = which;
  const s = me === 0 ? 1 : -1; // direction toward the enemy
  if (which === 'enemy') {
    camera.position.set(2.6, 5.2, -s * 5.6);
    controls.target.set(0, 1.4, s * 6.5);
  } else {
    camera.position.set(-5.5, 5.5, -s * 2.5);
    controls.target.set(0, 1.0, -s * CASTLE_Z);
  }
  controls.update();
}

// ---------- aiming ----------
const aimMarker = new THREE.Mesh(new THREE.TorusGeometry(0.35, 0.05, 8, 32), new THREE.MeshBasicMaterial({ color: 0xffffff }));
aimMarker.visible = false;
scene.add(aimMarker);
const previewDots = new THREE.InstancedMesh(new THREE.SphereGeometry(0.06, 8, 6), new THREE.MeshBasicMaterial({ color: 0xffffff, transparent: true, opacity: 0.85 }), 40);
previewDots.visible = false;
scene.add(previewDots);
let aimPoint = null;
let ammoType = 'ball';
const launchPos = () => new THREE.Vector3(0, LAUNCH_Y, me === 0 ? -LAUNCH_Z : LAUNCH_Z);

function powerSpeed() { return 11 + (Number(powerEl.value) / 100) * 10; }

/** Launch velocity that lands on the aim point at this speed (lower arc), ignoring wind. */
function launchVelocity() {
  const L = launchPos();
  const T = aimPoint;
  const s = powerSpeed();
  const dx = T.x - L.x, dz = T.z - L.z;
  const d = Math.hypot(dx, dz);
  const h = T.y - L.y;
  const disc = s ** 4 - G * (G * d * d + 2 * h * s * s);
  const theta = disc >= 0 ? Math.atan((s * s - Math.sqrt(disc)) / (G * d)) : Math.PI / 4;
  const yaw = Math.atan2(dx, dz);
  return new THREE.Vector3(Math.sin(yaw) * Math.cos(theta) * s, Math.sin(theta) * s, Math.cos(yaw) * Math.cos(theta) * s);
}

function updatePreview() {
  if (!aimPoint || !myTurn()) { previewDots.visible = false; aimMarker.visible = false; return; }
  aimMarker.visible = true;
  aimMarker.position.copy(aimPoint).add(new THREE.Vector3(0, 0.03, 0));
  aimMarker.lookAt(camera.position);
  const v = launchVelocity();
  const p = launchPos();
  const m = new THREE.Matrix4();
  let n = 0;
  for (let t = 0.06; n < 40; t += 0.06, n++) {
    const pos = p.clone().addScaledVector(v, t); pos.y -= 0.5 * G * t * t;
    if (pos.y < 0) break;
    m.makeTranslation(pos.x, pos.y, pos.z);
    previewDots.setMatrixAt(n, m);
  }
  previewDots.count = n;
  previewDots.instanceMatrix.needsUpdate = true;
  previewDots.visible = true;
}

// ---------- effects ----------
const effects = [];
function boom(pos) {
  const ball = new THREE.Mesh(new THREE.SphereGeometry(1, 24, 16), new THREE.MeshBasicMaterial({ color: 0xffa640, transparent: true, opacity: 0.85 }));
  ball.position.copy(pos);
  scene.add(ball);
  const light = new THREE.PointLight(0xffaa55, 30, 12);
  light.position.copy(pos);
  scene.add(light);
  const t0 = performance.now();
  effects.push((now) => {
    const u = (now - t0) / 450;
    ball.scale.setScalar(0.3 + u * 3.2);
    ball.material.opacity = Math.max(0, 0.85 * (1 - u));
    light.intensity = Math.max(0, 30 * (1 - u));
    if (u >= 1) { scene.remove(ball); scene.remove(light); return true; }
    return false;
  });
}

const bubbleLayer = document.getElementById('bubbles');
const YELLS = ['Wheee!', 'Noooo!', "I'm out!", 'Not the face!', 'Tell my mom...', 'Worth it', 'AAAAA', 'Bye!', 'Rude!!'];
function yell(worldPos, text) {
  const d = document.createElement('div');
  d.className = 'bubble';
  d.textContent = text;
  bubbleLayer.appendChild(d);
  const t0 = performance.now();
  const anchor = worldPos.clone();
  effects.push((now) => {
    const v = anchor.clone().add(new THREE.Vector3(0, 0.9, 0)).project(camera);
    d.style.left = ((v.x + 1) / 2) * canvas.clientWidth + 'px';
    d.style.top = ((1 - v.y) / 2) * canvas.clientHeight + 'px';
    if (now - t0 > 2200) { d.remove(); return true; }
    return false;
  });
}

// ---------- state ----------
let state = null;
let seed = null;
let busy = false;
let seenMoves = -1;
const hud = document.getElementById('hud');
const windEl = document.getElementById('wind');
const bar = document.getElementById('bar');
const powerEl = document.getElementById('power');
const fireBtn = document.getElementById('fire');
const ammoBtns = [...document.querySelectorAll('[data-ammo]')];
const viewBtn = document.getElementById('view');

function myTurn() { return state && !state.over && state.turn === me && !busy; }

function updateUi() {
  const mine = myTurn();
  bar.style.display = mine ? 'flex' : 'none';
  const w = state ? windFor(state.seed, state.moves) : 0;
  // wind is along world x; show it from this player's point of view
  const screenW = me === 0 ? -w : w;
  windEl.textContent = state && !state.over ? `Wind ${screenW < 0 ? '←' : screenW > 0 ? '→' : '·'} ${Math.abs(w).toFixed(1)}` : '';
  ammoBtns.forEach((b) => {
    const t = b.dataset.ammo;
    const left = t === 'ball' ? Infinity : (state && state.ammo ? state.ammo[t] : 0);
    b.disabled = left <= 0;
    b.classList.toggle('on', t === ammoType);
    b.querySelector('small').textContent = t === 'ball' ? '∞' : `×${left}`;
  });
  if (ammoType !== 'ball' && state && state.ammo && state.ammo[ammoType] <= 0) ammoType = 'ball';
  fireBtn.disabled = !aimPoint;
  if (!state) hud.textContent = '';
  else if (busy) hud.textContent = '';
  else if (state.over) hud.textContent = 'Game over';
  else if (mine) hud.textContent = aimPoint ? 'Adjust power, then Fire!' : "Tap the enemy castle to aim";
  else hud.textContent = 'Waiting for the other player…';
  updatePreview();
}

window.applyState = function (st) {
  const prev = state;
  state = st;
  if (st.seed !== seed || st.me !== me) {
    seed = st.seed;
    me = st.me;
    if (st.colors) {
      const mine = parseInt(String(st.colors.me).replace('#', ''), 16);
      const theirs = parseInt(String(st.colors.them).replace('#', ''), 16);
      PLAYER_COLORS = me === 0 ? [mine, theirs] : [theirs, mine];
    }
    buildWorld(seed);
    if (st.bodies && st.bodies.length === bodies.length * 7) setBodies(st.bodies);
    placeCamera('enemy');
    aimPoint = null;
    let seen = -1;
    try { seen = parseInt(localStorage.getItem('blox-seen-' + seed) || '-1', 10); } catch (e) {}
    if (st.replay && st.lastBy !== st.meId && st.moves > seen) playReplay(st);
    seenMoves = st.moves;
    try { localStorage.setItem('blox-seen-' + seed, String(st.moves)); } catch (e) {}
    updateUi();
    return;
  }
  if (prev && st.moves > seenMoves && !busy) {
    seenMoves = st.moves;
    try { localStorage.setItem('blox-seen-' + seed, String(st.moves)); } catch (e) {}
    if (st.lastBy !== st.meId && st.replay) { playReplay(st); }
    else if (st.bodies) setBodies(st.bodies);
  } else if (!busy && st.bodies && st.moves === seenMoves) {
    setBodies(st.bodies);
  }
  updateUi();
};

// ---------- firing (local player) ----------
function fire() {
  if (!myTurn() || !aimPoint) return;
  const type = ammoType;
  const spec = AMMO[type];
  const v = launchVelocity();
  const wind = windFor(state.seed, state.moves);
  busy = true;
  updateUi();
  aimMarker.visible = false; previewDots.visible = false;

  const ball = new CANNON.Body({ mass: spec.mass, material: matBlock, shape: new CANNON.Sphere(spec.r), linearDamping: 0.01 });
  const L = launchPos();
  ball.position.set(L.x, L.y, L.z);
  ball.velocity.set(v.x, v.y, v.z);
  ball.allowSleep = false;
  world.addBody(ball);
  const ballMesh = new THREE.Mesh(new THREE.SphereGeometry(spec.r, 24, 16), new THREE.MeshStandardMaterial({ color: spec.color, roughness: type === 'heavy' ? 0.3 : 0.6, metalness: type === 'heavy' ? 0.7 : 0 }));
  ballMesh.castShadow = true;
  scene.add(ballMesh);

  const startAlive = aliveFlags();
  const startPos = bodies.map((b) => b.position.clone());
  const frames = [];
  let exploded = null;
  let armed = false;
  if (type === 'bomb') {
    ball.addEventListener('collide', () => { if (!exploded && armed) exploded = { pending: true }; });
  }
  let simT = 0, acc = 0, last = performance.now(), lastRec = -1, restFor = 0;

  effects.push((now) => {
    acc += Math.min(0.05, Math.max(0, (now - last) / 1000));
    last = now;
    while (acc >= STEP) {
      ball.applyForce(new CANNON.Vec3(wind * spec.mass, 0, 0), ball.position);
      world.step(STEP);
      acc -= STEP;
      simT += STEP;
      if (simT > 0.15) armed = true;
      if (exploded && exploded.pending) {
        exploded = { t: simT, x: ball.position.x, y: ball.position.y, z: ball.position.z };
        explode(ball.position);
        world.removeBody(ball);
      }
      const fi = Math.floor(simT * REC_FPS);
      if (fi > lastRec) {
        lastRec = fi;
        frames.push({ b: bodies.map((b) => [b.position.x, b.position.y, b.position.z, b.quaternion.x, b.quaternion.y, b.quaternion.z, b.quaternion.w]), ball: exploded ? null : [ball.position.x, ball.position.y, ball.position.z] });
      }
      const resting = bodies.every((b) => b.sleepState === CANNON.Body.SLEEPING || (b.velocity.length() < 0.06 && b.angularVelocity.length() < 0.1));
      const ballDone = exploded || ball.position.y < 0.5 || ball.velocity.length() < 0.3;
      restFor = resting && ballDone && simT > 0.8 ? restFor + STEP : 0;
    }
    // follow the ball with a gentle camera drift
    if (!exploded) ballMesh.position.set(ball.position.x, ball.position.y, ball.position.z);
    else ballMesh.visible = false;
    sync();
    announceKnockouts(startAlive);
    if (restFor > 0.5 || simT > MAX_SIM_S) {
      world.removeBody(ball);
      scene.remove(ballMesh);
      bodies.forEach((b) => { b.velocity.setZero(); b.angularVelocity.setZero(); b.sleep(); });
      const moved = [];
      bodies.forEach((b, i) => { if (b.position.distanceTo(startPos[i]) > 0.01) moved.push(i); });
      const replay = encodeReplay(frames, moved, exploded, type);
      busy = false;
      aimPoint = null;
      bridge.submitMove(JSON.stringify({
        type, bodies: bodiesFlat(), gems: aliveFlags(), replay,
      }));
      updateUi();
      return true;
    }
    return false;
  });
}

function explode(pos) {
  boom(new THREE.Vector3(pos.x, pos.y, pos.z));
  const R = 1.8;
  bodies.forEach((b) => {
    const d = b.position.vsub(pos);
    const dist = d.length();
    if (dist > R) return;
    b.wakeUp();
    d.normalize();
    d.y += 0.35;
    const k = (1 - dist / R) * 5 * b.mass;
    b.applyImpulse(new CANNON.Vec3(d.x * k, d.y * k, d.z * k), b.position);
  });
}

let announced = new Set();
function announceKnockouts(startAlive) {
  buddyIdx.forEach((bi, k) => {
    if (startAlive[k] && !buddyAlive(bi) && !announced.has(bi)) {
      announced.add(bi);
      yell(meshes[bi].position, YELLS[Math.floor(Math.random() * YELLS.length)]);
    }
  });
}

// ---------- replay encoding / playback ----------
function encodeReplay(frames, moved, exploded, type) {
  const head = [type, moved.join(','), exploded ? [Math.round(exploded.t * 1000), q3(exploded.x), q3(exploded.y), q3(exploded.z)].join(',') : ''].join('/');
  const body = frames.map((f) => {
    const parts = moved.map((i) => f.b[i].map(q3).join(','));
    parts.push(f.ball ? f.ball.map(q3).join(',') : '');
    return parts.join(',');
  }).join(';');
  return head + '|' + body;
}

function playReplay(st) {
  const [head, body] = String(st.replay).split('|');
  const [type, movedStr, exStr] = head.split('/');
  const moved = movedStr ? movedStr.split(',').map(Number) : [];
  const ex = exStr ? exStr.split(',').map(Number) : null;
  const frames = (body || '').split(';').filter(Boolean).map((f) => f.split(',').map((v) => (v === '' ? null : Number(v) / 1000)));
  if (!frames.length) { if (st.bodies) setBodies(st.bodies); return; }
  busy = true;
  updateUi();
  // Start from the stored "before" positions where we have them (first frame)
  const spec = AMMO[type] || AMMO.ball;
  const ballMesh = new THREE.Mesh(new THREE.SphereGeometry(spec.r, 24, 16), new THREE.MeshStandardMaterial({ color: spec.color, metalness: type === 'heavy' ? 0.7 : 0, roughness: 0.4 }));
  ballMesh.castShadow = true;
  scene.add(ballMesh);
  const startAlive = aliveFlags();
  const t0 = performance.now() + 300;
  let boomed = false;
  announced = new Set();
  const per = 7;
  effects.push((now) => {
    const t = Math.max(0, (now - t0) / 1000);
    const fi = Math.min(frames.length - 1, Math.floor(t * REC_FPS));
    const fj = Math.min(frames.length - 1, fi + 1);
    const k = Math.min(1, t * REC_FPS - fi);
    const a = frames[fi], b = frames[fj];
    moved.forEach((id, n) => {
      const o = n * per;
      const m = meshes[id];
      m.position.set(a[o] + (b[o] - a[o]) * k, a[o + 1] + (b[o + 1] - a[o + 1]) * k, a[o + 2] + (b[o + 2] - a[o + 2]) * k);
      const qa = new THREE.Quaternion(a[o + 3], a[o + 4], a[o + 5], a[o + 6]).normalize();
      const qb = new THREE.Quaternion(b[o + 3], b[o + 4], b[o + 5], b[o + 6]).normalize();
      m.quaternion.slerpQuaternions(qa, qb, k);
      bodies[id].position.set(m.position.x, m.position.y, m.position.z);
    });
    const bo = moved.length * per;
    if (a[bo] != null && a[bo] !== undefined && !Number.isNaN(a[bo])) {
      ballMesh.visible = true;
      ballMesh.position.set(a[bo], a[bo + 1], a[bo + 2]);
    } else ballMesh.visible = false;
    if (ex && !boomed && t * 1000 >= ex[0]) { boomed = true; boom(new THREE.Vector3(ex[1] / 1000, ex[2] / 1000, ex[3] / 1000)); }
    announceKnockouts(startAlive);
    if (t > frames.length / REC_FPS + 0.4) {
      scene.remove(ballMesh);
      busy = false;
      if (state.bodies) setBodies(state.bodies);
      updateUi();
      return true;
    }
    return false;
  });
}

// ---------- input ----------
const ray = new THREE.Raycaster();
let down = null;
canvas.addEventListener('pointerdown', (e) => { down = { x: e.clientX, y: e.clientY, t: performance.now() }; });
canvas.addEventListener('pointerup', (e) => {
  if (!down) return;
  const moved = Math.hypot(e.clientX - down.x, e.clientY - down.y);
  const quick = performance.now() - down.t < 450;
  down = null;
  if (moved > 12 || !quick || !myTurn()) return;
  const rect = canvas.getBoundingClientRect();
  const p = new THREE.Vector2(((e.clientX - rect.left) / rect.width) * 2 - 1, -((e.clientY - rect.top) / rect.height) * 2 + 1);
  ray.setFromCamera(p, camera);
  const targets = meshes.filter((m, i) => castleOf[i] !== me);
  const hits = ray.intersectObjects([...targets, grass], true);
  if (!hits.length) return;
  const pt = hits[0].point;
  // only aim at the far half of the field
  if ((me === 0 && pt.z < 0) || (me === 1 && pt.z > 0)) return;
  aimPoint = pt.clone();
  updateUi();
});
ammoBtns.forEach((b) => b.addEventListener('click', () => { if (!b.disabled) { ammoType = b.dataset.ammo; updateUi(); } }));
powerEl.addEventListener('input', updatePreview);
fireBtn.addEventListener('click', fire);
viewBtn.addEventListener('click', () => { placeCamera(viewing === 'enemy' ? 'mine' : 'enemy'); viewBtn.textContent = viewing === 'enemy' ? 'My castle' : 'Enemy castle'; });

// ---------- loop ----------
function resize() {
  if (!canvas.clientHeight && window.innerHeight) canvas.style.height = window.innerHeight + 'px';
  if (!canvas.clientWidth && window.innerWidth) canvas.style.width = window.innerWidth + 'px';
  const w = canvas.clientWidth || window.innerWidth, h = canvas.clientHeight || window.innerHeight;
  if (!w || !h) return;
  renderer.setSize(w, h, false);
  camera.aspect = w / h;
  camera.fov = w / h < 0.75 ? 58 : 48;
  camera.updateProjectionMatrix();
}
window.addEventListener('resize', resize);
if (window.ResizeObserver) new ResizeObserver(resize).observe(canvas);
resize();
placeCamera('enemy');

let lastSize = '', lastTick = 0;
function tick(now) {
  lastTick = performance.now();
  const size = canvas.clientWidth + 'x' + canvas.clientHeight;
  if (size !== lastSize) { lastSize = size; resize(); }
  for (let i = effects.length - 1; i >= 0; i--) if (effects[i](now)) effects.splice(i, 1);
  if (aimMarker.visible) aimMarker.lookAt(camera.position);
  controls.update();
  renderer.render(scene, camera);
}
function frame(now) { tick(now); requestAnimationFrame(frame); }
requestAnimationFrame(frame);
setInterval(() => { if (performance.now() - lastTick > 120) tick(performance.now()); }, 33);

window.__blox = {
  aimAt: (x, y, z) => { aimPoint = new THREE.Vector3(x, y, z); updateUi(); },
  setAmmo: (t) => { ammoType = t; updateUi(); },
  setPower: (v) => { powerEl.value = v; updatePreview(); },
  fire, busy: () => busy, alive: aliveFlags, enemyCenter: () => [0, 1.6, me === 0 ? CASTLE_Z : -CASTLE_Z],
};
bridge.ready();
