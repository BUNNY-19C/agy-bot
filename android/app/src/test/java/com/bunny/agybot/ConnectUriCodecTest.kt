package com.bunny.agybot

import com.bunny.agybot.data.prefs.ConnectUriCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectUriCodecTest {
    @Test
    fun roundTripsUriAndJsonWithEscapedValues() {
        val url = "https://example.com/agy"
        val token = "a+b&c=你好 /?"
        val uri = ConnectUriCodec.buildConnectUri(url, token)
        assertTrue(uri.startsWith("agy://connect?url=https%3A%2F%2F"))
        assertEquals(url to token, ConnectUriCodec.parseConnectConfig(uri))
        assertEquals(url to token, ConnectUriCodec.parseConnectConfig(""" {"url":"$url","token":"$token"} """))
        assertEquals(
            "http://127.0.0.1:8790" to "",
            ConnectUriCodec.parseConnectConfig(ConnectUriCodec.buildConnectUri("http://127.0.0.1:8790", "")),
        )
    }

    @Test
    fun rejectsMalformedOrUnsupportedConfigurations() {
        val invalid = listOf(
            "",
            "agy://settings?url=https%3A%2F%2Fexample.com&token=x",
            "agy://connect?url=https%3A%2F%2Fexample.com",
            "agy://connect?url=%CA%ZZ&token=x",
            """{"url":"file:///tmp/agy","token":"x"}""",
            """{"url":"https:/example.com","token":"x"}""",
            """{"url":"https://user:pass@example.com","token":"x"}""",
            """{"url":"https://example.com","token":42}""",
            """{"url":"https://example.com"}""",
            "{",
        )
        invalid.forEach { assertNull(it, ConnectUriCodec.parseConnectConfig(it)) }
    }
}
