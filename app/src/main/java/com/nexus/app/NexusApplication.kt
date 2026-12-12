package com.nexus.app

import android.app.Application
import android.os.Build
import android.content.pm.PackageInfo
import android.util.Log
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.SetupOptions
import java.io.File
import java.util.Locale

/** Initializes libbox once before any sing-box VPN service is started. */
class NexusApplication : Application() {
    @Volatile private var libboxReady = false

    override fun onCreate() {
        super.onCreate()
        initializeLibbox()
    }

    @Synchronized
    private fun initializeLibbox() {
        if (libboxReady) return
        try {
            Libbox.setLocale(Locale.getDefault().toLanguageTag())
            val base = filesDir
            val working = getExternalFilesDir(null) ?: File(filesDir, "singbox")
            val temporary = cacheDir
            base.mkdirs()
            working.mkdirs()
            temporary.mkdirs()

            val packageInfo = packageManager.getPackageInfo(packageName, 0)
            val versionCode = if (Build.VERSION.SDK_INT >= 28) packageInfo.longVersionCode else @Suppress("DEPRECATION") packageInfo.versionCode.toLong()
            val versionName = packageInfo.versionName ?: "unknown"

            val options = SetupOptions().apply {
                basePath = base.absolutePath
                workingPath = working.absolutePath
                tempPath = temporary.absolutePath
                fixAndroidStack = true
                logMaxLines = 2000
                debug = applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0
                appVersion = versionCode.toString()
                appMarketingVersion = versionName
                platformMetadata = """{"os":"Android ${Build.VERSION.RELEASE}","sdk":${Build.VERSION.SDK_INT},"manufacturer":"${Build.MANUFACTURER}","model":"${Build.MODEL}"}"""
            }
            Libbox.setup(options)
            libboxReady = true
            Log.i(TAG, "libbox initialized")
        } catch (error: Exception) {
            libboxReady = false
            Log.e(TAG, "libbox initialization failed", error)
        }
    }

    fun ensureLibboxReady() {
        check(libboxReady) { "sing-box engine is not initialized" }
    }

    companion object {
        private const val TAG = "NEXUS-Libbox"
    }
}
