/**
 * Точка входа. Настройки — через переменные окружения:
 *   PORT         порт (по умолчанию 8080)
 *   HOST         адрес (по умолчанию 0.0.0.0)
 *   TRUST_PROXY  "1", если сервер за прокси хостинга (Render, Fly.io) — тот и даёт wss:// (TLS)
 */
import { log } from './log.js';
import { startServer } from './server.js';

const port = Number(process.env.PORT ?? 8080);
const host = process.env.HOST ?? '0.0.0.0';
const trustProxy = process.env.TRUST_PROXY === '1';

const server = await startServer({ port, host, trustProxy });

for (const signal of ['SIGINT', 'SIGTERM'] as const) {
  process.on(signal, () => {
    log('server_stopping', { signal });
    void server.close().then(() => process.exit(0));
  });
}
