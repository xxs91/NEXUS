package com.nexus.app;

import android.app.Application;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.os.Build;
import android.util.Log;

import io.nekohasekai.libbox.Libbox;
import io.nekohasekai.libbox.SetupOptions;

import org.json.JSONObject;

import java.io.File;
import java.util.Locale;

public final class NexusApplication extends Application {
    private static final String TAG = "NEXUS-Libbox";
    private volatile boolean libboxReady;

    @Override
    public void onCreate() {
        super.onCreate();
        initializeLibbox();
    }

    private synchronized void initializeLibbox() {
        if (libboxReady) return;
        try {
            Libbox.setLocale(Locale.getDefault().toLanguageTag());

            File base = getFilesDir();
            File working = getExternalFilesDir(null);
            if (working == null) working = new File(base, "singbox");
            File temporary = getCacheDir();
            if (!base.exists() && !base.mkdirs()) throw new IllegalStateException("Cannot create libbox base directory");
            if (!working.exists() && !working.mkdirs()) throw new IllegalStateException("Cannot create libbox working directory");
            if (!temporary.exists() && !temporary.mkdirs()) throw new IllegalStateException("Cannot create libbox temp directory");

            PackageInfo packageInfo = getPackageManager().getPackageInfo(getPackageName(), 0);
            long versionCode = Build.VERSION.SDK_INT >= 28
                    ? packageInfo.getLongVersionCode()
                    : packageInfo.versionCode;
            String versionName = packageInfo.versionName == null ? "unknown" : packageInfo.versionName;

            JSONObject metadata = new JSONObject();
            metadata.put("os", "Android " + Build.VERSION.RELEASE);
            metadata.put("sdk", Build.VERSION.SDK_INT);
            metadata.put("manufacturer", Build.MANUFACTURER);
            metadata.put("model", Build.MODEL);

            SetupOptions options = new SetupOptions();
            options.setBasePath(base.getAbsolutePath());
            options.setWorkingPath(working.getAbsolutePath());
            options.setTempPath(temporary.getAbsolutePath());
            options.setFixAndroidStack(true);
            options.setLogMaxLines(2000);
            options.setDebug((getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0);
            options.setAppVersion(Long.toString(versionCode));
            options.setAppMarketingVersion(versionName);
            options.setPlatformMetadata(metadata.toString());
            Libbox.setup(options);
            libboxReady = true;
            Log.i(TAG, "libbox initialized");
        } catch (Exception error) {
            libboxReady = false;
            Log.e(TAG, "libbox initialization failed", error);
        }
    }

    public void ensureLibboxReady() {
        if (!libboxReady) throw new IllegalStateException("sing-box engine is not initialized");
    }
}
