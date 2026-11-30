import { describe, expect, it } from 'vitest';
import { generateRoomCode } from '../src/crypto.js';
import { parseClientMessage, ROOM_CODE_ALPHABET } from '../src/protocol.js';

const parse = (obj: unknown) => parseClientMessage(JSON.stringify(obj));
const track = { trackId: 'yt:dQw4w9WgXcQ', title: 'Song' };

describe('protocol', () => {
  it('принимает корректные команды', () => {
    expect(parse({ type: 'create', nick: 'Аня' })).toEqual({ type: 'create', nick: 'Аня' });
    expect(parse({ type: 'join', code: 'abcdef', nick: 'Bob' })).toMatchObject({ code: 'ABCDEF' });
    expect(parse({ type: 'seek', positionMs: 1000 })).not.toBeNull();
    expect(parse({ type: 'queue_add', track })).not.toBeNull();
    expect(parse({ type: 'queue_add', track: { ...track, trackId: 'sc:123456789' } })).not.toBeNull();
    expect(parse({ type: 'set_control_mode', hostToken: 'a'.repeat(43), mode: 'host' })).not.toBeNull();
  });

  it('отбрасывает не-JSON, неизвестные типы и лишние поля', () => {
    expect(parseClientMessage('not json')).toBeNull();
    expect(parse({ type: 'hack' })).toBeNull();
    expect(parse({ type: 'leave', extra: 1 })).toBeNull();
    expect(parse({ type: 'queue_add', track: { ...track, url: 'http://evil' } })).toBeNull();
    expect(parse(null)).toBeNull();
    expect(parse([1, 2])).toBeNull();
  });

  it('trackId только yt:<11 символов> или sc:<число>', () => {
    for (const trackId of [
      'https://youtube.com/watch?v=dQw4w9WgXcQ',
      'yt:short',
      'yt:dQw4w9WgXcQ/../x',
      'sc:abc',
      'sc:https://soundcloud.com/x',
      'xx:dQw4w9WgXcQ',
    ]) {
      expect(parse({ type: 'queue_add', track: { ...track, trackId } }), trackId).toBeNull();
    }
  });

  it('ник: до 24 символов, не пустой, без управляющих символов', () => {
    expect(parse({ type: 'create', nick: 'x'.repeat(24) })).not.toBeNull();
    expect(parse({ type: 'create', nick: 'x'.repeat(25) })).toBeNull();
    expect(parse({ type: 'create', nick: '   ' })).toBeNull();
    expect(parse({ type: 'create', nick: 'a\nb' })).toBeNull();
    expect(parse({ type: 'create', nick: 'abc‮def' })).toBeNull();
    expect(parse({ type: 'create', nick: '  Bob  ' })).toEqual({ type: 'create', nick: 'Bob' });
  });

  it('позиция: целое число от 0 до суток', () => {
    expect(parse({ type: 'seek', positionMs: -1 })).toBeNull();
    expect(parse({ type: 'seek', positionMs: 1.5 })).toBeNull();
    expect(parse({ type: 'seek', positionMs: '100' })).toBeNull();
    expect(parse({ type: 'seek', positionMs: 25 * 3600 * 1000 })).toBeNull();
  });

  it('код комнаты: 6 символов без O/0/I/1/L', () => {
    expect(parse({ type: 'join', code: 'ABCDE0', nick: 'x' })).toBeNull();
    expect(parse({ type: 'join', code: 'ABCDEO', nick: 'x' })).toBeNull();
    expect(parse({ type: 'join', code: 'ABCDE1', nick: 'x' })).toBeNull();
    expect(parse({ type: 'join', code: 'ABCDEL', nick: 'x' })).toBeNull();
    expect(parse({ type: 'join', code: 'ABCDEFG', nick: 'x' })).toBeNull();
  });

  it('генератор кода использует только разрешённый алфавит', () => {
    expect(ROOM_CODE_ALPHABET).not.toMatch(/[O0I1L]/);
    for (let i = 0; i < 1000; i++) {
      expect(generateRoomCode()).toMatch(new RegExp(`^[${ROOM_CODE_ALPHABET}]{6}$`));
    }
  });
});
