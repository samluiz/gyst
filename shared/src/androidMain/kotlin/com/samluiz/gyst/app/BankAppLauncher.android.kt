package com.samluiz.gyst.app

import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

@Composable
internal actual fun rememberBankAppLauncher(): BankAppLauncher {
    val context = LocalContext.current.applicationContext
    return remember(context) {
        object : BankAppLauncher {
            override fun canLaunch(packageNames: List<String>): Boolean =
                packageNames.any { pkg ->
                    runCatching { context.packageManager.getLaunchIntentForPackage(pkg) != null }.getOrDefault(false)
                }

            override fun launch(packageNames: List<String>): Boolean {
                val launchIntent =
                    packageNames.firstNotNullOfOrNull { pkg ->
                        runCatching { context.packageManager.getLaunchIntentForPackage(pkg) }.getOrNull()
                    } ?: return false
                return runCatching {
                    launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(launchIntent)
                    true
                }.getOrDefault(false)
            }
        }
    }
}
