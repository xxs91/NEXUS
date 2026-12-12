package com.nexus.app

import android.net.VpnService
import android.os.ParcelFileDescriptor
import android.content.Intent
import android.util.Log
import java.net.InetAddress
import io.nekohasekai.libbox.TunOptions

/**
 * Native Android VPN host for the sing-box engine.
 *
 * This first layer owns Android's VPN permission and TUN descriptor lifecycle.
 * CommandServer wiring is intentionally added in the next layer; WireGuard
 * remains the active engine until the full sing-box start/stop path is verified.
 */
class SingBoxVpnService : VpnService() {
    companion object {
        private const val TAG = "NEXUS-SingBox"
    }

    @Volatile
    private var tunDescriptor: ParcelFileDescriptor? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return START_NOT_STICKY
    }

    /**
     * Establish the Android TUN requested by libbox and return its file descriptor.
     * The caller (libbox) owns data-plane use; this service owns descriptor cleanup.
     */
    @Synchronized
    fun establishTun(options: TunOptions): Int {
        check(VpnService.prepare(this) == null) { "Android VPN permission is not granted" }
        closeTun()

        val builder = Builder()
            .setSession("NEXUS · sing-box")
            .setMtu(options.mtu)

        val ipv4 = options.inet4Address
        while (ipv4.hasNext()) {
            val address = ipv4.next()
            builder.addAddress(address.address(), address.prefix())
        }

        val ipv6 = options.inet6Address
        while (ipv6.hasNext()) {
            val address = ipv6.next()
            builder.addAddress(address.address(), address.prefix())
        }

        if (options.autoRoute) {
            val dns = options.dnsServerAddress
            while (dns.hasNext()) {
                builder.addDnsServer(dns.next())
            }

            if (android.os.Build.VERSION.SDK_INT >= 33) {
                val v4Routes = options.inet4RouteAddress
                while (v4Routes.hasNext()) builder.addRoute(v4Routes.next().toIpPrefixCompat())

                val v6Routes = options.inet6RouteAddress
                while (v6Routes.hasNext()) builder.addRoute(v6Routes.next().toIpPrefixCompat())

                val v4Exclude = options.inet4RouteExcludeAddress
                while (v4Exclude.hasNext()) builder.excludeRoute(v4Exclude.next().toIpPrefixCompat())

                val v6Exclude = options.inet6RouteExcludeAddress
                while (v6Exclude.hasNext()) builder.excludeRoute(v6Exclude.next().toIpPrefixCompat())
            } else {
                val v4Routes = options.inet4RouteRange
                while (v4Routes.hasNext()) {
                    val route = v4Routes.next()
                    builder.addRoute(route.address(), route.prefix())
                }
                val v6Routes = options.inet6RouteRange
                while (v6Routes.hasNext()) {
                    val route = v6Routes.next()
                    builder.addRoute(route.address(), route.prefix())
                }
            }

            val included = options.includePackage
            while (included.hasNext()) {
                try {
                    builder.addAllowedApplication(included.next())
                } catch (error: android.content.pm.PackageManager.NameNotFoundException) {
                    Log.w(TAG, "Ignoring unknown included package", error)
                }
            }

            val excluded = options.excludePackage
            while (excluded.hasNext()) {
                try {
                    builder.addDisallowedApplication(excluded.next())
                } catch (error: android.content.pm.PackageManager.NameNotFoundException) {
                    Log.w(TAG, "Ignoring unknown excluded package", error)
                }
            }
        }

        val descriptor = builder.establish()
            ?: error("Android refused to establish the sing-box TUN")
        tunDescriptor = descriptor
        return descriptor.fd
    }

    @Synchronized
    fun closeTun() {
        try {
            tunDescriptor?.close()
        } catch (error: Exception) {
            Log.w(TAG, "Failed to close TUN descriptor cleanly", error)
        } finally {
            tunDescriptor = null
        }
    }

    override fun onRevoke() {
        closeTun()
        stopSelf()
        super.onRevoke()
    }

    override fun onDestroy() {
        closeTun()
        super.onDestroy()
    }

    private fun io.nekohasekai.libbox.RoutePrefix.toIpPrefixCompat(): android.net.IpPrefix {
        return android.net.IpPrefix(InetAddress.getByName(address()), prefix())
    }
}
