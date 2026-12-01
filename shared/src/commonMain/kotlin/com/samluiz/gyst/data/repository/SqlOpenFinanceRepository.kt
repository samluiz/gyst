package com.samluiz.gyst.data.repository

import com.samluiz.gyst.domain.openfinance.OpenFinanceProviderId
import com.samluiz.gyst.domain.openfinance.OpenFinanceRepository
import kotlin.time.Instant

class SqlOpenFinanceRepository(
    private val holder: DatabaseHolder,
) : OpenFinanceRepository {
    override suspend fun listImportedExternalIds(provider: OpenFinanceProviderId): Set<String> =
        holder.withDatabase { db ->
            db.financeQueries
                .selectOpenFinanceImportedIdsByProvider(provider.wireId)
                .executeAsList()
                .toSet()
        }

    override suspend fun recordImportedTransaction(
        externalId: String,
        provider: OpenFinanceProviderId,
        accountId: String,
        targetKind: String,
        targetId: String,
        importedAt: Instant,
    ) {
        holder.withDatabase { db ->
            db.financeQueries.insertOpenFinanceImportedTx(
                external_id = externalId,
                provider_id = provider.wireId,
                account_id = accountId,
                target_kind = targetKind,
                target_id = targetId,
                imported_at = importedAt.toString(),
            )
        }
    }

    override suspend fun clearLedgerForOpenFinanceRebuild() {
        holder.withDatabase { db ->
            val q = db.financeQueries
            db.transaction {
                q.deleteAllOpenFinanceImportedTx()
                q.deleteAllExpenseOrigins()
                q.deleteAllExpenses()
                q.deleteAllIncomeEntries()
                q.deleteAllRecurringExpenseSeries()
                q.resetAllScheduleItemsToDue()
            }
        }
    }
}
