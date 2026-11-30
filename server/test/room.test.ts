import { describe, expect, it } from 'vitest';
import { Room, RoomError } from '../src/room.js';

const T0 = 1_000_000;
const track = (n: number, durationMs?: number) => ({
  trackId: `yt:aaaaaaaaaa${n}`,
  title: `Song ${n}`,
  ...(durationMs ? { durationMs } : {}),
});

function makeRoom(maxQueueLength = 200) {
  const room = new Room('ABCDEF', 'ip-creator', { maxQueueLength, maxMembers: 3 }, T0);
  const token = room.initialHostToken;
  const host = room.addMember('Host', 'ip-host', token);
  const guest = room.addMember('Guest', 'ip-guest');
  return { room, token, host, guest };
}

const errorCode = (fn: () => unknown) => {
  try {
    fn();
  } catch (e) {
    if (e instanceof RoomError) return e.code;
    throw e;
  }
  return 'no error';
};

describe('Room: синхронизация', () => {
  it('позиция идёт вперёд только во время воспроизведения', () => {
    const { room, guest } = makeRoom();
    room.queueAdd(guest.id, T0, track(1));
    expect(room.currentPosition(T0 + 5000)).toBe(0);
    room.play(guest.id, T0 + 1000);
    expect(room.currentPosition(T0 + 4000)).toBe(3000);
    room.pause(guest.id, T0 + 6000);
    expect(room.currentPosition(T0 + 60_000)).toBe(5000);
  });

  it('seek меняет позицию, не меняя isPlaying', () => {
    const { room, guest } = makeRoom();
    room.queueAdd(guest.id, T0, track(1));
    room.play(guest.id, T0);
    room.seek(guest.id, T0 + 1000, 30_000);
    expect(room.isPlaying).toBe(true);
    expect(room.currentPosition(T0 + 2000)).toBe(31_000);
  });

  it('позиция не выходит за длительность трека', () => {
    const { room, guest } = makeRoom();
    room.queueAdd(guest.id, T0, track(1, 10_000));
    room.seek(guest.id, T0, 50_000);
    expect(room.positionMs).toBe(10_000);
    room.seek(guest.id, T0, 0);
    room.play(guest.id, T0);
    expect(room.currentPosition(T0 + 99_000)).toBe(10_000);
  });

  it('snapshot даёт позицию на текущий момент сервера', () => {
    const { room, guest } = makeRoom();
    room.queueAdd(guest.id, T0, track(1));
    room.play(guest.id, T0, 2000);
    const s = room.snapshot(T0 + 500);
    expect(s).toMatchObject({ positionMs: 2500, isPlaying: true, updatedAt: T0 + 500, serverTime: T0 + 500 });
  });

  it('play без трека — ошибка no_track', () => {
    const { room, guest } = makeRoom();
    expect(errorCode(() => room.play(guest.id, T0))).toBe('no_track');
  });
});

describe('Room: очередь', () => {
  it('первый трек становится текущим, следующие идут в очередь; next переключает', () => {
    const { room, guest } = makeRoom();
    const a = room.queueAdd(guest.id, T0, track(1));
    const b = room.queueAdd(guest.id, T0, track(2));
    expect(room.current?.id).toBe(a.id);
    expect(room.queue.map((i) => i.id)).toEqual([b.id]);
    room.play(guest.id, T0);
    expect(room.next(guest.id, T0 + 1000)).toBe(true);
    expect(room.current?.id).toBe(b.id);
    expect(room.positionMs).toBe(0);
    expect(room.isPlaying).toBe(true);
    room.next(guest.id, T0 + 2000);
    expect(room.current).toBeNull();
    expect(room.isPlaying).toBe(false);
  });

  it('next с устаревшим currentItemId игнорируется (защита от двойного переключения)', () => {
    const { room, host, guest } = makeRoom();
    const a = room.queueAdd(guest.id, T0, track(1));
    const b = room.queueAdd(guest.id, T0, track(2));
    room.queueAdd(guest.id, T0, track(3));
    expect(room.next(host.id, T0, a.id)).toBe(true);
    expect(room.next(guest.id, T0, a.id)).toBe(false);
    expect(room.current?.id).toBe(b.id);
  });

  it('remove и move', () => {
    const { room, guest } = makeRoom();
    room.queueAdd(guest.id, T0, track(0));
    const [a, b, c] = [1, 2, 3].map((n) => room.queueAdd(guest.id, T0, track(n)));
    room.queueMove(guest.id, c!.id, 0);
    expect(room.queue.map((i) => i.id)).toEqual([c!.id, a!.id, b!.id]);
    room.queueMove(guest.id, c!.id, 999);
    expect(room.queue.map((i) => i.id)).toEqual([a!.id, b!.id, c!.id]);
    room.queueRemove(guest.id, b!.id);
    expect(room.queue.map((i) => i.id)).toEqual([a!.id, c!.id]);
    expect(errorCode(() => room.queueRemove(guest.id, b!.id))).toBe('item_not_found');
  });

  it('лимит длины очереди', () => {
    const { room, guest } = makeRoom(2);
    room.queueAdd(guest.id, T0, track(0)); // текущий
    room.queueAdd(guest.id, T0, track(1));
    room.queueAdd(guest.id, T0, track(2));
    expect(errorCode(() => room.queueAdd(guest.id, T0, track(3)))).toBe('queue_full');
  });
});

describe('Room: роли', () => {
  it('создатель с токеном — хост, остальные нет', () => {
    const { host, guest } = makeRoom();
    expect(host.isHost).toBe(true);
    expect(guest.isHost).toBe(false);
  });

  it('неверный токен не даёт прав хоста', () => {
    const { room, guest } = makeRoom();
    const fake = 'x'.repeat(43);
    const m = room.addMember('Fake', 'ip-x', fake);
    expect(m.isHost).toBe(false);
    expect(errorCode(() => room.kick(fake, guest.id))).toBe('bad_host_token');
    expect(errorCode(() => room.setControlMode(fake, 'host'))).toBe('bad_host_token');
    expect(errorCode(() => room.transferHost(fake, guest.id))).toBe('bad_host_token');
  });

  it('режим «только хост» блокирует управление гостям', () => {
    const { room, token, host, guest } = makeRoom();
    room.setControlMode(token, 'host');
    expect(errorCode(() => room.queueAdd(guest.id, T0, track(1)))).toBe('not_allowed');
    room.queueAdd(host.id, T0, track(1));
    expect(errorCode(() => room.play(guest.id, T0))).toBe('not_allowed');
    room.play(host.id, T0);
    room.setControlMode(token, 'all');
    room.pause(guest.id, T0);
  });

  it('kick удаляет участника, ban ещё и запрещает его IP', () => {
    const { room, token, guest } = makeRoom();
    room.kick(token, guest.id);
    expect(room.members.has(guest.id)).toBe(false);
    expect(room.isBanned('ip-guest')).toBe(false);
    const again = room.addMember('Guest', 'ip-guest');
    room.ban(token, again.id);
    expect(room.isBanned('ip-guest')).toBe(true);
  });

  it('хоста нельзя выгнать', () => {
    const { room, token, host } = makeRoom();
    expect(errorCode(() => room.kick(token, host.id))).toBe('not_allowed');
  });

  it('передача хоста: новый токен работает, старый — нет', () => {
    const { room, token, host, guest } = makeRoom();
    const { newHostToken, previousHostIds } = room.transferHost(token, guest.id);
    expect(previousHostIds).toEqual([host.id]);
    expect(guest.isHost).toBe(true);
    expect(host.isHost).toBe(false);
    expect(room.isHostToken(token)).toBe(false);
    expect(room.isHostToken(newHostToken)).toBe(true);
    expect(newHostToken).not.toBe(token);
  });

  it('повторный вход с токеном снимает роль со старого подключения хоста', () => {
    const { room, token, host } = makeRoom();
    const again = room.addMember('Host', 'ip-host', token);
    expect(again.isHost).toBe(true);
    expect(host.isHost).toBe(false);
  });

  it('лимит участников', () => {
    const { room } = makeRoom();
    room.addMember('Third', 'ip-3');
    expect(errorCode(() => room.addMember('Fourth', 'ip-4'))).toBe('room_full');
  });

  it('пароль комнаты', () => {
    const room = new Room('ABCDEF', 'ip', { maxQueueLength: 10, maxMembers: 10, password: 'secret' }, T0);
    expect(room.checkPassword(undefined)).toBe(false);
    expect(room.checkPassword('wrong')).toBe(false);
    expect(room.checkPassword('secret')).toBe(true);
  });
});
