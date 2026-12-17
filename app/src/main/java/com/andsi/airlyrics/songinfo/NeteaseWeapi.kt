package com.andsi.airlyrics.songinfo

import org.json.JSONObject
import java.math.BigInteger
import java.net.URLEncoder
import java.security.SecureRandom
import java.util.Base64
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

internal data class NeteaseSessionSnapshot(
    val musicU: String = "",
    val csrf: String = "",
    val rawCookies: String = "",
    val nickname: String = ""
) {
    val isLoggedIn: Boolean
        get() = musicU.isNotBlank()
}

internal data class NeteaseAccountProfile(
    val userId: Long,
    val nickname: String,
    val avatarUrl: String? = null
)

/**
 * NetEase Cloud Music `weapi` encryption compatible with the web client protocol.
 */
internal object NeteaseWeapiCrypto {
    private const val PRESET_KEY = "0CoJUm6Qyw8W8jud"
    private const val IV = "0102030405060708"
    private const val BASE62 = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
    private val RSA_MODULUS = BigInteger(
        "00e0b509f6259df8642dbc35662901477df22677ec152b5ff68ace615bb7" +
            "b725152b3ab17a876aea8a5aa76d2e417629ec4ee341f56135fccf695280" +
            "104e0312ecbda92557c93870114af6c9d05c4f7f0c3685b7a46bee255932" +
            "575cce10b424d813cfe4875d3e82047b97ddef52741d546b8e289dc6935b" +
            "3ece0462db0a22b8e7",
        16
    )
    private val RSA_EXPONENT = BigInteger("010001", 16)
    private val random = SecureRandom()

    fun randomSecretKey(length: Int = 16): String = buildString(length) {
        repeat(length) { append(BASE62[random.nextInt(BASE62.length)]) }
    }

    fun encrypt(payload: JSONObject, secretKey: String = randomSecretKey()): Map<String, String> {
        val text = payload.toString()
        val firstPass = aesCbcBase64(text.toByteArray(Charsets.UTF_8), PRESET_KEY)
        val params = aesCbcBase64(firstPass.toByteArray(Charsets.UTF_8), secretKey)
        val encSecKey = rsaEncryptHex(secretKey.reversed())
        return mapOf(
            "params" to params,
            "encSecKey" to encSecKey
        )
    }

    private fun aesCbcBase64(plainBytes: ByteArray, keyStr: String): String {
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        val keySpec = SecretKeySpec(keyStr.toByteArray(Charsets.UTF_8), "AES")
        val ivSpec = IvParameterSpec(IV.toByteArray(Charsets.UTF_8))
        cipher.init(Cipher.ENCRYPT_MODE, keySpec, ivSpec)
        return Base64.getEncoder().encodeToString(cipher.doFinal(plainBytes))
    }

    private fun rsaEncryptHex(reversedSecretKey: String): String {
        val bytes = reversedSecretKey.toByteArray(Charsets.UTF_8)
        val bi = BigInteger(1, bytes)
        val encrypted = bi.modPow(RSA_EXPONENT, RSA_MODULUS)
        return encrypted.toString(16).padStart(256, '0')
    }
}

/**
 * Parses and merges NetEase cookie headers across multiple domains while ensuring base cookies
 * (`os=pc; appver=3.0.18.203152`) are always included.
 */
internal object NeteaseCookieParser {
    const val DEFAULT_OS = "pc"
    const val DEFAULT_APPVER = "3.0.18.203152"

    private val IGNORED_ATTRIBUTES = setOf(
        "path", "domain", "expires", "max-age", "samesite", "secure", "httponly", "version", "comment"
    )

    fun parseCookiePairs(raw: String): LinkedHashMap<String, String> {
        val map = LinkedHashMap<String, String>()
        raw.split(';', '\n', '\r')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .forEach { entry ->
                val idx = entry.indexOf('=')
                if (idx <= 0) return@forEach
                val name = entry.substring(0, idx).trim()
                val value = entry.substring(idx + 1).trim()
                if (name.isEmpty() || name.lowercase(Locale.ROOT) in IGNORED_ATTRIBUTES) return@forEach
                if (value.isNotEmpty()) {
                    map[name] = value
                }
            }
        return map
    }

    fun normalizeManualCookieInput(rawInput: String): String {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return ""
        val parsed = parseCookiePairs(trimmed)
        if (parsed.isNotEmpty()) {
            return formatCookies(parsed)
        }
        return if ('=' !in trimmed && ';' !in trimmed) {
            "MUSIC_U=$trimmed"
        } else {
            ""
        }
    }

    fun mergeCookies(vararg cookieStrings: String, includeBase: Boolean = true): String {
        val merged = LinkedHashMap<String, String>()
        cookieStrings.forEach { raw ->
            if (raw.isNotBlank()) {
                merged.putAll(parseCookiePairs(raw))
            }
        }
        if (includeBase) {
            merged.putIfAbsent("os", DEFAULT_OS)
            merged.putIfAbsent("appver", DEFAULT_APPVER)
        }
        return formatCookies(merged)
    }

    fun extractMusicU(rawCookies: String): String =
        parseCookiePairs(rawCookies)["MUSIC_U"].orEmpty()

    fun extractCsrf(rawCookies: String): String =
        parseCookiePairs(rawCookies)["__csrf"].orEmpty()

    fun buildRequestCookieHeader(session: NeteaseSessionSnapshot?): String {
        val merged = LinkedHashMap<String, String>()
        session?.rawCookies?.takeIf { it.isNotBlank() }?.let {
            merged.putAll(parseCookiePairs(it))
        }
        session?.musicU?.takeIf { it.isNotBlank() }?.let {
            merged["MUSIC_U"] = it
        }
        session?.csrf?.takeIf { it.isNotBlank() }?.let {
            merged["__csrf"] = it
        }
        merged.putIfAbsent("os", DEFAULT_OS)
        merged.putIfAbsent("appver", DEFAULT_APPVER)
        return formatCookies(merged)
    }

    private fun formatCookies(cookies: Map<String, String>): String =
        cookies.entries.joinToString("; ") { "${it.key}=${it.value}" }
}

/**
 * Verifies captured NetEase cookies against `/weapi/nuser/account/get`.
 */
internal object NeteaseAccountVerifier {
    private const val BASE = "https://music.163.com"
    internal const val DESKTOP_USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    fun verifyCookies(rawInput: String): NeteaseAccountProfile {
        val normalized = NeteaseCookieParser.normalizeManualCookieInput(rawInput)
        val musicU = NeteaseCookieParser.extractMusicU(normalized)
        if (musicU.isBlank()) throw IllegalStateException("Missing MUSIC_U cookie")
        val csrf = NeteaseCookieParser.extractCsrf(normalized)
        val snapshot = NeteaseSessionSnapshot(musicU = musicU, csrf = csrf, rawCookies = normalized)
        val headers = mapOf(
            "User-Agent" to DESKTOP_USER_AGENT,
            "Referer" to "$BASE/",
            "Origin" to BASE,
            "Accept" to "application/json",
            "Cookie" to NeteaseCookieParser.buildRequestCookieHeader(snapshot)
        )
        val payload = JSONObject().apply {
            if (csrf.isNotBlank()) put("csrf_token", csrf)
        }
        val csrfQuery = if (csrf.isNotBlank()) "?csrf_token=${URLEncoder.encode(csrf, "UTF-8")}" else ""
        val body = SongInfoHttp.postForm(
            url = "$BASE/weapi/nuser/account/get$csrfQuery",
            form = NeteaseWeapiCrypto.encrypt(payload),
            headers = headers
        )
        return parseAccountProfile(body)
    }

    internal fun parseAccountProfile(body: String): NeteaseAccountProfile {
        val root = JSONObject(body)
        val code = root.optInt("code", 200)
        if (code != 200) {
            throw IllegalStateException(root.optString("message").ifBlank { "code $code" })
        }
        val profile = root.optJSONObject("profile")
            ?: throw IllegalStateException("Not logged in")
        val nickname = profile.optString("nickname").trim()
        if (nickname.isBlank() || nickname == "null") {
            throw IllegalStateException("Missing account nickname")
        }
        val account = root.optJSONObject("account")
        val userId = profile.optLong("userId").takeIf { it > 0L }
            ?: account?.optLong("id")?.takeIf { it > 0L }
            ?: 0L
        val avatarUrl = profile.optString("avatarUrl").takeIf { it.startsWith("http") }
        return NeteaseAccountProfile(userId = userId, nickname = nickname, avatarUrl = avatarUrl)
    }
}
