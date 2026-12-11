package com.example.bridge

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import com.example.model.InstalledAppInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Platform-Native Bridge: Installed Applications Inventory
 *
 * Uses Play-compliant `<queries>` ACTION_MAIN + CATEGORY_LAUNCHER resolution via PackageManager
 * (avoids broad QUERY_ALL_PACKAGES permission).
 */
class AppInventoryBridge(private val context: Context) {

    private val pm: PackageManager = context.applicationContext.packageManager

    suspend fun listLaunchableApps(): List<InstalledAppInfo> = withContext(Dispatchers.IO) {
        val launcherIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val resolveInfos = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(
                launcherIntent,
                PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong())
            )
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(launcherIntent, 0)
        }

        val seenPackages = HashSet<String>()
        resolveInfos.mapNotNull { info ->
            val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
            if (!seenPackages.add(pkg)) return@mapNotNull null

            val appName = info.loadLabel(pm)?.toString()?.trim().orEmpty().ifBlank { pkg }
            val pkgInfo = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getPackageInfo(pkg, 0)
                }
            }.getOrNull()

            val isSystem = (info.activityInfo?.applicationInfo?.flags
                ?.and(ApplicationInfo.FLAG_SYSTEM) ?: 0) != 0

            InstalledAppInfo(
                appName = appName,
                packageName = pkg,
                versionName = pkgInfo?.versionName ?: "1.0",
                isSystemApp = isSystem
            )
        }.sortedBy { it.appName.lowercase() }
    }
}
