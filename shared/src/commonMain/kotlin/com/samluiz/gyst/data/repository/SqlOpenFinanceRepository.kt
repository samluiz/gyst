package com.samluiz.gyst.data.repository

import com.samluiz.gyst.db.Open_finance_entity_metadata
import com.samluiz.gyst.domain.model.YearMonth
import com.samluiz.gyst.domain.openfinance.OpenFinanceEntityKind
import com.samluiz.gyst.domain.openfinance.OpenFinanceEntityMetadata
import com.samluiz.gyst.domain.openfinance.OpenFinanceImportedRecord
import com.samluiz.gyst.domain.openfinance.OpenFinanceProviderId
import com.samluiz.gyst.domain.openfinance.OpenFinanceRepository
import kotlinx.datetime.LocalDate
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

    override suspend fun listImportedTargetsByProvider(provider: OpenFinanceProviderId): Map<String, Pair<String, String>> =
        holder.withDatabase { db ->
            db.financeQueries
                .selectOpenFinanceImportedTargetsByProvider(provider.wireId)
                .executeAsList()
                .associate { row -> row.external_id to (row.target_kind to row.target_id) }
        }

    override suspend fun listImportedRecordsByProvider(provider: OpenFinanceProviderId): List<OpenFinanceImportedRecord> =
        holder.withDatabase { db ->
            db.financeQueries
                .selectOpenFinanceImportedRecordsByProvider(provider.wireId)
                .executeAsList()
                .map { row ->
                    OpenFinanceImportedRecord(
                        externalId = row.external_id,
                        accountId = row.account_id,
                        targetKind = row.target_kind,
                        targetId = row.target_id,
                    )
                }
        }

    override suspend fun deleteImportedTransaction(externalId: String) {
        holder.withDatabase { db ->
            db.financeQueries.deleteOpenFinanceImportedTxByExternalId(externalId)
        }
    }

    override suspend fun deleteImportedTransactionByTarget(
        targetKind: String,
        targetId: String,
    ) {
        holder.withDatabase { db ->
            db.financeQueries.deleteOpenFinanceImportedTxByTarget(targetKind, targetId)
        }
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

    override suspend fun upsertEntityMetadata(metadata: OpenFinanceEntityMetadata) {
        holder.withDatabase { db ->
            db.financeQueries.upsertOpenFinanceEntityMetadata(
                entity_kind = metadata.entityKind.name,
                entity_id = metadata.entityId,
                external_id = metadata.externalId,
                institution_name = metadata.institutionName,
                account_name = metadata.accountName,
                account_number = metadata.accountNumber,
                operation_type = metadata.operationType,
                description_raw = metadata.descriptionRaw,
                provider_category = metadata.providerCategory,
                merchant_name = metadata.merchantName,
                merchant_business_name = metadata.merchantBusinessName,
                merchant_cnpj = metadata.merchantCnpj,
                merchant_cnae = metadata.merchantCnae,
                counterparty_name = metadata.counterpartyName,
                counterparty_document = metadata.counterpartyDocument,
                counterparty_bank = metadata.counterpartyBank,
                card_last_digits = metadata.cardLastDigits,
                installment_number = metadata.installmentNumber?.toLong(),
                total_installments = metadata.totalInstallments?.toLong(),
                total_purchase_cents = metadata.totalPurchaseCents,
                purchase_date = metadata.purchaseDate?.toString(),
                bill_id = metadata.billId,
                payee_mcc = metadata.payeeMcc?.toLong(),
                bill_forecast_month = metadata.billForecastMonth?.toString(),
                transaction_date_time = metadata.transactionDateTime,
                payment_type = metadata.paymentType,
                fee_type = metadata.feeType,
                installment_group_key = metadata.installmentGroupKey,
                investment_code = metadata.investmentCode,
                investment_isin = metadata.investmentIsin,
                investment_issuer = metadata.investmentIssuer,
                investment_rate = metadata.investmentRate,
                investment_gross_cents = metadata.investmentGrossCents,
                investment_profit_cents = metadata.investmentProfitCents,
                investment_taxes_cents = metadata.investmentTaxesCents,
                investment_due_date = metadata.investmentDueDate?.toString(),
                synced_at = metadata.syncedAtIso,
            )
        }
    }

    override suspend fun listAllEntityMetadata(): List<OpenFinanceEntityMetadata> =
        holder.withDatabase { db ->
            db.financeQueries.selectAllOpenFinanceEntityMetadata().executeAsList().map(::mapMetadataRow)
        }

    override suspend fun findEntityMetadata(
        kind: OpenFinanceEntityKind,
        entityId: String,
    ): OpenFinanceEntityMetadata? =
        holder.withDatabase { db ->
            db.financeQueries
                .selectOpenFinanceEntityMetadata(kind.name, entityId)
                .executeAsOneOrNull()
                ?.let(::mapMetadataRow)
        }

    override suspend fun clearLedgerForOpenFinanceRebuild(
        resetScheduleFromDate: LocalDate?,
        paidAtIso: String,
    ) {
        holder.withDatabase { db ->
            val q = db.financeQueries
            db.transaction {
                q.deleteAllOpenFinanceImportedTx()
                q.deleteOpenFinanceEntityMetadataByKinds()
                q.deleteAllExpenseOrigins()
                q.deleteAllExpenses()
                q.deleteAllIncomeEntries()
                q.deleteAllRecurringExpenseSeries()
                if (resetScheduleFromDate != null) {
                    val boundary = resetScheduleFromDate.toString()
                    q.markPastScheduleItemsPaidBeforeDate(paidAtIso.ifBlank { boundary }, boundary)
                    q.resetScheduleItemsToDueFromDate(boundary)
                } else {
                    q.resetAllScheduleItemsToDue()
                }
            }
        }
    }

    private fun mapMetadataRow(row: Open_finance_entity_metadata): OpenFinanceEntityMetadata =
        OpenFinanceEntityMetadata(
            entityKind = runCatching { OpenFinanceEntityKind.valueOf(row.entity_kind) }.getOrDefault(OpenFinanceEntityKind.EXPENSE),
            entityId = row.entity_id,
            externalId = row.external_id,
            institutionName = row.institution_name,
            accountName = row.account_name,
            accountNumber = row.account_number,
            operationType = row.operation_type,
            descriptionRaw = row.description_raw,
            providerCategory = row.provider_category,
            merchantName = row.merchant_name,
            merchantBusinessName = row.merchant_business_name,
            merchantCnpj = row.merchant_cnpj,
            merchantCnae = row.merchant_cnae,
            counterpartyName = row.counterparty_name,
            counterpartyDocument = row.counterparty_document,
            counterpartyBank = row.counterparty_bank,
            cardLastDigits = row.card_last_digits,
            installmentNumber = row.installment_number?.toInt(),
            totalInstallments = row.total_installments?.toInt(),
            totalPurchaseCents = row.total_purchase_cents,
            purchaseDate = row.purchase_date?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
            billId = row.bill_id,
            payeeMcc = row.payee_mcc?.toInt(),
            billForecastMonth = row.bill_forecast_month?.let { runCatching { YearMonth.parse(it) }.getOrNull() },
            transactionDateTime = row.transaction_date_time,
            paymentType = row.payment_type,
            feeType = row.fee_type,
            installmentGroupKey = row.installment_group_key,
            investmentCode = row.investment_code,
            investmentIsin = row.investment_isin,
            investmentIssuer = row.investment_issuer,
            investmentRate = row.investment_rate,
            investmentGrossCents = row.investment_gross_cents,
            investmentProfitCents = row.investment_profit_cents,
            investmentTaxesCents = row.investment_taxes_cents,
            investmentDueDate = row.investment_due_date?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
            syncedAtIso = row.synced_at,
        )
}
