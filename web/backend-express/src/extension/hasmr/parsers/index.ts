import { load } from 'cheerio';
import { HASMR_SITE } from '../constants.js';
import { slugOf, type NamedLink } from './common.js';

export interface WeightedTag extends NamedLink {
  /** How much it is used: the pill's count, or the old tag cloud's font size. */
  readonly weight: number;
}

/**
 * The tags on `/tags`, most used first: pills with a count since 2026-11 (the popular ones are listed
 * twice), a tag cloud with font sizes before.
 */
export function parseTagCloud(html: string): WeightedTag[] {
  const $ = load(html);
  const byslug = new Map<string, WeightedTag>();
  $('a.tag-cloud-link').each((_, element) => {
    const link = $(element);
    const slug = slugOf(link.attr('href'), HASMR_SITE, 'tag');
    const name = link.text().replace(/\s+/g, ' ').trim();
    if (!slug || !name) return;
    const size = Number(/font-size:\s*([\d.]+)px/.exec(link.attr('style') ?? '')?.[1] ?? 0);
    const known = byslug.get(slug);
    if (!known || known.weight < size) byslug.set(slug, { slug, name, weight: size });
  });
  $('a.nt-pill').each((_, element) => {
    const link = $(element);
    const slug = slugOf(link.attr('href'), HASMR_SITE, 'tag');
    const name = link.find('.nt-name').text().replace(/\s+/g, ' ').trim();
    if (!slug || !name || byslug.has(slug)) return;
    const weight = Number(link.find('.nt-count').text().replace(/\D/g, ''));
    byslug.set(slug, { slug, name, weight });
  });
  return [...byslug.values()].sort((a, b) => b.weight - a.weight || a.name.localeCompare(b.name));
}

/** The voice-actor list on `/voice-actors`, in the site's order. */
export function parseActorList(html: string): NamedLink[] {
  const $ = load(html);
  const seen = new Set<string>();
  const actors: NamedLink[] = [];
  $('a[href]').each((_, element) => {
    const link = $(element);
    const slug = slugOf(link.attr('href'), HASMR_SITE, 'actor');
    const name = link.text().replace(/\s+/g, ' ').trim();
    if (!slug || !name || name === '?' || seen.has(slug)) return;
    seen.add(slug);
    actors.push({ slug, name });
  });
  return actors;
}
