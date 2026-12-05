package io.github.lumine.melux.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ContentRefKeyTest {
    @Test
    fun `opaque identities round-trip`() {
        val ids = listOf(
            "netease" to "186016",
            "org.example.source" to "demo:offline/中文 1",
            "qq" to "004XyZ+/=_-",
            "netease" to "000123",
        )
        ids.forEach { (providerId, contentId) ->
            val key = ContentRefKey.encode(providerId, contentId)
            assertEquals(providerId to contentId, ContentRefKey.decode(key))
        }
    }

    @Test
    fun `non-canonical and foreign keys are rejected`() {
        assertNull(ContentRefKey.decode("186016"))
        assertNull(ContentRefKey.decode("melux:ref:v1:only-one"))
        // Same bytes with non-zero trailing bits: an alias that must never resolve.
        assertNull(ContentRefKey.decode("melux:ref:v1:bmV0ZWFzZR:MTg2MDE2"))
        assertEquals("netease" to "186016", ContentRefKey.decode("melux:ref:v1:bmV0ZWFzZQ:MTg2MDE2"))
    }

    @Test
    fun `distinct identities never share a key`() {
        val keys = setOf(
            ContentRefKey.encode("netease", "a:b"),
            ContentRefKey.encode("netease:a", "b"),
            ContentRefKey.encode("netease", "a"),
        )
        assertEquals(3, keys.size)
    }
}
