package com.samluiz.gyst.domain.openfinance

import kotlinx.datetime.LocalDate

interface OpenFinanceProvider {
    val id: OpenFinanceProviderId

    suspend fun authenticate(
        clientId: String,
        clientSecret: String,
    ): String

    suspend fun fetchItem(
        apiKey: String,
        itemId: String,
    ): OpenFinanceItemInfo

    suspend fun fetchAccounts(
        apiKey: String,
        item: OpenFinanceItemInfo,
    ): List<OpenFinanceAccount>

    suspend fun fetchTransactions(
        apiKey: String,
        account: OpenFinanceAccount,
        fromDate: LocalDate?,
        toDate: LocalDate,
    ): List<OpenFinanceTransaction>

    /** Best-effort trigger to refresh an item upstream; implementations may no-op on rate limit. */
    suspend fun requestItemRefresh(
        apiKey: String,
        itemId: String,
    ) = Unit

    /** Best-effort fetch of Pluggy investments (`GET /investments?itemId=...`) for savings/patrimony tracking. */
    suspend fun fetchInvestments(
        apiKey: String,
        item: OpenFinanceItemInfo,
    ): List<OpenFinanceInvestment> = emptyList()

    /** Best-effort fetch of credit card bills (`GET /bills?accountId=...`) for real invoice dates & totals. */
    suspend fun fetchCreditBills(
        apiKey: String,
        account: OpenFinanceAccount,
    ): List<OpenFinanceCreditBill> = emptyList()
}

class OpenFinanceProviderException(
    val code: OpenFinanceErrorCode,
    override val message: String,
) : Exception(message)
