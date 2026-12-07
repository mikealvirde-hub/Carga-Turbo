package com.mike.cargaturbo

import android.content.Context
import android.content.pm.PackageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import java.io.BufferedReader
import java.io.InputStreamReader

data class HibernationResult(
    val hibernatedApps: List<AppItemInfo>,
    val skippedCount: Int,
    val shizukuReady: Boolean
)

object ShizukuHibernator {

    const val SHIZUKU_PERMISSION_REQUEST_CODE = 1001

    fun isShizukuAvailable(): Boolean {
        return try {
            Shizuku.pingBinder()
        } catch (_: Throwable) {
            false
        }
    }

    fun hasShizukuPermission(): Boolean {
        if (!isShizukuAvailable()) return false
        return try {
            if (Shizuku.isPreV11()) {
                false
            } else {
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
            }
        } catch (_: Throwable) {
            false
        }
    }

    fun requestShizukuPermission() {
        if (!isShizukuAvailable()) return
        try {
            if (!Shizuku.isPreV11() && Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                Shizuku.requestPermission(SHIZUKU_PERMISSION_REQUEST_CODE)
            }
        } catch (_: Throwable) {}
    }

    private fun executeForceStop(packageName: String): Boolean {
        return try {
            val method = Shizuku::class.java.getDeclaredMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java
            )
            method.isAccessible = true
            val process = method.invoke(
                null,
                arrayOf("am", "force-stop", packageName),
                null,
                null
            ) as Process

            val reader = BufferedReader(InputStreamReader(process.errorStream))
            reader.readText()
            val exitCode = process.waitFor()
            exitCode == 0
        } catch (_: Throwable) {
            false
        }
    }

    suspend fun runHibernationCycle(
        context: Context,
        userOverrides: Map<String, Boolean>,
        onAppHibernated: (AppItemInfo) -> Unit
    ): HibernationResult = withContext(Dispatchers.IO) {
        if (!hasShizukuPermission()) {
            return@withContext HibernationResult(emptyList(), 0, shizukuReady = false)
        }

        val allUserApps = AppClassifier.scanInstalledApps(context, userOverrides)
        val hibernated = mutableListOf<AppItemInfo>()
        var skipped = 0

        for (app in allUserApps) {
            if (app.isLockedSystemOrBank || app.isProtected || app.category == AppCategory.BANK) {
                skipped++
                continue
            }

            val success = executeForceStop(app.packageName)
            if (success) {
                hibernated.add(app)
                withContext(Dispatchers.Main) {
                    onAppHibernated(app)
                }
            }
        }

        HibernationResult(
            hibernatedApps = hibernated,
            skippedCount = skipped,
            shizukuReady = true
        )
    }
}
