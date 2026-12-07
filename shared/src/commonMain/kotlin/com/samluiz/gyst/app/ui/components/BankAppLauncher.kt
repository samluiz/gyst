package com.samluiz.gyst.app

import androidx.compose.runtime.Composable

internal interface BankAppLauncher {
    fun canLaunch(packageNames: List<String>): Boolean

    fun launch(packageNames: List<String>): Boolean
}

internal object NoOpBankAppLauncher : BankAppLauncher {
    override fun canLaunch(packageNames: List<String>): Boolean = false

    override fun launch(packageNames: List<String>): Boolean = false
}

@Composable
internal expect fun rememberBankAppLauncher(): BankAppLauncher
