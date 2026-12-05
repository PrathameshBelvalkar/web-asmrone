# Parity goldens

What each TypeScript parser returns for each fixture in `../fixtures/`, as JSON. The Kotlin port in
`apps/android` (`sources/<id>/src/test`) parses the same fixture and must produce the same JSON.

- File name: `<source>/<fixture without extension>.<parser>.json`. The cases (parser, fixture and
  arguments) are listed in [`../helpers/goldens.ts`](../helpers/goldens.ts).
- Generated, never edited by hand: `npm run dump-goldens`. `tests/unit/goldens.test.ts` fails when a
  file is out of date.
- Comparing on the Kotlin side: parse both as JSON trees; objects compare without key order; a missing
  field equals `null`. Maps are objects, URLs are their `href` strings.
- For the JSON APIs (`jnet`, `hanime` catalog) the golden is the checked answer after the zod schema
  (JSON-in-JSON fields already decoded), so the Kotlin schema classes are checked too.

When a site changes: re-record the fixture, run `npm run dump-goldens`, fix the TypeScript parser until
`npm test` passes, then fix the Kotlin parser until `./gradlew test` passes.
