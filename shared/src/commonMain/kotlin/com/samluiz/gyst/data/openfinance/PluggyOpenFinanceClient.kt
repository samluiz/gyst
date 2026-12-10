package com.samluiz.gyst.data.openfinance

import com.samluiz.gyst.domain.model.YearMonth
import com.samluiz.gyst.domain.openfinance.BrazilianBankBrand
import com.samluiz.gyst.domain.openfinance.OpenFinanceAccount
import com.samluiz.gyst.domain.openfinance.OpenFinanceAccountType
import com.samluiz.gyst.domain.openfinance.OpenFinanceCreditBill
import com.samluiz.gyst.domain.openfinance.OpenFinanceCreditBillPayment
import com.samluiz.gyst.domain.openfinance.OpenFinanceDirection
import com.samluiz.gyst.domain.openfinance.OpenFinanceErrorCode
import com.samluiz.gyst.domain.openfinance.OpenFinanceInvestment
import com.samluiz.gyst.domain.openfinance.OpenFinanceItemInfo
import com.samluiz.gyst.domain.openfinance.OpenFinanceProvider
import com.samluiz.gyst.domain.openfinance.OpenFinanceProviderException
import com.samluiz.gyst.domain.openfinance.OpenFinanceProviderId
import com.samluiz.gyst.domain.openfinance.OpenFinanceTransaction
import com.samluiz.gyst.domain.openfinance.parseExactJsonDecimalToCents
import com.samluiz.gyst.logging.AppLogger
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.math.abs

/**
 * Shared Ktor client for Pluggy Open Finance API (`https://api.pluggy.ai`), supporting personal
 * BYOK credentials from Meu Pluggy (`clientId`, `clientSecret`, and `itemIds`).
 */
class PluggyOpenFinanceClient(
    private val httpClient: HttpClient =
        HttpClient {
            install(HttpTimeout) {
                connectTimeoutMillis = 15_000
                requestTimeoutMillis = 45_000
                socketTimeoutMillis = 30_000
            }
        },
    private val baseUrl: String = DEFAULT_BASE_URL,
) : OpenFinanceProvider {
    override val id: OpenFinanceProviderId = OpenFinanceProviderId.PLUGGY

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun authenticate(
        clientId: String,
        clientSecret: String,
    ): String {
        val payload =
            buildJsonObject {
                put("clientId", clientId.trim())
                put("clientSecret", clientSecret.trim())
            }
        val response =
            httpClient.post("$baseUrl/auth") {
                header(HttpHeaders.Accept, "application/json")
                contentType(ContentType.Application.Json)
                setBody(payload.toString())
            }
        val body = response.bodyAsText()
        if (!response.status.isSuccess()) {
            throw classifyHttpError(response.status, body, isAuthCall = true)
        }
        val root = json.parseToJsonElement(body).jsonObject
        val apiKey = root["apiKey"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank)
        return apiKey
            ?: throw OpenFinanceProviderException(
                OpenFinanceErrorCode.API_ERROR,
                "Pluggy auth response missing apiKey",
            )
    }

    override suspend fun fetchItem(
        apiKey: String,
        itemId: String,
    ): OpenFinanceItemInfo {
        val response =
            httpClient.get("$baseUrl/items/${itemId.trim()}") {
                header(HEADER_API_KEY, apiKey)
                header(HttpHeaders.Accept, "application/json")
            }
        val body = response.bodyAsText()
        if (!response.status.isSuccess()) {
            throw classifyHttpError(response.status, body, isAuthCall = false)
        }
        val root = json.parseToJsonElement(body).jsonObject
        val status = root["status"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val executionStatus = root["executionStatus"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val resolvedStatus =
            when {
                executionStatus.equals("USER_AUTHORIZATION_EXPIRED", ignoreCase = true) ||
                    executionStatus.equals("USER_AUTHORIZATION_REVOKED", ignoreCase = true) -> "CONSENT_EXPIRED"
                status.equals("LOGIN_ERROR", ignoreCase = true) -> "LOGIN_ERROR"
                status.isNotBlank() -> status.uppercase()
                else -> "UPDATED"
            }
        if (resolvedStatus == "CONSENT_EXPIRED" || resolvedStatus == "LOGIN_ERROR") {
            AppLogger.w(TAG, "Pluggy item $itemId requires consent renewal ($status / $executionStatus)")
        }
        val institutionName =
            root["connector"]
                ?.asObjectOrNull()
                ?.get("name")
                ?.jsonPrimitive
                ?.contentOrNull
                ?.takeIf(String::isNotBlank)
                ?: itemId.take(8)
        val resolvedBrand = BrazilianBankBrand.resolveFromHints(listOf(institutionName))
        return OpenFinanceItemInfo(
            itemId = root["id"]?.jsonPrimitive?.contentOrNull ?: itemId,
            institutionName = resolvedBrand?.displayName ?: institutionName,
            status = resolvedStatus,
            lastUpdatedAtIso = root["lastUpdatedAt"]?.jsonPrimitive?.contentOrNull,
            brandId = resolvedBrand?.id,
        )
    }

    override suspend fun fetchAccounts(
        apiKey: String,
        item: OpenFinanceItemInfo,
    ): List<OpenFinanceAccount> {
        val response =
            httpClient.get("$baseUrl/accounts") {
                header(HEADER_API_KEY, apiKey)
                header(HttpHeaders.Accept, "application/json")
                parameter("itemId", item.itemId)
            }
        val body = response.bodyAsText()
        if (!response.status.isSuccess()) {
            throw classifyHttpError(response.status, body, isAuthCall = false)
        }
        val root = json.parseToJsonElement(body).jsonObject
        val results = root["results"]?.jsonArray ?: return emptyList()
        return results.mapNotNull { element ->
            val obj = element.asObjectOrNull() ?: return@mapNotNull null
            val accountId = obj["id"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank) ?: return@mapNotNull null
            val rawType = obj["type"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val accountType =
                when (rawType.uppercase()) {
                    "BANK" -> OpenFinanceAccountType.BANK
                    "CREDIT" -> OpenFinanceAccountType.CREDIT
                    else -> OpenFinanceAccountType.OTHER
                }
            val subtype = obj["subtype"]?.asPrimitiveOrNull()?.contentOrNull?.takeIf(String::isNotBlank)
            val marketingName = obj["marketingName"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank)
            val rawName = obj["name"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank)
            val displayName = marketingName ?: rawName ?: item.displayLabel
            val balanceCents = obj["balance"]?.asPrimitiveOrNull()?.contentOrNull?.let(::parseExactJsonDecimalToCents)
            val bankData = obj["bankData"]?.asObjectOrNull()
            val creditData = obj["creditData"]?.asObjectOrNull()
            val autoInvestedCents =
                bankData?.get("automaticallyInvestedBalance")?.asPrimitiveOrNull()?.contentOrNull
                    ?.let(::parseExactJsonDecimalToCents)
                    ?.takeIf { it > 0L }
            val creditCloseDay =
                creditData?.get("balanceCloseDate")?.asPrimitiveOrNull()?.contentOrNull
                    ?.takeIf { it.length >= 10 }
                    ?.let { runCatching { LocalDate.parse(it.substring(0, 10)).day }.getOrNull() }
            val creditDueDay =
                creditData?.get("balanceDueDate")?.asPrimitiveOrNull()?.contentOrNull
                    ?.takeIf { it.length >= 10 }
                    ?.let { runCatching { LocalDate.parse(it.substring(0, 10)).day }.getOrNull() }
            val creditLimitCents =
                creditData?.get("creditLimit")?.asPrimitiveOrNull()?.contentOrNull?.let(::parseExactJsonDecimalToCents)
            val availableCreditLimitCents =
                creditData?.get("availableCreditLimit")?.asPrimitiveOrNull()?.contentOrNull?.let(::parseExactJsonDecimalToCents)
            val number =
                obj["number"]?.asPrimitiveOrNull()?.contentOrNull?.takeIf(String::isNotBlank)
                    ?: bankData?.get("transferNumber")?.asPrimitiveOrNull()?.contentOrNull?.takeIf(String::isNotBlank)
            val ownerName = obj["owner"]?.asPrimitiveOrNull()?.contentOrNull?.trim()?.takeIf(String::isNotBlank)
            val ownerTaxNumber = obj["taxNumber"]?.asPrimitiveOrNull()?.contentOrNull?.trim()?.takeIf(String::isNotBlank)
            OpenFinanceAccount(
                id = accountId,
                itemId = item.itemId,
                institutionName = item.displayLabel,
                name = displayName,
                number = number,
                type = accountType,
                subtype = subtype,
                balanceCents = balanceCents,
                currencyCode = obj["currencyCode"]?.jsonPrimitive?.contentOrNull ?: "BRL",
                creditClosingDay = creditCloseDay,
                creditDueDay = creditDueDay,
                creditLimitCents = creditLimitCents,
                availableCreditLimitCents = availableCreditLimitCents,
                autoInvestedBalanceCents = autoInvestedCents,
                ownerName = ownerName,
                ownerTaxNumber = ownerTaxNumber,
            )
        }
    }

    override suspend fun fetchTransactions(
        apiKey: String,
        account: OpenFinanceAccount,
        fromDate: LocalDate?,
        toDate: LocalDate,
    ): List<OpenFinanceTransaction> {
        val collected = mutableListOf<OpenFinanceTransaction>()
        var nextUrl: String? = null
        var pagesFetched = 0
        while (pagesFetched < MAX_PAGES_PER_ACCOUNT) {
            val response =
                if (nextUrl == null) {
                    httpClient.get("$baseUrl/v2/transactions") {
                        header(HEADER_API_KEY, apiKey)
                        header(HttpHeaders.Accept, "application/json")
                        parameter("accountId", account.id)
                        fromDate?.let { parameter("dateFrom", it.toString()) }
                        parameter("dateTo", toDate.toString())
                    }
                } else {
                    httpClient.get(nextUrl) {
                        header(HEADER_API_KEY, apiKey)
                        header(HttpHeaders.Accept, "application/json")
                    }
                }
            val body = response.bodyAsText()
            if (!response.status.isSuccess()) {
                throw classifyHttpError(response.status, body, isAuthCall = false)
            }
            val root = json.parseToJsonElement(body).jsonObject
            val results = root["results"]?.jsonArray.orEmpty()
            results.forEach { element ->
                parseTransaction(element, account)?.let(collected::add)
            }
            pagesFetched++
            val rawNext = root["next"]?.asPrimitiveOrNull()?.contentOrNull?.takeIf(String::isNotBlank)
            nextUrl = rawNext?.let(::resolveNextTransactionsUrl) ?: break
        }
        return collected
    }

    private fun resolveNextTransactionsUrl(rawNext: String): String =
        when {
            rawNext.startsWith("http://", ignoreCase = true) ||
                rawNext.startsWith("https://", ignoreCase = true) -> rawNext
            rawNext.startsWith("/") -> "$baseUrl$rawNext"
            rawNext.startsWith("?") -> "$baseUrl/v2/transactions$rawNext"
            else -> "$baseUrl/v2/transactions?$rawNext"
        }

    override suspend fun requestItemRefresh(
        apiKey: String,
        itemId: String,
    ) {
        runCatching {
            val response =
                httpClient.patch("$baseUrl/items/${itemId.trim()}") {
                    header(HEADER_API_KEY, apiKey)
                    header(HttpHeaders.Accept, "application/json")
                    contentType(ContentType.Application.Json)
                    setBody("{}")
                }
            if (!response.status.isSuccess()) {
                AppLogger.w(TAG, "Upstream item refresh skipped for $itemId (HTTP ${response.status.value})")
            }
        }.onFailure { error ->
            AppLogger.w(TAG, "Upstream item refresh skipped for $itemId: ${error.message}")
        }
    }

    override suspend fun fetchInvestments(
        apiKey: String,
        item: OpenFinanceItemInfo,
    ): List<OpenFinanceInvestment> =
        runCatching {
            val response =
                httpClient.get("$baseUrl/investments") {
                    header(HEADER_API_KEY, apiKey)
                    header(HttpHeaders.Accept, "application/json")
                    parameter("itemId", item.itemId)
                }
            if (!response.status.isSuccess()) return@runCatching emptyList()
            val root = json.parseToJsonElement(response.bodyAsText()).jsonObject
            val results = root["results"]?.jsonArray ?: return@runCatching emptyList()
            results.mapNotNull { element ->
                val obj = element.asObjectOrNull() ?: return@mapNotNull null
                val invId = obj["id"]?.asPrimitiveOrNull()?.contentOrNull?.takeIf(String::isNotBlank) ?: return@mapNotNull null
                val name = obj["name"]?.asPrimitiveOrNull()?.contentOrNull?.takeIf(String::isNotBlank) ?: return@mapNotNull null
                val balanceCents =
                    obj["balance"]?.asPrimitiveOrNull()?.contentOrNull?.let(::parseExactJsonDecimalToCents)
                        ?: obj["amount"]?.asPrimitiveOrNull()?.contentOrNull?.let(::parseExactJsonDecimalToCents)
                        ?: return@mapNotNull null
                if (balanceCents <= 0L) return@mapNotNull null
                val grossCents = obj["amount"]?.asPrimitiveOrNull()?.contentOrNull?.let(::parseExactJsonDecimalToCents)
                val profitCents = obj["amountProfit"]?.asPrimitiveOrNull()?.contentOrNull?.let(::parseExactJsonDecimalToCents)
                val taxesCents = obj["taxes"]?.asPrimitiveOrNull()?.contentOrNull?.let(::parseExactJsonDecimalToCents)
                val dueDate =
                    obj["dueDate"]?.asPrimitiveOrNull()?.contentOrNull
                        ?.takeIf { it.length >= 10 }
                        ?.let { runCatching { LocalDate.parse(it.substring(0, 10)) }.getOrNull() }
                val rawRate = obj["rate"]?.asPrimitiveOrNull()?.contentOrNull?.takeIf(String::isNotBlank)
                val rawRateType = obj["rateType"]?.asPrimitiveOrNull()?.contentOrNull?.takeIf(String::isNotBlank)
                val rawFixedAnnual = obj["fixedAnnualRate"]?.asPrimitiveOrNull()?.contentOrNull?.takeIf(String::isNotBlank)
                val rawAnnual = obj["annualRate"]?.asPrimitiveOrNull()?.contentOrNull?.takeIf(String::isNotBlank)
                val rateDisplay =
                    when {
                        rawRate != null && rawRateType != null -> "$rawRate% $rawRateType"
                        rawFixedAnnual != null -> "$rawFixedAnnual% a.a."
                        rawRate != null -> "$rawRate%"
                        rawAnnual != null -> "$rawAnnual% (12m)"
                        else -> null
                    }
                OpenFinanceInvestment(
                    id = invId,
                    itemId = item.itemId,
                    institutionName = item.displayLabel,
                    name = name,
                    type = obj["type"]?.asPrimitiveOrNull()?.contentOrNull ?: "OTHER",
                    subtype = obj["subtype"]?.asPrimitiveOrNull()?.contentOrNull?.takeIf(String::isNotBlank),
                    balanceCents = balanceCents,
                    grossAmountCents = grossCents,
                    profitCents = profitCents,
                    taxesCents = taxesCents,
                    currencyCode = obj["currencyCode"]?.asPrimitiveOrNull()?.contentOrNull ?: "BRL",
                    dueDate = dueDate,
                    code = obj["code"]?.asPrimitiveOrNull()?.contentOrNull?.takeIf(String::isNotBlank),
                    isin = obj["isin"]?.asPrimitiveOrNull()?.contentOrNull?.takeIf(String::isNotBlank),
                    issuer = obj["issuer"]?.asPrimitiveOrNull()?.contentOrNull?.takeIf(String::isNotBlank),
                    rateDisplay = rateDisplay,
                )
            }
        }.getOrElse { error ->
            AppLogger.w(TAG, "Investments fetch skipped for ${item.itemId}: ${error.message}")
            emptyList()
        }

    override suspend fun fetchCreditBills(
        apiKey: String,
        account: OpenFinanceAccount,
    ): List<OpenFinanceCreditBill> =
        runCatching {
            val response =
                httpClient.get("$baseUrl/bills") {
                    header(HEADER_API_KEY, apiKey)
                    header(HttpHeaders.Accept, "application/json")
                    parameter("accountId", account.id)
                }
            if (!response.status.isSuccess()) return@runCatching emptyList()
            val root = json.parseToJsonElement(response.bodyAsText()).jsonObject
            val results = root["results"]?.jsonArray ?: return@runCatching emptyList()
            results.mapNotNull { element ->
                val obj = element.asObjectOrNull() ?: return@mapNotNull null
                val billId = obj["id"]?.asPrimitiveOrNull()?.contentOrNull?.takeIf(String::isNotBlank) ?: return@mapNotNull null
                val dueDate =
                    obj["dueDate"]?.asPrimitiveOrNull()?.contentOrNull
                        ?.takeIf { it.length >= 10 }
                        ?.let { runCatching { LocalDate.parse(it.substring(0, 10)) }.getOrNull() }
                        ?: return@mapNotNull null
                val rawTotalCents =
                    obj["totalAmount"]?.asPrimitiveOrNull()?.contentOrNull?.let(::parseExactJsonDecimalToCents)
                        ?: return@mapNotNull null
                val totalCents = rawTotalCents.coerceAtLeast(0L)
                val minCents =
                    obj["minimumPaymentAmount"]?.asPrimitiveOrNull()?.contentOrNull?.let(::parseExactJsonDecimalToCents)
                val closingDate =
                    (obj["billClosingDate"] ?: obj["closingDate"])
                        ?.asPrimitiveOrNull()
                        ?.contentOrNull
                        ?.takeIf { it.length >= 10 }
                        ?.let { runCatching { LocalDate.parse(it.substring(0, 10)) }.getOrNull() }
                val payments =
                    obj["payments"]?.asArrayOrNull()?.mapNotNull { payEl ->
                        val payObj = payEl.asObjectOrNull() ?: return@mapNotNull null
                        val paymentDate =
                            payObj["paymentDate"]?.asPrimitiveOrNull()?.contentOrNull
                                ?.takeIf { it.length >= 10 }
                                ?.let { runCatching { LocalDate.parse(it.substring(0, 10)) }.getOrNull() }
                                ?: return@mapNotNull null
                        val paymentAmount =
                            payObj["amount"]?.asPrimitiveOrNull()?.contentOrNull
                                ?.let(::parseExactJsonDecimalToCents)
                                ?.let(::abs)
                                ?.takeIf { it > 0L }
                                ?: return@mapNotNull null
                        val valueType =
                            payObj["valueType"]?.asPrimitiveOrNull()?.contentOrNull?.takeIf(String::isNotBlank)
                        OpenFinanceCreditBillPayment(
                            paymentDate = paymentDate,
                            amountCents = paymentAmount,
                            valueType = valueType,
                        )
                    }.orEmpty()
                OpenFinanceCreditBill(
                    id = billId,
                    accountId = account.id,
                    dueDate = dueDate,
                    closingDate = closingDate,
                    totalAmountCents = totalCents,
                    minimumPaymentCents = minCents?.coerceAtLeast(0L),
                    payments = payments,
                )
            }.sortedByDescending { it.dueDate }
        }.getOrElse { error ->
            AppLogger.w(TAG, "Credit bills fetch skipped for ${account.id}: ${error.message}")
            emptyList()
        }

    private fun parseTransaction(
        element: JsonElement,
        account: OpenFinanceAccount,
    ): OpenFinanceTransaction? {
        val obj = element.asObjectOrNull() ?: return null
        val txId = obj["id"]?.asPrimitiveOrNull()?.contentOrNull?.takeIf(String::isNotBlank) ?: return null
        val rawDate = obj["date"]?.asPrimitiveOrNull()?.contentOrNull?.takeIf { it.length >= 10 } ?: return null
        val localDate = runCatching { LocalDate.parse(rawDate.substring(0, 10)) }.getOrNull() ?: return null
        val rawAmount =
            obj["amountInAccountCurrency"]?.asPrimitiveOrNull()?.contentOrNull?.takeIf(String::isNotBlank)
                ?: obj["amount"]?.asPrimitiveOrNull()?.contentOrNull?.takeIf(String::isNotBlank)
                ?: return null
        val signedCents = parseExactJsonDecimalToCents(rawAmount) ?: return null
        val absCents = abs(signedCents)
        if (absCents == 0L) return null

        val rawType = obj["type"]?.asPrimitiveOrNull()?.contentOrNull?.uppercase()
        val direction =
            when (rawType) {
                "DEBIT" -> OpenFinanceDirection.DEBIT
                "CREDIT" -> OpenFinanceDirection.CREDIT
                else ->
                    if (account.type == OpenFinanceAccountType.CREDIT) {
                        if (signedCents >= 0L) OpenFinanceDirection.DEBIT else OpenFinanceDirection.CREDIT
                    } else {
                        if (signedCents < 0L) OpenFinanceDirection.DEBIT else OpenFinanceDirection.CREDIT
                    }
            }

        val merchantObj = obj["merchant"]?.asObjectOrNull()
        val merchantName = merchantObj?.get("name")?.asPrimitiveOrNull()?.contentOrNull?.takeIf(String::isNotBlank)
        val merchantBusinessName = merchantObj?.get("businessName")?.asPrimitiveOrNull()?.contentOrNull?.takeIf(String::isNotBlank)
        val merchantCnpj = merchantObj?.get("cnpj")?.asPrimitiveOrNull()?.contentOrNull?.takeIf(String::isNotBlank)
        val merchantCnae = merchantObj?.get("cnae")?.asPrimitiveOrNull()?.contentOrNull?.takeIf(String::isNotBlank)
        val descriptionRaw = obj["descriptionRaw"]?.asPrimitiveOrNull()?.contentOrNull?.takeIf(String::isNotBlank)
        val description =
            obj["description"]?.asPrimitiveOrNull()?.contentOrNull?.takeIf(String::isNotBlank)
                ?: merchantName
                ?: descriptionRaw
                ?: account.name
        val category =
            obj["category"]?.asPrimitiveOrNull()?.contentOrNull?.takeIf(String::isNotBlank)
                ?: merchantObj?.get("category")?.asPrimitiveOrNull()?.contentOrNull?.takeIf(String::isNotBlank)
        val operationType = obj["operationType"]?.asPrimitiveOrNull()?.contentOrNull?.takeIf(String::isNotBlank)

        val paymentData = obj["paymentData"]?.asObjectOrNull()
        val partyObj =
            if (direction == OpenFinanceDirection.DEBIT) {
                paymentData?.get("receiver")?.asObjectOrNull() ?: paymentData?.get("payer")?.asObjectOrNull()
            } else {
                paymentData?.get("payer")?.asObjectOrNull() ?: paymentData?.get("receiver")?.asObjectOrNull()
            }
        val counterpartyName = partyObj?.get("name")?.asPrimitiveOrNull()?.contentOrNull?.takeIf(String::isNotBlank)
        val docElement = partyObj?.get("documentNumber")
        val counterpartyDocument =
            docElement?.asObjectOrNull()?.get("value")?.asPrimitiveOrNull()?.contentOrNull?.takeIf(String::isNotBlank)
                ?: docElement?.asPrimitiveOrNull()?.contentOrNull?.takeIf(String::isNotBlank)
        val counterpartyBank =
            listOfNotNull(
                partyObj?.get("routingNumber")?.asPrimitiveOrNull()?.contentOrNull?.takeIf(String::isNotBlank),
                partyObj?.get("branchNumber")?.asPrimitiveOrNull()?.contentOrNull?.takeIf(String::isNotBlank)?.let { "Ag $it" },
                partyObj?.get("accountNumber")?.asPrimitiveOrNull()?.contentOrNull?.takeIf(String::isNotBlank)?.let { "Cc $it" },
            ).joinToString(" • ").takeIf(String::isNotBlank)

        val creditMeta = obj["creditCardMetadata"]?.asObjectOrNull()
        val installmentNumber = creditMeta?.get("installmentNumber")?.asPrimitiveOrNull()?.intOrNull
        val totalInstallments = creditMeta?.get("totalInstallments")?.asPrimitiveOrNull()?.intOrNull
        val cardLastDigits = creditMeta?.get("cardNumber")?.asPrimitiveOrNull()?.contentOrNull?.takeIf(String::isNotBlank)
        val totalPurchaseCents =
            creditMeta?.get("totalAmount")?.asPrimitiveOrNull()?.contentOrNull
                ?.let(::parseExactJsonDecimalToCents)
                ?.let(::abs)
        val purchaseDate =
            creditMeta?.get("purchaseDate")?.asPrimitiveOrNull()?.contentOrNull
                ?.takeIf { it.length >= 10 }
                ?.let { runCatching { LocalDate.parse(it.substring(0, 10)) }.getOrNull() }
        val billId = creditMeta?.get("billId")?.asPrimitiveOrNull()?.contentOrNull?.takeIf(String::isNotBlank)
        val payeeMcc =
            creditMeta?.get("payeeMCC")?.asPrimitiveOrNull()?.let { prim ->
                prim.intOrNull ?: prim.contentOrNull?.trim()?.toIntOrNull()
            }?.takeIf { it > 0 }
        val billForecastMonth =
            creditMeta?.get("billForecastDate")?.asPrimitiveOrNull()?.contentOrNull
                ?.trim()
                ?.takeIf { it.length >= 7 }
                ?.let { raw -> runCatching { YearMonth.parse(raw.substring(0, 7)) }.getOrNull() }
        val rawDateField = obj["date"]?.asPrimitiveOrNull()?.contentOrNull?.trim()?.takeIf(String::isNotBlank)
        val rawPurchaseDateTime =
            creditMeta?.get("purchaseDate")?.asPrimitiveOrNull()?.contentOrNull?.trim()?.takeIf(String::isNotBlank)
        val transactionDateTime =
            creditMeta?.get("transactionDateTime")?.asPrimitiveOrNull()?.contentOrNull?.trim()?.takeIf(String::isNotBlank)
                ?: rawPurchaseDateTime?.takeIf(::hasMeaningfulTimestamp)
                ?: rawDateField?.takeIf(::hasMeaningfulTimestamp)
        val paymentType =
            creditMeta?.get("paymentType")?.asPrimitiveOrNull()?.contentOrNull?.trim()?.takeIf(String::isNotBlank)
        val feeType =
            creditMeta?.get("feeType")?.asPrimitiveOrNull()?.contentOrNull?.trim()?.takeIf(String::isNotBlank)
        val status = obj["status"]?.asPrimitiveOrNull()?.contentOrNull?.ifBlank { "POSTED" } ?: "POSTED"

        return OpenFinanceTransaction(
            externalId = txId,
            accountId = account.id,
            itemId = account.itemId,
            institutionName = account.institutionName,
            accountType = account.type,
            date = localDate,
            description = description,
            amountCents = absCents,
            direction = direction,
            status = status,
            providerCategory = category,
            installmentNumber = installmentNumber,
            totalInstallments = totalInstallments,
            descriptionRaw = descriptionRaw ?: description,
            operationType = operationType,
            merchantName = merchantName,
            merchantBusinessName = merchantBusinessName,
            merchantCnpj = merchantCnpj,
            merchantCnae = merchantCnae,
            counterpartyName = counterpartyName,
            counterpartyDocument = counterpartyDocument,
            counterpartyBank = counterpartyBank,
            cardLastDigits = cardLastDigits,
            totalPurchaseCents = totalPurchaseCents,
            purchaseDate = purchaseDate,
            billId = billId,
            payeeMcc = payeeMcc,
            billForecastMonth = billForecastMonth,
            transactionDateTime = transactionDateTime,
            paymentType = paymentType,
            feeType = feeType,
        )
    }

    private fun classifyHttpError(
        status: HttpStatusCode,
        body: String,
        isAuthCall: Boolean,
    ): OpenFinanceProviderException {
        val message = extractErrorMessage(body)
        val lower = (message ?: body).lowercase()
        val code =
            when {
                status == HttpStatusCode.Unauthorized || (isAuthCall && status == HttpStatusCode.Forbidden) ->
                    OpenFinanceErrorCode.INVALID_CREDENTIALS
                lower.contains("authorization_expired") || lower.contains("consent") || lower.contains("login_error") ->
                    OpenFinanceErrorCode.CONSENT_EXPIRED
                else -> OpenFinanceErrorCode.API_ERROR
            }
        val detail = if (message != null) "HTTP ${status.value}: $message" else "HTTP ${status.value}"
        AppLogger.e(TAG, "Pluggy API error ($code): $detail")
        return OpenFinanceProviderException(code, detail)
    }

    private fun extractErrorMessage(body: String): String? =
        runCatching {
            val obj = json.parseToJsonElement(body).asObjectOrNull() ?: return null
            obj["message"]?.asPrimitiveOrNull()?.contentOrNull?.take(200)
                ?: obj["codeDescription"]?.asPrimitiveOrNull()?.contentOrNull?.take(200)
        }.getOrNull()

    private fun JsonElement.asObjectOrNull(): JsonObject? = this as? JsonObject

    private fun JsonElement.asArrayOrNull(): JsonArray? = this as? JsonArray

    private fun JsonElement.asPrimitiveOrNull(): JsonPrimitive? =
        (this as? JsonPrimitive)?.takeUnless { it.content == "null" && !it.isString }

    private fun hasMeaningfulTimestamp(raw: String): Boolean {
        val trimmed = raw.trim()
        val tIndex = trimmed.indexOf('T')
        if (tIndex < 0) return false
        val timePart = trimmed.substring(tIndex + 1).uppercase()
        if (timePart == "00:00:00Z" || timePart == "00:00:00.000Z" || timePart == "00:00:00+00:00") return false
        if (timePart == "00:00:00" || timePart == "00:00:00.000") return false
        return true
    }

    private companion object {
        const val TAG = "PluggyClient"
        const val DEFAULT_BASE_URL = "https://api.pluggy.ai"
        const val HEADER_API_KEY = "X-API-KEY"
        const val MAX_PAGES_PER_ACCOUNT = 25
    }
}
