import { existsSync, readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import { GOLDEN_CASES, goldenPath, goldenText } from '../helpers/goldens.js';

// The Kotlin parsers are checked against these files, so they must match what the TypeScript
// parsers return today. A failure here means: run `npm run dump-goldens` and commit the result.
describe('parity goldens are up to date', () => {
  for (const g of GOLDEN_CASES) {
    it(`${g.source}/${g.fixture} → ${g.parser}`, () => {
      const path = goldenPath(g);
      expect(existsSync(path), `missing ${path}: run npm run dump-goldens`).toBe(true);
      expect(readFileSync(path, 'utf8')).toBe(goldenText(g));
    });
  }
});
