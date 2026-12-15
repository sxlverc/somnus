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
) {
    val isApk: Boolean get() = name.endsWith(".apk", ignoreCase = true)
}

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
 * exchange: it runs only when the app is opened, at most twice a day, never
 * from a background service and never during playback, and it talks to one
 * public endpoint and nothing else - two, counting the release list the beta
 * channel reads instead. Nothing about the device, the mixes or the user is
 * sent either way: it is an unauthenticated GET of public release data, with
 * a generic User-Agent.
 *
 * Every failure is silent and simply means "no update". A sleep app must
 * keep working on a phone in flight mode.
 */
/**
 * What a check actually learned.
 *
 * [UpToDate] and [Failed] were once both a null return, which made them
 * impossible to tell apart. That mattered more than it looks: a check that
 * failed for want of a network still counted as having happened, so it
 * silenced the next check for a full day.
 */
sealed interface CheckResult {
    data class Update(val update: AvailableUpdate) : CheckResult
    data object UpToDate : CheckResult
    data object Failed : CheckResult
}

object UpdateChecker {

    /** GitHub's "latest" is defined as the newest release that is not a pre-release. */
    private const val LATEST_RELEASE_URL =
        "https://api.github.com/repos/sxlverc/somnus/releases/latest"

    /**
     * The release list, used only on the beta channel.
     *
     * A list rather than "latest" because "latest" is exactly the thing a beta
     * user is asking to look past. Twenty is far more history than an updater
     * needs and still one request.
     */
    private const val RELEASES_URL =
        "https://api.github.com/repos/sxlverc/somnus/releases?per_page=20"

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * @param includePrereleases the beta channel. Off, this asks for the one
     *   release GitHub calls latest, exactly as it always has. On, it reads
     *   the release list and picks the highest version in it, pre-releases
     *   included.
     */
    suspend fun check(
        currentVersion: String,
        includePrereleases: Boolean = false,
    ): CheckResult = withContext(Dispatchers.IO) {
        val url = if (includePrereleases) RELEASES_URL else LATEST_RELEASE_URL
        val body = runCatching { fetch(url) }.getOrNull()
            ?: return@withContext CheckResult.Failed
        val releases = runCatching {
            if (includePrereleases) {
                json.decodeFromString<List<GhRelease>>(body)
            } else {
                listOf(json.decodeFromString<GhRelease>(body))
            }
        }.getOrNull() ?: return@withContext CheckResult.Failed

        // Reaching GitHub and being told there is nothing new is a real
        // answer, so these are UpToDate rather than Failed: the difference
        // decides whether the next check is allowed to happen soon.
        val best = releases
            .filterNot { it.draft }
            .filter { includePrereleases || !it.prerelease }
            .filter { release -> release.assets.any { it.isApk } }
            // By version rather than by the order GitHub returned, which is by
            // publication date: a patch to an older line published after a
            // newer release would otherwise look like the newest thing there.
            .maxWithOrNull { a, b -> compareVersions(a.tag, b.tag) }
            ?: return@withContext CheckResult.UpToDate

        val version = best.tag.removePrefix("v")
        if (!isNewer(version, currentVersion)) return@withContext CheckResult.UpToDate

        val apk = best.assets.first { it.isApk }

        CheckResult.Update(
            AvailableUpdate(
                version = version,
                apkUrl = apk.downloadUrl,
                notes = best.body.trim(),
            ),
        )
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
    fun isNewer(candidate: String, current: String): Boolean =
        compareVersions(candidate, current) > 0

    /**
     * Semantic-version precedence, negative when [a] is the older of the two.
     *
     * The numbers decide it, and a pre-release loses a tie against the plain
     * version it leads up to: 0.7.0-beta.1 is older than 0.7.0. Without that
     * rule the beta channel would be a trap. This used to read the version by
     * taking digits and dots until it hit something else, which turned
     * 0.7.0-beta.1 into 0.7.0 - equal to the release, therefore not an
     * update - so everyone who tried a beta would sit on it for a whole
     * version, never offered the stable build that followed it.
     */
    private fun compareVersions(a: String, b: String): Int {
        val (aNumbers, aPre) = parse(a)
        val (bNumbers, bPre) = parse(b)

        for (i in 0 until maxOf(aNumbers.size, bNumbers.size)) {
            // A missing field is a zero, so 1.0 and 1.0.0 are the same version.
            val x = aNumbers.getOrElse(i) { 0 }
            val y = bNumbers.getOrElse(i) { 0 }
            if (x != y) return x.compareTo(y)
        }

        return when {
            aPre.isEmpty() && bPre.isEmpty() -> 0
            aPre.isEmpty() -> 1
            bPre.isEmpty() -> -1
            else -> comparePrerelease(aPre, bPre)
        }
    }

    /** Split "v1.2.3-beta.4+build" into [1, 2, 3] and ["beta", "4"]. */
    private fun parse(version: String): Pair<List<Int>, List<String>> {
        // Build metadata carries no precedence at all, so it goes first.
        val v = version.removePrefix("v").substringBefore('+')
        val numbers = v.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        val pre = v.substringAfter('-', "")
        return numbers to if (pre.isEmpty()) emptyList() else pre.split('.')
    }

    /**
     * Compare pre-release identifiers field by field.
     *
     * Numeric fields compare as numbers, for the same reason the version does:
     * beta.10 must come after beta.9. Where one is numeric and the other is
     * not, the number is the earlier, and a version that runs out of fields
     * first is the earlier of the two - alpha.1 precedes alpha.1.1.
     */
    private fun comparePrerelease(a: List<String>, b: List<String>): Int {
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrNull(i) ?: return -1
            val y = b.getOrNull(i) ?: return 1
            val xNumber = x.toIntOrNull()
            val yNumber = y.toIntOrNull()
            val order = when {
                xNumber != null && yNumber != null -> xNumber.compareTo(yNumber)
                xNumber != null -> -1
                yNumber != null -> 1
                else -> x.compareTo(y)
            }
            if (order != 0) return order
        }
        return 0
    }
}
