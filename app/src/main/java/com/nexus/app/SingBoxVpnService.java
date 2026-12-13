package com.nexus.app;

import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.IpPrefix;
import android.net.VpnService;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import io.nekohasekai.libbox.RoutePrefix;
import io.nekohasekai.libbox.RoutePrefixIterator;
import io.nekohasekai.libbox.StringIterator;
import io.nekohasekai.libbox.TunOptions;

import java.net.InetAddress;

public final class SingBoxVpnService extends VpnService {
    private static final String TAG = "NEXUS-SingBox";
    private volatile ParcelFileDescriptor tunDescriptor;

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_NOT_STICKY;
    }

    /** Called by the libbox PlatformInterface implementation. */
    public synchronized int establishTun(TunOptions options) throws Exception {
        if (VpnService.prepare(this) != null) {
            throw new IllegalStateException("Android VPN permission is not granted");
        }
        closeTun();

        Builder builder = new Builder().setSession("NEXUS · sing-box").setMtu(options.getMTU());

        addAddresses(builder, options.getInet4Address());
        addAddresses(builder, options.getInet6Address());

        if (options.getAutoRoute()) {
            if (options.getDNSMode() != null
                    && options.getDNSMode().getValue() != null
                    && !"disabled".equalsIgnoreCase(options.getDNSMode().getValue())) {
                StringIterator dns = options.getDNSServerAddress();
                while (dns.hasNext()) builder.addDnsServer(dns.next());
            }

            if (Build.VERSION.SDK_INT >= 33) {
                addRoutesApi33(builder, options.getInet4RouteAddress(), false);
                addRoutesApi33(builder, options.getInet6RouteAddress(), false);
                addRoutesApi33(builder, options.getInet4RouteExcludeAddress(), true);
                addRoutesApi33(builder, options.getInet6RouteExcludeAddress(), true);
            } else {
                addRoutesLegacy(builder, options.getInet4RouteRange());
                addRoutesLegacy(builder, options.getInet6RouteRange());
            }

            addPackages(builder, options.getIncludePackage(), true);
            addPackages(builder, options.getExcludePackage(), false);
        }

        ParcelFileDescriptor descriptor = builder.establish();
        if (descriptor == null) throw new IllegalStateException("Android refused to establish the sing-box TUN");
        // Transfer descriptor ownership to libbox. getFd() alone leaves both
        // Java and the native engine owning the same descriptor, which can break
        // tunnel teardown/restart and leak the underlying TUN resource.
        try {
            int detachedFd = descriptor.detachFd();
            tunDescriptor = null;
            return detachedFd;
        } catch (Exception error) {
            try { descriptor.close(); } catch (Exception ignored) { }
            throw error;
        }
    }

    private static void addAddresses(Builder builder, RoutePrefixIterator iterator) throws Exception {
        while (iterator.hasNext()) {
            RoutePrefix prefix = iterator.next();
            builder.addAddress(prefix.address(), prefix.prefix());
        }
    }

    private static void addRoutesApi33(Builder builder, RoutePrefixIterator iterator, boolean exclude) throws Exception {
        while (iterator.hasNext()) {
            RoutePrefix route = iterator.next();
            IpPrefix prefix = new IpPrefix(InetAddress.getByName(route.address()), route.prefix());
            if (exclude) builder.excludeRoute(prefix); else builder.addRoute(prefix);
        }
    }

    private static void addRoutesLegacy(Builder builder, RoutePrefixIterator iterator) throws Exception {
        while (iterator.hasNext()) {
            RoutePrefix route = iterator.next();
            builder.addRoute(route.address(), route.prefix());
        }
    }

    private void addPackages(Builder builder, StringIterator iterator, boolean include) throws Exception {
        while (iterator.hasNext()) {
            String packageName = iterator.next();
            try {
                if (include) builder.addAllowedApplication(packageName);
                else builder.addDisallowedApplication(packageName);
            } catch (PackageManager.NameNotFoundException error) {
                Log.w(TAG, "Ignoring unknown package: " + packageName, error);
            }
        }
    }

    public synchronized void closeTun() {
        ParcelFileDescriptor descriptor = tunDescriptor;
        tunDescriptor = null;
        if (descriptor != null) {
            try { descriptor.close(); }
            catch (Exception error) { Log.w(TAG, "Failed to close TUN descriptor", error); }
        }
    }

    @Override
    public void onRevoke() {
        closeTun();
        stopSelf();
        super.onRevoke();
    }

    @Override
    public void onDestroy() {
        closeTun();
        super.onDestroy();
    }
}
