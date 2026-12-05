// Ссылка-приглашение в комнату: https://<сервер>/join/<КОД>.
// На телефоне с Unison ссылка сразу открывает приложение (Android App Links),
// без него — эта маленькая страница: «Открыть в Unison» или «Скачать».
// Сервер не проверяет, существует ли комната (чтобы страницу нельзя было использовать для перебора кодов),
// не делает внешних запросов и не подгружает ничего со сторонних сайтов.
import { isRoomCode } from './protocol.js';

/** Пакет Android-приложения (не меняется при переименовании). */
export const ANDROID_PACKAGE = 'io.github.glugchik.listentogether';

/** Отпечаток (SHA-256) сертификата подписи релизов — публичная информация, есть в каждом .apk. */
export const RELEASE_CERT_SHA256 =
  'AF:72:A4:94:D1:93:72:95:14:48:F4:93:EF:F7:E4:3E:9C:1F:F5:DF:83:BA:74:B7:DB:3B:5A:E2:48:F0:7F:8E';

const DOWNLOAD_URL = 'https://github.com/glugchik/listen-together/releases/latest';

/** Код из пути /join/<код> (регистр не важен); null — путь не наш или код неправильный. */
export function inviteCodeFromPath(url: string | undefined): string | null {
  const m = /^\/join\/([A-Za-z0-9]{1,16})\/?(?:\?.*)?$/.exec(url ?? '');
  if (!m) return null;
  const code = m[1]!.toUpperCase();
  return isRoomCode(code) ? code : null;
}

/** Файл, по которому Android убеждается, что ссылки этого сервера можно открывать в нашем приложении. */
export function assetLinksJson(fingerprints: string[] = [RELEASE_CERT_SHA256]): string {
  return JSON.stringify([
    {
      relation: ['delegate_permission/common.handle_all_urls'],
      target: { namespace: 'android_app', package_name: ANDROID_PACKAGE, sha256_cert_fingerprints: fingerprints },
    },
  ]);
}

/** Заголовки для страницы: ничего внешнего, никаких скриптов. */
export const INVITE_HEADERS = {
  'content-type': 'text/html; charset=utf-8',
  'cache-control': 'no-store',
  'content-security-policy': "default-src 'none'; style-src 'unsafe-inline'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'",
  'x-content-type-options': 'nosniff',
  'referrer-policy': 'no-referrer',
} as const;

/** Страница приглашения. code уже проверен (только буквы и цифры из алфавита кода). */
export function invitePage(code: string): string {
  if (!isRoomCode(code)) throw new Error('bad code');
  const intent = `intent://join/${code}#Intent;scheme=unison;package=${ANDROID_PACKAGE};end`;
  return `<!doctype html>
<html lang="ru"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Unison — приглашение в комнату</title>
<style>
body{margin:0;font-family:system-ui,sans-serif;background:#111;color:#f2f2f2;display:flex;min-height:100vh;align-items:center;justify-content:center}
main{max-width:360px;padding:24px;text-align:center}
.code{font-size:40px;letter-spacing:6px;font-weight:700;margin:16px 0}
a{display:block;margin:12px 0;padding:14px;border-radius:14px;text-decoration:none;font-weight:600}
.open{background:#f2f2f2;color:#111}.get{border:1px solid #555;color:#f2f2f2}
p{color:#aaa;line-height:1.5}
</style></head>
<body><main>
<h1>Слушать вместе в Unison</h1>
<p>Вас позвали в комнату. Код:</p>
<div class="code">${code}</div>
<a class="open" href="${intent}">Открыть в Unison</a>
<a class="get" href="${DOWNLOAD_URL}">Скачать Unison для Android</a>
<p>Если приложение уже установлено, но не открылось — откройте его и введите код на вкладке «Вместе».</p>
</main></body></html>`;
}
