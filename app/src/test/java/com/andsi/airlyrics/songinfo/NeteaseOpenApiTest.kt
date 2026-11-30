package com.andsi.airlyrics.songinfo

import java.math.BigInteger
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.RSAPublicKeySpec
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NeteaseOpenApiTest {
    @Test
    fun buildStringToSignSortsKeysAndSkipsSign() {
        val raw = NeteaseOpenApiClient.buildStringToSign(
            mapOf(
                "sign" to "SHOULD_IGNORE",
                "timestamp" to "1764325200000",
                "appId" to "app1",
                "bizContent" to """{"a":1}""",
                "device" to "{}"
            )
        )
        assertEquals(
            """appId=app1&bizContent={"a":1}&device={}&timestamp=1764325200000""",
            raw
        )
    }

    @Test
    fun signedFormProducesValidRsaSha256Signature() {
        val form = NeteaseOpenApiClient.buildSignedForm(
            bizContentJson = """{"resourceId":"186016","type":"song","limit":20,"offset":0}""",
            deviceJson = """{"channel":"netease","deviceId":"id-1"}""",
            accessToken = "tok-123",
            timestampMs = 1764325200000L
        )
        val stringToSign = NeteaseOpenApiClient.buildStringToSign(form)
        val privBytes = Base64.getDecoder().decode(
            NeteaseOpenApiClient::class.java.getDeclaredField("PRIV_KEY_PKCS8_B64").apply {
                isAccessible = true
            }.get(null) as String
        )
        val priv = KeyFactory.getInstance("RSA")
            .generatePrivate(java.security.spec.PKCS8EncodedKeySpec(privBytes)) as java.security.interfaces.RSAPrivateCrtKey
        val verifier = Signature.getInstance("SHA256withRSA")
        verifier.initVerify(
            KeyFactory.getInstance("RSA").generatePublic(RSAPublicKeySpec(priv.modulus, BigInteger.valueOf(65537)))
        )
        verifier.update(stringToSign.toByteArray(Charsets.UTF_8))
        assertTrue(verifier.verify(Base64.getDecoder().decode(form.getValue("sign"))))
    }

    @Test
    fun eapiParamsAndDecryptRoundTrip() {
        val encrypted = NeteaseOpenApiClient.encryptEapiParams("/api/oauth2/silent/accesstoken/inner", "{}")
        assertTrue(encrypted.matches(Regex("^[0-9a-f]+$")))
        val decrypted = NeteaseOpenApiClient.decryptEapiResponseIfNeeded(encrypted)
        assertTrue(decrypted.startsWith("/api/oauth2/silent/accesstoken/inner-36cd479b6b5-{}-36cd479b6b5-"))
    }

    @Test
    fun parsesOpenApiSearchResults() {
        val body = """
            {
              "code": 200,
              "message": "success",
              "data": {
                "recordCount": 1,
                "records": [
                  {
                    "id": 186016,
                    "name": "晴天",
                    "duration": 269000,
                    "album": {"name": "叶惠美"},
                    "artists": [{"name": "周杰伦", "alias": ["Jay Chou"]}]
                  }
                ]
              }
            }
        """.trimIndent()
        val songs = NeteaseOpenApiClient.parseSearch(body)
        assertEquals(1, songs.size)
        assertEquals(
            NeteaseSong(186016L, "晴天", listOf("周杰伦"), "叶惠美", 269000L, listOf("Jay Chou")),
            songs[0]
        )
    }

    @Test
    fun parsesOpenApiCommentsPage() {
        val body = """
            {
              "code": 200,
              "message": "success",
              "subCode": 200,
              "data": {
                "recordCount": 35928,
                "total": 35928,
                "records": [
                  {
                    "id": 1234567890,
                    "content": "故事的小黄花",
                    "time": 1700000000000,
                    "liked": false,
                    "likedCount": 3255,
                    "creator": {
                      "id": 254117297,
                      "nickname": "晴天同学",
                      "avatarUrl": "https://p1.music.126.net/avatar.jpg"
                    }
                  }
                ]
              }
            }
        """.trimIndent()
        val page = NeteaseOpenApiClient.parseComments(body, offset = 0)
        assertEquals(35928L, page.total)
        assertTrue(page.hasMore)
        assertFalse(page.supportsLatestSort)
        assertTrue(page.viaOpenApi)
        assertEquals(1, page.comments.size)
        assertEquals("晴天同学", page.comments[0].nickname)
        assertEquals(3255L, page.comments[0].likedCount)
        assertEquals("故事的小黄花", page.comments[0].content)
    }

    @Test(expected = NeteaseOpenApiException::class)
    fun openApiNon200ThrowsException() {
        NeteaseOpenApiClient.parseComments("""{"code":2509,"message":"缺少accessToken参数"}""", 0)
    }

    @Test
    fun cookieParserExtractsAndMergesMusicU() {
        assertNull(NeteaseCookieParser.extractMusicU("NMTID=abc; MUSIC_A=def"))
        assertEquals(
            "secret_u_token",
            NeteaseCookieParser.extractMusicU("NMTID=abc; MUSIC_U=secret_u_token; __csrf=xyz")
        )
        assertEquals(
            "MUSIC_U=new_token; NMTID=abc; __csrf=xyz",
            NeteaseCookieParser.mergeWithMusicU("NMTID=abc; MUSIC_U=old; __csrf=xyz", "new_token")
        )
    }
}
