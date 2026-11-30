// Signaling only: pairs a host and a viewer by one-time code and relays SDP/ICE.
// It never sees video or input — those go peer-to-peer over WebRTC.
const { WebSocketServer } = require('ws');
const crypto = require('crypto');

function start({ port = process.env.PORT || 8080, ttlMs = 10 * 60_000, maxFails = 5 } = {}) {
  const rooms = new Map(); // code -> host socket (waiting for a viewer)
  const fails = new Map(); // ip -> { n, until }
  // ponytail: in-memory per-IP limit; fine for one instance, move to Redis if you scale out

  const send = (ws, msg) => ws && ws.readyState === 1 && ws.send(JSON.stringify(msg));
  const newCode = () => {
    let c;
    do c = String(crypto.randomInt(0, 1e6)).padStart(6, '0'); while (rooms.has(c));
    return c;
  };

  const wss = new WebSocketServer({ port, maxPayload: 64 * 1024 });
  wss.on('connection', (ws, req) => {
    const ip = req.headers['x-forwarded-for']?.split(',')[0].trim() || req.socket.remoteAddress;

    ws.on('message', (raw) => {
      let m;
      try { m = JSON.parse(raw); } catch { return ws.close(); }

      if (m.t === 'host' && !ws.code && !ws.peer) {
        const code = newCode();
        ws.code = code;
        rooms.set(code, ws);
        ws.timer = setTimeout(() => {
          if (rooms.get(code) === ws) { rooms.delete(code); send(ws, { t: 'expired' }); ws.close(); }
        }, ttlMs);
        return send(ws, { t: 'code', code });
      }

      if (m.t === 'join' && !ws.peer) {
        const f = fails.get(ip);
        if (f && f.n >= maxFails && Date.now() < f.until) return send(ws, { t: 'error', e: 'too_many_attempts' });
        const host = rooms.get(String(m.code));
        if (!host) {
          const n = (f && Date.now() < f.until ? f.n : 0) + 1;
          fails.set(ip, { n, until: Date.now() + ttlMs });
          return send(ws, { t: 'error', e: 'bad_code' });
        }
        fails.delete(ip);
        rooms.delete(host.code); // single use
        clearTimeout(host.timer);
        host.peer = ws; ws.peer = host;
        send(host, { t: 'request', name: String(m.name || 'Someone').slice(0, 40) });
        return send(ws, { t: 'joined' });
      }

      // Everything else (allow/deny/offer/answer/ice/bye) is relayed to the paired peer.
      if (ws.peer) send(ws.peer, m);
    });

    ws.on('close', () => {
      if (ws.code && rooms.get(ws.code) === ws) rooms.delete(ws.code);
      clearTimeout(ws.timer);
      if (ws.peer) { send(ws.peer, { t: 'bye' }); ws.peer.peer = null; ws.peer.close(); }
    });
  });
  return wss;
}

if (require.main === module) {
  const wss = start();
  console.log('signaling on :' + wss.options.port);
}
module.exports = { start };
