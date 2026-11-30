/**
 * Комната: участники, очередь, состояние плеера, роли.
 * Здесь нет сети — только логика, поэтому её легко тестировать.
 */
import {
  generateHostToken,
  generateId,
  hashPassword,
  safeEqual,
  sha256,
  verifyPassword,
  type PasswordHash,
} from './crypto.js';
import type { ControlMode, ErrorCode, MemberView, QueueItem, RoomState, TrackInput } from './protocol.js';

/** Ошибка, которую можно показать клиенту. */
export class RoomError extends Error {
  constructor(public readonly code: ErrorCode) {
    super(code);
  }
}

export interface Member {
  id: string;
  nick: string;
  isHost: boolean;
  /** Хеш IP — нужен только для бана. */
  ipHash: string;
}

export interface RoomOptions {
  maxQueueLength: number;
  maxMembers: number;
  password?: string;
}

export class Room {
  readonly members = new Map<string, Member>();
  queue: QueueItem[] = [];
  current: QueueItem | null = null;
  positionMs = 0;
  isPlaying = false;
  updatedAt: number;
  controlMode: ControlMode = 'all';

  private hostTokenHash: Buffer;
  private readonly passwordHash: PasswordHash | undefined;
  private readonly bannedIpHashes = new Set<string>();

  /** Секретный токен возвращается создателю один раз; в комнате хранится только его хеш. */
  readonly initialHostToken: string;

  constructor(
    readonly code: string,
    readonly creatorIpHash: string,
    private readonly options: RoomOptions,
    now: number,
  ) {
    this.updatedAt = now;
    this.initialHostToken = generateHostToken();
    this.hostTokenHash = sha256(this.initialHostToken);
    this.passwordHash = options.password ? hashPassword(options.password) : undefined;
  }

  get hasPassword(): boolean {
    return this.passwordHash !== undefined;
  }

  get isEmpty(): boolean {
    return this.members.size === 0;
  }

  // --- Проверки доступа ---

  checkPassword(password: string | undefined): boolean {
    if (!this.passwordHash) return true;
    return password !== undefined && verifyPassword(this.passwordHash, password);
  }

  isHostToken(token: string | undefined): boolean {
    return token !== undefined && safeEqual(this.hostTokenHash, sha256(token));
  }

  isBanned(ipHash: string): boolean {
    return this.bannedIpHashes.has(ipHash);
  }

  /** Может ли участник управлять плеером и очередью. */
  canControl(memberId: string): boolean {
    const member = this.members.get(memberId);
    if (!member) return false;
    return this.controlMode === 'all' || member.isHost;
  }

  // --- Участники ---

  /**
   * Добавляет участника. Пароль и бан проверяет вызывающий код (менеджер),
   * здесь — только лимит. С верным hostToken участник становится хостом.
   */
  addMember(nick: string, ipHash: string, hostToken?: string): Member {
    if (this.members.size >= this.options.maxMembers) throw new RoomError('room_full');
    const asHost = this.isHostToken(hostToken);
    if (asHost) {
      // Хост может быть только один: старое подключение хоста теряет роль.
      for (const m of this.members.values()) m.isHost = false;
    }
    const member: Member = { id: generateId(), nick, isHost: asHost, ipHash };
    this.members.set(member.id, member);
    return member;
  }

  removeMember(memberId: string): void {
    this.members.delete(memberId);
  }

  /** Хост-команды: kick/ban/transfer_host/set_control_mode требуют верный hostToken. */
  private requireHost(token: string): void {
    if (!this.isHostToken(token)) throw new RoomError('bad_host_token');
  }

  private requireMember(memberId: string): Member {
    const member = this.members.get(memberId);
    if (!member) throw new RoomError('member_not_found');
    return member;
  }

  kick(token: string, targetId: string): Member {
    this.requireHost(token);
    const target = this.requireMember(targetId);
    if (target.isHost) throw new RoomError('not_allowed');
    this.members.delete(targetId);
    return target;
  }

  ban(token: string, targetId: string): Member {
    const target = this.kick(token, targetId);
    this.bannedIpHashes.add(target.ipHash);
    return target;
  }

  /**
   * Передать роль хоста. Старый токен перестаёт действовать,
   * новый возвращается — его нужно отправить только новому хосту.
   */
  transferHost(token: string, targetId: string): { newHostToken: string; previousHostIds: string[] } {
    this.requireHost(token);
    const target = this.requireMember(targetId);
    const previousHostIds: string[] = [];
    for (const m of this.members.values()) {
      if (m.isHost && m.id !== targetId) previousHostIds.push(m.id);
      m.isHost = false;
    }
    target.isHost = true;
    const newHostToken = generateHostToken();
    this.hostTokenHash = sha256(newHostToken);
    return { newHostToken, previousHostIds };
  }

  setControlMode(token: string, mode: ControlMode): void {
    this.requireHost(token);
    this.controlMode = mode;
  }

  // --- Плеер ---

  /** Текущая позиция по часам сервера. */
  currentPosition(now: number): number {
    const raw = this.isPlaying ? this.positionMs + (now - this.updatedAt) : this.positionMs;
    return this.clampPosition(raw);
  }

  private clampPosition(pos: number): number {
    const duration = this.current?.durationMs;
    const clamped = Math.max(0, pos);
    return duration !== undefined ? Math.min(clamped, duration) : clamped;
  }

  private requireControl(memberId: string): void {
    if (!this.canControl(memberId)) throw new RoomError('not_allowed');
  }

  play(memberId: string, now: number, positionMs?: number): void {
    this.requireControl(memberId);
    if (!this.current) throw new RoomError('no_track');
    this.positionMs = this.clampPosition(positionMs ?? this.currentPosition(now));
    this.isPlaying = true;
    this.updatedAt = now;
  }

  pause(memberId: string, now: number, positionMs?: number): void {
    this.requireControl(memberId);
    if (!this.current) throw new RoomError('no_track');
    this.positionMs = this.clampPosition(positionMs ?? this.currentPosition(now));
    this.isPlaying = false;
    this.updatedAt = now;
  }

  seek(memberId: string, now: number, positionMs: number): void {
    this.requireControl(memberId);
    if (!this.current) throw new RoomError('no_track');
    this.positionMs = this.clampPosition(positionMs);
    this.updatedAt = now;
  }

  /**
   * Следующий трек из очереди. Возвращает false, если команда устарела
   * (currentItemId уже не совпадает — трек переключил кто-то другой).
   */
  next(memberId: string, now: number, currentItemId?: string): boolean {
    this.requireControl(memberId);
    if (currentItemId !== undefined && currentItemId !== this.current?.id) return false;
    this.current = this.queue.shift() ?? null;
    this.positionMs = 0;
    this.updatedAt = now;
    if (!this.current) this.isPlaying = false;
    return true;
  }

  // --- Очередь ---

  /** Добавляет трек. Если сейчас ничего не выбрано, трек сразу становится текущим (на паузе). */
  queueAdd(memberId: string, now: number, track: TrackInput): QueueItem {
    this.requireControl(memberId);
    if (this.queue.length >= this.options.maxQueueLength) throw new RoomError('queue_full');
    const item: QueueItem = { id: generateId(), ...track, addedBy: memberId };
    if (!this.current) {
      this.current = item;
      this.positionMs = 0;
      this.isPlaying = false;
      this.updatedAt = now;
    } else {
      this.queue.push(item);
    }
    return item;
  }

  queueRemove(memberId: string, itemId: string): void {
    this.requireControl(memberId);
    const index = this.queue.findIndex((i) => i.id === itemId);
    if (index === -1) throw new RoomError('item_not_found');
    this.queue.splice(index, 1);
  }

  queueMove(memberId: string, itemId: string, toIndex: number): void {
    this.requireControl(memberId);
    const from = this.queue.findIndex((i) => i.id === itemId);
    if (from === -1) throw new RoomError('item_not_found');
    const [item] = this.queue.splice(from, 1);
    const to = Math.min(toIndex, this.queue.length);
    this.queue.splice(to, 0, item!);
  }

  // --- Снимок для клиентов ---

  snapshot(now: number): RoomState {
    const members: MemberView[] = [...this.members.values()].map((m) => ({
      id: m.id,
      nick: m.nick,
      isHost: m.isHost,
    }));
    return {
      code: this.code,
      controlMode: this.controlMode,
      hasPassword: this.hasPassword,
      current: this.current,
      positionMs: this.currentPosition(now),
      isPlaying: this.isPlaying,
      updatedAt: now,
      serverTime: now,
      queue: this.queue,
      members,
    };
  }
}
