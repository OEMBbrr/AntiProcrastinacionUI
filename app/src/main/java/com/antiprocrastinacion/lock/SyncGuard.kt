package com.antiprocrastinacion.lock

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.PowerManager

/**
 * Guardia de red y energía para detener el drenaje de datos móviles y Neon:
 * - Solo Wi-Fi por defecto (datos móviles bloqueados hasta activar allow_mobile_data).
 * - Pausa sondeos no críticos cuando la pantalla está apagada.
 * - Soporta servidor OEMB Cloud (LAN / Tailscale) con ETag /api/sync/version.
 */
object SyncGuard {
    private const val PREFS = "anti_procrastinacion_prefs"
    const val KEY_ALLOW_MOBILE = "sync_allow_mobile_data"
    const val KEY_OEMB_URL = "sync_oemb_url"
    const val KEY_OEMB_COOKIE = "sync_oemb_cookie"
    const val KEY_BACKEND = "sync_backend" // "oemb" | "neon"

    @Volatile
    private var appCtx: Context? = null

    fun init(ctx: Context) {
        appCtx = ctx.applicationContext
    }

    internal fun context(): Context? = appCtx

    fun isAllowMobileData(ctx: Context? = appCtx): Boolean {
        val c = ctx ?: return false
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ALLOW_MOBILE, false)
    }

    fun setAllowMobileData(ctx: Context, allow: Boolean) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ALLOW_MOBILE, allow).apply()
    }

    fun isNetworkAllowed(ctx: Context? = appCtx): Boolean {
        val c = ctx ?: return true
        if (isAllowMobileData(c)) return true
        val cm = c.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        val active: Network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active)
        if (caps != null && (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))) {
            return true
        }
        // Tailscale VPN sobre Wi-Fi: algunos OEMs reportan WIFI solo en redes subyacentes
        if (caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
            for (n in cm.allNetworks) {
                val nc = cm.getNetworkCapabilities(n)
                if (nc != null && (nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                        || nc.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))) {
                    return true
                }
            }
        }
        return false
    }

    fun isScreenOn(ctx: Context? = appCtx): Boolean {
        val c = ctx ?: return true
        val pm = c.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
        return pm.isInteractive
    }
}
