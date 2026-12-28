package com.samluiz.gyst.app

import androidx.compose.runtime.Composable

@Composable
internal actual fun rememberBankAppLauncher(): BankAppLauncher = NoOpBankAppLauncher
