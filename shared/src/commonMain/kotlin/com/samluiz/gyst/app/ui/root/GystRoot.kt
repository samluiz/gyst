package com.samluiz.gyst.app

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.AutoGraph
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CreditCardOff
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Savings
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.samluiz.gyst.domain.model.FinancialCycle
import com.samluiz.gyst.domain.openfinance.OpenFinanceSyncService
import com.samluiz.gyst.domain.service.AppUpdateState
import com.samluiz.gyst.domain.service.AutomaticTransactionDetectionService
import com.samluiz.gyst.domain.service.GoogleSyncErrorCode
import com.samluiz.gyst.domain.service.GoogleSyncState
import com.samluiz.gyst.domain.service.ImageImportService
import com.samluiz.gyst.domain.service.StatementImportService
import com.samluiz.gyst.domain.service.SyncSource
import com.samluiz.gyst.presentation.AppDestination
import com.samluiz.gyst.presentation.AppNavigator
import com.samluiz.gyst.presentation.MainStore
import com.samluiz.gyst.presentation.MainTab
import com.samluiz.gyst.presentation.PlanningSection
import kotlinx.coroutines.delay
import org.koin.compose.koinInject

private data class NavDestination(
    val screen: MainTab,
    val label: String,
    val icon: ImageVector,
)

@Composable
fun GystRoot() {
    val store: MainStore = koinInject()
    val navigator: AppNavigator = koinInject()
    val imageImportService: ImageImportService = koinInject()
    val statementImportService: StatementImportService = koinInject()
    val advisorAttachmentPicker: com.samluiz.gyst.domain.service.AdvisorAttachmentPickerService =
        org.koin.compose.getKoin().getOrNull() ?: com.samluiz.gyst.domain.service.UnsupportedAdvisorAttachmentPickerService
    val openFinanceSyncService: OpenFinanceSyncService = koinInject()
    val automaticDetectionService: AutomaticTransactionDetectionService = koinInject()
    val state by store.state.collectAsState()
    val navigation by navigator.state.collectAsState()
    val imageImportState by imageImportService.state.collectAsState()
    val statementImportState by statementImportService.state.collectAsState()
    val automaticDetectionState by automaticDetectionService.state.collectAsState()
    val s = rememberStrings(state.language)
    val screen = navigation.selectedTab
    val isFullScreenDestination =
        navigation.destination is AppDestination.ImageImport ||
            navigation.destination is AppDestination.StatementImport ||
            navigation.destination is AppDestination.OpenFinance ||
            navigation.destination is AppDestination.DetectionSettings ||
            navigation.destination is AppDestination.PendingSuggestions ||
            navigation.destination is AppDestination.SuggestionReview
    var despesasSectionIndex by rememberSaveable { mutableStateOf(0) }
    var pendingExpensesCardFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var sidebarCollapsed by rememberSaveable { mutableStateOf(false) }
    val quickAddDialogs = remember { ExpenseDialogState() }
    val density = LocalDensity.current
    val isKeyboardVisible = WindowInsets.ime.getBottom(density) > 0

    GystTheme(themeMode = state.themeMode) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
        ) {
            LaunchedEffect(Unit) { store.bootstrap() }
            LaunchedEffect(navigation.pendingQuickAdd) {
                if (navigation.pendingQuickAdd) {
                    quickAddDialogs.showAddExpenseDialog = true
                    navigator.consumePendingQuickAdd()
                }
            }
            LaunchedEffect(navigation.pendingTransactionDetail, state.cycleConfig) {
                val pending = navigation.pendingTransactionDetail ?: return@LaunchedEffect
                pending.occurredAt?.let { date ->
                    val targetMonth = FinancialCycle.cycleMonthForDate(date, state.cycleConfig)
                    if (targetMonth != state.currentMonth) {
                        store.selectMonth(targetMonth)
                    }
                }
            }

            if (state.showOnboarding && !state.isLoading) {
                OnboardingScreen(
                    s = s,
                    currentMonth = state.currentMonth,
                    initialCycleConfig = state.cycleConfig,
                    initialLedgerMode = state.ledgerMode,
                    onSkip = store::dismissOnboarding,
                    onComplete = { cycleMode, customDay, ledgerMode, openPluggyAfter ->
                        store.completeOnboarding(cycleMode, customDay, ledgerMode)
                        if (openPluggyAfter) {
                            navigator.navigate(AppDestination.OpenFinance(showGuideInitially = true))
                        }
                    },
                )
                return@Surface
            }

            BoxWithConstraints(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background),
            ) {
                val useSideRail = maxWidth >= 840.dp
                val canExpandSidebar = maxWidth >= 1040.dp
                val isSidebarExpanded = canExpandSidebar && !sidebarCollapsed
                Scaffold(
                    modifier = Modifier.fillMaxSize().imePadding(),
                    containerColor = Color.Transparent,
                    bottomBar = {
                        if (!useSideRail && !isKeyboardVisible && !isFullScreenDestination) {
                            BottomNav(
                                s = s,
                                selected = screen,
                                onSelect = navigator::selectTab,
                            )
                        }
                    },
                ) { innerPadding ->
                    Row(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .padding(innerPadding)
                                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
                    ) {
                        if (useSideRail && !isFullScreenDestination) {
                            SideNavRail(
                                s = s,
                                selected = screen,
                                onSelect = navigator::selectTab,
                                expanded = isSidebarExpanded,
                                canToggle = canExpandSidebar,
                                onToggleExpanded = { sidebarCollapsed = !sidebarCollapsed },
                            )
                        }
                        Box(
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            contentAlignment = Alignment.TopCenter,
                        ) {
                            Column(
                                modifier =
                                    Modifier
                                        .fillMaxSize()
                                        .widthIn(max = 1120.dp)
                                        .padding(start = 18.dp, end = 18.dp, top = 4.dp, bottom = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                state.errorMessage?.let { error ->
                                    PanelCard(title = s.errorTitle, icon = Icons.Default.CreditCardOff) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                error,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.error,
                                                modifier = Modifier.weight(1f),
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            IconCompactButton(
                                                onClick = store::clearError,
                                                icon = Icons.Default.Close,
                                                contentDescription = s.close,
                                                compact = true,
                                            )
                                        }
                                    }
                                }

                                state.infoMessage?.let { info ->
                                    PanelCard(title = "Info", icon = Icons.Default.Info) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                info,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.weight(1f),
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            IconCompactButton(
                                                onClick = store::clearInfo,
                                                icon = Icons.Default.Close,
                                                contentDescription = s.close,
                                                compact = true,
                                            )
                                        }
                                    }
                                    LaunchedEffect(info) {
                                        delay(3500)
                                        store.clearInfo()
                                    }
                                }

                                if (isFullScreenDestination) {
                                    when (val destination = navigation.destination) {
                                        is AppDestination.ImageImport ->
                                            ImageImportRoute(
                                                s = s,
                                                service = imageImportService,
                                                categories = state.categories,
                                                onBack = { navigator.back() },
                                                onConfigureProvider = navigator::openAdvisor,
                                                onImportCompleted = store::refresh,
                                            )
                                        AppDestination.StatementImport ->
                                            StatementImportRoute(
                                                s = s,
                                                service = statementImportService,
                                                categories = state.categories,
                                                creditCards = state.creditCards,
                                                onBack = { navigator.back() },
                                                onImportCompleted = store::refresh,
                                            )
                                        is AppDestination.OpenFinance ->
                                            OpenFinanceRoute(
                                                s = s,
                                                service = openFinanceSyncService,
                                                ledgerMode = state.ledgerMode,
                                                categories = state.categories,
                                                creditCards = state.creditCards,
                                                showGuideInitially = destination.showGuideInitially,
                                                onBack = { navigator.back() },
                                                onSetLedgerMode = store::setLedgerMode,
                                                onSetAutoImport = store::setOpenFinanceAutoImport,
                                                onSetLiveSync = store::setOpenFinanceLiveAutoSync,
                                                onSyncNow = {
                                                    store.syncOpenFinance(
                                                        forceRefreshUpstream = true,
                                                        fullHistory = false,
                                                        successMessage = s.openFinance.syncDoneInfo,
                                                    )
                                                },
                                                onSyncFullHistory = {
                                                    store.syncOpenFinance(
                                                        forceRefreshUpstream = true,
                                                        fullHistory = true,
                                                        successMessage = s.openFinance.syncDoneInfo,
                                                    )
                                                },
                                                onRebuildFromOpenFinance = {
                                                    store.rebuildLedgerFromOpenFinance(s.openFinance.rebuildDoneInfo)
                                                },
                                                onReclassifyHistorical = {
                                                    store.reclassifyHistoricalExpenses(s.v32.reclassifyDone)
                                                },
                                                onSetItemBrand = store::setOpenFinanceItemBrand,
                                                onImportCompleted = store::refresh,
                                            )
                                        AppDestination.DetectionSettings ->
                                            AutomaticDetectionSettingsRoute(
                                                s = s,
                                                service = automaticDetectionService,
                                                onBack = { navigator.back() },
                                                onOpenPending = {
                                                    navigator.navigate(AppDestination.PendingSuggestions)
                                                },
                                            )
                                        AppDestination.PendingSuggestions ->
                                            PendingTransactionSuggestionsRoute(
                                                s = s,
                                                service = automaticDetectionService,
                                                onBack = { navigator.back() },
                                                onReview = navigator::reviewSuggestion,
                                                onOpenSettings = {
                                                    navigator.navigate(AppDestination.DetectionSettings)
                                                },
                                            )
                                        is AppDestination.SuggestionReview ->
                                            TransactionSuggestionReviewRoute(
                                                suggestionId = destination.suggestionId,
                                                s = s,
                                                service = automaticDetectionService,
                                                categories = state.categories,
                                                onBack = {
                                                    navigator.navigate(AppDestination.PendingSuggestions)
                                                },
                                                onOpenPending = {
                                                    navigator.navigate(AppDestination.PendingSuggestions)
                                                },
                                                onApproved = store::refresh,
                                            )
                                        else -> Unit
                                    }
                                } else {
                                    val cycleRangeHint =
                                        if (state.cycleConfig.isCustomCycle) {
                                            val (start, end) =
                                                com.samluiz.gyst.domain.model.FinancialCycle.bounds(
                                                    state.currentMonth,
                                                    state.cycleConfig,
                                                )
                                            val crossYear = start.year != end.year
                                            "${formatLocalDateShort(start, s.languageCode, includeYear = crossYear)} – " +
                                                formatLocalDateShort(end, s.languageCode, includeYear = crossYear)
                                        } else {
                                            null
                                        }
                                    Header(
                                        s = s,
                                        month = capitalizeFirst(formatYearMonthHuman(state.currentMonth, s.languageCode)),
                                        cycleRangeHint = cycleRangeHint,
                                        onPrev = store::goToPreviousMonth,
                                        onNext = store::goToNextMonth,
                                        onToday = store::goToCurrentMonth,
                                        showMonthSelector = screen != MainTab.PROFILE,
                                    )

                                    AnimatedContent(targetState = screen to state.isLoading, label = "screen") { (current, loading) ->
                                        if (loading) {
                                            ScreenSkeleton(current = current)
                                        } else {
                                            when (current) {
                                                MainTab.SUMMARY ->
                                                    ResumoTab(
                                                        s = s,
                                                        state = state,
                                                        onSaveIncome = store::saveIncome,
                                                        onMarkSchedulePaid = store::markSchedulePaid,
                                                        onSyncOpenFinance = {
                                                            store.syncOpenFinance(
                                                                forceRefreshUpstream = true,
                                                                successMessage = s.openFinance.syncDoneInfo,
                                                            )
                                                        },
                                                        onOpenOpenFinance = {
                                                            navigator.navigate(AppDestination.OpenFinance())
                                                        },
                                                        onOpenReplan = {
                                                            navigator.selectTab(MainTab.PLANNING)
                                                            navigator.selectPlanningSection(PlanningSection.FUTURE)
                                                        },
                                                        onOpenCardExpenses = { cardId ->
                                                            pendingExpensesCardFilter = cardId
                                                            despesasSectionIndex = 0
                                                            navigator.selectTab(MainTab.EXPENSES)
                                                        },
                                                        onSetCardBillPartial = store::setCardBillPartial,
                                                        onUpdateSummaryLayout = store::updateSummaryLayout,
                                                        onOpenGoals = {
                                                            navigator.selectTab(MainTab.PLANNING)
                                                            navigator.selectPlanningSection(PlanningSection.GOALS)
                                                        },
                                                        onAddPlannedIncome = store::addPlannedIncome,
                                                        onAskAdvisor = { prompt ->
                                                            navigator.selectTab(MainTab.PLANNING)
                                                            navigator.selectPlanningSection(PlanningSection.ADVISOR)
                                                            if (state.advisor.isConfigured) {
                                                                store.askAdvisor(prompt, s.languageCode)
                                                            }
                                                        },
                                                        onOpenNextCycleBills = { targetMonth ->
                                                            store.selectMonth(targetMonth)
                                                            despesasSectionIndex = 0
                                                            navigator.selectTab(MainTab.EXPENSES)
                                                        },
                                                    )
                                                MainTab.EXPENSES ->
                                                    DespesasTab(
                                                        s = s,
                                                        state = state,
                                                        selectedSectionIndex = despesasSectionIndex,
                                                        onSelectedSectionChange = { despesasSectionIndex = it },
                                                        onLoadMoreExpenses = store::loadMoreExpenses,
                                                        onAddExpense = store::addExpense,
                                                        onAddPlannedExpense = store::addPlannedExpense,
                                                        onDeletePlannedExpense = store::deletePlannedExpense,
                                                        onSetCardBillPartial = store::setCardBillPartial,
                                                        onOpenNextCycleBills = { targetMonth ->
                                                            store.selectMonth(targetMonth)
                                                        },
                                                        onMarkSchedulePaid = store::markSchedulePaid,
                                                        onAddIncomeEntry = store::addIncomeEntry,
                                                        onUpdateIncomeEntry = store::updateIncomeEntry,
                                                        onDeleteIncomeEntry = store::deleteIncomeEntry,
                                                        onAddPlannedIncome = store::addPlannedIncome,
                                                        onUpdatePlannedIncome = store::updatePlannedIncome,
                                                        onUpdatePlannedIncomeForCycle = store::updatePlannedIncomeForCycle,
                                                        onMarkPlannedIncomeReceived = store::markPlannedIncomeReceived,
                                                        onDeletePlannedIncome = store::deletePlannedIncome,
                                                        onAddCreditCard = store::addCreditCard,
                                                        onAddCategory = store::addCategory,
                                                        onUpdateCategory = store::updateCategoryName,
                                                        onDeleteCategory = store::deleteCategory,
                                                        onAddSubscription = store::addSubscription,
                                                        onAddInstallment = store::addInstallment,
                                                        onUpdateExpense = store::updateExpense,
                                                        onDeleteExpense = store::deleteExpense,
                                                        onUpdateSubscription = store::updateSubscription,
                                                        onDeleteSubscription = store::deleteSubscription,
                                                        onUpdateInstallment = store::updateInstallment,
                                                        onDeleteInstallment = store::deleteInstallment,
                                                        onDuplicateExpense = store::duplicateExpense,
                                                        onDuplicateSubscription = store::duplicateSubscription,
                                                        onDuplicateInstallment = store::duplicateInstallment,
                                                        canImportFromImages = imageImportState.canSelectImages,
                                                        canImportStatements = statementImportState.isAvailable,
                                                        initialCardFilter = pendingExpensesCardFilter,
                                                        onConsumeInitialCardFilter = { pendingExpensesCardFilter = null },
                                                        pendingTransactionDetail = navigation.pendingTransactionDetail,
                                                        onConsumePendingTransactionDetail = navigator::consumePendingTransactionDetail,
                                                        onOpenImageImport = {
                                                            navigator.navigate(AppDestination.ImageImport())
                                                        },
                                                        onOpenStatementImport = {
                                                            navigator.navigate(AppDestination.StatementImport)
                                                        },
                                                        onOpenOpenFinance = {
                                                            if (state.openFinance.config.autoImportWithoutReview) {
                                                                store.syncOpenFinance(
                                                                    forceRefreshUpstream = true,
                                                                    successMessage = s.openFinance.syncDoneInfo,
                                                                )
                                                            } else {
                                                                navigator.navigate(AppDestination.OpenFinance())
                                                                store.syncOpenFinance(forceRefreshUpstream = true)
                                                            }
                                                        },
                                                        onApplyBulkRecategorization = {
                                                            store.applyBulkRecategorization(s.v3.bulkRecategorizeDone)
                                                        },
                                                        onDismissBulkRecategorization = store::dismissBulkRecategorization,
                                                        onAcceptDetectedInstallment = { candidate ->
                                                            store.acceptDetectedInstallment(
                                                                candidate,
                                                                s.v3.installmentAddedDone,
                                                            )
                                                        },
                                                        onAcceptAllDetectedInstallments = {
                                                            store.acceptAllDetectedInstallments(
                                                                s.v31.allInstallmentsAddedDone,
                                                            )
                                                        },
                                                        onDismissDetectedInstallment = store::dismissDetectedInstallment,
                                                        onIgnoreExpense = { expenseId ->
                                                            store.ignoreExpense(expenseId, s.v3.ignoreTransactionDone)
                                                        },
                                                        onIgnoreIncome = { incomeId ->
                                                            store.ignoreIncome(incomeId, s.v3.ignoreTransactionDone)
                                                        },
                                                        onToggleExpenseFixedRecurring = { expenseId ->
                                                            store.toggleExpenseAsFixedRecurring(
                                                                expenseId = expenseId,
                                                                addedMessage = s.v32.fixedRecurringAdded,
                                                                removedMessage = s.v32.fixedRecurringRemoved,
                                                            )
                                                        },
                                                        onQuickChangeExpenseCategory = store::quickChangeExpenseCategory,
                                                        onReclassifyHistorical = {
                                                            store.reclassifyHistoricalExpenses(s.v32.reclassifyDone)
                                                        },
                                                    )
                                                MainTab.PLANNING ->
                                                    PlanningTab(
                                                        s = s,
                                                        state = state,
                                                        selectedSection = navigation.planningSection,
                                                        onSelectSection = navigator::selectPlanningSection,
                                                        onConfigureAdvisor = store::configureAdvisor,
                                                        onAskAdvisor = store::askAdvisor,
                                                        onEnsureAdvisorOverview = store::ensureAdvisorOverview,
                                                        onCreateAdvisorConversation = store::createAdvisorConversation,
                                                        onSelectAdvisorConversation = store::selectAdvisorConversation,
                                                        onRenameAdvisorConversation = store::renameAdvisorConversation,
                                                        onDeleteAdvisorConversation = store::deleteAdvisorConversation,
                                                        onRetryAdvisorMessage = store::retryAdvisorMessage,
                                                        onCancelAdvisorResponse = store::cancelAdvisorResponse,
                                                        onDisconnectAdvisor = store::disconnectAdvisor,
                                                        onSwitchAdvisorProfile = store::switchAdvisorProfile,
                                                        onApplyAdvisorAction = store::applyAdvisorAction,
                                                        onFetchAdvisorModels = store::fetchAdvisorModels,
                                                        onAskAdvisorWithAttachments = { text, lang, files ->
                                                            store.askAdvisor(text, lang, files)
                                                        },
                                                        canAttachAdvisorFiles = advisorAttachmentPicker.isAvailable,
                                                        onPickAdvisorAttachment = advisorAttachmentPicker::pickAttachment,
                                                        onSaveReserve = store::saveManualReserve,
                                                        onLinkReserveToGoal = store::linkReserveToGoal,
                                                        onDeleteReserve = store::deleteReserve,
                                                        onHideSyncedReserve = { reserveId ->
                                                            store.hideSyncedReserve(reserveId, s.v32.hideSyncedReserveDone)
                                                        },
                                                        onSaveGoal = store::saveGoal,
                                                        onContributeToGoal = store::contributeToGoal,
                                                        onDeleteGoal = store::deleteGoal,
                                                        onAcceptDetectedRecurringBill = { bill ->
                                                            store.acceptDetectedRecurringBill(
                                                                bill,
                                                                s.v31.recurringTrackedDone,
                                                            )
                                                        },
                                                        onDismissDetectedRecurringBill = store::dismissDetectedRecurringBill,
                                                        onSetVariableBudgetTarget = store::setVariableBudgetTarget,
                                                    )
                                                MainTab.PROFILE ->
                                                    ProfileTab(
                                                        s,
                                                        state,
                                                        automaticDetectionState = automaticDetectionState,
                                                        onSetLanguage = store::setLanguage,
                                                        onSetTheme = store::setThemeMode,
                                                        onSetFinancialCycle = { mode, day, confirmation ->
                                                            store.setFinancialCycle(mode, day, confirmation)
                                                        },
                                                        onSetIncludeRefundsAsIncome = store::setIncludeRefundsAsIncome,
                                                        onCheckForUpdates = store::checkForUpdates,
                                                        onStartUpdate = store::startUpdate,
                                                        onSignInGoogle = store::signInGoogle,
                                                        onSignOutGoogle = store::signOutGoogle,
                                                        onSyncGoogleDrive = store::syncGoogleDrive,
                                                        onSetGoogleDriveAutoSync = store::setGoogleDriveAutoSync,
                                                        onResolveGoogleDriveConflict = store::resolveGoogleDriveConflict,
                                                        onRestoreGoogleDrive = store::restoreFromGoogleDrive,
                                                        onSetEncryptedConfigBackupEnabled = store::setEncryptedConfigBackupEnabled,
                                                        onBackupEncryptedConfig = { passphrase ->
                                                            store.backupEncryptedConfig(
                                                                passphrase = passphrase,
                                                                successMessage = s.encryptedConfigBackup.backupSuccess,
                                                                errorMessage = s.encryptedConfigBackup.errorGeneric,
                                                            )
                                                        },
                                                        onRestoreEncryptedConfig = { passphrase ->
                                                            store.restoreEncryptedConfig(
                                                                passphrase = passphrase,
                                                                successMessage = s.encryptedConfigBackup.restoreSuccess,
                                                                wrongPassphraseMessage = s.encryptedConfigBackup.wrongPassphrase,
                                                                notFoundMessage = s.encryptedConfigBackup.notFound,
                                                                errorMessage = s.encryptedConfigBackup.errorGeneric,
                                                            )
                                                        },
                                                        onSyncGoogleSheets = {
                                                            store.syncGoogleSheets(
                                                                languageCode = s.languageCode,
                                                                successMessage = s.googleSheets.syncedDone,
                                                            )
                                                        },
                                                        onSetGoogleSheetsAutoSync = store::setGoogleSheetsAutoSync,
                                                        onOpenOpenFinance = {
                                                            navigator.navigate(AppDestination.OpenFinance())
                                                        },
                                                        onSetLedgerMode = store::setLedgerMode,
                                                        onSyncOpenFinance = {
                                                            if (state.openFinance.config.autoImportWithoutReview) {
                                                                store.syncOpenFinance(
                                                                    forceRefreshUpstream = true,
                                                                    successMessage = s.openFinance.syncDoneInfo,
                                                                )
                                                            } else {
                                                                navigator.navigate(AppDestination.OpenFinance())
                                                                store.syncOpenFinance(forceRefreshUpstream = true)
                                                            }
                                                        },
                                                        onSetOpenFinanceAutoImport = store::setOpenFinanceAutoImport,
                                                        onSetOpenFinanceLiveSync = store::setOpenFinanceLiveAutoSync,
                                                        onResetLocalData = store::resetLocalData,
                                                        onExportCsv = {
                                                            store.exportCurrentMonthCsv(s.replan.exportCsvDone)
                                                        },
                                                        onOpenAdvisor = navigator::openAdvisor,
                                                        onOpenAutomaticDetectionSettings = {
                                                            navigator.navigate(AppDestination.DetectionSettings)
                                                        },
                                                        onOpenPendingSuggestions = {
                                                            navigator.navigate(AppDestination.PendingSuggestions)
                                                        },
                                                        onOpenPluggyGuide = {
                                                            navigator.navigate(AppDestination.OpenFinance(showGuideInitially = true))
                                                        },
                                                        onReopenOnboarding = store::reopenOnboarding,
                                                        onUpdateNotificationPreferences = store::updateNotificationPreferences,
                                                        onSendTestNotification = {
                                                            store.sendTestNotification(
                                                                title = s.v38.notificationsTestTitle,
                                                                body = s.v38.notificationsTestBody,
                                                                successMessage = s.v38.notificationsTestSent,
                                                                failureMessage = s.v38.notificationsTestFailed,
                                                            )
                                                        },
                                                        onRequestNotificationPermission = {
                                                            automaticDetectionService.requestApplicationNotificationPermission()
                                                        },
                                                    )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (quickAddDialogs.showAddExpenseDialog || quickAddDialogs.showAddCreditCardDialog) {
                    ExpenseDialogs(
                        s = s,
                        state = state,
                        dialogs = quickAddDialogs,
                        onAddExpense = store::addExpense,
                        onAddIncomeEntry = store::addIncomeEntry,
                        onUpdateIncomeEntry = store::updateIncomeEntry,
                        onAddCreditCard = store::addCreditCard,
                        onAddCategory = store::addCategory,
                        onUpdateCategory = store::updateCategoryName,
                        onDeleteCategory = store::deleteCategory,
                        onAddSubscription = store::addSubscription,
                        onAddInstallment = store::addInstallment,
                        onUpdateExpense = store::updateExpense,
                        onUpdateSubscription = store::updateSubscription,
                        onUpdateInstallment = store::updateInstallment,
                    )
                }

                state.blockingMessage?.let { message ->
                    Box(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.35f))
                                .pointerInput(Unit) {},
                        contentAlignment = Alignment.Center,
                    ) {
                        Card(
                            shape = RoundedCornerShape(8.dp),
                            colors =
                                CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.98f),
                                ),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.22f)),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                )
                                Text(
                                    text = blockingMessageLabel(message, s),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun Header(
    s: AppStrings,
    month: String,
    cycleRangeHint: String? = null,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onToday: () -> Unit,
    showMonthSelector: Boolean,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 38.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GystBrandLockup(markSize = 28.dp, fontSize = 18.sp, letterSpacing = 3.sp)
            Column(
                modifier = Modifier.alpha(if (showMonthSelector) 1f else 0f),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconCompactButton(
                        onClick = { if (showMonthSelector) onPrev() },
                        icon = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "previous",
                        enabled = showMonthSelector,
                        compact = true,
                        subtle = true,
                    )
                    Text(
                        month,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                    CompactPrimaryButton(
                        text = s.currentMonth,
                        compact = true,
                        subtle = true,
                        squared = true,
                        enabled = showMonthSelector,
                        onClick = { if (showMonthSelector) onToday() },
                    )
                    IconCompactButton(
                        onClick = { if (showMonthSelector) onNext() },
                        icon = Icons.AutoMirrored.Filled.ArrowForward,
                        contentDescription = "next",
                        enabled = showMonthSelector,
                        compact = true,
                        subtle = true,
                    )
                }
                if (showMonthSelector && cycleRangeHint != null) {
                    Text(
                        text = cycleRangeHint,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        HairlineDivider()
    }
}

@Composable
private fun ScreenSkeleton(current: MainTab) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            PanelCard(
                title =
                    when (current) {
                        MainTab.SUMMARY -> " "
                        MainTab.EXPENSES -> " "
                        MainTab.PLANNING -> " "
                        MainTab.PROFILE -> " "
                    },
            ) {
                SkeletonLine(width = 0.42f)
                SkeletonLine(width = 0.78f)
                SkeletonLine(width = 0.64f)
            }
        }
        item {
            PanelCard(title = " ") {
                SkeletonLine(width = 0.92f)
                SkeletonLine(width = 0.86f)
                SkeletonLine(width = 0.73f)
                SkeletonLine(width = 0.55f)
            }
        }
        item {
            PanelCard(title = " ") {
                SkeletonLine(width = 0.88f)
                SkeletonLine(width = 0.60f)
                SkeletonLine(width = 0.82f)
            }
        }
    }
}

@Composable
private fun SkeletonLine(width: Float) {
    Box(
        modifier =
            Modifier
                .fillMaxWidth(width.coerceIn(0.15f, 1f))
                .height(12.dp)
                .background(
                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.48f),
                    RoundedCornerShape(7.dp),
                ),
    )
}

@Composable
internal fun SideNavRail(
    s: AppStrings,
    selected: MainTab,
    onSelect: (MainTab) -> Unit,
    expanded: Boolean = false,
    canToggle: Boolean = false,
    onToggleExpanded: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val palette = LocalGystPalette.current
    val destinations =
        listOf(
            NavDestination(MainTab.SUMMARY, s.tabSummary, Icons.Default.AutoGraph),
            NavDestination(MainTab.EXPENSES, s.tabExpenses, Icons.AutoMirrored.Filled.ReceiptLong),
            NavDestination(MainTab.PLANNING, s.tabPlanning, Icons.Default.Savings),
            NavDestination(MainTab.PROFILE, s.profile, Icons.Default.Person),
        )
    Row(modifier = modifier.fillMaxHeight()) {
        if (expanded) {
            Column(
                modifier =
                    Modifier
                        .fillMaxHeight()
                        .width(220.dp)
                        .background(MaterialTheme.colorScheme.surface)
                        .padding(horizontal = 14.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 6.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    GystBrandLockup(markSize = 26.dp, fontSize = 16.sp, letterSpacing = 3.sp)
                    if (canToggle) {
                        IconCompactButton(
                            onClick = onToggleExpanded,
                            icon = Icons.Default.ChevronLeft,
                            contentDescription = "Collapse sidebar",
                            compact = true,
                        )
                    }
                }
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 6.dp)
                            .height(1.dp)
                            .background(palette.hairline),
                )
                destinations.forEach { destination ->
                    val isSelected = selected == destination.screen
                    Surface(
                        onClick = { onSelect(destination.screen) },
                        shape = RoundedCornerShape(10.dp),
                        color =
                            if (isSelected) {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                            } else {
                                Color.Transparent
                            },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(
                                imageVector = destination.icon,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint =
                                    if (isSelected) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f)
                                    },
                            )
                            Text(
                                text = destination.label,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                color =
                                    if (isSelected) {
                                        MaterialTheme.colorScheme.onSurface
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.86f)
                                    },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        } else {
            NavigationRail(
                modifier = Modifier.fillMaxHeight(),
                containerColor = MaterialTheme.colorScheme.surface,
                header =
                    if (canToggle) {
                        {
                            Box(modifier = Modifier.padding(top = 12.dp, bottom = 4.dp)) {
                                IconCompactButton(
                                    onClick = onToggleExpanded,
                                    icon = Icons.Default.ChevronRight,
                                    contentDescription = "Expand sidebar",
                                    compact = true,
                                )
                            }
                        }
                    } else {
                        null
                    },
            ) {
                destinations.forEach { destination ->
                    val isSelected = selected == destination.screen
                    NavigationRailItem(
                        selected = isSelected,
                        onClick = { onSelect(destination.screen) },
                        colors =
                            NavigationRailItemDefaults.colors(
                                selectedIconColor = MaterialTheme.colorScheme.primary,
                                selectedTextColor = MaterialTheme.colorScheme.onSurface,
                                indicatorColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                                unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                                unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                            ),
                        icon = { Icon(destination.icon, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        label = {
                            Text(
                                destination.label,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                    )
                }
            }
        }
        Box(
            modifier =
                Modifier
                    .fillMaxHeight()
                    .width(1.dp)
                    .background(palette.hairline),
        )
    }
}

@Composable
internal fun BottomNav(
    s: AppStrings,
    selected: MainTab,
    onSelect: (MainTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalGystPalette.current
    val destinations =
        listOf(
            NavDestination(MainTab.SUMMARY, s.tabSummary, Icons.Default.AutoGraph),
            NavDestination(MainTab.EXPENSES, s.tabExpenses, Icons.AutoMirrored.Filled.ReceiptLong),
            NavDestination(MainTab.PLANNING, s.tabPlanning, Icons.Default.Savings),
            NavDestination(MainTab.PROFILE, s.profile, Icons.Default.Person),
        )

    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)),
    ) {
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(palette.hairline),
        )
        NavigationBar(
            modifier = Modifier.fillMaxWidth(),
            containerColor = MaterialTheme.colorScheme.surface,
            tonalElevation = 0.dp,
        ) {
            destinations.forEach { destination ->
                val isSelected = selected == destination.screen
                val activeProgress by
                    animateFloatAsState(
                        targetValue = if (isSelected) 1f else 0f,
                        animationSpec = tween(durationMillis = 220),
                        label = "nav-active-${destination.screen}",
                    )
                NavigationBarItem(
                    selected = isSelected,
                    onClick = { onSelect(destination.screen) },
                    colors =
                        NavigationBarItemDefaults.colors(
                            selectedIconColor = MaterialTheme.colorScheme.primary,
                            selectedTextColor = MaterialTheme.colorScheme.onSurface,
                            indicatorColor = Color.Transparent,
                            unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                            unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                        ),
                    icon = {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(
                                modifier =
                                    Modifier
                                        .width(24.dp)
                                        .height(2.dp)
                                        .graphicsLayer {
                                            scaleX = activeProgress
                                            alpha = activeProgress
                                        }.background(
                                            MaterialTheme.colorScheme.primary,
                                            RoundedCornerShape(2.dp),
                                        ),
                            )
                            Icon(
                                destination.icon,
                                contentDescription = null,
                                modifier =
                                    Modifier
                                        .padding(top = 6.dp)
                                        .size(18.dp)
                                        .graphicsLayer {
                                            scaleX = 1f + (activeProgress * 0.06f)
                                            scaleY = 1f + (activeProgress * 0.06f)
                                        },
                            )
                        }
                    },
                    label = {
                        Text(
                            destination.label,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                )
            }
        }
    }
}

@Composable
internal fun syncSourceLabel(
    source: SyncSource,
    s: AppStrings,
): String =
    when (source) {
        SyncSource.LOCAL_TO_CLOUD -> s.syncSourceLocalToCloud
        SyncSource.CLOUD_TO_LOCAL -> s.syncSourceCloudToLocal
    }

private fun blockingMessageLabel(
    token: String,
    s: AppStrings,
): String =
    when (token) {
        "sync.restore.applying" -> s.applyingBackup
        "sync.reload.applying" -> s.applyingData
        else -> token.ifBlank { s.applyingBackup }
    }

internal fun googleFeedbackLabel(
    google: GoogleSyncState,
    s: AppStrings,
): String? =
    when {
        google.isAuthInProgress -> s.signingInGoogle
        google.isSyncing -> s.syncInProgress
        google.hadSyncConflict && google.lastSyncSource == SyncSource.CLOUD_TO_LOCAL -> s.syncConflictApplied
        google.lastSyncSource == SyncSource.LOCAL_TO_CLOUD -> s.syncUploaded
        google.lastSyncSource == SyncSource.CLOUD_TO_LOCAL -> s.restoreApplied
        else -> null
    }

internal fun googleErrorLabel(
    google: GoogleSyncState,
    s: AppStrings,
): String? {
    val mapped =
        when (google.lastErrorCode) {
            GoogleSyncErrorCode.OAUTH_NOT_CONFIGURED -> s.syncErrorOauthConfig
            GoogleSyncErrorCode.SIGN_IN_UNAVAILABLE -> s.syncErrorSignInUnavailable
            GoogleSyncErrorCode.SIGN_IN_CONFIG_MISMATCH -> s.syncErrorSignInConfigMismatch
            GoogleSyncErrorCode.SIGN_IN_CANCELED -> s.syncErrorSignInCanceled
            GoogleSyncErrorCode.SIGN_IN_FAILED -> s.syncErrorGeneric
            GoogleSyncErrorCode.SESSION_EXPIRED -> s.syncErrorSessionExpired
            GoogleSyncErrorCode.ACCOUNT_NOT_AUTHENTICATED -> s.syncErrorAccountNotAuthenticated
            GoogleSyncErrorCode.ACCESS_TOKEN_FAILED -> s.syncErrorSessionExpired
            GoogleSyncErrorCode.BACKUP_NOT_FOUND -> s.syncErrorBackupNotFound
            GoogleSyncErrorCode.LOCAL_DATA_MISSING -> s.syncErrorGeneric
            GoogleSyncErrorCode.INVALID_BACKUP -> s.syncErrorInvalidBackup
            GoogleSyncErrorCode.NETWORK -> s.syncErrorNetwork
            GoogleSyncErrorCode.API -> s.syncErrorApi
            GoogleSyncErrorCode.RESTORE_CANCELED -> null
            GoogleSyncErrorCode.SYNC_FAILED -> s.syncErrorGeneric
            GoogleSyncErrorCode.RESTORE_FAILED -> s.syncErrorGeneric
            GoogleSyncErrorCode.UNKNOWN, null -> null
        }
    return mapped ?: google.lastError
}

@Composable
internal fun appUpdateStatusVisual(
    update: AppUpdateState,
    s: AppStrings,
): SyncBadgeVisual {
    return when {
        !update.isAvailable ->
            SyncBadgeVisual(
                label = s.updateStatusUnavailable,
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.40f),
                borderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.22f),
                dotColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
            )
        update.isChecking ->
            SyncBadgeVisual(
                label = s.updateStatusChecking,
                containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.38f),
                borderColor = MaterialTheme.colorScheme.secondary.copy(alpha = 0.28f),
                dotColor = MaterialTheme.colorScheme.secondary,
            )
        update.isUpdateAvailable ->
            SyncBadgeVisual(
                label = s.updateStatusAvailable,
                containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
                borderColor = MaterialTheme.colorScheme.error.copy(alpha = 0.34f),
                dotColor = MaterialTheme.colorScheme.error,
            )
        else ->
            SyncBadgeVisual(
                label = s.updateStatusCurrent,
                containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
                borderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.30f),
                dotColor = MaterialTheme.colorScheme.primary,
            )
    }
}

internal data class SyncBadgeVisual(
    val label: String,
    val containerColor: Color,
    val borderColor: Color,
    val dotColor: Color,
)

internal fun capitalizeFirst(value: String): String {
    return value.replaceFirstChar { ch ->
        if (ch.isLowerCase()) ch.titlecase() else ch.toString()
    }
}
