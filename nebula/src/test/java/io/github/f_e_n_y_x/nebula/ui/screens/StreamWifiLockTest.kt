package io.github.f_e_n_y_x.nebula.ui.screens

import android.net.wifi.WifiManager
import org.junit.Assert.assertEquals
import org.junit.Test

class StreamWifiLockTest {
    @Suppress("DEPRECATION")
    @Test
    fun `low latency where Android has it, high performance before that`() {
        assertEquals(WifiManager.WIFI_MODE_FULL_HIGH_PERF, StreamWifiLock.mode(28))
        assertEquals(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, StreamWifiLock.mode(29))
        assertEquals(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, StreamWifiLock.mode(36))
    }
}
