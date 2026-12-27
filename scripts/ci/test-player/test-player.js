'use strict';
// Headless test client for the TotemOfNull functional harness.
//
// It joins the live Paper server over the real Minecraft protocol (offline mode), so the server
// creates a genuine Player with an inventory, permissions and attack handling. The harness (running
// on the server) sends one action at a time through a JSON file; the client executes it and writes
// its own view of the world back to a JSON file. The harness asserts server-side effects (Bukkit
// events, entity health, registries), so this client never reports a gameplay result by itself.
//
// Usage: node test-player.js --host 127.0.0.1 --port 25565 --username FtLeader --dir <control-dir>
// Control files in <dir>: bot-cmd.json (written by the harness), bot-ack.json (written here).
// Actions: status | chat | attackNearest | walk | quit
// The process exits when the connection ends, or when the harness sends quit.

const fs = require('fs');
const path = require('path');
const mineflayer = require('mineflayer');

function arg(name, fallback) {
  const i = process.argv.indexOf('--' + name);
  return i >= 0 && i + 1 < process.argv.length ? process.argv[i + 1] : fallback;
}

const host = arg('host', '127.0.0.1');
const port = Number(arg('port', '25565'));
const username = arg('username', 'FtLeader');
const dir = arg('dir', '.');
const cmdFile = path.join(dir, 'bot-cmd.json');
const ackFile = path.join(dir, 'bot-ack.json');
const stateFile = path.join(dir, 'bot-state.json');

const log = (msg) => console.log(`[test-player ${new Date().toISOString()}] ${msg}`);
let lastId = 0;
let busy = false;
let bot = null;
let ended = false;

function writeAtomic(file, obj) {
  const tmp = file + '.tmp';
  fs.writeFileSync(tmp, JSON.stringify(obj));
  fs.renameSync(tmp, file);
}

function ack(id, ok, detail, extra) {
  writeAtomic(ackFile, Object.assign({ id, ok, detail }, extra || {}));
}

function setState(state) {
  writeAtomic(stateFile, Object.assign({ username }, state));
}

function snapshot() {
  if (!bot || !bot.entity) {
    return { spawned: false };
  }
  const p = bot.entity.position;
  return {
    spawned: true,
    username: bot.username,
    health: bot.health,
    gameMode: bot.game && bot.game.gameMode,
    position: { x: p.x, y: p.y, z: p.z },
    heldItem: bot.heldItem ? bot.heldItem.name : null,
    inventory: bot.inventory.items().map((i) => `${i.name}x${i.count}@${i.slot}`),
  };
}

function nearestEntity(name, range) {
  let best = null;
  let bestDist = Infinity;
  for (const e of Object.values(bot.entities)) {
    if (e === bot.entity || e.name !== name || !e.position) {
      continue;
    }
    const d = e.position.distanceTo(bot.entity.position);
    if (d <= range && d < bestDist) {
      best = e;
      bestDist = d;
    }
  }
  return best;
}

// Swings at the nearest entity with the given name, `times` times, one swing per attack cooldown.
// Each swing is a real attack packet; the server applies damage and fires Bukkit events.
function attackNearest(cmd) {
  const name = cmd.target;
  const times = Math.max(1, Math.min(Number(cmd.times) || 1, 20));
  const interval = Math.max(100, Math.min(Number(cmd.intervalMs) || 650, 2000));
  const range = Number(cmd.range) || 3.5;
  let swings = 0;
  let misses = 0;
  const swing = () => {
    const target = nearestEntity(name, 16);
    if (!target) {
      return ack(cmd.id, false, `no entity named ${name} within 16 blocks`, { swings, misses, snapshot: snapshot() });
    }
    if (target.position.distanceTo(bot.entity.position) > range) {
      misses++;
      if (misses > 10) {
        return ack(cmd.id, false, `${name} stayed out of reach (${range} blocks)`, { swings, misses, snapshot: snapshot() });
      }
      return setTimeout(swing, interval);
    }
    bot.lookAt(target.position.offset(0, target.height / 2, 0), true);
    bot.attack(target);
    swings++;
    if (swings >= times) {
      return ack(cmd.id, true, `swung ${swings} time(s) at ${name} ${target.uuid || target.id}`, { swings, misses, snapshot: snapshot() });
    }
    setTimeout(swing, interval);
  };
  swing();
}

// Holds the forward movement key for `ms` milliseconds, facing `yaw` degrees. The mineflayer convention is that the
// view direction is (-sin yaw, -cos yaw): yaw 0 faces north (-z), 180 south (+z), -90 east (+x), 90 west (-x).
// The client really moves; the server then reports the new position through its own packets.
function walk(cmd) {
  const yaw = (Number(cmd.yaw) || 0) * Math.PI / 180;
  const ms = Math.max(100, Math.min(Number(cmd.ms) || 1000, 10000));
  const before = snapshot();
  bot.look(yaw, 0, true);
  bot.setControlState('sprint', false);
  bot.setControlState('forward', true);
  setTimeout(() => {
    bot.setControlState('forward', false);
    ack(cmd.id, true, `walked ${ms} ms at yaw ${cmd.yaw}`, { before, snapshot: snapshot() });
    busy = false;
  }, ms);
}

function handle(cmd) {
  switch (cmd.action) {
    case 'status':
      return ack(cmd.id, true, 'status', { snapshot: snapshot() });
    case 'chat':
      // Slash-prefixed text is sent as a real chat command packet.
      bot.chat(String(cmd.text));
      return ack(cmd.id, true, `sent ${cmd.text}`, { snapshot: snapshot() });
    case 'attackNearest':
      return attackNearest(cmd);
    case 'walk':
      return walk(cmd);
    case 'quit':
      ack(cmd.id, true, 'quitting', { snapshot: snapshot() });
      ended = true;
      bot.quit('harness requested quit');
      return;
    default:
      return ack(cmd.id, false, `unknown action ${cmd.action}`);
  }
}

function poll() {
  // Before the entity exists only status is answered (with spawned=false), so a harness can see the client's state.
  if (busy || ended || !bot || !fs.existsSync(cmdFile)) {
    return;
  }
  let cmd;
  try {
    cmd = JSON.parse(fs.readFileSync(cmdFile, 'utf8'));
  } catch (e) {
    return; // partially written; the harness writes atomically, so this is only a race.
  }
  if (!cmd || typeof cmd.id !== 'number' || cmd.id <= lastId) {
    return;
  }
  if (!bot.entity && cmd.action !== 'status') {
    return;
  }
  lastId = cmd.id;
  busy = true;
  log(`command ${cmd.id}: ${cmd.action}`);
  try {
    handle(cmd);
  } catch (e) {
    ack(cmd.id, false, `exception: ${e && e.message}`);
  }
  // attackNearest and walk complete asynchronously; release the lock when their ack is written.
  if (cmd.action !== 'attackNearest' && cmd.action !== 'walk') {
    busy = false;
  } else {
    const wait = setInterval(() => {
      const current = fs.existsSync(ackFile) ? JSON.parse(fs.readFileSync(ackFile, 'utf8')) : null;
      if (current && current.id === cmd.id) {
        clearInterval(wait);
        busy = false;
      }
    }, 50);
  }
}

function connect() {
  bot = mineflayer.createBot({
    host,
    port,
    username,
    version: '1.21.11',
    auth: 'offline',
    hideErrors: false,
    checkTimeoutInterval: 60 * 1000,
  });
  bot.once('spawn', () => {
    log(`spawned as ${bot.username} at ${JSON.stringify(bot.entity.position)}`);
    setState({ spawned: true, ended: false });
  });
  bot.on('kicked', (reason) => {
    log(`kicked: ${JSON.stringify(reason)}`);
    setState({ spawned: true, ended: true, kicked: JSON.stringify(reason) });
  });
  bot.on('error', (err) => log(`error: ${err && err.stack ? err.stack : err}`));
  bot.on('end', (reason) => {
    log(`connection ended: ${reason}`);
    setState({ spawned: true, ended: true, reason: String(reason) });
    process.exit(0);
  });
  setInterval(poll, 100);
}

log(`connecting to ${host}:${port} as ${username}, control dir ${dir}`);
connect();
