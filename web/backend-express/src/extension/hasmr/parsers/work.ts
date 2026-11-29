import { load } from 'cheerio';
import { HASMR_SITE, audioUrl } from '../constants.js';
import { imageUrl, parseIsoDuration, slugOf, type NamedLink } from './common.js';

export interface HasmrTrack {
  /** Place in the player's list, starting at 1. */
  readonly number: number;
  /** The audio file's address on one of the allowed servers. */
  readonly url: string;
  /** The player's name for it, or null when it's only "Track 3". */
  readonly title: string | null;
}

export interface HasmrWork {
  /** The site's numeric post id (the folder of the work's MP3s). */
  readonly postId: string | null;
  /** The Japanese title, without the RJ code and the site name. */
  readonly title: string | null;
  readonly cover: string | null;
  readonly circle: string | null;
  readonly voices: string[];
  readonly categories: NamedLink[];
  readonly tags: NamedLink[];
  readonly actors: NamedLink[];
  readonly durationSec: number | null;
  readonly tracks: HasmrTrack[];
  /** Address of the work's subtitles (WebVTT, English); null when it has none. */
  readonly captions: string | null;
}

/**
 * The page's player lists the work's audio: `jwplayer("player").setup({ file: "…" })`, or one `playlist.push({ file:
 * "…", image: "…", title: "…" })` per track. (Subtitles and ads are `file:` entries too; `audioUrl` drops those.)
 */
const PLAYER_FILE = /\bfile:\s*"([^"]+)"(?:,\s*image:\s*"[^"]*",\s*title:\s*"([^"]*)")?/g;

/**
 * One work page. Only the work's own metadata is read: the header text, its tag and category
 * labels, and its cast. Related works on the page are ignored, and so is every link to another
 * host, including the ad videos embedded in the page.
 */
export function parseWork(html: string, pageUrl: string): HasmrWork {
  const $ = load(html);
  const description = $('meta[name="twitter:description"]').attr('content') ?? '';
  const circle = /Circle\s*:\s*(.+?)\s*Release\s*:/.exec(description)?.[1]?.trim() ?? null;
  const voiceText = /Voice\s*:\s*(.+?)\s*Age Ratings\s*:/.exec(description)?.[1] ?? '';
  const voices = voiceText
    .split('/')
    .map((name) => name.trim())
    .filter((name) => name.length > 0);

  const tracks: HasmrTrack[] = [];
  for (const match of html.matchAll(PLAYER_FILE)) {
    const url = audioUrl((match[1] ?? '').replaceAll('\\/', '/'));
    if (url === null || tracks.some((t) => t.url === url)) continue;
    const name = load(match[2] ?? '')
      .text()
      .trim();
    const title = name === '' || /^Track \d+$/i.test(name) ? null : name;
    tracks.push({ number: tracks.length + 1, url, title });
  }
  const postId = /\/mf\/(\d+)\//.exec(tracks[0]?.url ?? '')?.[1];

  const categories: NamedLink[] = [];
  const tags: NamedLink[] = [];
  $('div.tags a.label').each((_, element) => {
    const link = $(element);
    const href = link.attr('href');
    const name = link.text().trim();
    const category = slugOf(href, HASMR_SITE, 'category');
    const tag = slugOf(href, HASMR_SITE, 'tag');
    if (category && name) categories.push({ slug: category, name });
    else if (tag && name) tags.push({ slug: tag, name });
  });

  const actors: NamedLink[] = [];
  $('#video-actors a[href]').each((_, element) => {
    const link = $(element);
    const slug = slugOf(link.attr('href'), HASMR_SITE, 'actor');
    const name = link.text().trim();
    if (slug && name) actors.push({ slug, name });
  });

  const rawTitle = $('title').first().text();
  const title = rawTitle
    .replace(/\s+-\s+Hentai ASMR\s*$/i, '')
    .replace(/^\[RJ\d+\]\s*/i, '')
    // Since 2026-11 the code is repeated: "[RJ01433986] RJ01433986 – Title".
    .replace(/^RJ\d+\s*[–-]\s*/i, '')
    .trim();

  const ogImage =
    $('meta[itemprop="thumbnailUrl"]').attr('content') ??
    $('meta[property="og:image"]').attr('content');
  const postFromAttr = $('article[data-post-id]').first().attr('data-post-id');

  return {
    postId: postId ?? postFromAttr ?? null,
    title: title || null,
    cover: imageUrl(ogImage, pageUrl),
    circle,
    voices,
    categories,
    tags,
    actors,
    durationSec: parseIsoDuration($('meta[itemprop="duration"]').attr('content')),
    tracks,
    captions:
      /https:\/\/[a-z0-9-]+\.hentaiasmr\.moe\/subs\/[a-z-]+\/[\w.-]+\.vtt/.exec(html)?.[0] ?? null,
  };
}
