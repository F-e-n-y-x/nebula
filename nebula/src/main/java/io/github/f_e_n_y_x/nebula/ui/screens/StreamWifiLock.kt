package io.github.f_e_n_y_x.nebula.ui.screens

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Log

/**
 * Keeps Wi-Fi from dozing between packets while a stream is on screen. A still picture sends little,
 * and a radio in power save answers the next input or frame late.
 */
internal object StreamWifiLock {
    /** Takes the lock, or returns null when the device has no Wi-Fi or refuses; the stream works without it. */
    fun acquire(context: Context): WifiManager.WifiLock? = runCatching {
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return null
        wifi.createWifiLock(mode(Build.VERSION.SDK_INT), "Nebula:stream").apply {
            setReferenceCounted(false)
            acquire()
        }
    }.onFailure { Log.w("Nebula", "No Wi-Fi lock for the stream", it) }.getOrNull()

    /** Low latency from Android 10 on; before that, high performance is the closest there is. */
    @Suppress("DEPRECATION")
    fun mode(sdk: Int): Int =
        if (sdk >= Build.VERSION_CODES.Q) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF
}
