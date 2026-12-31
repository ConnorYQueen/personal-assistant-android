import { StreamableHTTPServerTransport } from '@modelcontextprotocol/sdk/server/streamableHttp.js';
import { createHash, timingSafeEqual } from 'node:crypto';
import { createServer as createHttp } from 'node:http';
import { createServer as createHttps } from 'node:https';
import { WebSocketServer } from 'ws';
import { Phone } from './phone.js';
import { createTools } from './tools.js';

const digest = (value) => createHash('sha256').update(value).digest();
const authorized = (request, token) => {
  const given = /^Bearer (\S{32,200})$/.exec(request.headers.authorization ?? '')?.[1];
  return Boolean(given) && timingSafeEqual(digest(given), digest(token));
};
const json = (response, code, error) => {
  response.writeHead(code, { 'Content-Type': 'application/json', 'Cache-Control': 'no-store' });
  response.end(JSON.stringify({ error }));
};

export async function startHub(config, { log = (entry) => console.log(JSON.stringify({ at: new Date().toISOString(), ...entry })) } = {}) {
  const phone = new Phone();
  const sockets = new WebSocketServer({ noServer: true, maxPayload: 4 * 1024 * 1024 });
  const device = createHttps({ key: config.key, cert: config.cert, minVersion: 'TLSv1.3' }, (_request, response) => json(response, 404, 'Not found.'));
  device.on('upgrade', (request, socket, head) => {
    socket.on('error', () => {});
    if (request.url !== '/device' || request.headers.origin || !authorized(request, config.deviceToken)) {
      log({ event: 'phone_refused' });
      socket.end('HTTP/1.1 401 Unauthorized\r\nConnection: close\r\n\r\n');
      return;
    }
    sockets.handleUpgrade(request, socket, head, (client) => {
      client.alive = true;
      client.on('pong', () => (client.alive = true));
      // A slow upload of photos holds back the pong, but the phone is clearly still there.
      socket.on('data', () => (client.alive = true));
      client.on('close', () => log({ event: 'phone_disconnected' }));
      phone.attach(client);
      log({ event: 'phone_connected' });
    });
  });
  const heartbeat = setInterval(() => {
    for (const client of sockets.clients) {
      if (!client.alive) client.terminate();
      else { client.alive = false; client.ping(); }
    }
  }, 25_000);
  heartbeat.unref();

  const agent = createHttp(async (request, response) => {
    try {
      const hosts = [`${config.host}:${agent.address().port}`, ...(config.agentHosts ?? [])];
      if (!hosts.includes(request.headers.host) || request.headers.origin) return json(response, 403, 'This host is not permitted.');
      if (!authorized(request, config.agentToken)) { log({ event: 'agent_refused' }); return json(response, 401, 'Enter the York agent token.'); }
      if (request.url !== '/mcp') return json(response, 404, 'Not found.');
      if (request.method !== 'POST') return json(response, 405, 'Use POST.');
      const server = createTools(phone, log);
      const transport = new StreamableHTTPServerTransport({ sessionIdGenerator: undefined, enableJsonResponse: true });
      response.on('close', () => { void transport.close(); void server.close(); });
      await server.connect(transport);
      await transport.handleRequest(request, response);
    } catch (error) {
      log({ event: 'agent_error', kind: error.code ?? error.name });
      if (!response.headersSent) json(response, 500, 'The hub could not handle this request.');
    }
  });
  const listen = (server, port) => new Promise((resolve, reject) => { server.once('error', reject); server.listen(port, config.host, resolve); });
  await listen(device, config.devicePort);
  await listen(agent, config.agentPort);
  return {
    phone,
    devicePort: device.address().port,
    agentPort: agent.address().port,
    async close() {
      clearInterval(heartbeat);
      for (const client of sockets.clients) client.terminate();
      device.closeAllConnections(); agent.closeAllConnections();
      await Promise.all([device, agent].map((server) => new Promise((done) => server.close(done))));
    },
  };
}
