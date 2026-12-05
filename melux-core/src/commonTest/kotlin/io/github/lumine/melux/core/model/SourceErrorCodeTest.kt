package io.github.lumine.melux.core.model

import kotlin.test.Test
import kotlin.test.assertEquals

class SourceErrorCodeTest {
    @Test
    fun `ambiguous match retains its protocol name`() {
        assertEquals(SourceErrorCode.AMBIGUOUS_MATCH, SourceErrorCode.valueOf("AMBIGUOUS_MATCH"))
    }
}
