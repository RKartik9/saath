const assert = require('assert');
const WebSocket = require('ws');
const { start } = require('./server');

const PORT = 18080;
const wss = start({ port: PORT, ttlMs: 300, maxFails: 5 });

function client() {
  const ws = new WebSocket('ws://localhost:' + PORT);
  const q = [], waiters = [];
  ws.on('message', (d) => { const m = JSON.parse(d); waiters.length ? waiters.shift()(m) : q.push(m); });
  ws.next = () => new Promise((r) => (q.length ? r(q.shift()) : waiters.push(r)));
  ws.put = (m) => ws.send(JSON.stringify(m));
  return new Promise((r) => ws.on('open', () => r(ws)));
}

(async () => {
  // pair + relay
  const host = await client(); host.put({ t: 'host' });
  const { code } = await host.next();
  assert.match(code, /^\d{6}$/);
  const viewer = await client(); viewer.put({ t: 'join', code, name: 'Rohit' });
  assert.deepStrictEqual(await viewer.next(), { t: 'joined' });
  assert.deepStrictEqual(await host.next(), { t: 'request', name: 'Rohit' });
  host.put({ t: 'allow' });
  assert.deepStrictEqual(await viewer.next(), { t: 'allow' });

  // code is single use
  const late = await client(); late.put({ t: 'join', code });
  assert.strictEqual((await late.next()).e, 'bad_code');

  // host leaving notifies viewer
  host.close();
  assert.deepStrictEqual(await viewer.next(), { t: 'bye' });

  // brute force: 5 bad codes then locked out, even with the right code
  const h2 = await client(); h2.put({ t: 'host' });
  const { code: c2 } = await h2.next();
  const bad = c2 === '000000' ? '000001' : '000000';
  for (let i = 0; i < 4; i++) { late.put({ t: 'join', code: bad }); assert.strictEqual((await late.next()).e, 'bad_code'); }
  late.put({ t: 'join', code: c2 });
  assert.strictEqual((await late.next()).e, 'too_many_attempts');

  // expiry
  assert.deepStrictEqual(await h2.next(), { t: 'expired' });

  console.log('ok');
  wss.close(); process.exit(0);
})().catch((e) => { console.error(e); process.exit(1); });
