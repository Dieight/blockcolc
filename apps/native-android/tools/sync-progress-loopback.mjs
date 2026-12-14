// Test-only loopback. Hold one real response mid-body until the Android UI
// has observed it. This wrapper is never imported by the cloud service.
export function withSyncProgressControl(handler) {
  let next = null, waiting = null;
  return (req, res) => {
    const command = req.url.match(/^\/v1\/test\/sync-progress\/(length|chunked|asset|release|cancel|reset)$/)?.[1];
    if (command && req.method === 'POST') {
      req.resume();
      if (command === 'reset') {
        waiting?.(true);
        next = null;
      } else if (command === 'cancel' || command === 'release') {
        if (!waiting) { res.writeHead(409); res.end('{}'); return; }
        waiting(command === 'cancel');
      } else {
        next = command;
      }
      res.writeHead(200, { 'Content-Type': 'application/json', 'Cache-Control': 'no-store' });
      res.end('{"localOnly":true,"fixture":"sync-progress-v1"}');
      return;
    }
    const mode = next;
    const match = mode === 'asset' ? req.method === 'GET' && req.url.startsWith('/v1/assets/')
      : mode != null && req.method === 'POST' && req.url === '/v1/sync/pull';
    if (!match || waiting) return handler(req, res);
    next = null;
    const writeHead = res.writeHead.bind(res), end = res.end.bind(res);
    res.writeHead = (status, ...args) => {
      if (status === 200 && mode === 'chunked') res.removeHeader('Content-Length');
      return writeHead(status, ...args);
    };
    res.end = body => {
      if (res.statusCode !== 200 || !body) return end(body);
      const bytes = Buffer.from(body);
      const split = Math.floor(bytes.length / 2);
      let timer;
      const finish = cancel => {
        if (waiting !== finish) return;
        waiting = null;
        clearTimeout(timer);
        if (cancel) res.destroy();
        else end(bytes.subarray(split));
      };
      waiting = finish;
      timer = setTimeout(() => finish(true), 30000);
      res.once('close', () => finish(true));
      res.write(bytes.subarray(0, split));
      console.log('Held local sync response', mode, split, 'of', bytes.length, 'bytes');
      return res;
    };
    return handler(req, res);
  };
}
