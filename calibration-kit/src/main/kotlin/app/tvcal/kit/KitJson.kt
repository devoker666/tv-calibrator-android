package app.tvcal.kit

import kotlinx.serialization.json.Json

/**
 * JSON the way the Swift app's JSONEncoder / JSONDecoder read and write it: unknown keys are ignored,
 * null fields are left out, and every other field is written (even when it holds its default value).
 * Use it for everything the kit persists or downloads (profiles, catalogs, round history).
 */
val KitJson: Json = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    encodeDefaults = true
}
