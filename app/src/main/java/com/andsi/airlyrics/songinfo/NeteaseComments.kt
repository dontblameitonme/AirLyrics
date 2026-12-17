package com.andsi.airlyrics.songinfo

import java.net.URLEncoder
import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs
import org.json.JSONObject

internal data class NeteaseSong(
    val id: Long,
    val name: String,
    val artists: List<String>,
    val album: String,
    val durationMs: Long,
    /** Alternative artist names (aliases, translations) used only for matching. */
    val artistAliases: List<String> = emptyList()
)

internal enum class NeteaseCommentSort { HOT, LATEST }

internal data class NeteaseComment(
    val id: Long,
    val nickname: String,
    val avatarUrl: String?,
    val content: String,
    val likedCount: Long,
    val timeMs: Long,
    val timeText: String?,
    val location: String?,
    val repliedNickname: String?,
    val repliedContent: String?
)

internal data class NeteaseCommentPage(
    val comments: List<NeteaseComment>,
    val total: Long,
    val hasMore: Boolean
)

internal fun interface NeteaseSessionProvider {
    fun snapshot(): NeteaseSessionSnapshot
}

/**
 * Finds the NetEase Cloud Music track that matches the playing song and reads its public
 * comments. Uses `weapi` endpoints (matching the web client) with `/api/` fallbacks, and
 * forwards the signed-in NetEase session cookie when configured; all calls are blocking.
 */
internal object NeteaseCommentsClient {
    private const val BASE = "https://music.163.com"

    @Volatile
    var sessionProvider: NeteaseSessionProvider = NeteaseSessionProvider { NeteaseSessionSnapshot() }

    private fun headers(session: NeteaseSessionSnapshot = sessionProvider.snapshot()): Map<String, String> = mapOf(
        "User-Agent" to NeteaseAccountVerifier.DESKTOP_USER_AGENT,
        "Referer" to "$BASE/",
        "Origin" to BASE,
        "Accept" to "application/json",
        "Cookie" to NeteaseCookieParser.buildRequestCookieHeader(session)
    )

    fun findSong(title: String, artist: String, durationMs: Long): NeteaseSong? {
        val keyword = listOf(title, artist).filter { it.isNotBlank() }.joinToString(" ")
        if (keyword.isBlank()) return null
        val session = sessionProvider.snapshot()
        val requestHeaders = headers(session)
        val csrfQuery = csrfQuery(session.csrf)

        val weapiCloudPayload = JSONObject().apply {
            put("s", keyword)
            put("type", 1)
            put("limit", 10)
            put("offset", 0)
            put("total", true)
            if (session.csrf.isNotBlank()) put("csrf_token", session.csrf)
        }
        runCatching {
            val body = SongInfoHttp.postForm(
                url = "$BASE/weapi/cloudsearch/get/web$csrfQuery",
                form = NeteaseWeapiCrypto.encrypt(weapiCloudPayload),
                headers = requestHeaders
            )
            NeteaseSongMatcher.best(parseSearch(body), title, artist, durationMs)
        }.getOrNull()?.let { return it }

        val weapiSearchPayload = JSONObject().apply {
            put("s", keyword)
            put("type", 1)
            put("limit", 10)
            put("offset", 0)
            if (session.csrf.isNotBlank()) put("csrf_token", session.csrf)
        }
        runCatching {
            val body = SongInfoHttp.postForm(
                url = "$BASE/weapi/search/get$csrfQuery",
                form = NeteaseWeapiCrypto.encrypt(weapiSearchPayload),
                headers = requestHeaders
            )
            NeteaseSongMatcher.best(parseSearch(body), title, artist, durationMs)
        }.getOrNull()?.let { return it }

        val url = "$BASE/api/cloudsearch/pc?s=${URLEncoder.encode(keyword, "UTF-8")}&type=1&limit=10&offset=0"
        val songs = parseSearch(SongInfoHttp.getText(url, requestHeaders))
        return NeteaseSongMatcher.best(songs, title, artist, durationMs)
    }

    fun loadComments(songId: Long, sort: NeteaseCommentSort, offset: Int, limit: Int = 20): NeteaseCommentPage {
        val path = when (sort) {
            NeteaseCommentSort.HOT -> "hotcomments"
            NeteaseCommentSort.LATEST -> "comments"
        }
        val rid = "R_SO_4_$songId"
        val session = sessionProvider.snapshot()
        val requestHeaders = headers(session)
        val csrfQuery = csrfQuery(session.csrf)
        val payload = JSONObject().apply {
            put("rid", rid)
            put("limit", limit)
            put("offset", offset)
            put("beforeTime", 0)
            if (session.csrf.isNotBlank()) put("csrf_token", session.csrf)
        }
        val weapiResult = runCatching {
            val body = SongInfoHttp.postForm(
                url = "$BASE/weapi/v1/resource/$path/$rid$csrfQuery",
                form = NeteaseWeapiCrypto.encrypt(payload),
                headers = requestHeaders
            )
            parseComments(body, sort)
        }
        if (weapiResult.isSuccess) {
            return weapiResult.getOrThrow()
        }
        val fallbackUrl = "$BASE/api/v1/resource/$path/$rid?limit=$limit&offset=$offset"
        return parseComments(SongInfoHttp.getText(fallbackUrl, requestHeaders), sort)
    }

    private fun csrfQuery(csrf: String): String =
        if (csrf.isNotBlank()) "?csrf_token=${URLEncoder.encode(csrf, "UTF-8")}" else ""

    internal fun parseSearch(body: String): List<NeteaseSong> {
        val root = JSONObject(body)
        if (root.optInt("code", 200) != 200) return emptyList()
        val songs = root.optJSONObject("result")?.optJSONArray("songs") ?: return emptyList()
        return (0 until songs.length()).mapNotNull { index ->
            val item = songs.optJSONObject(index) ?: return@mapNotNull null
            val artists = item.optJSONArray("ar") ?: item.optJSONArray("artists")
            val album = item.optJSONObject("al") ?: item.optJSONObject("album")
            val durationMs = item.optLong("dt").takeIf { it > 0L } ?: item.optLong("duration")
            NeteaseSong(
                id = item.optLong("id"),
                name = item.optString("name"),
                artists = artists?.let { array -> (0 until array.length()).mapNotNull { array.optJSONObject(it)?.optString("name") } }
                    .orEmpty(),
                album = album?.optString("name").orEmpty(),
                durationMs = durationMs,
                artistAliases = artists?.let { array ->
                    (0 until array.length()).flatMap { artistIndex ->
                        val artist = array.optJSONObject(artistIndex) ?: return@flatMap emptyList()
                        listOf("alia", "alias", "tns").flatMap { key ->
                            artist.optJSONArray(key)?.let { names -> (0 until names.length()).map { names.optString(it) } }.orEmpty()
                        }
                    }.filter { it.isNotBlank() }.distinct()
                }.orEmpty()
            ).takeIf { it.id > 0L }
        }
    }

    internal fun parseComments(body: String, sort: NeteaseCommentSort): NeteaseCommentPage {
        val root = JSONObject(body)
        val code = root.optInt("code", 200)
        if (code != 200) throw IllegalStateException(root.optString("message").ifBlank { "code $code" })
        val key = if (sort == NeteaseCommentSort.HOT) "hotComments" else "comments"
        val array = root.optJSONArray(key)
        val comments = if (array == null) emptyList() else (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            val user = item.optJSONObject("user")
            val replied = item.optJSONArray("beReplied")?.optJSONObject(0)
            NeteaseComment(
                id = item.optLong("commentId"),
                nickname = user?.optString("nickname").orEmpty(),
                avatarUrl = user?.optString("avatarUrl")?.takeIf { it.startsWith("http") },
                content = item.optString("content"),
                likedCount = item.optLong("likedCount"),
                timeMs = item.optLong("time"),
                timeText = item.optString("timeStr").takeIf { it.isNotBlank() && it != "null" },
                location = item.optJSONObject("ipLocation")?.optString("location")?.takeIf { it.isNotBlank() && it != "null" },
                repliedNickname = replied?.optJSONObject("user")?.optString("nickname")?.takeIf { it.isNotBlank() },
                repliedContent = replied?.optString("content")?.takeIf { it.isNotBlank() && it != "null" }
            )
        }
        val more = if (sort == NeteaseCommentSort.HOT) {
            root.optBoolean("hasMore")
        } else {
            root.optBoolean("more") || root.optBoolean("hasMore")
        }
        return NeteaseCommentPage(comments, root.optLong("total"), more && comments.isNotEmpty())
    }
}

/** Scores NetEase search results against the player's metadata. */
internal object NeteaseSongMatcher {
    private val versionMarkers = listOf(
        "cover", "\u7ffb\u5531", "\u7ffb\u81ea", "\u539f\u5531", "\u4f34\u594f", "instrumental", "karaoke", "live", "\u73b0\u573a", "remix", "dj", "\u94c3\u58f0", "\u7eaf\u97f3\u4e50",
        "\u94a2\u7434", "\u5409\u4ed6", "piano", "guitar", "\u5973\u58f0", "\u7537\u58f0", "\u7248", "\u52a0\u901f", "\u964d\u8c03", "sped up", "slowed"
    )

    fun best(songs: List<NeteaseSong>, title: String, artist: String, durationMs: Long): NeteaseSong? =
        songs.map { it to score(it, title, artist, durationMs) }
            .filter { it.second >= MIN_SCORE }
            .maxByOrNull { it.second }
            ?.first

    fun score(song: NeteaseSong, title: String, artist: String, durationMs: Long): Int {
        val wantedTitle = normalize(title)
        val gotTitle = normalize(song.name)
        var score = when {
            wantedTitle.isEmpty() -> 0
            gotTitle == wantedTitle -> 50
            gotTitle.startsWith(wantedTitle) || wantedTitle.startsWith(gotTitle) -> 32
            gotTitle.contains(wantedTitle) || wantedTitle.contains(gotTitle) -> 22
            else -> -20
        }
        val wantedArtists = splitArtists(artist)
        val gotArtists = (song.artists + song.artistAliases).map(::normalize).filter { it.isNotEmpty() }
        if (wantedArtists.isNotEmpty() && gotArtists.isNotEmpty()) {
            val matched = wantedArtists.count { wanted -> gotArtists.any { it == wanted || it.contains(wanted) || wanted.contains(it) } }
            score += if (matched > 0) 25 + 5 * (matched - 1).coerceAtMost(2) else -15
        }
        if (durationMs > 0L && song.durationMs > 0L) {
            val diff = abs(durationMs - song.durationMs)
            score += when {
                diff <= 2_000L -> 20
                diff <= 5_000L -> 12
                diff <= 15_000L -> 0
                else -> -15
            }
        }
        val rawWanted = title.lowercase(Locale.ROOT)
        val rawGot = song.name.lowercase(Locale.ROOT)
        if (versionMarkers.any { rawGot.contains(it) && !rawWanted.contains(it) }) score -= 35
        return score
    }

    internal fun normalize(value: String): String {
        val base = Normalizer.normalize(value, Normalizer.Form.NFKC).lowercase(Locale.ROOT)
            .replace(Regex("[(（\\[【].*?[)）\\]】]"), " ")
            .replace(Regex("\\s+-\\s+.*$"), " ")
        return base.filter { it.isLetterOrDigit() }
    }

    private fun splitArtists(value: String): List<String> =
        value.split(Regex("\\s*(?:,|，|、|/|&|;|；| feat\\.? | ft\\.? | x | and )\\s*", RegexOption.IGNORE_CASE))
            .map(::normalize)
            .filter { it.isNotEmpty() }

    private const val MIN_SCORE = 30
}
