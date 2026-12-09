package com.samluiz.gyst.data.repository

import com.samluiz.gyst.domain.model.*
import com.samluiz.gyst.domain.repository.*

class SqlSubscriptionRepository(private val holder: DatabaseHolder) : SubscriptionRepository {
    override suspend fun upsert(subscription: Subscription) {
        val endYm = subscription.endYearMonth?.toString()
        val matchKw = subscription.matchKeyword?.trim()?.takeIf(String::isNotBlank)
        val normalizedCardId =
            if (subscription.billingMode == SubscriptionBillingMode.CARD) {
                subscription.creditCardId?.trim()?.takeIf(String::isNotBlank)
            } else {
                null
            }
        val normalizedMode =
            if (subscription.billingMode == SubscriptionBillingMode.CARD && normalizedCardId == null) {
                SubscriptionBillingMode.AUTO
            } else {
                subscription.billingMode
            }
        holder.withDatabase { db ->
            db.financeQueries.upsertSubscription(
                name = subscription.name,
                amount_cents = subscription.amountCents,
                billing_day = subscription.billingDay.toLong(),
                category_id = subscription.categoryId,
                active = if (subscription.active) 1 else 0,
                start_year_month = subscription.startYearMonth.toString(),
                end_year_month = endYm,
                match_keyword = matchKw,
                billing_mode = normalizedMode.name,
                credit_card_id = normalizedCardId,
                id = subscription.id,
                id_ = subscription.id,
                name_ = subscription.name,
                amount_cents_ = subscription.amountCents,
                billing_day_ = subscription.billingDay.toLong(),
                category_id_ = subscription.categoryId,
                active_ = if (subscription.active) 1 else 0,
                start_year_month_ = subscription.startYearMonth.toString(),
                end_year_month_ = endYm,
                match_keyword_ = matchKw,
                billing_mode_ = normalizedMode.name,
                credit_card_id_ = normalizedCardId,
            )
        }
    }

    override suspend fun list(): List<Subscription> =
        holder.withDatabase { db ->
            db.financeQueries.selectSubscriptions().executeAsList().map {
                Subscription(
                    id = it.id,
                    name = it.name,
                    amountCents = it.amount_cents,
                    billingDay = it.billing_day.toInt(),
                    categoryId = it.category_id,
                    active = it.active == 1L,
                    startYearMonth = YearMonth.parse(it.start_year_month),
                    endYearMonth = it.end_year_month?.let { raw -> runCatching { YearMonth.parse(raw) }.getOrNull() },
                    matchKeyword = it.match_keyword?.takeIf(String::isNotBlank),
                    billingMode = SubscriptionBillingMode.fromRaw(it.billing_mode),
                    creditCardId = it.credit_card_id?.takeIf(String::isNotBlank),
                )
            }
        }

    override suspend fun listActive(): List<Subscription> =
        holder.withDatabase { db ->
            db.financeQueries.selectActiveSubscriptions().executeAsList().map {
                Subscription(
                    id = it.id,
                    name = it.name,
                    amountCents = it.amount_cents,
                    billingDay = it.billing_day.toInt(),
                    categoryId = it.category_id,
                    active = it.active == 1L,
                    startYearMonth = YearMonth.parse(it.start_year_month),
                    endYearMonth = it.end_year_month?.let { raw -> runCatching { YearMonth.parse(raw) }.getOrNull() },
                    matchKeyword = it.match_keyword?.takeIf(String::isNotBlank),
                    billingMode = SubscriptionBillingMode.fromRaw(it.billing_mode),
                    creditCardId = it.credit_card_id?.takeIf(String::isNotBlank),
                )
            }
        }

    override suspend fun deactivate(id: String) {
        holder.withDatabase { db ->
            db.financeQueries.deactivateSubscription(id)
        }
    }
}
