/**
 * Parity goldens: what each TypeScript parser returns for each recorded fixture, saved as JSON in
 * `tests/goldens/<source>/<fixture>.<parser>.json`. The Kotlin parsers in `apps/android` must return
 * the same JSON for the same fixture (see tests/goldens/README.md).
 *
 * `npm run dump-goldens` writes them; `tests/unit/goldens.test.ts` fails when one is out of date.
 */
import { readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { parseBrowseTags, parseTitlePage } from '../../src/extension/hanime/parsers.js';
import { catalogSchema, rawTitleSchema } from '../../src/extension/hanime/schema.js';
import { isBlockedTitle, toRecord } from '../../src/extension/hanime/mappers.js';
import { parseActorList, parseTagCloud } from '../../src/extension/hasmr/parsers/index.js';
import { parseListing as parseHasmrListing } from '../../src/extension/hasmr/parsers/listing.js';
import { parseWork } from '../../src/extension/hasmr/parsers/work.js';
import {
  episodeVideoOf,
  postSitemapsOf,
  postSlugsOf,
} from '../../src/extension/hentaibros/parsers.js';
import { parseFeatured } from '../../src/extension/jasmr/parsers/index-pages.js';
import { parseListing as parseJasmrListing } from '../../src/extension/jasmr/parsers/listing.js';
import { parsePost } from '../../src/extension/jasmr/parsers/post.js';
import { parseIdolList, parseMovieList } from '../../src/extension/javdatabase/parsers/cards.js';
import {
  parseGenresPage,
  parseIdolPage,
  parseMoviePage,
} from '../../src/extension/javdatabase/parsers/details.js';
import { parseNewsList, parseNewsPost } from '../../src/extension/javdatabase/parsers/news.js';
import { unpack } from '../../src/extension/javguru/packer.js';
import { embedLinks, postFor, serverButtons } from '../../src/extension/javguru/parsers.js';
import {
  circleSchema,
  homeSchema,
  searchSchema,
  tagsSchema,
  videoSchema,
} from '../../src/extension/jnet/api/schemas.js';
import {
  parseGalleryPage,
  parseReaderPage,
} from '../../src/extension/threehentai/parsers/gallery.js';
import { parseIndexPage } from '../../src/extension/threehentai/parsers/index-page.js';
import { parseListing as parseMangaListing } from '../../src/extension/threehentai/parsers/listing.js';

const here = dirname(fileURLToPath(import.meta.url));
export const FIXTURES_DIR = join(here, '..', 'fixtures');
export const GOLDENS_DIR = join(here, '..', 'goldens');

export interface GoldenCase {
  readonly source: string;
  readonly fixture: string;
  /** The parser's name; also the middle part of the golden's file name. */
  readonly parser: string;
  readonly run: (text: string) => unknown;
}

const json = (text: string): unknown => JSON.parse(text);

const c = (source: string, fixture: string, parser: string, run: (text: string) => unknown) =>
  ({ source, fixture, parser, run }) satisfies GoldenCase;

/** Every parser × fixture pair, with the same arguments the unit tests use. */
export const GOLDEN_CASES: readonly GoldenCase[] = [
  // hentaiasmr.moe
  c('hasmr', 'home.html', 'parseListing', (t) => parseHasmrListing(t, 'https://hentaiasmr.moe')),
  c('hasmr', 'listing-page-2.html', 'parseListing', (t) =>
    parseHasmrListing(t, 'https://hentaiasmr.moe/page/2'),
  ),
  c('hasmr', 'work-rj01742594.html', 'parseWork', (t) =>
    parseWork(t, 'https://hentaiasmr.moe/rj01742594.html'),
  ),
  c('hasmr', 'home-2026-11.html', 'parseListing', (t) =>
    parseHasmrListing(t, 'https://hentaiasmr.moe'),
  ),
  c('hasmr', 'work-rj01433986.html', 'parseWork', (t) =>
    parseWork(t, 'https://hentaiasmr.moe/rj01433986.html'),
  ),
  c('hasmr', 'work-rj01678993.html', 'parseWork', (t) =>
    parseWork(t, 'https://hentaiasmr.moe/rj01678993.html'),
  ),
  c('hasmr', 'work-rj01025237-output.html', 'parseWork', (t) =>
    parseWork(t, 'https://hentaiasmr.moe/rj01025237.html'),
  ),
  c('hasmr', 'work-rj336386-single.html', 'parseWork', (t) =>
    parseWork(t, 'https://hentaiasmr.moe/rj336386.html'),
  ),
  c('hasmr', 'work-rj01642271-2.html', 'parseWork', (t) =>
    parseWork(t, 'https://hentaiasmr.moe/rj01642271-2.html'),
  ),
  c('hasmr', 'tags.html', 'parseTagCloud', parseTagCloud),
  c('hasmr', 'tags-2026-11.html', 'parseTagCloud', parseTagCloud),
  c('hasmr', 'voice-actors.html', 'parseActorList', parseActorList),

  // jasmr.net
  c('jasmr', 'listing-page-2.html', 'parseListing', (t) => parseJasmrListing(t, 2)),
  c('jasmr', 'listing-page-2.html', 'parseFeatured', parseFeatured),
  c('jasmr', 'post-151994.html', 'parsePost', (t) => parsePost(t, '151994')),

  // japaneseasmr.com (JSON API: the golden is the checked, normalised answer)
  c('jnet', 'home.json', 'homeSchema', (t) => homeSchema.parse(json(t))),
  c('jnet', 'search-binaural.json', 'searchSchema', (t) => searchSchema.parse(json(t))),
  c('jnet', 'circle-femdom.json', 'circleSchema', (t) => circleSchema.parse(json(t))),
  c('jnet', 'tags.json', 'tagsSchema', (t) => tagsSchema.parse(json(t))),
  c('jnet', 'video-RJ01184999.json', 'videoSchema', (t) => videoSchema.parse(json(t))),
  c('jnet', 'video-RJ01670247.json', 'videoSchema', (t) => videoSchema.parse(json(t))),
  c('jnet', 'video-RJ436385.json', 'videoSchema', (t) => videoSchema.parse(json(t))),

  // 3hentai
  c('threehentai', 'browse-page-1.html', 'parseListing', (t) => parseMangaListing(t, 1)),
  c('threehentai', 'tag-yuri.html', 'parseListing', (t) => parseMangaListing(t, 1)),
  c('threehentai', 'search-english.html', 'parseListing', (t) => parseMangaListing(t, 1)),
  c('threehentai', 'reader-699591-1.html', 'parseReaderPage', parseReaderPage),
  c('threehentai', 'gallery-699591.html', 'parseGalleryPage', (t) => parseGalleryPage(t, '699591')),
  c('threehentai', 'tags-index.html', 'parseIndexPage', (t) => parseIndexPage(t, 1)),

  // javdatabase.com
  c('javdatabase', 'movies-page-1.html', 'parseMovieList', (t) => parseMovieList(t, 1)),
  c('javdatabase', 'uncensored-page-1.html', 'parseMovieList', (t) => parseMovieList(t, 1)),
  c('javdatabase', 'genre-creampie.html', 'parseMovieList', (t) => parseMovieList(t, 1)),
  c('javdatabase', 'studio-kawaii.html', 'parseMovieList', (t) => parseMovieList(t, 1)),
  c('javdatabase', 'search-movies.html', 'parseMovieList', (t) => parseMovieList(t, 1)),
  c('javdatabase', 'idols-page-1.html', 'parseIdolList', (t) => parseIdolList(t, 1)),
  c('javdatabase', 'idols-cup-g.html', 'parseIdolList', (t) => parseIdolList(t, 1)),
  c('javdatabase', 'search-idols.html', 'parseIdolList', (t) => parseIdolList(t, 1)),
  c('javdatabase', 'movie-fns-206.html', 'parseMoviePage', (t) =>
    parseMoviePage(t, 'censored', 'fns-206'),
  ),
  c('javdatabase', 'movie-savr-1268.html', 'parseMoviePage', (t) =>
    parseMoviePage(t, 'censored', 'savr-1268'),
  ),
  c('javdatabase', 'movie-uncensored.html', 'parseMoviePage', (t) =>
    parseMoviePage(t, 'uncensored', 'x'),
  ),
  c('javdatabase', 'idol-hikaru-nagi.html', 'parseIdolPage', (t) =>
    parseIdolPage(t, 'hikaru-nagi', 1),
  ),
  c('javdatabase', 'idol-yua-mikami-featured.html', 'parseIdolPage', (t) =>
    parseIdolPage(t, 'yua-mikami', 2),
  ),
  c('javdatabase', 'genres.html', 'parseGenresPage', parseGenresPage),
  c('javdatabase', 'blog-page-1.html', 'parseNewsList', (t) => parseNewsList(t, 1)),
  c('javdatabase', 'category-new-jav-debuts.html', 'parseNewsList', (t) => parseNewsList(t, 1)),
  c('javdatabase', 'post-top-movies.html', 'parseNewsPost', (t) =>
    parseNewsPost(t, '2026/11/13/top'),
  ),
  c('javdatabase', 'post-new-debuts.html', 'parseNewsPost', (t) =>
    parseNewsPost(t, '2026/11/13/new'),
  ),

  // jav.guru
  c('javguru', 'rest-search-dldss-575.json', 'postFor', (t) => postFor(json(t), 'dldss-575')),
  c('javguru', 'post-dldss-575.html', 'serverButtons', serverButtons),
  c('javguru', 'embed-jt0slmiufqlw.html', 'embedLinks', (t) =>
    embedLinks(t, 'https://javclan.com/e/jt0slmiufqlw'),
  ),
  c('javguru', 'embed-jt0slmiufqlw.html', 'unpack', unpack),

  // hanime.tv
  c('hanime', 'catalog.json', 'rawTitleSchema', (t) =>
    catalogSchema.parse(json(t)).data.map((r) => rawTitleSchema.parse(r)),
  ),
  c('hanime', 'catalog.json', 'toRecord', (t) =>
    catalogSchema
      .parse(json(t))
      .data.map((r) => rawTitleSchema.parse(r))
      .filter((r) => !isBlockedTitle(r))
      .map(toRecord),
  ),
  c('hanime', 'title-ane-koi-1.html', 'parseTitlePage', parseTitlePage),
  c('hanime', 'browse.html', 'parseBrowseTags', parseBrowseTags),

  // hentaibros.net
  c('hentaibros', 'sitemap_index.xml', 'postSitemapsOf', postSitemapsOf),
  c('hentaibros', 'post-sitemap.xml', 'postSlugsOf', postSlugsOf),
  c('hentaibros', 'episode-can-can-bunny-episode-2.html', 'episodeVideoOf', episodeVideoOf),
];

export const goldenPath = (g: GoldenCase): string =>
  join(GOLDENS_DIR, g.source, `${g.fixture.replace(/\.[^.]+$/, '')}.${g.parser}.json`);

/**
 * The golden's text: the parser's result as pretty JSON. Maps become objects, Sets become arrays,
 * URLs become their `href` and `undefined` fields are left out (Kotlin treats absent and null alike).
 */
export function goldenText(g: GoldenCase): string {
  const text = readFileSync(join(FIXTURES_DIR, g.source, g.fixture), 'utf8');
  const value = g.run(text);
  return `${JSON.stringify(value, replacer, 2)}\n`;
}

function replacer(_key: string, value: unknown): unknown {
  if (value instanceof Map) return Object.fromEntries(value);
  if (value instanceof Set) return [...value];
  return value;
}
