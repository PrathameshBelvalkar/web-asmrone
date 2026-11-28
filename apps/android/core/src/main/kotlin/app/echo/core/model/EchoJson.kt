package app.echo.core.model

import kotlinx.serialization.json.Json

/**
 * The JSON settings every source and the parity goldens use. Field names and enum values match the
 * TypeScript models, so `EchoJson.encodeToJsonElement(parsed)` can be compared with a golden.
 *
 * - Unknown fields in site answers are ignored (zod objects strip them too).
 * - Defaults are written out, so an encoded model has every field the TypeScript one has.
 */
public val EchoJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = true
}
