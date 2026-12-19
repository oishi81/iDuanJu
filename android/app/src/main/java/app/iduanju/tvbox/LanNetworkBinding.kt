package app.iduanju.tvbox

import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import androidx.core.content.ContextCompat
import app.iduanju.core.tvbox.ConfigLoader
import app.iduanju.core.tvbox.TVBoxNet
import app.iduanju.core.tvbox.TVBoxUrl
import javax.net.SocketFactory

/**
 * Routes private LAN traffic (`192.168.x.x`, `10.x.x.x`, `172.16-31.x.x`, `.local`) over the active physical
 * Wi-Fi / Ethernet interface when a TUN VPN or cellular dual-network booster (e.g. WLAN+) hijacks the default route,
 * and checks Android 17+ `ACCESS_LOCAL_NETWORK` runtime permission when defined by the OS.
 */
object LanNetworkBinding {
    const val PERMISSION_ACCESS_LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"

    fun socketFactory(ctx: Context, preferPhysical: Boolean = false): SocketFactory? = runCatching {
        val cm = ctx.applicationContext.getSystemService(ConnectivityManager::class.java) ?: return null
        val activeCaps = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) }
        val defaultHijacked = activeCaps == null ||
            activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) ||
            (!activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                !activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
        if (!preferPhysical && !defaultHijacked) return null

        var bestWifi: Network? = null
        @Suppress("DEPRECATION")
        val networks = cm.allNetworks
        for (net in networks) {
            val caps = cm.getNetworkCapabilities(net) ?: continue
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) return net.socketFactory
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && bestWifi == null) {
                bestWifi = net
            }
        }
        bestWifi?.socketFactory
    }.getOrNull()

    fun shouldRequestLocalNetworkPermission(ctx: Context, rawUrl: String): Boolean {
        if (Build.VERSION.SDK_INT < 36) return false
        val normalized = runCatching { ConfigLoader.normalize(rawUrl) }.getOrDefault(rawUrl.trim())
        if (!TVBoxNet.isPrivateAddress(normalized) || TVBoxNet.isLoopback(TVBoxUrl.host(normalized))) return false
        val osDefinesRuntimePerm = runCatching {
            val info = ctx.packageManager.getPermissionInfo(PERMISSION_ACCESS_LOCAL_NETWORK, 0)
            info.protection == android.content.pm.PermissionInfo.PROTECTION_DANGEROUS
        }.getOrDefault(false)
        if (!osDefinesRuntimePerm) return false
        return ContextCompat.checkSelfPermission(ctx, PERMISSION_ACCESS_LOCAL_NETWORK) != PackageManager.PERMISSION_GRANTED
    }
}
