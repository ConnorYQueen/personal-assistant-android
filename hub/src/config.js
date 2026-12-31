import { execFileSync } from 'node:child_process';
import { X509Certificate, createHash, randomBytes } from 'node:crypto';
import { chmodSync, existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { isIPv4 } from 'node:net';
import { homedir } from 'node:os';
import { join } from 'node:path';

export const configDir = process.env.YORK_CONFIG_DIR ?? join(homedir(), '.config', 'york');
const token = () => randomBytes(32).toString('base64url');
const file = (name) => join(configDir, name);

export function init(host) {
  const [a, b] = host.split('.').map(Number);
  if (!isIPv4(host) || !(host === '127.0.0.1' || (a === 100 && b >= 64 && b <= 127))) throw new Error('Use this server’s own Tailscale address (100.64.0.0 to 100.127.255.255).');
  mkdirSync(configDir, { recursive: true, mode: 0o700 });
  chmodSync(configDir, 0o700);
  if (!existsSync(file('hub.json')))
    save({ host, devicePort: 17443, agentPort: 17480, deviceToken: token(), agentToken: token(), nodUrl: 'http://localhost:4310', nodToken: '' });
  if (!existsSync(file('tls.key')))
    execFileSync('openssl', ['req', '-x509', '-newkey', 'ec', '-pkeyopt', 'ec_paramgen_curve:prime256v1', '-nodes', '-days', '3650',
      '-subj', '/CN=york-hub', '-addext', `subjectAltName=IP:${host}`, '-keyout', file('tls.key'), '-out', file('tls.crt')], { stdio: 'ignore' });
  chmodSync(file('tls.key'), 0o600);
  return load();
}

export function save(config) {
  writeFileSync(file('hub.json'), JSON.stringify(config, null, 2), { mode: 0o600 });
}

export function load() {
  const config = JSON.parse(readFileSync(file('hub.json'), 'utf8'));
  for (const name of ['deviceToken', 'agentToken'])
    if (typeof config[name] !== 'string' || config[name].length < 32) throw new Error(`${name} must have at least 32 characters.`);
  if (config.deviceToken === config.agentToken) throw new Error('The phone and agent tokens must differ.');
  return { ...config, key: readFileSync(file('tls.key')), cert: readFileSync(file('tls.crt')) };
}

export const pin = (cert) => createHash('sha256').update(new X509Certificate(cert).raw).digest('hex');

export function pairingCode(config) {
  return 'york://pair#' + Buffer.from(JSON.stringify({ u: `wss://${config.host}:${config.devicePort}/device`, t: config.deviceToken, p: pin(config.cert) })).toString('base64url');
}
