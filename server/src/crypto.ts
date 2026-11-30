/**
 * Всё, что связано со случайностью и секретами. Только криптостойкий RNG (node:crypto).
 */
import { createHash, randomBytes, randomInt, timingSafeEqual } from 'node:crypto';
import { ROOM_CODE_ALPHABET, ROOM_CODE_LENGTH } from './protocol.js';

export function generateRoomCode(): string {
  let code = '';
  for (let i = 0; i < ROOM_CODE_LENGTH; i++) {
    code += ROOM_CODE_ALPHABET[randomInt(ROOM_CODE_ALPHABET.length)];
  }
  return code;
}

/** Идентификатор участника или элемента очереди: 16 hex-символов. */
export function generateId(): string {
  return randomBytes(8).toString('hex');
}

/** Секретный токен хоста: 32 байта → 43 символа base64url. */
export function generateHostToken(): string {
  return randomBytes(32).toString('base64url');
}

export function sha256(data: string): Buffer {
  return createHash('sha256').update(data, 'utf8').digest();
}

/** Сравнение без утечки информации через время выполнения. */
export function safeEqual(a: Buffer, b: Buffer): boolean {
  return a.length === b.length && timingSafeEqual(a, b);
}

/** Пароль комнаты храним только как хеш с солью (всё равно только в памяти). */
export interface PasswordHash {
  salt: string;
  hash: Buffer;
}

export function hashPassword(password: string): PasswordHash {
  const salt = randomBytes(16).toString('hex');
  return { salt, hash: sha256(salt + password) };
}

export function verifyPassword(stored: PasswordHash, password: string): boolean {
  return safeEqual(stored.hash, sha256(stored.salt + password));
}

/**
 * IP-адрес никогда не хранится и не логируется в открытом виде:
 * вместо него — хеш с солью, которая живёт только в памяти этого процесса.
 */
const IP_SALT = randomBytes(16).toString('hex');
export function hashIp(ip: string): string {
  return sha256(IP_SALT + ip).toString('hex').slice(0, 16);
}
