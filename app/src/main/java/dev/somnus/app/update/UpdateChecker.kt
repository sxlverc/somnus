package dev.somnus.app.update

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.HttpURLConnection
import java.net.URL

/** A release newer than the one running. */
data class AvailableUpdate(
    val version: String,
    val apkUrl: String,
    val notes: String,
)

@Serializable
private data class GhAsset(
    val name: String,
    @SerialName("browser_download_url") val downloadUrl: String,
)

@Serializable
private data class GhRelease(
    @SerialName("tag_name") val tag: String,
    val assets: List<GhAsset> = emptyList(),
    val body: String = "",
    val draft: Boolean = false,
    val prerelease: Boolean = false,
)

/**
 * Asks GitHub whether a newer Somnus has been published.
 *
 * This is the one place the app touches the network, and it is worth being
 * explicit about what that costs. Somnus was built with no INTERNET
 * permission at all; adding an updater gives that up. The limits kept in
 * exchange: it runs only when the app is opened, at most once a day, never
 * from a background service and never during playback, and it talks to one
 * public endpoint and nothing else. Nothing about the device, the mixes or
 * the user is sent - it is an unauthenticated GET of a public release list,
 * with a generic User-Agent.
 *
 * Every failure is silent and simply means "no update". A sleep app must
 * keep working on a phone in flight mode.
 */
object UpdateChecker {

    private const val LATEST_RELEASE_URL =
        "https://api.github.com/repos/sxlverc/somnus/releases/latest"

    private val json = Json { ignoreUnknownKeys = true }

    suspend fun check(currentVersion: String): AvailableUpdate? = withContext(Dispatchers.IO) {
        val body = runCatching { fetch(LATEST_RELEASE_URL) }.getOrNull() ?: return@withContext null
        val release = runCatching { json.decodeFromString<GhRelease>(body) }.getOrNull()
            ?: return@withContext null
        if (release.draft || release.prerelease) return@withContext null

        val version = release.tag.removePrefix("v")
        if (!isNewer(version, currentVersion)) return@withContext null

        val apk = release.assets.firstOrNull { it.name.endsWith(".apk", ignoreCase = true) }
            ?: return@withContext null

        AvailableUpdate(version = version, apkUrl = apk.downloadUrl, notes = release.body.trim())
    }

    private fun fetch(url: String): String? {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 10_000
            // A generic client name. Nothing identifying the user is sent.
            setRequestProperty("User-Agent", "Somnus-Updater")
            setRequestProperty("Accept", "application/vnd.github+json")
        }
        return try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) null
            else connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    /**
     * Compare dotted versions numerically.
     *
     * String comparison would make 0.10.0 look older than 0.9.0, which is
     * exactly the point at which an updater silently stops offering updates.
     */
    fun isNewer(candidate: String, current: String): Boolean {
        fun parts(v: String) = v.removePrefix("v")
            .takeWhile { it.isDigit() || it == '.' }
            .split('.')
            .map { it.toIntOrNull() ?: 0 }

        val new = parts(candidate)
        val old = parts(current)
        for (i in 0 until maxOf(new.size, old.size)) {
            val a = new.getOrElse(i) { 0 }
            val b = old.getOrElse(i) { 0 }
            if (a != b) return a > b
        }
        return false
    }
}
