package com.limelight.nvstream.http

import java.io.IOException
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ReplySizeTest {
    @Test
    fun readsRepliesUpToTheLimit() {
        assertEquals("héllo", "héllo".toResponseBody().text())
        assertEquals("", "".toResponseBody().text(0))
        assertEquals(10, ByteArray(10).toResponseBody().bytes(10).size)
    }

    @Test
    fun refusesALongerReply() {
        assertThrows(IOException::class.java) { ByteArray(11).toResponseBody().bytes(10) }
        assertThrows(IOException::class.java) { "too long".toResponseBody().text(3) }
    }
}
