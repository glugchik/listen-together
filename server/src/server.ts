/**
 * WebSocket-сервер: принимает подключения, проверяет лимиты,
 * разбирает команды и рассылает состояние комнаты.
 *
 * Сервер НЕ передаёт аудио и НЕ делает исходящих запросов — только пересылает команды и состояние.
 */
import { newNonce, songHeaders, songLinkFromPath, songPage } from './songPage.js';
import { createServer, type IncomingMessage } from 'node:http';
import { assetLinksJson, INVITE_HEADERS, inviteCodeFromPath, invitePage } from './invite.js';
import type { AddressInfo } from 'node:net';
import { WebSocketServer, type RawData, type WebSocket } from 'ws';
import { DEFAULT_LIMITS, type Limits } from './config.js';
import { generateId, hashIp } from './crypto.js';
import { log } from './log.js';
import { parseClientMessage, type ClientMessage, type ErrorCode, type ServerMessage } from './protocol.js';
import { SlidingWindowLimiter, TokenBucket } from './rateLimit.js';
import { RoomError, type Room } from './room.js';
import { RoomManager } from './roomManager.js';

export interface ServerOptions {
  port: number;
  host?: string;
  limits?: Partial<Limits>;
  /**
   * true, если сервер стоит за прокси хостинга (Render, Fly.io).
   * Тогда IP клиента берётся из последнего значения X-Forwarded-For,
   * которое дописал сам прокси (клиент не может его подделать).
   */
  trustProxy?: boolean;
  /**
   * Сколько прокси хостинга стоит перед сервером (обычно 1). Каждый прокси дописывает
   * в конец X-Forwarded-For адрес того, кто к нему пришёл, поэтому адрес клиента —
   * N-й с конца. Всё, что левее, мог подделать сам клиент.
   */
  proxyHops?: number;
}

export interface RunningServer {
  port: number;
  close(): Promise<void>;
}

interface Connection {
  id: string;
  ws: WebSocket;
  ipHash: string;
  bucket: TokenBucket;
  /** Отдельный лимит на реакции: чтобы нельзя было засыпать комнату эмодзи. */
  reactBucket: TokenBucket;
  tasteBucket: TokenBucket;
  /** Сколько сообщений подряд отброшено (лимит или невалидные). */
  strikes: number;
  alive: boolean;
  roomCode?: string;
  memberId?: string;
}

/** Реакций в секунду на одно подключение (и сколько можно подряд). */
const REACTIONS_PER_SECOND = 2;
const REACTION_BURST = 5;
/** «Общий вкус»: не чаще раза в 5 с (несколько подряд можно). */
const TASTE_PER_SECOND = 0.2;
const TASTE_BURST = 3;

/** Коды закрытия соединения (4000–4999 — для приложений). */
const CLOSE_KICKED = 4000;
const CLOSE_TOO_MANY_CONNECTIONS = 4001;
const CLOSE_ABUSE = 4002;

function forwardedEntries(req: IncomingMessage): string[] {
  const header = req.headers['x-forwarded-for'];
  const value = Array.isArray(header) ? header.join(',') : header;
  return (value ?? '').split(',').map((s) => s.trim()).filter((s) => s.length > 0);
}

/** Адрес клиента: N-й с конца в X-Forwarded-For (N = число прокси хостинга). */
export function pickClientIp(entries: string[], hops: number, fallback: string): string {
  if (entries.length === 0) return fallback;
  const index = Math.max(0, entries.length - Math.max(1, hops));
  return entries[index] ?? fallback;
}

function clientIp(req: IncomingMessage, trustProxy: boolean, hops: number): string {
  const remote = req.socket.remoteAddress ?? 'unknown';
  return trustProxy ? pickClientIp(forwardedEntries(req), hops, remote) : remote;
}

export async function startServer(options: ServerOptions): Promise<RunningServer> {
  const limits: Limits = { ...DEFAULT_LIMITS, ...options.limits };
  const rooms = new RoomManager(limits);
  const joinLimiter = new SlidingWindowLimiter(limits.joinAttemptsPerMinute, 60_000);
  const connectionsPerIp = new Map<string, number>();
  /** memberId → соединение, чтобы рассылать сообщения участникам комнаты. */
  const connByMember = new Map<string, Connection>();
  const connections = new Set<Connection>();

  const http = createServer((req, res) => {
    // Простая проверка «жив ли сервер» для хостинга. Больше HTTP ничего не отдаёт.
    if (req.url === '/health') {
      res.writeHead(200, { 'content-type': 'text/plain' }).end('ok');
      return;
    }
    // Проверка настройки прокси: сколько адресов в X-Forwarded-For (сами адреса не показываем).
    if (req.url === '/proxy-check' && options.trustProxy) {
      res.writeHead(200, { 'content-type': 'application/json' }).end(JSON.stringify({ forwardedFor: forwardedEntries(req).length }));
      return;
    }
    // Приглашение в комнату и файл для Android App Links (только GET, ничего не запрашиваем у других сайтов).
    if (req.method === 'GET' && req.url === '/.well-known/assetlinks.json') {
      res.writeHead(200, { 'content-type': 'application/json', 'cache-control': 'public, max-age=3600' }).end(assetLinksJson());
      return;
    }
    // Ссылка на песню /t/yt/<id> или /t/sc/<id> (страница для тех, у кого нет Unison).
    const song = req.method === 'GET' ? songLinkFromPath(req.url) : null;
    if (song) {
      const nonce = newNonce();
      res.writeHead(200, songHeaders(nonce)).end(songPage(song, nonce));
      return;
    }
    const inviteCode = req.method === 'GET' ? inviteCodeFromPath(req.url) : null;
    if (inviteCode) {
      res.writeHead(200, INVITE_HEADERS).end(invitePage(inviteCode));
      return;
    }
    res.writeHead(404).end();
  });

  const wss = new WebSocketServer({ server: http, maxPayload: limits.maxMessageBytes });

  // --- Отправка ---

  function send(conn: Connection, msg: ServerMessage): void {
    if (conn.ws.readyState === conn.ws.OPEN) conn.ws.send(JSON.stringify(msg));
  }

  function sendError(conn: Connection, code: ErrorCode, forType?: string): void {
    send(conn, { type: 'error', code, ...(forType ? { for: forType } : {}) });
  }

  function broadcastState(room: Room): void {
    const state = room.snapshot(Date.now());
    const data = JSON.stringify({ type: 'state', state } satisfies ServerMessage);
    for (const memberId of room.members.keys()) {
      const conn = connByMember.get(memberId);
      if (conn && conn.ws.readyState === conn.ws.OPEN) conn.ws.send(data);
    }
  }

  // --- Выход из комнаты ---

  function detach(conn: Connection): Room | undefined {
    if (!conn.roomCode || !conn.memberId) return undefined;
    const room = rooms.get(conn.roomCode);
    connByMember.delete(conn.memberId);
    conn.roomCode = undefined;
    conn.memberId = undefined;
    return room;
  }

  function leaveRoom(conn: Connection): void {
    const memberId = conn.memberId;
    const room = detach(conn);
    if (!room || !memberId) return;
    room.removeMember(memberId);
    rooms.onMemberLeft(room);
    broadcastState(room);
  }

  /** Выгнать участника (kick/ban): сообщить ему, отвязать и закрыть соединение. */
  function expel(memberId: string, reason: 'kicked' | 'banned'): void {
    const target = connByMember.get(memberId);
    if (!target) return;
    send(target, { type: 'kicked', reason });
    detach(target);
    target.ws.close(CLOSE_KICKED, reason);
  }

  // --- Обработка команд ---

  function currentRoom(conn: Connection): { room: Room; memberId: string } {
    const room = conn.roomCode ? rooms.get(conn.roomCode) : undefined;
    if (!room || !conn.memberId) throw new RoomError('not_in_room');
    return { room, memberId: conn.memberId };
  }

  function attach(conn: Connection, room: Room, memberId: string, hostToken?: string): void {
    conn.roomCode = room.code;
    conn.memberId = memberId;
    connByMember.set(memberId, conn);
    send(conn, { type: 'welcome', memberId, ...(hostToken ? { hostToken } : {}), state: room.snapshot(Date.now()) });
  }

  /** Если вошёл хост, у старого подключения хоста роль снята — сообщаем ему. */
  function notifyHostRevoked(room: Room, exceptMemberId: string, wasHost: Set<string>): void {
    for (const id of wasHost) {
      if (id === exceptMemberId) continue;
      if (room.members.get(id)?.isHost === false) {
        const c = connByMember.get(id);
        if (c) send(c, { type: 'host_revoked' });
      }
    }
  }

  function handle(conn: Connection, msg: ClientMessage): void {
    const now = Date.now();
    switch (msg.type) {
      case 'ping':
        send(conn, { type: 'pong', clientTime: msg.clientTime, serverTime: now });
        return;

      case 'create': {
        if (conn.roomCode) throw new RoomError('already_in_room');
        if (!joinLimiter.hit(conn.ipHash, now)) throw new RoomError('rate_limited');
        const room = rooms.createRoom(conn.ipHash, now, msg.password);
        const { member } = rooms.join(room.code, msg.nick, conn.ipHash, undefined, room.initialHostToken);
        attach(conn, room, member.id, room.initialHostToken);
        return;
      }

      case 'join': {
        if (conn.roomCode) throw new RoomError('already_in_room');
        // Каждая попытка (и удачная, и нет) считается — так перебирать коды бесполезно.
        if (!joinLimiter.hit(conn.ipHash, now)) throw new RoomError('rate_limited');
        const existing = rooms.get(msg.code);
        const wasHost = new Set([...(existing?.members.values() ?? [])].filter((m) => m.isHost).map((m) => m.id));
        const { room, member } = rooms.join(msg.code, msg.nick, conn.ipHash, msg.password, msg.hostToken);
        attach(conn, room, member.id);
        notifyHostRevoked(room, member.id, wasHost);
        broadcastState(room);
        log('member_joined', { members: room.members.size });
        return;
      }

      case 'leave':
        if (!conn.roomCode) throw new RoomError('not_in_room');
        leaveRoom(conn);
        send(conn, { type: 'left' });
        return;

      case 'play':
      case 'pause':
      case 'seek':
      case 'next':
      case 'queue_add':
      case 'queue_remove':
      case 'queue_move': {
        const { room, memberId } = currentRoom(conn);
        let changed = true;
        if (msg.type === 'play') room.play(memberId, now, msg.positionMs);
        else if (msg.type === 'pause') room.pause(memberId, now, msg.positionMs);
        else if (msg.type === 'seek') room.seek(memberId, now, msg.positionMs);
        else if (msg.type === 'next') changed = room.next(memberId, now, msg.currentItemId);
        else if (msg.type === 'queue_add') room.queueAdd(memberId, now, msg.track);
        else if (msg.type === 'queue_remove') room.queueRemove(memberId, msg.itemId);
        else room.queueMove(memberId, msg.itemId, msg.toIndex);
        if (changed) broadcastState(room);
        return;
      }

      case 'kick':
      case 'ban': {
        const { room } = currentRoom(conn);
        if (msg.type === 'kick') room.kick(msg.hostToken, msg.memberId);
        else room.ban(msg.hostToken, msg.memberId);
        expel(msg.memberId, msg.type === 'kick' ? 'kicked' : 'banned');
        rooms.onMemberLeft(room);
        broadcastState(room);
        return;
      }

      case 'transfer_host': {
        const { room } = currentRoom(conn);
        const { newHostToken, previousHostIds } = room.transferHost(msg.hostToken, msg.memberId);
        const target = connByMember.get(msg.memberId);
        if (target) send(target, { type: 'host_token', hostToken: newHostToken });
        for (const id of previousHostIds) {
          const c = connByMember.get(id);
          if (c) send(c, { type: 'host_revoked' });
        }
        broadcastState(room);
        return;
      }

      case 'react': {
        const { room, memberId } = currentRoom(conn);
        // Слишком часто — просто молча пропускаем (это не ошибка и не нарушение).
        if (!conn.reactBucket.take(now)) return;
        const data = JSON.stringify({ type: 'reaction', memberId, emoji: msg.emoji } satisfies ServerMessage);
        for (const id of room.members.keys()) {
          const c = connByMember.get(id);
          if (c && c.ws.readyState === c.ws.OPEN) c.ws.send(data);
        }
        return;
      }

      case 'taste':
      case 'taste_ask': {
        const { room, memberId } = currentRoom(conn);
        if (!conn.tasteBucket.take(now)) return;
        const out: ServerMessage =
          msg.type === 'taste' ? { type: 'taste', memberId, tracks: msg.tracks } : { type: 'taste_ask', memberId };
        const data = JSON.stringify(out);
        for (const id of room.members.keys()) {
          const c = connByMember.get(id);
          if (c && c.ws.readyState === c.ws.OPEN) c.ws.send(data);
        }
        return;
      }

      case 'set_control_mode': {
        const { room } = currentRoom(conn);
        room.setControlMode(msg.hostToken, msg.mode);
        broadcastState(room);
        return;
      }
    }
  }

  // --- Подключения ---

  function strike(conn: Connection): void {
    conn.strikes += 1;
    if (conn.strikes >= limits.maxStrikes) conn.ws.close(CLOSE_ABUSE, 'too many bad messages');
  }

  wss.on('connection', (ws, req) => {
    const ipHash = hashIp(clientIp(req, options.trustProxy ?? false, options.proxyHops ?? 1));
    const count = connectionsPerIp.get(ipHash) ?? 0;
    if (count >= limits.maxConnectionsPerIp) {
      ws.close(CLOSE_TOO_MANY_CONNECTIONS, 'too many connections');
      return;
    }
    connectionsPerIp.set(ipHash, count + 1);

    const conn: Connection = {
      id: generateId(),
      ws,
      ipHash,
      bucket: new TokenBucket(limits.commandsPerSecond, limits.commandBurst, Date.now()),
      reactBucket: new TokenBucket(REACTIONS_PER_SECOND, REACTION_BURST, Date.now()),
      tasteBucket: new TokenBucket(TASTE_PER_SECOND, TASTE_BURST, Date.now()),
      strikes: 0,
      alive: true,
    };
    connections.add(conn);

    ws.on('pong', () => {
      conn.alive = true;
    });

    ws.on('message', (data: RawData, isBinary: boolean) => {
      if (!conn.bucket.take(Date.now())) {
        // Сообщаем о лимите не на каждое сообщение, чтобы не спамить в ответ.
        if (conn.strikes % 10 === 0) sendError(conn, 'rate_limited');
        strike(conn);
        return;
      }
      const msg = isBinary ? null : parseClientMessage(data.toString());
      if (!msg) {
        sendError(conn, 'invalid_message');
        strike(conn);
        return;
      }
      conn.strikes = 0;
      try {
        handle(conn, msg);
      } catch (err) {
        if (err instanceof RoomError) sendError(conn, err.code, msg.type);
        else {
          log('internal_error', { type: msg.type });
          sendError(conn, 'invalid_message', msg.type);
        }
      }
    });

    ws.on('close', () => {
      connections.delete(conn);
      leaveRoom(conn);
      const left = (connectionsPerIp.get(ipHash) ?? 1) - 1;
      if (left <= 0) connectionsPerIp.delete(ipHash);
      else connectionsPerIp.set(ipHash, left);
    });

    ws.on('error', () => {
      // Например, сообщение больше maxPayload: ws сам закроет соединение.
    });
  });

  // Раз в heartbeatIntervalMs проверяем, что клиенты живы; «мёртвые» соединения закрываем.
  const heartbeat = setInterval(() => {
    for (const conn of connections) {
      if (!conn.alive) {
        conn.ws.terminate();
        continue;
      }
      conn.alive = false;
      conn.ws.ping();
    }
    joinLimiter.sweep(Date.now());
  }, limits.heartbeatIntervalMs);
  heartbeat.unref();

  await new Promise<void>((resolve) => http.listen(options.port, options.host, resolve));
  const port = (http.address() as AddressInfo).port;
  log('server_started', { port });

  return {
    port,
    close: () =>
      new Promise<void>((resolve) => {
        clearInterval(heartbeat);
        for (const client of wss.clients) client.terminate();
        wss.close();
        rooms.dispose();
        http.close(() => resolve());
      }),
  };
}
