package com.samluiz.gyst.android

import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import com.samluiz.gyst.android.detection.TransactionSuggestionDeepLink
import com.samluiz.gyst.android.openfinance.OpenFinanceActivityDeepLink
import com.samluiz.gyst.app.GystRoot
import com.samluiz.gyst.app.GystThemePreset
import com.samluiz.gyst.domain.openfinance.OpenFinanceSyncService
import com.samluiz.gyst.domain.service.AutomaticTransactionDetectionService
import com.samluiz.gyst.domain.service.GoogleAuthSyncService
import com.samluiz.gyst.domain.service.ImageImportService
import com.samluiz.gyst.presentation.AppNavigator
import com.samluiz.gyst.presentation.MainStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext

class MainActivity : ComponentActivity() {
    private lateinit var appNavigator: AppNavigator
    private lateinit var imageImportService: ImageImportService
    private var automaticDetectionService: AutomaticTransactionDetectionService? = null
    private var openFinanceSyncService: OpenFinanceSyncService? = null
    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            automaticDetectionService?.onApplicationNotificationPermissionResult(granted)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            navigationBarStyle =
                SystemBarStyle.auto(
                    lightScrim = Color.TRANSPARENT,
                    darkScrim = Color.TRANSPARENT,
                ),
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
        val koin = GlobalContext.get()
        appNavigator = koin.get()
        imageImportService = koin.get()
        val googleService = koin.get<GoogleAuthSyncService>()
        if (googleService is AndroidGoogleAuthSyncService) {
            googleService.bind(this)
        }
        koin.getOrNull<AndroidImageSourceService>()?.bind(this)
        koin.getOrNull<AndroidStatementFilePickerService>()?.bind(this)
        koin.getOrNull<AndroidAdvisorAttachmentPickerService>()?.bind(this)
        automaticDetectionService = koin.getOrNull()
        openFinanceSyncService = koin.getOrNull()
        val mainStore = koin.get<MainStore>()
        lifecycleScope.launch {
            mainStore.state
                .map { GystThemePreset.fromId(it.themeMode).isDark }
                .distinctUntilChanged()
                .collect { isDark ->
                    WindowCompat.getInsetsController(window, window.decorView).apply {
                        isAppearanceLightStatusBars = !isDark
                        isAppearanceLightNavigationBars = !isDark
                    }
                }
        }
        lifecycleScope.launch {
            mainStore.state
                .map {
                    Triple(
                        it.openFinance.config.isConfigured,
                        it.openFinance.config.liveAutoSyncEnabled,
                        it.ledgerMode,
                    )
                }
                .distinctUntilChanged()
                .collect { (configured, liveSyncEnabled, _) ->
                    if (configured && liveSyncEnabled) {
                        runCatching { OpenFinanceSyncWorker.schedulePeriodicSync(applicationContext) }
                        automaticDetectionService?.requestApplicationNotificationPermission()
                    }
                    runCatching { automaticDetectionService?.refresh() }
                }
        }
        runCatching {
            com.samluiz.gyst.android.notifications.FinancialReminderWorker.schedulePeriodicChecks(applicationContext)
        }
        handleLaunchIntent(intent)
        setContent {
            GystRoot()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        runCatching {
            com.samluiz.gyst.android.notifications.FinancialReminderWorker.schedulePeriodicChecks(applicationContext)
        }
        handleLaunchIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        automaticDetectionService?.bindApplicationNotificationPermissionRequester(
            requester = { permission -> notificationPermissionLauncher.launch(permission) },
            shouldShowRationale = {
                shouldShowRequestPermissionRationale(
                    com.samluiz.gyst.android.detection.AndroidDetectionPermissionGateway.POST_NOTIFICATIONS_PERMISSION,
                )
            },
        )
        lifecycleScope.launch(Dispatchers.Default) { automaticDetectionService?.refresh() }
    }

    override fun onResume() {
        super.onResume()
        lifecycleScope.launch(Dispatchers.Default) { imageImportService.recoverPendingSources() }
        lifecycleScope.launch(Dispatchers.Default) {
            runCatching { openFinanceSyncService?.syncIfLiveEnabled() }
        }
    }

    override fun onStop() {
        automaticDetectionService?.bindApplicationNotificationPermissionRequester(null, null)
        super.onStop()
    }

    private fun handleLaunchIntent(intent: Intent?) {
        TransactionSuggestionDeepLink.parse(intent)?.let(appNavigator::reviewSuggestion)
        OpenFinanceActivityDeepLink.parse(intent)?.let { link ->
            appNavigator.openTransactionDetail(
                kind = link.kind,
                targetId = link.targetId,
                occurredAt = link.occurredAt,
            )
        }
        com.samluiz.gyst.android.notifications.FinancialReminderDeepLink.parseTargetTab(intent)?.let { rawTab ->
            val tab =
                when (rawTab.uppercase()) {
                    "EXPENSES" -> com.samluiz.gyst.presentation.MainTab.EXPENSES
                    "PLANNING" -> com.samluiz.gyst.presentation.MainTab.PLANNING
                    "PROFILE" -> com.samluiz.gyst.presentation.MainTab.PROFILE
                    else -> com.samluiz.gyst.presentation.MainTab.SUMMARY
                }
            appNavigator.selectTab(tab)
        }
    }
}
