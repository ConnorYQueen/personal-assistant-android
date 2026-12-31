import { createInterface } from 'node:readline';
import { Writable } from 'node:stream';
import { init, load, pairingCode, save } from './config.js';
import { startHub } from './hub.js';
import { createNod } from './nod.js';

const [command = 'run', value] = process.argv.slice(2);
if (command === 'init') {
  if (!value) throw new Error('Usage: node src/main.js init <tailscale-ip>');
  init(value);
  console.log('York hub is set up.');
} else if (command === 'pair') {
  console.log(pairingCode(load()));
} else if (command === 'agent') {
  const config = load();
  console.log(`URL: http://${config.host}:${config.agentPort}/mcp\nAccess token: ${config.agentToken}`);
} else if (command === 'nod-token') {
  const input = createInterface({ input: process.stdin, output: new Writable({ write: (_chunk, _encoding, done) => done() }), terminal: Boolean(process.stdin.isTTY) });
  process.stdout.write('Paste your Nod access token (hidden), then press Enter: ');
  input.question('', (token) => {
    input.close();
    if (token.trim().length < 20) { console.log('\nThat is too short, so nothing was saved.'); process.exitCode = 1; return; }
    const { key: _key, cert: _cert, ...config } = load();
    save({ ...config, nodToken: token.trim() });
    console.log('\nSaved. Restart the hub to use it.');
  });
} else if (command === 'run') {
  const config = load();
  const hub = await startHub(config);
  if (config.nodToken) { const nod = createNod(config); hub.phone.onAsk = nod; hub.phone.onForget = nod.stop; }
  console.log(JSON.stringify({ event: 'started', host: config.host, devicePort: hub.devicePort, agentPort: hub.agentPort, nod: Boolean(config.nodToken) }));
  for (const signal of ['SIGINT', 'SIGTERM']) process.once(signal, () => void hub.close().then(() => process.exit(0)));
} else throw new Error(`Unknown command: ${command}`);
