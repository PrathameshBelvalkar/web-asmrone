import { load } from 'cheerio';
import { HASMR_SITE } from '../constants.js';
import { imageUrl, parseClock, parseCount } from './common.js';

export interface HasmrCard {
  /** Work slug, lowercase (e.g. `rj01742594`, `rj01433986-<title>` percent-encoded). The work's address is `/<slug>.html`. */
  readonly slug: string;
  readonly title: string;
  readonly cover: string | null;
  readonly views: number | null;
  /** Length in seconds, from the card's clock. */
  readonly durationSec: number | null;
}

export interface HasmrListing {
  readonly cards: HasmrCard[];
  /** Full address of the next listing page on the site, or null on the last page. */
  readonly nextUrl: string | null;
}

/**
 * A work's address: `/rj01742594.html`, or since 2026-11 `/rj01433986-<title>.html`. The whole name is the work's id:
 * `/rj305210.html` and `/rj305210-<title>.html` are different posts. `/video-…` items (anime videos) are left out.
 */
const WORK_HREF = /\/(rj\d+(?:-[^/]*)?)\.html$/i;

/**
 * The works on a listing page (`article.loop-video` cards) and the link to the next page.
 * Only the cards are read, so links in the page's chrome (menus, ads, the hidden trap page) are
 * never followed.
 */
export function parseListing(html: string, pageUrl: string): HasmrListing {
  const $ = load(html);
  const cards: HasmrCard[] = [];
  const seen = new Set<string>();
  $('article.loop-video').each((_, element) => {
    const card = $(element);
    const link = card.find('a[href]').first();
    const match = WORK_HREF.exec(new URL(link.attr('href') ?? '', HASMR_SITE).pathname);
    if (!match) return;
    const slug = (match[1] ?? '').toLowerCase();
    if (seen.has(slug)) return;
    seen.add(slug);
    const img = card.find('img').first();
    const alt = img.attr('alt') ?? '';
    const title =
      // Since 2026-11 link titles start with the code: "RJ01433986 – Title".
      (link.attr('title') ?? '').replace(/^RJ\d+\s*[–-]\s*/i, '').trim() ||
      alt.replace(/^\[RJ\d+\]\s*-?\s*/i, '').trim() ||
      (/^rj\d+/.exec(slug)?.[0] ?? slug).toUpperCase();
    cards.push({
      slug,
      title,
      cover: imageUrl(img.attr('data-src') ?? img.attr('src'), HASMR_SITE),
      // The eye icon has no text, so the count is the whole text.
      views: parseCount(card.find('.views').text()),
      durationSec: parseClock(card.find('.duration').text()),
    });
  });
  const next = $('link[rel="next"]').attr('href') ?? null;
  return { cards, nextUrl: next ? nextPage(new URL(next, pageUrl), new URL(pageUrl)) : null };
}

/**
 * The page after `current`. For a search or an order (`?s=`, `?filter=`) the page's own rel="next" is
 * wrong: it drops the filter (the next page of Latest) or names another address for the search. Those
 * pages' own buttons go to `/page/N?…` instead.
 */
function nextPage(next: URL, current: URL): string {
  const number = /\/page\/(\d+)\/?$/.exec(next.pathname)?.[1];
  const filtered = current.searchParams.has('s') || current.searchParams.has('filter');
  if (!number || !filtered) return next.href;
  return new URL(`/page/${number}${current.search}`, HASMR_SITE).href;
}
