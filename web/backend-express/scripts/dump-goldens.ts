// Writes the parity goldens (tests/goldens/<source>/<fixture>.<parser>.json) from the TypeScript
// parsers and the recorded fixtures. Usage: npm run dump-goldens
// Run it after re-recording a fixture or changing a parser, then fix the Kotlin parser to match.
import { mkdirSync, readdirSync, rmSync, writeFileSync } from 'node:fs';
import { dirname, relative } from 'node:path';
import { GOLDEN_CASES, GOLDENS_DIR, goldenPath, goldenText } from '../tests/helpers/goldens.js';

const written = new Set<string>();
for (const g of GOLDEN_CASES) {
  const path = goldenPath(g);
  mkdirSync(dirname(path), { recursive: true });
  writeFileSync(path, goldenText(g));
  written.add(path);
}

// Drop goldens whose case is gone, so stale files never linger.
for (const source of readdirSync(GOLDENS_DIR, { withFileTypes: true })) {
  if (!source.isDirectory()) continue;
  for (const file of readdirSync(`${GOLDENS_DIR}/${source.name}`)) {
    const path = `${GOLDENS_DIR}/${source.name}/${file}`;
    if (file.endsWith('.json') && !written.has(path)) rmSync(path);
  }
}

console.log(`Wrote ${written.size} goldens to ${relative(process.cwd(), GOLDENS_DIR)}/`);
