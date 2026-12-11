// Ссылка на песню: https://<сервер>/t/yt/<videoId> или /t/sc/<id трека>, плюс название и исполнитель в параметрах.
// На телефоне с Unison ссылка сразу открывает приложение (Android App Links) и песня играет;
// без приложения — эта страница: обложка, название, «Открыть в Unison», «Слушать на YouTube/SoundCloud», «Скачать».
// Сервер ничего не хранит и не делает внешних запросов: всё нужное уже в самой ссылке.
// Обложку загружает браузер друга напрямую с YouTube / SoundCloud (только с этих адресов).
import { randomBytes } from 'node:crypto';
import { ANDROID_PACKAGE } from './invite.js';

const DOWNLOAD_URL = 'https://github.com/glugchik/listen-together/releases/latest';

export const MAX_SONG_URL = 1500;
export const MAX_TITLE = 200;
export const MAX_ARTIST = 100;

const YT_ID = /^[A-Za-z0-9_-]{11}$/;
const SC_ID = /^[0-9]{1,20}$/;
/** Файл обложки SoundCloud: i1.sndcdn.com/<файл>. */
const SC_ART = /^(?:artworks|avatars)-[A-Za-z0-9_-]{1,120}\.(?:jpg|png)$/;
/** Адрес страницы песни на SoundCloud: <пользователь>/<песня>. */
const SC_SEGMENT = /^[0-9a-z_-]{1,100}$/;

export interface SongLink {
  service: 'yt' | 'sc';
  id: string;
  title: string | null;
  artist: string | null;
  /** Только у SoundCloud: имя файла обложки на i1.sndcdn.com. */
  art: string | null;
  /** Только у SoundCloud: «пользователь/песня». */
  permalink: string | null;
}

/** Текст из ссылки: без управляющих символов и лишних пробелов, с ограничением длины. */
function cleanText(v: string | null, max: number): string | null {
  if (v == null) return null;
  // eslint-disable-next-line no-control-regex
  const s = v.replace(/[\u0000-\u001f\u007f-\u009f​-‏‪-‮⁦-⁩]/g, ' ').replace(/\s+/g, ' ').trim();
  if (!s) return null;
  return [...s].slice(0, max).join('');
}

/** Разбор пути /t/... ; null — путь не наш или данные неправильные. */
export function songLinkFromPath(url: string | undefined): SongLink | null {
  if (!url || url.length > MAX_SONG_URL || !url.startsWith('/t/')) return null;
  let u: URL;
  try {
    u = new URL(url, 'http://local');
  } catch {
    return null;
  }
  const m = /^\/t\/(yt|sc)\/([^/]+)\/?$/.exec(u.pathname);
  if (!m) return null;
  const service = m[1] as 'yt' | 'sc';
  const id = m[2]!;
  if (service === 'yt' ? !YT_ID.test(id) : !SC_ID.test(id)) return null;
  const q = u.searchParams;
  const art = service === 'sc' ? q.get('c') : null;
  const p = service === 'sc' ? q.get('p') : null;
  const permalink = p && p.split('/').length === 2 && p.split('/').every((s) => SC_SEGMENT.test(s)) ? p : null;
  return {
    service,
    id,
    title: cleanText(q.get('t'), MAX_TITLE),
    artist: cleanText(q.get('a'), MAX_ARTIST),
    art: art && SC_ART.test(art) ? art : null,
    permalink,
  };
}

function esc(s: string): string {
  return s.replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c]!);
}

/** Обложка: YouTube — по id, SoundCloud — только файл с i1.sndcdn.com (в большом размере). */
export function artworkUrl(link: SongLink): string | null {
  if (link.service === 'yt') return `https://i.ytimg.com/vi/${link.id}/hqdefault.jpg`;
  if (!link.art) return null;
  return `https://i1.sndcdn.com/${link.art.replace(/-(?:large|t\d+x\d+|crop|original)\./, '-t500x500.')}`;
}

/** Где послушать без приложения. */
export function listenUrl(link: SongLink): string {
  if (link.service === 'yt') return `https://music.youtube.com/watch?v=${link.id}`;
  if (link.permalink) return `https://soundcloud.com/${link.permalink}`;
  return `https://w.soundcloud.com/player/?url=${encodeURIComponent(`https://api.soundcloud.com/tracks/${link.id}`)}`;
}

/** Та же ссылка для кнопки «Открыть в Unison» (unison://t/...), если App Links не сработали. */
function appIntent(link: SongLink): string {
  const q = new URLSearchParams();
  if (link.title) q.set('t', link.title);
  if (link.artist) q.set('a', link.artist);
  if (link.art) q.set('c', link.art);
  if (link.permalink) q.set('p', link.permalink);
  const qs = q.toString();
  return `intent://t/${link.service}/${link.id}${qs ? `?${qs}` : ''}#Intent;scheme=unison;package=${ANDROID_PACKAGE};S.browser_fallback_url=${encodeURIComponent(DOWNLOAD_URL)};end`;
}

/** Заголовки страницы: картинки только с YouTube/SoundCloud, один свой скрипт (кнопки «Копировать» и «Поделиться»). */
export function songHeaders(nonce: string): Record<string, string> {
  return {
    'content-type': 'text/html; charset=utf-8',
    'cache-control': 'public, max-age=600',
    'content-security-policy': `default-src 'none'; img-src https://i.ytimg.com https://i1.sndcdn.com; style-src 'unsafe-inline'; script-src 'nonce-${nonce}'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'`,
    'x-content-type-options': 'nosniff',
    'referrer-policy': 'no-referrer',
  };
}

export function newNonce(): string {
  return randomBytes(16).toString('base64');
}

export function songPage(link: SongLink, nonce: string): string {
  const title = link.title ?? 'Песня';
  const artist = link.artist;
  const art = artworkUrl(link);
  const source = link.service === 'yt' ? 'YouTube Music' : 'SoundCloud';
  const pageTitle = artist ? `${title} — ${artist}` : title;
  const artImg = art
    ? `<div class="cover${link.service === 'yt' ? ' yt' : ''}"><img src="${esc(art)}" alt=""></div>`
    : `<div class="cover empty">♪</div>`;
  return `<!doctype html>
<html lang="ru"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>${esc(pageTitle)} · Unison</title>
<meta property="og:type" content="music.song">
<meta property="og:site_name" content="Unison">
<meta property="og:title" content="${esc(pageTitle)}">
<meta property="og:description" content="Слушать в Unison · ${source}">
${art ? `<meta property="og:image" content="${esc(art)}">\n<meta name="twitter:card" content="summary_large_image">` : ''}
<meta name="theme-color" content="#0d0d0d">
<style>
*{box-sizing:border-box}
body{margin:0;font-family:system-ui,-apple-system,sans-serif;background:#0d0d0d;color:#f4f4f4;min-height:100vh;overflow-x:hidden}
.bg{position:fixed;inset:-60px;width:calc(100% + 120px);height:calc(100% + 120px);object-fit:cover;filter:blur(60px) brightness(.45) saturate(1.2);z-index:-1}
header{display:flex;align-items:center;gap:10px;padding:18px 20px}
.logo{width:34px;height:34px;border-radius:50%;background:#f4f4f4;position:relative}
.logo:before,.logo:after{content:"";position:absolute;top:9px;width:16px;height:16px;border:2.5px solid #0d0d0d;border-radius:50%}
.logo:before{left:4px}.logo:after{right:4px}
header b{font-size:17px}header span{display:block;font-size:12px;color:#bbb;font-weight:400}
main{max-width:420px;margin:0 auto;padding:8px 24px 32px;text-align:center}
.cover{width:min(78vw,320px);aspect-ratio:1;border-radius:22px;overflow:hidden;box-shadow:0 24px 60px rgba(0,0,0,.55);margin:18px auto 22px}
.cover img{width:100%;height:100%;object-fit:cover;display:block}
.cover.yt img{transform:scale(1.34)}
.empty{background:#222;display:flex;align-items:center;justify-content:center;font-size:80px;color:#666}
h1{font-size:24px;margin:0 0 6px;line-height:1.25;overflow-wrap:anywhere}
.artist{color:#ccc;font-size:16px;margin:0 0 14px;overflow-wrap:anywhere}
.chip{display:inline-block;font-size:12px;letter-spacing:.5px;padding:6px 12px;border-radius:99px;background:rgba(255,255,255,.12);color:#ddd;margin-bottom:22px}
a.btn,button{display:flex;align-items:center;justify-content:center;gap:8px;width:100%;margin:10px 0;padding:15px;border-radius:16px;font:600 16px system-ui,sans-serif;text-decoration:none;border:0;cursor:pointer}
.open{background:#f4f4f4;color:#0d0d0d}
.alt{background:rgba(255,255,255,.12);color:#f4f4f4}
.row{display:flex;gap:10px}.row button{margin:0}
p.note{color:#aaa;font-size:13px;line-height:1.5;margin-top:18px}
p.note a{color:#ddd}
</style></head>
<body>
${art ? `<img class="bg" src="${esc(art)}" alt="">` : ''}
<header><div class="logo"></div><div><b>Unison</b><span>Музыка вместе</span></div></header>
<main>
${artImg}
<h1>${esc(title)}</h1>
${artist ? `<p class="artist">${esc(artist)}</p>` : ''}
<span class="chip">${source}</span>
<a class="btn open" href="${esc(appIntent(link))}">▶ Открыть в Unison</a>
<a class="btn alt" href="${esc(listenUrl(link))}" rel="noopener noreferrer">Слушать на ${source}</a>
<div class="row"><button class="alt" id="copy" type="button">Копировать ссылку</button><button class="alt" id="share" type="button">Поделиться</button></div>
<p class="note">Нет Unison? <a href="${DOWNLOAD_URL}" rel="noopener noreferrer">Скачать для Android</a> — бесплатно, без рекламы и аккаунтов.</p>
</main>
<script nonce="${nonce}">
(function(){
  var c=document.getElementById('copy'),s=document.getElementById('share');
  c.onclick=function(){navigator.clipboard&&navigator.clipboard.writeText(location.href).then(function(){c.textContent='Скопировано ✓'})};
  if(!navigator.share){s.style.display='none'}
  s.onclick=function(){navigator.share({title:document.title,url:location.href}).catch(function(){})};
})();
</script>
</body></html>`;
}
