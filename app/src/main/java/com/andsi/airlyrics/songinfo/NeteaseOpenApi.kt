package com.andsi.airlyrics.songinfo

import android.os.Build
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import java.util.TreeMap
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec
import org.json.JSONArray
import org.json.JSONObject

internal data class NeteaseOpenApiToken(
    val accessToken: String,
    val refreshToken: String,
    val expireTimeMs: Long
)

internal class NeteaseOpenApiException(
    val code: Int,
    override val message: String,
    val subCode: Int? = null
) : IllegalStateException(
    if (subCode != null) "[$code/$subCode] $message" else "[$code] $message"
)

internal object NeteaseCookieParser {
    fun extractMusicU(cookieHeader: String?): String? {
        if (cookieHeader.isNullOrBlank()) return null
        return cookieHeader.split(';')
            .asSequence()
            .map { it.trim() }
            .mapNotNull { part ->
                val idx = part.indexOf('=')
                if (idx <= 0) null else part.substring(0, idx).trim() to part.substring(idx + 1).trim()
            }
            .firstOrNull { (name, value) -> name == "MUSIC_U" && value.isNotBlank() }
            ?.second
    }

    fun mergeWithMusicU(cookieHeader: String?, musicU: String): String {
        val parts = cookieHeader.orEmpty()
            .split(';')
            .map { it.trim() }
            .filter { it.isNotBlank() && !it.startsWith("MUSIC_U=") }
        return (listOf("MUSIC_U=$musicU") + parts).joinToString("; ")
    }
}

/**
 * Client for NetEase Cloud Music's car-edition OpenAPI (`openapi.music.163.com`) and the EAPI
 * silent token exchange (`interface.music.163.com/eapi/oauth2/silent/accesstoken/inner`).
 */
internal object NeteaseOpenApiClient {
    private const val APP_ID = "a30102000000000002a56300f02d3889"
    private const val OPENAPI_BASE = "https://openapi.music.163.com/openapi/"
    private const val EAPI_BASE = "https://interface.music.163.com"
    private const val SILENT_TOKEN_API_PATH = "/api/oauth2/silent/accesstoken/inner"
    private const val EAPI_KEY = "e82ckenh8dichen8"
    private const val EAPI_SEP = "-36cd479b6b5-"
    private const val PRIV_KEY_PKCS8_B64 =
        "MIIEvQIBADANBgkqhkiG9w0BAQEFAASCBKcwggSjAgEAAoIBAQDQMBs+/Oz26BYC" +
            "UjCT+R+VgEiZxS5fYlVG0SSINEIj/r26MgsU5wcA51WhyuBwRLZgC05cUQ06BG+n" +
            "jOxeEwK5WJ4IVLS7ZFWs+yszRx+Sh4EeuKHcLFvjcQwE2aN6cCQzg/Z2EosMMurw" +
            "P9KqbbCG/54xOC4Lana01R5fz6ET+MCK9Wk1cJHejzDgQlagd8iEoYDvtmovupRI" +
            "SlsfbAtZeeA/EJeqXczIJo/TftUe4xd5lFHaaXjUy2in+knUXiYt5RBRDvRg/7IW" +
            "vSr/agp6E3TfsyawG3cmWlpT9QQVI2AVQFbQ4RlWkxOgAchcncr4DUTX6xm3IPVd" +
            "Xi5dcUQzAgMBAAECggEBAIbHXhw9Kjv+rKD8DK7/jU8AKgBDA26E/qhGJdx32Int" +
            "FW9BjqMNnh8bpPiFmx+TnG45Y5Woc2OoE5DpTuzoac8Ma+MA07CtmDnQsXsVBH+c" +
            "ch8tcLxVi3eHbDyHmapeh1FCkYCHKLXREQBQkVX8hVggjI1YzZZealNP1cY5aRK/" +
            "wOi4DLQQtvTfi133bQm3bA7uRPytQFRCfuj43BOPng27FGxgPGHOuJlUrL6KDXs7" +
            "hL2D+/unhIdq79xGl7qmMuMB4bkN27oOKnC/z+k7ry5XHU65YdYeHiVod4c8I8x3" +
            "znQwKeGsRnfWeUwlT4zRZA6xR11UmAOJgmNu0mLx42ECgYEA74KO25xP+PaZf6Wm" +
            "ryK217q7rlo9/myypXKu/0Ll9eHo2BW5ltroFvekAUosZRljeN77HaJmHZ6dXt+D" +
            "D55R3zxExOP2BXB7khBzBqtXJjuHmKZfFDIbiOMw9rDy9zDl9j2AcqysQ4njk4+i" +
            "s+PfqS1SOpVzF/dEmKNlZbeoBx8CgYEA3oV8jj/FX3SH8vB/KCXmREgV7JVom0Ab" +
            "DYmPEVqnt+MzqiivKeyScMOQ4WWJfUm43jGCoPL9cS5QpvR5Ik9anC5xFQhDjRKV" +
            "VJKxiEPhs7JVDUFTMzK5EZlO0SOZ8BIZSjOp/P1Jqa4Zzt+BpKQuFsktjFsQBm5M" +
            "ppkXtsC+RG0CgYBUUnG7LYgWTbNy9j390Mnwn4Rt+MV0qo4mo36qzcGqVHOmh9eE" +
            "HeOyGlN6RMPmgA6+QjrEjyVGbk5XVXeN6x5F6rEHZH58IcLPhM0KXw5anoC5pHE6" +
            "6f05r0rQvzF7B5Meoz5yoQow6P3fOKV+kc5vgE4/49fWay6SUoxjSEp23wKBgCS/" +
            "eLVpNKgx722gZ+9yatel6/D5L6BL8uvGZtkf1ojYvaSBOYQ77Gcw9NE0WoNVVHFl" +
            "TcRUvKQfWPRpdUPERRt70/L8PWOjyQOBgk4Vn8V0UvVwb1QKMWQFpG2Hapmp84E8" +
            "jPsZvTuHY/21DYzqDC55JMuEEl5tgr0UlUT6CbH1AoGAGm4RfBavWdapT0T+S2di" +
            "4BLATx7AQuzFIgVZCPiIJkE0lAjv9Adb7V7o2fWDvZUfb009UcpMESTYvaePfkDL" +
            "+o9fx4oRVHeK7eUqckkVE3XCgLh52ONlLuqeAEOI7P8A3bnt2pw3cO1LZCNMaAwh" +
            "EhPUEkZvao+Js4pOv2cldYY="

    private val privateKey: PrivateKey by lazy {
        val spec = PKCS8EncodedKeySpec(Base64.getDecoder().decode(PRIV_KEY_PKCS8_B64))
        KeyFactory.getInstance("RSA").generatePrivate(spec)
    }

    internal fun userAgent(): String {
        val release = Build.VERSION.RELEASE?.takeIf { it.isNotBlank() } ?: "14"
        val brand = Build.BRAND?.takeIf { it.isNotBlank() } ?: "Xiaomi"
        val model = Build.MODEL?.takeIf { it.isNotBlank() } ?: "M2012K11AC"
        return "NeteaseMusic/6.1.70.250530152500(6001070);Dalvik/2.1.0 (Linux; U; Android $release; $brand $model)"
    }

    internal fun buildDeviceJson(deviceId: String): String {
        val osVer = Build.VERSION.RELEASE?.takeIf { it.isNotBlank() } ?: "14"
        val brand = Build.BRAND?.takeIf { it.isNotBlank() } ?: "Xiaomi"
        val model = Build.MODEL?.takeIf { it.isNotBlank() } ?: "M2012K11AC"
        return JSONObject()
            .put("channel", "netease")
            .put("deviceId", deviceId)
            .put("deviceType", "andrcar")
            .put("appVer", "6.1.70")
            .put("os", "andrcar")
            .put("osVer", osVer)
            .put("brand", brand)
            .put("model", model)
            .put("clientIp", "192.168.1.100")
            .toString()
    }

    internal fun buildStringToSign(params: Map<String, String>): String {
        val sorted = TreeMap<String, String>()
        for ((k, v) in params) {
            if (k != "sign") sorted[k] = v
        }
        return sorted.entries.joinToString("&") { "${it.key}=${it.value}" }
    }

    internal fun signRsaSha256(stringToSign: String): String {
        val sig = Signature.getInstance("SHA256withRSA")
        sig.initSign(privateKey)
        sig.update(stringToSign.toByteArray(Charsets.UTF_8))
        return Base64.getEncoder().encodeToString(sig.sign())
    }

    internal fun buildSignedForm(
        bizContentJson: String,
        deviceJson: String,
        accessToken: String?,
        timestampMs: Long = System.currentTimeMillis()
    ): Map<String, String> {
        val form = TreeMap<String, String>()
        form["appId"] = APP_ID
        form["signType"] = "RSA_SHA256"
        form["timestamp"] = timestampMs.toString()
        form["bizContent"] = bizContentJson
        form["device"] = deviceJson
        if (!accessToken.isNullOrBlank()) {
            form["accessToken"] = accessToken
        }
        form["sign"] = signRsaSha256(buildStringToSign(form))
        return form
    }

    internal fun encryptEapiParams(apiPath: String, paramsJson: String): String {
        val digest = md5Hex("nobody${apiPath}use${paramsJson}md5forencrypt")
        val plaintext = "$apiPath$EAPI_SEP$paramsJson$EAPI_SEP$digest"
        val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(EAPI_KEY.toByteArray(Charsets.UTF_8), "AES"))
        return toLowerHex(cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8)))
    }

    internal fun decryptEapiResponseIfNeeded(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.startsWith("{") || trimmed.startsWith("[")) return trimmed
        if (trimmed.length % 2 != 0 || !trimmed.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
            return trimmed
        }
        val bytes = ByteArray(trimmed.length / 2) { index ->
            trimmed.substring(index * 2, index * 2 + 2).toInt(16).toByte()
        }
        val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(EAPI_KEY.toByteArray(Charsets.UTF_8), "AES"))
        return String(cipher.doFinal(bytes), Charsets.UTF_8)
    }

    fun exchangeAccessToken(musicU: String, cookies: String = ""): NeteaseOpenApiToken {
        val body = mapOf(
            "params" to encryptEapiParams(SILENT_TOKEN_API_PATH, "{}"),
            "e_r" to "false",
            "header" to "{}"
        )
        val headers = mapOf(
            "User-Agent" to userAgent(),
            "Cookie" to NeteaseCookieParser.mergeWithMusicU(cookies, musicU),
            "Accept" to "application/json"
        )
        val responseText = SongInfoHttp.postForm("$EAPI_BASE$SILENT_TOKEN_API_PATH", body, headers)
        return parseTokenResponse(decryptEapiResponseIfNeeded(responseText))
    }

    internal fun parseTokenResponse(body: String): NeteaseOpenApiToken {
        val root = JSONObject(body)
        val code = root.optInt("code", 200)
        if (code != 200) {
            val sub = if (root.has("subCode") && !root.isNull("subCode")) root.optInt("subCode") else null
            val msg = root.optString("message").ifBlank { root.optString("msg").ifBlank { "code $code" } }
            throw NeteaseOpenApiException(code, msg, sub)
        }
        val data = root.optJSONObject("data") ?: root
        val accessToken = data.optString("accessToken").trim()
        if (accessToken.isBlank()) throw IllegalStateException("Missing accessToken in response")
        val refreshToken = data.optString("refreshToken").trim()
        val expireTimeMs = data.optLong("expireTime", 0L)
        return NeteaseOpenApiToken(accessToken, refreshToken, expireTimeMs)
    }

    fun searchSongs(
        keyword: String,
        accessToken: String,
        deviceId: String,
        limit: Int = 10,
        offset: Int = 0
    ): List<NeteaseSong> {
        val biz = JSONObject()
            .put("keyword", keyword)
            .put("offset", offset)
            .put("limit", limit)
            .put("qualityFlag", 0)
            .toString()
        val response = postOpenApi("music/basic/search/song/get/v3", biz, accessToken, deviceId)
        return parseSearch(response)
    }

    fun loadComments(
        songId: Long,
        accessToken: String,
        deviceId: String,
        offset: Int = 0,
        limit: Int = 20
    ): NeteaseCommentPage {
        val biz = JSONObject()
            .put("resourceId", songId.toString())
            .put("type", "song")
            .put("limit", limit)
            .put("offset", offset)
            .toString()
        val response = postOpenApi("music/basic/comments/get/v2", biz, accessToken, deviceId)
        return parseComments(response, offset)
    }

    private fun postOpenApi(
        apiPath: String,
        bizContentJson: String,
        accessToken: String,
        deviceId: String
    ): String {
        val form = buildSignedForm(
            bizContentJson = bizContentJson,
            deviceJson = buildDeviceJson(deviceId),
            accessToken = accessToken
        )
        val headers = mapOf(
            "User-Agent" to userAgent(),
            "Accept" to "application/json"
        )
        val raw = SongInfoHttp.postForm("$OPENAPI_BASE$apiPath", form, headers)
        val root = JSONObject(raw)
        val code = root.optInt("code", 200)
        if (code != 200) {
            val sub = if (root.has("subCode") && !root.isNull("subCode")) root.optInt("subCode") else null
            val msg = root.optString("message").ifBlank { root.optString("msg").ifBlank { "code $code" } }
            throw NeteaseOpenApiException(code, msg, sub)
        }
        return raw
    }

    internal fun parseSearch(body: String): List<NeteaseSong> {
        val root = JSONObject(body)
        val data = root.optJSONObject("data") ?: return emptyList()
        val array = data.optJSONArray("records")
            ?: data.optJSONArray("songs")
            ?: data.optJSONArray("list")
            ?: return emptyList()
        return (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            val id = item.optLong("id")
            if (id <= 0L) return@mapNotNull null
            val artistsArray = item.optJSONArray("artists")
                ?: item.optJSONArray("ar")
                ?: item.optJSONArray("fullArtists")
            val artists = artistsArray.extractNames()
            val aliases = artistsArray.extractAliases()
            val album = (item.optJSONObject("album") ?: item.optJSONObject("al"))
                ?.optString("name").orEmpty()
            val durationMs = item.optLong("duration", item.optLong("dt", 0L))
            NeteaseSong(
                id = id,
                name = item.optString("name"),
                artists = artists,
                album = album,
                durationMs = durationMs,
                artistAliases = aliases
            )
        }
    }

    internal fun parseComments(body: String, offset: Int): NeteaseCommentPage {
        val root = JSONObject(body)
        val code = root.optInt("code", 200)
        if (code != 200) {
            val sub = if (root.has("subCode") && !root.isNull("subCode")) root.optInt("subCode") else null
            val msg = root.optString("message").ifBlank { root.optString("msg").ifBlank { "code $code" } }
            throw NeteaseOpenApiException(code, msg, sub)
        }
        val data = root.optJSONObject("data") ?: JSONObject()
        val total = data.optLong("recordCount", data.optLong("total", 0L))
        val records = data.optJSONArray("records")
        val comments = if (records == null) emptyList() else (0 until records.length()).mapNotNull { index ->
            val item = records.optJSONObject(index) ?: return@mapNotNull null
            val creator = item.optJSONObject("creator")
            NeteaseComment(
                id = item.optLong("id"),
                nickname = creator?.optString("nickname").orEmpty(),
                avatarUrl = creator?.optString("avatarUrl")?.takeIf { it.startsWith("http") },
                content = item.optString("content"),
                likedCount = item.optLong("likedCount"),
                timeMs = item.optLong("time"),
                timeText = null,
                location = null,
                repliedNickname = null,
                repliedContent = null
            )
        }
        val hasMore = comments.isNotEmpty() && (offset + comments.size).toLong() < total
        return NeteaseCommentPage(
            comments = comments,
            total = total,
            hasMore = hasMore,
            supportsLatestSort = false,
            viaOpenApi = true
        )
    }

    private fun JSONArray?.extractNames(): List<String> {
        if (this == null) return emptyList()
        return (0 until length()).mapNotNull { index ->
            optJSONObject(index)?.optString("name")?.takeIf { it.isNotBlank() }
        }
    }

    private fun JSONArray?.extractAliases(): List<String> {
        if (this == null) return emptyList()
        return (0 until length()).flatMap { index ->
            val artist = optJSONObject(index) ?: return@flatMap emptyList()
            listOf("alia", "alias", "tns").flatMap { key ->
                artist.optJSONArray(key)?.let { names ->
                    (0 until names.length()).mapNotNull { i ->
                        names.optString(i).takeIf { it.isNotBlank() }
                    }
                }.orEmpty()
            }
        }.distinct()
    }

    private fun md5Hex(input: String): String {
        val bytes = MessageDigest.getInstance("MD5").digest(input.toByteArray(Charsets.UTF_8))
        return toLowerHex(bytes)
    }

    private fun toLowerHex(bytes: ByteArray): String = buildString(bytes.size * 2) {
        for (b in bytes) {
            val v = b.toInt() and 0xff
            append(HEX_CHARS[v ushr 4])
            append(HEX_CHARS[v and 0x0f])
        }
    }

    private const val HEX_CHARS = "0123456789abcdef"
}
