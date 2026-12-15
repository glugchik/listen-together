/**
 * Интеграционные тесты: настоящий сервер и настоящие WebSocket-клиенты.
 */
import { afterEach, describe, expect, it } from 'vitest';
import WebSocket from 'ws';
import type { Limits } from '../src/config.js';
import type { RoomState, ServerMessage } from '../src/protocol.js';
import { startServer, type RunningServer } from '../src/server.js';

type Msg = ServerMessage & Record<string, unknown>;

class Client {
  readonly ws: WebSocket;
  private readonly inbox: Msg[] = [];
  private waiters: Array<() => void> = [];
  /** Последнее полученное состояние комнаты (из welcome или state). */
  lastState: RoomState | undefined;
  closed: { code: number } | null = null;

  constructor(port: number) {
    this.ws = new WebSocket(`ws://127.0.0.1:${port}`);
    this.ws.on('message', (data) => {
      const msg = JSON.parse(data.toString()) as Msg;
      if (msg.type === 'state' || msg.type === 'welcome') this.lastState = msg.state;
      this.inbox.push(msg);
      this.wake();
    });
    this.ws.on('close', (code) => {
      this.closed = { code };
      this.wake();
    });
    this.ws.on('error', () => {});
  }

  private wake() {
    const w = this.waiters;
    this.waiters = [];
    w.forEach((f) => f());
  }

  private sleep(ms: number): Promise<void> {
    return new Promise<void>((resolve) => {
      const t = setTimeout(resolve, ms);
      this.waiters.push(() => {
        clearTimeout(t);
        resolve();
      });
    });
  }

  open(): Promise<void> {
    return new Promise((resolve, reject) => {
      if (this.ws.readyState === WebSocket.OPEN) return resolve();
      this.ws.once('open', () => resolve());
      this.ws.once('error', reject);
    });
  }

  send(obj: unknown) {
    this.ws.send(typeof obj === 'string' ? obj : JSON.stringify(obj));
  }

  /** Ждёт следующее сообщение нужного типа, подходящее под условие (остальные до него пропускаются). */
  async next<T extends Msg['type']>(
    type: T,
    match: (m: Extract<Msg, { type: T }>) => boolean = () => true,
    timeoutMs = 2000,
  ): Promise<Extract<Msg, { type: T }>> {
    const deadline = Date.now() + timeoutMs;
    for (;;) {
      const i = this.inbox.findIndex((m) => m.type === type && match(m as Extract<Msg, { type: T }>));
      if (i !== -1) return this.inbox.splice(0, i + 1).at(-1) as Extract<Msg, { type: T }>;
      if (this.closed) throw new Error(`closed (${this.closed.code}) while waiting for ${type}`);
      const left = deadline - Date.now();
      if (left <= 0) throw new Error(`timeout waiting for ${type}; inbox: ${JSON.stringify(this.inbox)}`);
      await this.sleep(left);
    }
  }

  /** Ждёт состояние комнаты, удовлетворяющее условию. */
  waitState(match: (s: RoomState) => boolean) {
    return this.next('state', (m) => match(m.state));
  }

  /** Все уже отправленные сервером сообщения дошли (ping/pong как «барьер»); возвращает последнее состояние. */
  async settledState(): Promise<RoomState> {
    this.send({ type: 'ping', clientTime: 0 });
    await this.next('pong');
    return this.lastState!;
  }

  async waitClosed(timeoutMs = 2000): Promise<number> {
    const deadline = Date.now() + timeoutMs;
    while (!this.closed) {
      const left = deadline - Date.now();
      if (left <= 0) throw new Error('not closed');
      await this.sleep(left);
    }
    return this.closed.code;
  }
}

let server: RunningServer;
const clients: Client[] = [];

async function setup(limits: Partial<Limits> = {}) {
  server = await startServer({ port: 0, host: '127.0.0.1', limits });
}

async function client(): Promise<Client> {
  const c = new Client(server.port);
  clients.push(c);
  await c.open();
  return c;
}

/** Создаёт комнату: хост + гости. */
async function room(guests = 1, extra: { password?: string } = {}) {
  const host = await client();
  host.send({ type: 'create', nick: 'Host', ...extra });
  const welcome = await host.next('welcome');
  const code = welcome.state.code;
  const hostToken = welcome.hostToken!;
  const gs: Array<{ c: Client; id: string }> = [];
  for (let i = 0; i < guests; i++) {
    const c = await client();
    c.send({ type: 'join', code, nick: `Guest${i}`, ...extra });
    const w = await c.next('welcome');
    gs.push({ c, id: w.memberId });
  }
  return { host, hostId: welcome.memberId, hostToken, code, guests: gs };
}

afterEach(async () => {
  for (const c of clients.splice(0)) c.ws.terminate();
  await server?.close();
});

const track = { trackId: 'yt:dQw4w9WgXcQ', title: 'Never Gonna', durationMs: 213_000 };

describe('server: комнаты', () => {
  it('create выдаёт код, hostToken и состояние', async () => {
    await setup();
    const c = await client();
    c.send({ type: 'create', nick: 'Аня' });
    const w = await c.next('welcome');
    expect(w.state.code).toMatch(/^[ABCDEFGHJKMNPQRSTUVWXYZ2-9]{6}$/);
    expect(w.hostToken).toMatch(/^[A-Za-z0-9_-]{43}$/);
    expect(w.state.members).toEqual([{ id: w.memberId, nick: 'Аня', isHost: true }]);
    expect(w.state.controlMode).toBe('all');
  });

  it('гость входит по коду, все видят обновлённый список участников; токен гостю не выдаётся', async () => {
    await setup();
    const { host, guests } = await room(1);
    const s = await host.next('state');
    expect(s.state.members.map((m) => m.nick)).toEqual(['Host', 'Guest0']);
    expect(JSON.stringify(s)).not.toMatch(/hostToken|ipHash/);
    const gw = guests[0]!.c.lastState!;
    expect(JSON.stringify(gw)).not.toMatch(/hostToken|ipHash/);
  });

  it('код можно вводить маленькими буквами', async () => {
    await setup();
    const { code } = await room(0);
    const c = await client();
    c.send({ type: 'join', code: code.toLowerCase(), nick: 'x' });
    await c.next('welcome');
  });

  it('неверный код и неверный пароль', async () => {
    await setup();
    const { code } = await room(0, { password: 'pass1234' });
    const c = await client();
    c.send({ type: 'join', code: code === 'ZZZZZZ' ? 'YYYYYY' : 'ZZZZZZ', nick: 'x' });
    expect((await c.next('error')).code).toBe('room_not_found');
    c.send({ type: 'join', code, nick: 'x', password: 'wrong123' });
    expect((await c.next('error')).code).toBe('wrong_password');
    c.send({ type: 'join', code, nick: 'x', password: 'pass1234' });
    await c.next('welcome');
  });

  it('leave и повторный вход', async () => {
    await setup();
    const { host, code, guests } = await room(1);
    const g = guests[0]!.c;
    g.send({ type: 'leave' });
    await g.next('left');
    const s = (await host.waitState((st) => st.members.length === 1)).state;
    expect(s.members.map((m) => m.nick)).toEqual(['Host']);
    g.send({ type: 'join', code, nick: 'Back' });
    await g.next('welcome');
  });

  it('отключение участника убирает его из комнаты', async () => {
    await setup();
    const { host, guests } = await room(1);
    guests[0]!.c.ws.close();
    const s = (await host.waitState((st) => st.members.length === 1)).state;
    expect(s.members.map((m) => m.nick)).toEqual(['Host']);
  });
});

describe('server: синхронизация', () => {
  it('ping/pong возвращает время клиента и сервера', async () => {
    await setup();
    const c = await client();
    const before = Date.now();
    c.send({ type: 'ping', clientTime: 42 });
    const p = await c.next('pong');
    expect(p.clientTime).toBe(42);
    expect(p.serverTime).toBeGreaterThanOrEqual(before);
    expect(p.serverTime).toBeLessThanOrEqual(Date.now());
  });

  it('play/seek/pause рассылаются всем, позиция считается по часам сервера', async () => {
    await setup();
    const { host, guests } = await room(1);
    const g = guests[0]!.c;
    g.send({ type: 'queue_add', track });
    let s = (await host.waitState((st) => st.current !== null)).state;
    expect(s.current).toMatchObject({ trackId: 'yt:dQw4w9WgXcQ', title: 'Never Gonna' });
    expect(s.isPlaying).toBe(false);

    g.send({ type: 'play', positionMs: 10_000 });
    s = (await host.waitState((st) => st.isPlaying)).state;
    expect(s.positionMs).toBe(10_000);

    await new Promise((r) => setTimeout(r, 200));
    host.send({ type: 'pause' });
    s = (await g.waitState((st) => !st.isPlaying && st.positionMs > 0)).state;
    // позиция ушла вперёд примерно на 200 мс
    expect(s.positionMs).toBeGreaterThanOrEqual(10_150);
    expect(s.positionMs).toBeLessThan(11_000);

    host.send({ type: 'seek', positionMs: 60_000 });
    s = (await g.waitState((st) => st.positionMs === 60_000)).state;
    expect(s.isPlaying).toBe(false);
  });

  it('next с одинаковым currentItemId от двух клиентов переключает только один раз', async () => {
    await setup();
    const { host, guests } = await room(1);
    const g = guests[0]!.c;
    for (const n of [1, 2, 3]) host.send({ type: 'queue_add', track: { ...track, trackId: `yt:aaaaaaaaaa${n}` } });
    const s = (await host.waitState((st) => st.queue.length === 2)).state;
    const currentId = s.current!.id;
    host.send({ type: 'next', currentItemId: currentId });
    g.send({ type: 'next', currentItemId: currentId });
    await host.settledState();
    const final = await g.settledState();
    expect(final.current?.trackId).toBe('yt:aaaaaaaaaa2');
    expect(final.queue).toHaveLength(1);
  });
});

describe('server: реакции', () => {
  it('реакция приходит всем в комнате, с id отправителя', async () => {
    await setup();
    const { host, guests } = await room(1);
    const g = guests[0]!;
    g.c.send({ type: 'react', emoji: 'fire' });
    const atHost = await host.next('reaction');
    expect(atHost).toEqual({ type: 'reaction', memberId: g.id, emoji: 'fire' });
    expect((await g.c.next('reaction')).emoji).toBe('fire');
  });

  it('только из списка: произвольный текст и лишние поля отбрасываются', async () => {
    await setup();
    const { host } = await room(0);
    host.send({ type: 'react', emoji: '<b>hi</b>' });
    expect((await host.next('error')).code).toBe('invalid_message');
    host.send({ type: 'react', emoji: 'heart', text: 'x' });
    expect((await host.next('error')).code).toBe('invalid_message');
  });

  it('без комнаты реагировать нельзя', async () => {
    await setup();
    const c = await client();
    c.send({ type: 'react', emoji: 'clap' });
    expect((await c.next('error')).code).toBe('not_in_room');
  });

  it('засыпать комнату реакциями нельзя: лишние молча пропускаются, соединение живо', async () => {
    await setup();
    const { host, guests } = await room(1);
    const g = guests[0]!.c;
    let got = 0;
    g.ws.on('message', (raw) => {
      if ((JSON.parse(String(raw)) as { type: string }).type === 'reaction') got += 1;
    });
    for (let i = 0; i < 12; i++) host.send({ type: 'react', emoji: 'laugh' });
    await host.settledState();
    await g.settledState();
    expect(got).toBeGreaterThan(0);
    expect(got).toBeLessThanOrEqual(6);
    expect(host.closed).toBeNull();
  });
});

describe('server: общий вкус', () => {
  const tracks = [
    { trackId: 'yt:FGBhQbmPwH8', title: 'One More Time', artist: 'Daft Punk' },
    { trackId: 'sc:123', title: 'Песня' },
  ];

  it('список любимых и просьба поделиться пересылаются всем в комнате', async () => {
    await setup();
    const { host, hostId, guests } = await room(1);
    const g = guests[0]!;
    host.send({ type: 'taste_ask' });
    expect(await g.c.next('taste_ask')).toEqual({ type: 'taste_ask', memberId: hostId });
    g.c.send({ type: 'taste', tracks });
    expect(await host.next('taste')).toEqual({ type: 'taste', memberId: g.id, tracks });
  });

  it('только наши песни и короткие названия; не больше 12', async () => {
    await setup();
    const { host } = await room(0);
    for (const bad of [
      [{ trackId: 'https://evil.com', title: 'x' }],
      [{ trackId: 'yt:FGBhQbmPwH8', title: 'x'.repeat(61) }],
      [{ trackId: 'yt:FGBhQbmPwH8', title: 'x', extra: 1 }],
      Array.from({ length: 13 }, () => tracks[0]),
      [],
    ]) {
      host.send({ type: 'taste', tracks: bad });
      expect((await host.next('error')).code).toBe('invalid_message');
    }
  });

  it('без комнаты нельзя', async () => {
    await setup();
    const c = await client();
    c.send({ type: 'taste_ask' });
    expect((await c.next('error')).code).toBe('not_in_room');
  });
});

describe('server: роли', () => {
  it('kick: гостя выкидывает, он может зайти снова', async () => {
    await setup();
    const { host, hostToken, code, guests } = await room(1);
    const { c, id } = guests[0]!;
    host.send({ type: 'kick', hostToken, memberId: id });
    expect((await c.next('kicked')).reason).toBe('kicked');
    expect(await c.waitClosed()).toBe(4000);
    const back = await client();
    back.send({ type: 'join', code, nick: 'again' });
    await back.next('welcome');
  });

  it('ban: с того же IP зайти больше нельзя', async () => {
    await setup();
    const { host, hostToken, code, guests } = await room(1);
    const { c, id } = guests[0]!;
    host.send({ type: 'ban', hostToken, memberId: id });
    expect((await c.next('kicked')).reason).toBe('banned');
    // в тестах все клиенты с 127.0.0.1, так что забанен этот IP
    const back = await client();
    back.send({ type: 'join', code, nick: 'again' });
    expect((await back.next('error')).code).toBe('banned');
  });

  it('гость без токена не может kick/ban/transfer/set_control_mode', async () => {
    await setup();
    const { hostId, guests } = await room(1);
    const g = guests[0]!.c;
    const fake = 'A'.repeat(43);
    for (const msg of [
      { type: 'kick', hostToken: fake, memberId: hostId },
      { type: 'ban', hostToken: fake, memberId: hostId },
      { type: 'transfer_host', hostToken: fake, memberId: guests[0]!.id },
      { type: 'set_control_mode', hostToken: fake, mode: 'host' },
    ]) {
      g.send(msg);
      expect((await g.next('error')).code).toBe('bad_host_token');
    }
  });

  it('режим «только хост»: гость не может управлять плеером', async () => {
    await setup();
    const { host, hostToken, guests } = await room(1);
    const g = guests[0]!.c;
    host.send({ type: 'queue_add', track });
    host.send({ type: 'set_control_mode', hostToken, mode: 'host' });
    await g.waitState((st) => st.controlMode === 'host');
    g.send({ type: 'play' });
    expect((await g.next('error')).code).toBe('not_allowed');
    g.send({ type: 'queue_add', track });
    expect((await g.next('error')).code).toBe('not_allowed');
    host.send({ type: 'play' });
    await g.waitState((st) => st.isPlaying);
  });

  it('передача хоста: новый хост получает токен, старый токен перестаёт работать', async () => {
    await setup();
    const { host, hostToken, guests } = await room(1);
    const { c: g, id } = guests[0]!;
    host.send({ type: 'transfer_host', hostToken, memberId: id });
    const newToken = (await g.next('host_token')).hostToken;
    await host.next('host_revoked');
    const s = await g.waitState((st) => st.members.find((m) => m.id === id)?.isHost === true);
    expect(s.state.members.filter((m) => m.isHost)).toHaveLength(1);

    host.send({ type: 'set_control_mode', hostToken, mode: 'host' });
    expect((await host.next('error')).code).toBe('bad_host_token');
    g.send({ type: 'set_control_mode', hostToken: newToken, mode: 'host' });
    await g.waitState((st) => st.controlMode === 'host');
  });

  it('хост после переподключения возвращает роль по токену', async () => {
    await setup();
    const { host, hostToken, code, guests } = await room(1);
    host.ws.close();
    await guests[0]!.c.waitState((st) => st.members.length === 1);
    const back = await client();
    back.send({ type: 'join', code, nick: 'Host', hostToken });
    const w = await back.next('welcome');
    expect(w.state.members.find((m) => m.id === w.memberId)?.isHost).toBe(true);
  });
});

describe('server: лимиты и защита', () => {
  it('невалидные сообщения отбрасываются с ошибкой, соединение живо', async () => {
    await setup();
    const c = await client();
    c.send('not json');
    expect((await c.next('error')).code).toBe('invalid_message');
    c.send({ type: 'queue_add', track: { trackId: 'https://evil.example/x', title: 't' } });
    expect((await c.next('error')).code).toBe('invalid_message');
    c.ws.send(Buffer.from([1, 2, 3]), { binary: true });
    expect((await c.next('error')).code).toBe('invalid_message');
    c.send({ type: 'ping', clientTime: 1 });
    await c.next('pong');
  });

  it('команды без комнаты отклоняются', async () => {
    await setup();
    const c = await client();
    c.send({ type: 'play' });
    expect((await c.next('error')).code).toBe('not_in_room');
  });

  it('нельзя войти во вторую комнату, не выйдя из первой', async () => {
    await setup();
    const { host, code } = await room(0);
    host.send({ type: 'join', code, nick: 'again' });
    expect((await host.next('error')).code).toBe('already_in_room');
  });

  it('сообщение больше 4 КБ закрывает соединение', async () => {
    await setup();
    const c = await client();
    c.send({ type: 'create', nick: 'x'.repeat(5000) });
    expect(await c.waitClosed()).toBe(1009);
  });

  it('перебор кодов: после N попыток входа — rate_limited', async () => {
    await setup({ joinAttemptsPerMinute: 3 });
    const c = await client();
    for (let i = 0; i < 3; i++) {
      c.send({ type: 'join', code: 'ZZZZZZ', nick: 'x' });
      expect((await c.next('error')).code).toBe('room_not_found');
    }
    c.send({ type: 'join', code: 'ZZZZZZ', nick: 'x' });
    expect((await c.next('error')).code).toBe('rate_limited');
    // лимит по IP, а не по соединению
    const c2 = await client();
    c2.send({ type: 'create', nick: 'x' });
    expect((await c2.next('error')).code).toBe('rate_limited');
  });

  it('флуд командами: лишние отбрасываются, при упорстве — отключение', async () => {
    await setup({ commandsPerSecond: 1, commandBurst: 5, maxStrikes: 20 });
    const c = await client();
    for (let i = 0; i < 30; i++) c.send({ type: 'ping', clientTime: i });
    expect((await c.next('error')).code).toBe('rate_limited');
    expect(await c.waitClosed()).toBe(4002);
  });

  it('лимит подключений с одного IP', async () => {
    await setup({ maxConnectionsPerIp: 2 });
    await client();
    await client();
    const third = new Client(server.port);
    clients.push(third);
    expect(await third.waitClosed()).toBe(4001);
  });

  it('лимит комнат с одного IP', async () => {
    await setup({ maxRoomsPerIp: 1 });
    await room(0);
    const c = await client();
    c.send({ type: 'create', nick: 'x' });
    expect((await c.next('error')).code).toBe('too_many_rooms');
  });

  it('лимит длины очереди', async () => {
    await setup({ maxQueueLength: 2 });
    const { host } = await room(0);
    for (const n of [1, 2, 3]) host.send({ type: 'queue_add', track: { ...track, trackId: `yt:aaaaaaaaaa${n}` } });
    host.send({ type: 'queue_add', track: { ...track, trackId: 'yt:aaaaaaaaaa4' } });
    expect((await host.next('error')).code).toBe('queue_full');
  });

  it('/health отвечает ok', async () => {
    await setup();
    const res = await fetch(`http://127.0.0.1:${server.port}/health`);
    expect(await res.text()).toBe('ok');
  });
});
