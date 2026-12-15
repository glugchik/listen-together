/**
 * Протокол: какие сообщения клиент может присылать серверу.
 *
 * Каждое входящее сообщение проверяется строгой схемой zod.
 * Лишние поля, неправильные типы, слишком длинные строки — всё отбрасывается.
 */
import { z } from 'zod';

// --- Фиксированные лимиты протокола ---
export const MAX_NICK_LENGTH = 24;
export const MAX_TITLE_LENGTH = 200;
export const MAX_ARTIST_LENGTH = 100;
export const MIN_PASSWORD_LENGTH = 4;
export const MAX_PASSWORD_LENGTH = 64;
/** Сутки в миллисекундах — больше позиция или длительность трека быть не может. */
export const MAX_POSITION_MS = 24 * 60 * 60 * 1000;

/** Алфавит кода комнаты: без похожих символов O/0, I/1/L. */
export const ROOM_CODE_ALPHABET = 'ABCDEFGHJKMNPQRSTUVWXYZ23456789';
export const ROOM_CODE_LENGTH = 6;
const ROOM_CODE_RE = new RegExp(`^[${ROOM_CODE_ALPHABET}]{${ROOM_CODE_LENGTH}}$`);

/** Строка — правильный код комнаты (6 символов из алфавита). */
export const isRoomCode = (s: string): boolean => ROOM_CODE_RE.test(s);

/** Управляющие символы и символы смены направления текста (ими можно подделать отображение). */
const FORBIDDEN_CHARS_RE = /[\u0000-\u001F\u007F-\u009F‎‏‪-‮⁦-⁩]/;

/** Обычный текст: обрезаем пробелы по краям, проверяем длину и запрещённые символы. */
const safeText = (max: number) =>
  z
    .string()
    .trim()
    .min(1)
    .max(max)
    .refine((s) => !FORBIDDEN_CHARS_RE.test(s), { message: 'forbidden characters' });

/** `yt:<videoId>` (11 символов) или `sc:<числовой id>`. Никаких произвольных URL. */
export const TRACK_ID_RE = /^(yt:[A-Za-z0-9_-]{11}|sc:[0-9]{1,20})$/;
const trackId = z.string().regex(TRACK_ID_RE);

/** Идентификаторы участников и элементов очереди выдаёт сервер: 16 hex-символов. */
const id = z.string().regex(/^[0-9a-f]{16}$/);
/** hostToken: 32 случайных байта в base64url = 43 символа. */
const hostToken = z.string().regex(/^[A-Za-z0-9_-]{43}$/);
const roomCode = z.string().trim().toUpperCase().regex(ROOM_CODE_RE);
const positionMs = z.number().int().min(0).max(MAX_POSITION_MS);
const password = z.string().min(MIN_PASSWORD_LENGTH).max(MAX_PASSWORD_LENGTH);

export const trackSchema = z.strictObject({
  trackId,
  title: safeText(MAX_TITLE_LENGTH),
  artist: safeText(MAX_ARTIST_LENGTH).optional(),
  durationMs: z.number().int().min(1).max(MAX_POSITION_MS).optional(),
});

/** Реакции, которые можно отправить в комнате. Клиент сам рисует эмодзи по этому названию. */
export const REACTIONS = ['fire', 'heart', 'laugh', 'clap', 'wow'] as const;
export type Reaction = (typeof REACTIONS)[number];

/** «Общий вкус»: до 12 любимых песен участника (короткие названия — чтобы сообщение влезло в 4 КБ). */
export const MAX_TASTE_TRACKS = 12;
export const TASTE_TITLE_LENGTH = 60;
export const TASTE_ARTIST_LENGTH = 40;
export const tasteTrackSchema = z.strictObject({
  trackId,
  title: safeText(TASTE_TITLE_LENGTH),
  artist: safeText(TASTE_ARTIST_LENGTH).optional(),
});
export type TasteTrack = z.infer<typeof tasteTrackSchema>;

export const clientMessageSchema = z.discriminatedUnion('type', [
  // Комнаты
  z.strictObject({ type: z.literal('create'), nick: safeText(MAX_NICK_LENGTH), password: password.optional() }),
  z.strictObject({
    type: z.literal('join'),
    code: roomCode,
    nick: safeText(MAX_NICK_LENGTH),
    password: password.optional(),
    /** Если передан верный токен — участник снова становится хостом (после переподключения). */
    hostToken: hostToken.optional(),
  }),
  z.strictObject({ type: z.literal('leave') }),

  // Синхронизация часов
  z.strictObject({ type: z.literal('ping'), clientTime: z.number().int().min(0).max(Number.MAX_SAFE_INTEGER) }),

  // Плеер
  z.strictObject({ type: z.literal('play'), positionMs: positionMs.optional() }),
  z.strictObject({ type: z.literal('pause'), positionMs: positionMs.optional() }),
  z.strictObject({ type: z.literal('seek'), positionMs }),
  /**
   * currentItemId защищает от двойного переключения: когда трек кончается,
   * `next` присылают сразу все телефоны, но сработает только первый.
   */
  z.strictObject({ type: z.literal('next'), currentItemId: id.optional() }),

  // Очередь
  z.strictObject({ type: z.literal('queue_add'), track: trackSchema }),
  z.strictObject({ type: z.literal('queue_remove'), itemId: id }),
  z.strictObject({ type: z.literal('queue_move'), itemId: id, toIndex: z.number().int().min(0).max(10_000) }),

  // Только для хоста
  z.strictObject({ type: z.literal('kick'), hostToken, memberId: id }),
  z.strictObject({ type: z.literal('ban'), hostToken, memberId: id }),
  z.strictObject({ type: z.literal('transfer_host'), hostToken, memberId: id }),
  z.strictObject({ type: z.literal('set_control_mode'), hostToken, mode: z.enum(['all', 'host']) }),

  // Реакция в комнате: только из короткого списка (никакого произвольного текста).
  z.strictObject({ type: z.literal('react'), emoji: z.enum(REACTIONS) }),

  // «Общий вкус»: поделиться своими любимыми песнями с комнатой / попросить остальных поделиться.
  // Сервер ничего не хранит — только пересылает участникам этой комнаты.
  z.strictObject({ type: z.literal('taste'), tracks: z.array(tasteTrackSchema).min(1).max(MAX_TASTE_TRACKS) }),
  z.strictObject({ type: z.literal('taste_ask') }),
]);

export type ClientMessage = z.infer<typeof clientMessageSchema>;
export type TrackInput = z.infer<typeof trackSchema>;
export type ControlMode = 'all' | 'host';

/** Разбирает сырое сообщение. Возвращает null, если оно невалидно. */
export function parseClientMessage(raw: string): ClientMessage | null {
  let json: unknown;
  try {
    json = JSON.parse(raw);
  } catch {
    return null;
  }
  const result = clientMessageSchema.safeParse(json);
  return result.success ? result.data : null;
}

// --- Сообщения сервер → клиент (только типы, сервер формирует их сам) ---

export type ErrorCode =
  | 'invalid_message'
  | 'rate_limited'
  | 'server_full'
  | 'too_many_rooms'
  | 'room_not_found'
  | 'room_full'
  | 'wrong_password'
  | 'banned'
  | 'already_in_room'
  | 'not_in_room'
  | 'not_allowed'
  | 'bad_host_token'
  | 'queue_full'
  | 'item_not_found'
  | 'member_not_found'
  | 'no_track';

export interface QueueItem {
  id: string;
  trackId: string;
  title: string;
  artist?: string;
  durationMs?: number;
  addedBy: string;
}

export interface MemberView {
  id: string;
  nick: string;
  isHost: boolean;
}

export interface RoomState {
  code: string;
  controlMode: ControlMode;
  hasPassword: boolean;
  current: QueueItem | null;
  positionMs: number;
  isPlaying: boolean;
  /** Время сервера, когда positionMs было актуально. */
  updatedAt: number;
  /** Время сервера в момент отправки. */
  serverTime: number;
  queue: QueueItem[];
  members: MemberView[];
}

export type ServerMessage =
  | { type: 'welcome'; memberId: string; hostToken?: string; state: RoomState }
  | { type: 'state'; state: RoomState }
  | { type: 'pong'; clientTime: number; serverTime: number }
  | { type: 'host_token'; hostToken: string }
  | { type: 'host_revoked' }
  | { type: 'left' }
  | { type: 'reaction'; memberId: string; emoji: Reaction }
  | { type: 'taste'; memberId: string; tracks: TasteTrack[] }
  | { type: 'taste_ask'; memberId: string }
  | { type: 'kicked'; reason: 'kicked' | 'banned' }
  | { type: 'error'; code: ErrorCode; for?: string };
