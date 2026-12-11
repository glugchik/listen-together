import { describe, expect, it } from 'vitest';
import { artworkUrl, listenUrl, songHeaders, songLinkFromPath, songPage } from '../src/songPage.js';

describe('ссылка на песню', () => {
  it('разбирает YouTube и SoundCloud', () => {
    const yt = songLinkFromPath('/t/yt/dQw4w9WgXcQ?t=One%20More%20Time&a=Daft%20Punk');
    expect(yt).toMatchObject({ service: 'yt', id: 'dQw4w9WgXcQ', title: 'One More Time', artist: 'Daft Punk' });
    const sc = songLinkFromPath('/t/sc/123456?t=x&c=artworks-abc_DEF-1-large.jpg&p=user/some-song');
    expect(sc).toMatchObject({ service: 'sc', id: '123456', art: 'artworks-abc_DEF-1-large.jpg', permalink: 'user/some-song' });
    expect(artworkUrl(sc!)).toBe('https://i1.sndcdn.com/artworks-abc_DEF-1-t500x500.jpg');
    expect(listenUrl(sc!)).toBe('https://soundcloud.com/user/some-song');
    expect(listenUrl(yt!)).toBe('https://music.youtube.com/watch?v=dQw4w9WgXcQ');
  });

  it('отклоняет чужое и неправильное', () => {
    for (const p of ['/t/yt/short', '/t/yt/dQw4w9WgXcQ/x', '/t/sc/abc', '/t/xx/123', '/join/ABC234', '/t/yt/' + 'a'.repeat(2000), undefined]) {
      expect(songLinkFromPath(p as string | undefined)).toBeNull();
    }
  });

  it('обложку берёт только с SoundCloud и только как файл', () => {
    for (const c of ['https://evil.com/a.jpg', '../x.jpg', 'artworks-a.svg', 'artworks-a.jpg?x']) {
      expect(songLinkFromPath(`/t/sc/1?c=${encodeURIComponent(c)}`)!.art).toBeNull();
    }
    expect(songLinkFromPath('/t/sc/1?p=../../evil')!.permalink).toBeNull();
    expect(songLinkFromPath('/t/yt/dQw4w9WgXcQ?c=artworks-a.jpg')!.art).toBeNull();
  });

  it('название — только текст: разметка экранируется, длина ограничена', () => {
    const link = songLinkFromPath('/t/yt/dQw4w9WgXcQ?t=' + encodeURIComponent('<script>alert(1)</script>"x‮') + '&a=' + 'б'.repeat(300))!;
    expect(link.artist!.length).toBe(100);
    const html = songPage(link, 'NONCE');
    expect(html).not.toContain('<script>alert');
    expect(html).toContain('&lt;script&gt;alert(1)&lt;/script&gt;&quot;x');
    expect(html.match(/<script/g)!.length).toBe(1);
    expect(html).toContain('<script nonce="NONCE">');
  });

  it('карточка для мессенджеров и строгие заголовки', () => {
    const html = songPage(songLinkFromPath('/t/yt/dQw4w9WgXcQ?t=Song&a=Artist')!, 'n');
    expect(html).toContain('<meta property="og:title" content="Song — Artist">');
    expect(html).toContain('<meta property="og:image" content="https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg">');
    expect(html).toContain('intent://t/yt/dQw4w9WgXcQ?t=Song&amp;a=Artist#Intent;scheme=unison;package=io.github.glugchik.listentogether');
    const csp = songHeaders('n')['content-security-policy']!;
    expect(csp).toContain("script-src 'nonce-n'");
    expect(csp).toContain('img-src https://i.ytimg.com https://i1.sndcdn.com;');
  });

  it('без названия — «Песня», без обложки — заглушка', () => {
    const html = songPage(songLinkFromPath('/t/sc/42')!, 'n');
    expect(html).toContain('<h1>Песня</h1>');
    expect(html).toContain('class="cover empty"');
    expect(html).toContain('w.soundcloud.com/player/?url=https%3A%2F%2Fapi.soundcloud.com%2Ftracks%2F42');
  });
});
