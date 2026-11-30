/**
 * Менеджер комнат: создание, поиск по коду, вход, удаление пустых комнат.
 */
import type { Limits } from './config.js';
import { generateRoomCode } from './crypto.js';
import { log } from './log.js';
import { Room, RoomError, type Member } from './room.js';

export class RoomManager {
  private readonly rooms = new Map<string, Room>();
  private readonly roomsByIp = new Map<string, Set<string>>();
  private readonly deleteTimers = new Map<string, NodeJS.Timeout>();

  constructor(private readonly limits: Limits) {}

  get size(): number {
    return this.rooms.size;
  }

  get(code: string): Room | undefined {
    return this.rooms.get(code);
  }

  createRoom(ipHash: string, now: number, password?: string): Room {
    if (this.rooms.size >= this.limits.maxRooms) throw new RoomError('server_full');
    const owned = this.roomsByIp.get(ipHash);
    if (owned && owned.size >= this.limits.maxRoomsPerIp) throw new RoomError('too_many_rooms');

    let code = generateRoomCode();
    while (this.rooms.has(code)) code = generateRoomCode();

    const room = new Room(
      code,
      ipHash,
      { maxQueueLength: this.limits.maxQueueLength, maxMembers: this.limits.maxMembersPerRoom, password },
      now,
    );
    this.rooms.set(code, room);
    if (owned) owned.add(code);
    else this.roomsByIp.set(ipHash, new Set([code]));
    log('room_created', { rooms: this.rooms.size });
    return room;
  }

  /** Вход в комнату с проверкой бана и пароля. */
  join(code: string, nick: string, ipHash: string, password?: string, hostToken?: string): { room: Room; member: Member } {
    const room = this.rooms.get(code);
    if (!room) throw new RoomError('room_not_found');
    if (room.isBanned(ipHash)) throw new RoomError('banned');
    // Хост с верным токеном входит и без пароля (он сам его задавал).
    if (!room.isHostToken(hostToken) && !room.checkPassword(password)) throw new RoomError('wrong_password');
    const member = room.addMember(nick, ipHash, hostToken);
    this.cancelDeletion(code);
    return { room, member };
  }

  /** Вызывать после каждого выхода участника: пустая комната удалится через emptyRoomTtlMs. */
  onMemberLeft(room: Room): void {
    if (!room.isEmpty || this.deleteTimers.has(room.code)) return;
    const timer = setTimeout(() => {
      this.deleteTimers.delete(room.code);
      if (room.isEmpty) this.deleteRoom(room.code);
    }, this.limits.emptyRoomTtlMs);
    timer.unref();
    this.deleteTimers.set(room.code, timer);
  }

  private cancelDeletion(code: string): void {
    const timer = this.deleteTimers.get(code);
    if (timer) {
      clearTimeout(timer);
      this.deleteTimers.delete(code);
    }
  }

  deleteRoom(code: string): void {
    const room = this.rooms.get(code);
    if (!room) return;
    this.cancelDeletion(code);
    this.rooms.delete(code);
    const owned = this.roomsByIp.get(room.creatorIpHash);
    owned?.delete(code);
    if (owned && owned.size === 0) this.roomsByIp.delete(room.creatorIpHash);
    log('room_deleted', { rooms: this.rooms.size });
  }

  dispose(): void {
    for (const timer of this.deleteTimers.values()) clearTimeout(timer);
    this.deleteTimers.clear();
    this.rooms.clear();
    this.roomsByIp.clear();
  }
}
