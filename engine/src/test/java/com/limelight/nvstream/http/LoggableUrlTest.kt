package com.limelight.nvstream.http

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Test

class LoggableUrlTest {
    @Test fun `the stream key never reaches logs`() {
        assertEquals(
            "https://pc:47984/launch?appid=1&rikeyid=7&rikey=hidden",
            NvHTTP.loggable("https://pc:47984/launch?appid=1&rikey=00112233&rikeyid=7".toHttpUrl()),
        )
        assertEquals("https://pc:47984/applist?uniqueid=1", NvHTTP.loggable("https://pc:47984/applist?uniqueid=1".toHttpUrl()))
    }
}
