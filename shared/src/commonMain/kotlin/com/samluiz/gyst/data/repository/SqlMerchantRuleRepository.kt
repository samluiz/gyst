package com.samluiz.gyst.data.repository

import com.samluiz.gyst.domain.model.MerchantRule
import com.samluiz.gyst.domain.repository.MerchantRuleRepository
import kotlin.time.Instant

class SqlMerchantRuleRepository(
    private val holder: DatabaseHolder,
) : MerchantRuleRepository {
    override suspend fun list(): List<MerchantRule> =
        holder.withDatabase { db ->
            db.financeQueries.selectAllMerchantRules().executeAsList().map(::toDomain)
        }

    override suspend fun listActive(): List<MerchantRule> =
        holder.withDatabase { db ->
            db.financeQueries.selectActiveMerchantRules().executeAsList().map(::toDomain)
        }

    override suspend fun upsert(rule: MerchantRule) {
        holder.withDatabase { db ->
            db.financeQueries.upsertMerchantRule(
                id = rule.id,
                keyword = rule.keyword.trim(),
                category_id = rule.categoryId,
                custom_label = rule.customLabel?.trim()?.takeIf(String::isNotBlank),
                ignore_transaction = if (rule.ignoreTransaction) 1L else 0L,
                owner_label = rule.ownerLabel?.trim()?.takeIf(String::isNotBlank),
                active = if (rule.active) 1L else 0L,
                created_at = rule.createdAt.toString(),
            )
        }
    }

    override suspend fun delete(id: String) {
        holder.withDatabase { db ->
            db.financeQueries.deleteMerchantRule(id)
        }
    }

    private fun toDomain(row: com.samluiz.gyst.db.Merchant_rule): MerchantRule =
        MerchantRule(
            id = row.id,
            keyword = row.keyword,
            categoryId = row.category_id,
            customLabel = row.custom_label,
            ignoreTransaction = row.ignore_transaction == 1L,
            ownerLabel = row.owner_label,
            active = row.active == 1L,
            createdAt = Instant.parse(row.created_at),
        )
}
