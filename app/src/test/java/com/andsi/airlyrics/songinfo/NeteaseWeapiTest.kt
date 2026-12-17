package com.andsi.airlyrics.songinfo

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NeteaseWeapiTest {
    @Test
    fun encryptProducesValidParamsAndHexSecKey() {
        val payload = JSONObject().put("s", "hello").put("type", 1)
        val result1 = NeteaseWeapiCrypto.encrypt(payload, secretKey = "0123456789abcdef")
        val result2 = NeteaseWeapiCrypto.encrypt(payload, secretKey = "0123456789abcdef")
        val params = result1["params"].orEmpty()
        val encSecKey = result1["encSecKey"].orEmpty()

        assertTrue(params.isNotBlank())
        assertEquals(params, result2["params"])
        assertEquals(256, encSecKey.length)
        assertTrue(encSecKey.all { it in '0'..'9' || it in 'a'..'f' })
        assertEquals(encSecKey, result2["encSecKey"])
    }

    @Test
    fun cookieParserMergesDomainsIgnoresAttributesAndAddsBaseCookies() {
        val parsed = NeteaseCookieParser.parseCookiePairs(
            "MUSIC_U=abc123; Path=/; Domain=.music.163.com; HttpOnly; __csrf=xyz789; SameSite=Lax"
        )
        assertEquals("abc123", parsed["MUSIC_U"])
        assertEquals("xyz789", parsed["__csrf"])
        assertFalse(parsed.containsKey("Path"))
        assertFalse(parsed.containsKey("Domain"))

        val header = NeteaseCookieParser.buildRequestCookieHeader(
            NeteaseSessionSnapshot(musicU = "abc123", csrf = "xyz789", rawCookies = "NMTID=1")
        )
        assertTrue(header.contains("MUSIC_U=abc123"))
        assertTrue(header.contains("__csrf=xyz789"))
        assertTrue(header.contains("NMTID=1"))
        assertTrue(header.contains("os=pc"))
        assertTrue(header.contains("appver=3.0.18.203152"))
    }

    @Test
    fun cookieParserSupportsRawMusicUInput() {
        assertEquals("MUSIC_U=token_value", NeteaseCookieParser.normalizeManualCookieInput("  token_value  "))
        assertEquals("MUSIC_U=a; __csrf=b", NeteaseCookieParser.normalizeManualCookieInput("MUSIC_U=a; __csrf=b"))
    }

    @Test
    fun searchParserSupportsWeapiSearchSchemaAndErrorCodes() {
        val weapiBody = """
            {"code":200,"result":{"songs":[
              {"id":42,"name":"Test Song","artists":[{"name":"Singer"}],"album":{"name":"Album"},"duration":215000}
            ]}}
        """.trimIndent()
        val songs = NeteaseCommentsClient.parseSearch(weapiBody)
        assertEquals(1, songs.size)
        assertEquals(NeteaseSong(42L, "Test Song", listOf("Singer"), "Album", 215000L), songs[0])

        val errorBody = """{"code":50000005}"""
        assertTrue(NeteaseCommentsClient.parseSearch(errorBody).isEmpty())
    }

    @Test
    fun accountProfileParsesValidUserAndRejectsAnonymous() {
        val okJson = """
            {"code":200,"account":{"id":1001},"profile":{"userId":1001,"nickname":"Tester","avatarUrl":"https://p1.music.126.net/a.jpg"}}
        """.trimIndent()
        val profile = NeteaseAccountVerifier.parseAccountProfile(okJson)
        assertEquals(1001L, profile.userId)
        assertEquals("Tester", profile.nickname)
        assertEquals("https://p1.music.126.net/a.jpg", profile.avatarUrl)
    }

    @Test(expected = IllegalStateException::class)
    fun accountProfileRejectsNullProfile() {
        NeteaseAccountVerifier.parseAccountProfile("""{"code":200,"account":null,"profile":null}""")
    }
}
