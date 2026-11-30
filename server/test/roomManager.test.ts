import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { DEFAULT_LIMITS } from '../src/config.js';
import { RoomError } from '../src/room.js';
import { RoomManager } from '../src/roomManager.js';
import { SlidingWindowLimiter, TokenBucket } from '../src/rateLimit.js';

describe('RoomManager', () => {
  beforeEach(() => vi.useFakeTimers());
  afterEach(() => vi.useRealTimers());

  it('пустая комната удаляется через 5 минут, а вход отменяет удаление', () => {
    const rm = new RoomManager(DEFAULT_LIMITS);
    const room = rm.createRoom('ip', 0);
    const { member } = rm.join(room.code, 'A', 'ip', undefined, room.initialHostToken);
    room.removeMember(member.id);
    rm.onMemberLeft(room);

    vi.advanceTimersByTime(4 * 60 * 1000);
    rm.join(room.code, 'B', 'ip2'); // кто-то зашёл — таймер отменён
    vi.advanceTimersByTime(10 * 60 * 1000);
    expect(rm.get(room.code)).toBe(room);

    for (const id of [...room.members.keys()]) room.removeMember(id);
    rm.onMemberLeft(room);
    vi.advanceTimersByTime(5 * 60 * 1000 - 1);
    expect(rm.get(room.code)).toBe(room);
    vi.advanceTimersByTime(1);
    expect(rm.get(room.code)).toBeUndefined();
  });

  it('лимит комнат на IP и освобождение после удаления', () => {
    const rm = new RoomManager({ ...DEFAULT_LIMITS, maxRoomsPerIp: 2 });
    const r1 = rm.createRoom('ip', 0);
    rm.createRoom('ip', 0);
    expect(() => rm.createRoom('ip', 0)).toThrow(RoomError);
    rm.createRoom('other-ip', 0);
    rm.deleteRoom(r1.code);
    rm.createRoom('ip', 0);
  });

  it('общий лимит комнат', () => {
    const rm = new RoomManager({ ...DEFAULT_LIMITS, maxRooms: 1 });
    rm.createRoom('a', 0);
    expect(() => rm.createRoom('b', 0)).toThrow('server_full');
  });

  it('вход: неверный код, пароль, бан', () => {
    const rm = new RoomManager(DEFAULT_LIMITS);
    const room = rm.createRoom('ip', 0, 'pass1234');
    expect(() => rm.join('ZZZZZZ', 'x', 'ip')).toThrow('room_not_found');
    expect(() => rm.join(room.code, 'x', 'ip2')).toThrow('wrong_password');
    expect(() => rm.join(room.code, 'x', 'ip2', 'nope')).toThrow('wrong_password');
    const { member } = rm.join(room.code, 'x', 'ip2', 'pass1234');
    // хост с токеном заходит без пароля
    rm.join(room.code, 'host', 'ip', undefined, room.initialHostToken);
    room.ban(room.initialHostToken, member.id);
    expect(() => rm.join(room.code, 'x', 'ip2', 'pass1234')).toThrow('banned');
  });
});

describe('rate limiters', () => {
  it('SlidingWindowLimiter: N попыток за окно', () => {
    const l = new SlidingWindowLimiter(3, 1000);
    expect([l.hit('a', 0), l.hit('a', 10), l.hit('a', 20), l.hit('a', 30)]).toEqual([true, true, true, false]);
    expect(l.hit('b', 30)).toBe(true);
    expect(l.hit('a', 1001)).toBe(true);
  });

  it('TokenBucket: пачка, затем пополнение со временем', () => {
    const b = new TokenBucket(10, 5, 0);
    for (let i = 0; i < 5; i++) expect(b.take(0)).toBe(true);
    expect(b.take(0)).toBe(false);
    expect(b.take(100)).toBe(true); // +1 жетон за 100 мс
    expect(b.take(100)).toBe(false);
  });
});
