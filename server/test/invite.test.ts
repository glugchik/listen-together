import { afterEach, describe, expect, it } from 'vitest';
import { assetLinksJson, inviteCodeFromPath, invitePage } from '../src/invite.js';
import { startServer, type RunningServer } from '../src/server.js';

describe('приглашение в комнату', () => {
  it('код из пути: только правильный, регистр не важен', () => {
    expect(inviteCodeFromPath('/join/ABC234')).toBe('ABC234');
    expect(inviteCodeFromPath('/join/abc234/')).toBe('ABC234');
    expect(inviteCodeFromPath('/join/ABC234?x=1')).toBe('ABC234');
    expect(inviteCodeFromPath('/join/ABC10O')).toBeNull(); // похожие символы не бывают в коде
    expect(inviteCodeFromPath('/join/<script>')).toBeNull();
    expect(inviteCodeFromPath('/join/ABC2345')).toBeNull();
    expect(inviteCodeFromPath('/join/')).toBeNull();
    expect(inviteCodeFromPath('/other/ABC234')).toBeNull();
  });

  it('страница без скриптов и внешних ресурсов', () => {
    const html = invitePage('ABC234');
    expect(html).toContain('ABC234');
    expect(html).not.toMatch(/<script/i);
    expect(html).not.toMatch(/src=/i);
    expect(() => invitePage('<b>x</b>')).toThrow();
  });

  it('assetlinks — наш пакет и отпечаток', () => {
    const data = JSON.parse(assetLinksJson());
    expect(data[0].target.package_name).toBe('io.github.glugchik.listentogether');
    expect(data[0].target.sha256_cert_fingerprints[0]).toMatch(/^([0-9A-F]{2}:){31}[0-9A-F]{2}$/);
  });

  describe('через HTTP', () => {
    let server: RunningServer | undefined;
    afterEach(async () => { await server?.close(); server = undefined; });

    it('отдаёт страницу, assetlinks и 404 на мусор', async () => {
      server = await startServer({ port: 0, host: '127.0.0.1' });
      const base = `http://127.0.0.1:${server.port}`;
      const page = await fetch(`${base}/join/abc234`);
      expect(page.status).toBe(200);
      expect(page.headers.get('content-security-policy')).toContain("default-src 'none'");
      expect(await page.text()).toContain('ABC234');
      const links = await fetch(`${base}/.well-known/assetlinks.json`);
      expect(links.status).toBe(200);
      expect((await fetch(`${base}/join/OOOOOO`)).status).toBe(404);
      expect((await fetch(`${base}/join/ABC234`, { method: 'POST' })).status).toBe(404);
    });
  });
});
