'use strict';

// Node hosting-panel adapter. No third-party dependencies or secret logging.
const fs = require('fs');
const path = require('path');
const os = require('os');
const { spawn } = require('child_process');

const allowedKeys = new Set(['LISTEN_ADDR', 'PUBLIC_PORT', 'DOMAIN', 'RELAY_HOST', 'CF_API_TOKEN', 'CF_ZONE_ID', 'CF_OWNER_TAG', 'KEEP_SRV_RECORDS']);
function readEnv(file) {
  const values = {};
  if (!fs.existsSync(file)) return values;
  for (const line of fs.readFileSync(file, 'utf8').split(/\r?\n/)) {
    if (/^\s*(?:#|$)/.test(line)) continue;
    const match = line.match(/^\s*([A-Z_][A-Z0-9_]*)\s*=\s*([^\r\n]*)$/);
    if (!match || !allowedKeys.has(match[1])) throw new Error('Unsupported .env entry (content hidden)');
    values[match[1]] = match[2].trim();
  }
  return values;
}
try {
  if (os.platform() !== 'linux') throw new Error('The relay requires a Linux container');
  const binaries = { x64: 'csrelay-linux-amd64', arm64: 'csrelay-linux-arm64' };
  const binary = binaries[os.arch()];
  if (!binary) throw new Error('Unsupported container architecture: ' + os.arch());
  const fileEnv = readEnv(path.join(__dirname, '.env'));
  const assigned = process.env.SERVER_PORT || process.env.PORT || fileEnv.PUBLIC_PORT || '19100';
  if (!/^\d+$/.test(assigned) || +assigned < 1 || +assigned > 65535) throw new Error('Invalid assigned port');
  // An unexpected panel allocation must not silently publish incorrect SRV ports.
  if (+assigned !== 19100) throw new Error('Expected assigned port 19100, panel reports ' + assigned);
  const env = { ...process.env, ...fileEnv,
    LISTEN_ADDR: '0.0.0.0:' + assigned,
    PUBLIC_PORT: assigned,
    DOMAIN: fileEnv.DOMAIN || 'cscloud.cyou',
    RELAY_HOST: fileEnv.RELAY_HOST || 'relay.cscloud.cyou',
    CF_OWNER_TAG: fileEnv.CF_OWNER_TAG || 'csrelay-node-19100',
    KEEP_SRV_RECORDS: fileEnv.KEEP_SRV_RECORDS || 'true' };
  if (!!env.CF_API_TOKEN !== !!env.CF_ZONE_ID) throw new Error('Set both Cloudflare credentials or neither');
  if (!env.CF_API_TOKEN) console.log('STAGING: Cloudflare DNS is disabled; do not cut over DNS yet.');
  const executable = path.join(__dirname, binary);
  // Some SFTP panel uploads drop execute bits. Owner can add it on a writable volume.
  fs.chmodSync(executable, 0o700);
  const child = spawn(executable, [], { env, cwd: __dirname, stdio: 'inherit' });
  let stopping = false;
  function stop(signal) {
    if (stopping) return;
    stopping = true;
    child.kill(signal);
    const timer = setTimeout(() => child.kill('SIGKILL'), 10000);
    timer.unref();
  }
  process.on('SIGTERM', () => stop('SIGTERM'));
  process.on('SIGINT', () => stop('SIGINT'));
  child.on('error', error => { console.error('Could not launch relay:', error.message); process.exitCode = 1; });
  child.on('exit', (code, signal) => {
    console.log('Relay exited', code === null ? signal : code);
    process.exitCode = stopping ? 0 : (code || 1);
  });
} catch (error) {
  console.error('Relay startup failed:', error.message);
  process.exitCode = 1;
}
