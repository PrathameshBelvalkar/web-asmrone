/**
 * hentaiasmr.moe source. Ids from this source start with `hasmr:` so the router sends them here.
 * Album = work (its page's name: `rj01742594` or `rj305210-<title>`; one code can have several pages), track = one MP3 of a work, actor and circle = artists.
 */
export const HASMR_PREFIX = 'hasmr:';
export const HASMR_SITE = 'https://hentaiasmr.moe';
/**
 * Where a work's audio may come from: the site's own servers (`cdn`, `cdn3`, `cdn16`, `cdn-otome`, …) and the one
 * outside media server its player uses.
 */
const AUDIO_HOST = /^(?:[a-z0-9-]+\.hentaiasmr\.moe|raw\.kiko-play-niptan\.one)$/;

/** The address, escaped, when it is an audio file on one of the allowed servers; null for anything else. */
export function audioUrl(value: string): string | null {
  let url: URL;
  try {
    url = new URL(value);
  } catch {
    return null;
  }
  const ok =
    url.protocol === 'https:' &&
    url.port === '' &&
    AUDIO_HOST.test(url.hostname) &&
    /\.(?:mp3|m4a)$/i.test(url.pathname);
  return ok ? url.href : null;
}
/** Sent with every request. Plain, honest identity; no browser impersonation. */
export const APP_USER_AGENT = 'EchoASMR/1.0';

export const isHasmrId = (id: string): boolean => id.startsWith(HASMR_PREFIX);
export const workAlbumId = (slug: string): string => `${HASMR_PREFIX}${slug}`;
export const trackId = (slug: string, index: number): string => `${HASMR_PREFIX}${slug}#${index}`;
export const actorArtistId = (slug: string): string => `${HASMR_PREFIX}actor:${slug}`;
export const categoryArtistId = (slug: string): string => `${HASMR_PREFIX}cat:${slug}`;

/** Stream id: the MP3's address, base64url-encoded so it can travel as an id. */
export const streamId = (url: string): string =>
  `${HASMR_PREFIX}m:${Buffer.from(url, 'utf8').toString('base64url')}`;

/** The MP3 address inside a stream id, or null unless it is one of the site's own audio files. */
export function decodeStreamId(id: string): string | null {
  const match = /^hasmr:m:([A-Za-z0-9_-]+)$/.exec(id);
  if (!match) return null;
  const url = Buffer.from(match[1] as string, 'base64url').toString('utf8');
  return audioUrl(url);
}

/** The work slug inside an album or track id (`hasmr:rj01742594` or `hasmr:rj01742594#2`). */
export function workSlugOf(id: string): string {
  return id.slice(HASMR_PREFIX.length).split('#')[0] ?? '';
}
