package app.kankibox.vpn

import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.VpnService
import android.os.Build
import android.util.Log
import app.kankibox.core.PlatformHost
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap

/** Answers the core from the VpnService: socket protection and who owns a connection. */
class AndroidPlatformHost(
    private val vpn: VpnService,
    private val connectivity: ConnectivityManager,
    private val packages: PackageManager,
) : PlatformHost {
    private val packageOf = ConcurrentHashMap<Int, String>()

    override fun protect(fd: Int): Boolean = vpn.protect(fd)

    override fun resolveUid(protocol: Int, source: String, target: String): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return UNKNOWN
        val from = socketAddress(source) ?: return UNKNOWN
        val to = socketAddress(target) ?: return UNKNOWN
        return try {
            connectivity.getConnectionOwnerUid(protocol, from, to)
        } catch (error: SecurityException) {
            Log.w(TAG, "vpn: connection owner lookup refused", error)
            UNKNOWN
        } catch (error: IllegalArgumentException) {
            Log.w(TAG, "vpn: connection owner lookup rejected protocol $protocol", error)
            UNKNOWN
        }
    }

    override fun resolvePackage(uid: Int): String =
        packageOf.getOrPut(uid) { packages.getPackagesForUid(uid)?.firstOrNull().orEmpty() }

    private companion object {
        const val TAG = "KankiBox"
        const val UNKNOWN = -1
        val NUMERIC_HOST = Regex("^[0-9a-fA-F.:]*[.:][0-9a-fA-F.:]*(%[A-Za-z0-9_.-]+)?$")

        /** `ip:port` or `[ipv6]:port`, numeric only: nothing here may trigger a DNS lookup. */
        fun socketAddress(text: String): InetSocketAddress? {
            val colon = text.lastIndexOf(':')
            if (colon <= 0) return null
            val port = text.substring(colon + 1).toIntOrNull()?.takeIf { it in 0..65535 } ?: return null
            val host = text.substring(0, colon).removePrefix("[").removeSuffix("]")
            if (!NUMERIC_HOST.matches(host)) return null
            return try {
                InetSocketAddress(InetAddress.getByName(host), port)
            } catch (error: UnknownHostException) {
                null
            }
        }
    }
}
