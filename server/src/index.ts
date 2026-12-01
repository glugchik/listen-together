/**
 * Точка входа. Настройки — через переменные окружения:
 *   PORT         порт (по умолчанию 8080)
 *   HOST         адрес (по умолчанию 0.0.0.0)
 *   TRUST_PROXY  "1", если сервер за прокси хостинга (Render, Fly.io) — тот и даёт wss:// (TLS)
 *   TRUST_PROXY_HOPS  сколько прокси перед сервером (по умолчанию 1)
 */
import { log } from './log.js';
import { startServer } from './server.js';

const port = Number(process.env.PORT ?? 8080);
const host = process.env.HOST ?? '0.0.0.0';
const trustProxy = process.env.TRUST_PROXY === '1';
const proxyHops = Math.min(5, Math.max(1, Number(process.env.TRUST_PROXY_HOPS ?? 1) || 1));

const server = await startServer({ port, host, trustProxy, proxyHops });

for (const signal of ['SIGINT', 'SIGTERM'] as const) {
  process.on(signal, () => {
    log('server_stopping', { signal });
    void server.close().then(() => process.exit(0));
  });
}
