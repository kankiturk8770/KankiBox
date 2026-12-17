package app.kankibox.core

import kotlinx.serialization.json.Json

/** The one JSON configuration for everything exchanged with the core and stored on disk. */
val CoreJson: Json = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    encodeDefaults = true
}
