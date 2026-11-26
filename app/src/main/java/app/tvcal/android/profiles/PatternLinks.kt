package app.tvcal.android.profiles

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.tvcal.kit.SignalMode
import kotlinx.serialization.Serializable
import java.io.File

/**
 * Where users get the pattern videos:
 * - SDR and HDR10: YouTube, played in the TV's own YouTube app (or cast from the phone), so the TV
 *   receives the real SDR / HDR10 signal.
 * - HDR10+ and Dolby Vision: YouTube doesn't carry them, so they're downloads, played from a USB stick
 *   or cast from a media app.
 *
 * The links come from patterns.json: a copy ships inside the app, a server (if this build has one) can
 * replace it, and the user can paste their own in Settings (for videos they made with upstream's
 * tools/make_pattern_videos.py and uploaded or hosted themselves).
 */
@Serializable
data class PatternLinks(
    val format: Int = 1,
    /** A help page. */
    val help: String? = null,
    /** Signal mode ("sdr", "hdr10") -> playlist URL. */
    val playlists: Map<String, String> = emptyMap(),
    /** Signal mode ("hdr10p", "dv") -> download URL (a zip of that mode's folder). */
    val downloads: Map<String, String> = emptyMap(),
    /** Video title (the pattern-pack file name, e.g. "SDR 01 - White (bright end)") -> URL. */
    val videos: Map<String, String> = emptyMap(),
) {
    fun playlist(mode: SignalMode): String? = url(playlists[mode.raw])
    fun download(mode: SignalMode): String? = url(downloads[mode.raw])
    fun video(file: String): String? = url(videos[file])
    val helpURL: String? get() = url(help)

    /** The user's links laid over these. */
    fun overlaid(mine: PatternLinks): PatternLinks = copy(
        playlists = playlists + mine.playlists.filterValues { it.isNotBlank() },
        downloads = downloads + mine.downloads.filterValues { it.isNotBlank() },
        videos = videos + mine.videos.filterValues { it.isNotBlank() },
    )

    companion object {
        fun url(s: String?): String? = s?.trim()?.takeIf { it.startsWith("https://") }
    }
}

/** SDR and HDR10 patterns are on YouTube; HDR10+ and Dolby Vision are downloads. */
val SignalMode.onYouTube: Boolean get() = this == SignalMode.SDR || this == SignalMode.HDR10

/** Where a pattern file comes from, in words. */
val SignalMode.patternSource: String
    get() = if (onYouTube) "in the $label playlist on YouTube" else "from the $label download (USB stick or a media app)"

class LinksService(private val context: Context) {
    /** The links in use: the bundled or server ones, with the user's own on top. */
    var links by mutableStateOf(PatternLinks())
        private set

    /** Only what the user entered in Settings. */
    var mine by mutableStateOf(PatternLinks())
        private set

    private var base = PatternLinks()
    private val cache = File(context.filesDir, "patterns.json")
    private val mineFile = File(context.filesDir, "patterns-mine.json")
    private val json = Http.json

    init {
        base = runCatching { json.decodeFromString(PatternLinks.serializer(), cache.readText()) }.getOrNull()
            ?: runCatching {
                context.assets.open("patterns.json").use { json.decodeFromString(PatternLinks.serializer(), it.readBytes().decodeToString()) }
            }.getOrNull() ?: PatternLinks()
        mine = runCatching { json.decodeFromString(PatternLinks.serializer(), mineFile.readText()) }.getOrNull() ?: PatternLinks()
        links = base.overlaid(mine)
    }

    suspend fun refresh() {
        val server = Config.server ?: return
        try {
            val data = Http.get(server + "patterns.json")
            base = json.decodeFromString(PatternLinks.serializer(), data.decodeToString())
            links = base.overlaid(mine)
            runCatching { cache.writeBytes(data) }
        } catch (_: Exception) {
            // keep the cached or bundled links
        }
    }

    /** Sets (or, with a blank link, clears) the user's own link for a video, playlist ("playlist:sdr") or download ("download:dv"). */
    fun setMine(key: String, link: String) {
        val v = link.trim()
        fun put(m: Map<String, String>, k: String) = if (v.isEmpty()) m - k else m + (k to v)
        mine = when {
            key.startsWith("playlist:") -> mine.copy(playlists = put(mine.playlists, key.removePrefix("playlist:")))
            key.startsWith("download:") -> mine.copy(downloads = put(mine.downloads, key.removePrefix("download:")))
            else -> mine.copy(videos = put(mine.videos, key))
        }
        links = base.overlaid(mine)
        runCatching { mineFile.writeText(json.encodeToString(PatternLinks.serializer(), mine)) }
    }
}
