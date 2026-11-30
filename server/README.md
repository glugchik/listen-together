# Сервер комнат

Пересылает между телефонами только команды и состояние комнаты. Аудио через сервер не идёт.

## Команды

```bash
npm ci          # установить зависимости (точно по package-lock.json)
npm test        # запустить тесты
npm run dev     # собрать и запустить локально на порту 8080
```

Переменные окружения: `PORT` (по умолчанию 8080), `HOST` (0.0.0.0), `TRUST_PROXY=1` — если сервер за прокси хостинга.
TLS (`wss://`) даёт хостинг (Render / Fly.io), сам сервер слушает обычный HTTP.

## Протокол (кратко)

JSON-сообщения по WebSocket. Каждое поле строго проверяется (`src/protocol.ts`), лишние поля — ошибка.

Клиент → сервер:

| Тип | Поля |
|---|---|
| `create` | `nick`, `password?` → ответ `welcome` с `hostToken` |
| `join` | `code`, `nick`, `password?`, `hostToken?` (вернуть роль хоста) |
| `leave` | — |
| `ping` | `clientTime` → ответ `pong {clientTime, serverTime}` |
| `play` / `pause` | `positionMs?` |
| `seek` | `positionMs` |
| `next` | `currentItemId?` — переключит, только если это всё ещё текущий трек |
| `queue_add` | `track: {trackId, title, artist?, durationMs?}`; `trackId` = `yt:<11 символов>` или `sc:<число>` |
| `queue_remove` | `itemId` |
| `queue_move` | `itemId`, `toIndex` |
| `kick` / `ban` / `transfer_host` | `hostToken`, `memberId` |
| `set_control_mode` | `hostToken`, `mode: "all" \| "host"` |

Сервер → клиент: `welcome`, `state` (после каждого изменения), `pong`, `host_token` (новому хосту),
`host_revoked`, `left`, `kicked`, `error {code, for?}`.

Позиция на клиенте: `state.positionMs + (serverNow - state.updatedAt)`, если `isPlaying`,
где `serverNow = Date.now() + offset`, а `offset` замерен через ping/pong (берётся замер с минимальным RTT).

## Лимиты

Настраиваются в `src/config.ts`: сообщение ≤ 4 КБ, ник ≤ 24, очередь ≤ 200, 10 команд/с на соединение (пачка 20),
10 подключений и 3 комнаты на IP, 10 попыток входа в минуту с IP, пустая комната удаляется через 5 минут.
IP нигде не хранится в открытом виде — только хеш с солью, которая живёт в памяти процесса.
