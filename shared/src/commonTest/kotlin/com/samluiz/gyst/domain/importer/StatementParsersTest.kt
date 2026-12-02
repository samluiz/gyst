package com.samluiz.gyst.domain.importer

import com.samluiz.gyst.domain.model.Category
import com.samluiz.gyst.domain.model.CategoryType
import com.samluiz.gyst.domain.model.Expense
import com.samluiz.gyst.domain.model.PaymentMethod
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

class StatementParsersTest {
    private val ofxParser = OfxStatementParser()
    private val csvParser = CsvStatementParser()

    @Test
    fun parsesSgmlOfxBankStatement() {
        val sgml =
            """
            OFXHEADER:100
            DATA:OFXSGML
            <OFX>
            <BANKMSGSRSV1>
            <STMTTRNRS>
            <STMTRS>
            <BANKTRANLIST>
            <STMTTRN>
            <TRNTYPE>DEBIT
            <DTPOSTED>20260705120000[-3:BRT]
            <TRNAMT>-89.90
            <FITID>FIT-1
            <MEMO>Pix enviado - Mercado Central
            </STMTTRN>
            <STMTTRN>
            <TRNTYPE>CREDIT
            <DTPOSTED>20260701080000[-3:BRT]
            <TRNAMT>5500.00
            <FITID>FIT-2
            <MEMO>Salario Mensal
            </STMTTRN>
            </BANKTRANLIST>
            </STMTRS>
            </STMTTRNRS>
            </BANKMSGSRSV1>
            </OFX>
            """.trimIndent()

        assertTrue(ofxParser.canParse("extrato.ofx", sgml))
        val result = ofxParser.parse(sgml)
        assertEquals(StatementFormat.OFX, result.format)
        assertEquals(2, result.rows.size)

        val first = result.rows[0]
        assertEquals(LocalDate(2026, 7, 5), first.date)
        assertEquals(8_990L, first.amountCents)
        assertEquals(StatementRowKind.EXPENSE, first.kind)
        assertEquals(PaymentMethod.PIX, first.paymentMethod)
        assertEquals("FIT-1", first.externalId)

        val second = result.rows[1]
        assertEquals(LocalDate(2026, 7, 1), second.date)
        assertEquals(550_000L, second.amountCents)
        assertEquals(StatementRowKind.INCOME, second.kind)
    }

    @Test
    fun parsesXmlOfxCreditCardStatement() {
        val xml =
            """
            <OFX>
              <CREDITCARDMSGSRSV1>
                <CCSTMTTRNRS>
                  <CCSTMTRS>
                    <BANKTRANLIST>
                      <STMTTRN>
                        <TRNTYPE>DEBIT</TRNTYPE>
                        <DTPOSTED>20260710</DTPOSTED>
                        <TRNAMT>-149.90</TRNAMT>
                        <FITID>CC-1</FITID>
                        <NAME>Restaurante Sabor</NAME>
                      </STMTTRN>
                      <STMTTRN>
                        <TRNTYPE>CREDIT</TRNTYPE>
                        <DTPOSTED>20260712</DTPOSTED>
                        <TRNAMT>30.00</TRNAMT>
                        <FITID>CC-2</FITID>
                        <MEMO>Estorno Restaurante</MEMO>
                      </STMTTRN>
                    </BANKTRANLIST>
                  </CCSTMTRS>
                </CCSTMTTRNRS>
              </CREDITCARDMSGSRSV1>
            </OFX>
            """.trimIndent()

        val result = ofxParser.parse(xml)
        assertEquals(2, result.rows.size)
        assertEquals(PaymentMethod.CREDIT, result.rows[0].paymentMethod)
        assertEquals(StatementRowKind.EXPENSE, result.rows[0].kind)
        assertTrue(result.rows[0].isCreditCardStatement)
        assertEquals(StatementRowKind.REFUND, result.rows[1].kind)
        assertEquals(3_000L, result.rows[1].amountCents)
    }

    @Test
    fun parsesNubankAccountAndCreditCardCsvFormats() {
        val accountCsv =
            """
            Data,Valor,Identificador,Descrição
            05/07/2026,-45.90,id-1,"Transferência enviada pelo Pix - Padaria Pão Quente"
            01/07/2026,6200.00,id-2,"Transferência recebida - Empresa Ltda"
            """.trimIndent()

        val accountResult = csvParser.parse(accountCsv, "NU_extrato_julho.csv")
        assertEquals(2, accountResult.rows.size)
        assertEquals(LocalDate(2026, 7, 5), accountResult.rows[0].date)
        assertEquals(4_590L, accountResult.rows[0].amountCents)
        assertEquals(StatementRowKind.EXPENSE, accountResult.rows[0].kind)
        assertEquals(PaymentMethod.PIX, accountResult.rows[0].paymentMethod)
        assertEquals(StatementRowKind.INCOME, accountResult.rows[1].kind)
        assertEquals(620_000L, accountResult.rows[1].amountCents)

        val faturaCsv =
            """
            date,title,amount
            2026-07-08,Uber *Trip,27.50
            2026-07-10,Pagamento recebido,-1500.00
            """.trimIndent()

        val faturaResult = csvParser.parse(faturaCsv, "nubank-fatura-2026-07.csv")
        assertEquals(2, faturaResult.rows.size)
        assertEquals(StatementRowKind.EXPENSE, faturaResult.rows[0].kind)
        assertEquals(PaymentMethod.CREDIT, faturaResult.rows[0].paymentMethod)
        assertEquals(2_750L, faturaResult.rows[0].amountCents)
        assertEquals(StatementRowKind.REFUND, faturaResult.rows[1].kind)
    }

    @Test
    fun parsesSemicolonBrazilianCurrencyCsv() {
        val brCsv =
            """
            Data;Histórico;Valor
            12/07/2026;Supermercado Bom Preço;-R$ 1.234,56
            15/07/2026;Reembolso Viagem;R$ 350,00
            """.trimIndent()

        val result = csvParser.parse(brCsv, "inter-extrato.csv")
        assertEquals(2, result.rows.size)
        assertEquals(123_456L, result.rows[0].amountCents)
        assertEquals(StatementRowKind.EXPENSE, result.rows[0].kind)
        assertEquals(35_000L, result.rows[1].amountCents)
        assertEquals(StatementRowKind.REFUND, result.rows[1].kind)
    }

    @Test
    fun merchantCategoryMatcherPrefersUserHistoryOverKeywordFallback() {
        val categories =
            listOf(
                Category("cat-food", "Alimentação", CategoryType.VARIABLE),
                Category("cat-work", "Trabalho", CategoryType.ESSENTIAL),
                Category("cat-transport", "Transporte", CategoryType.VARIABLE),
            )
        val history =
            listOf(
                Expense(
                    id = "e1",
                    occurredAt = LocalDate(2026, 6, 10),
                    amountCents = 4_000L,
                    categoryId = "cat-work",
                    note = "Cafeteria do Escritorio",
                    paymentMethod = PaymentMethod.PIX,
                    createdAt = Instant.parse("2026-06-10T10:00:00Z"),
                ),
            )

        val matcher = MerchantCategoryMatcher(history, categories)
        assertEquals("cat-work", matcher.matchCategoryId("Cafeteria do Escritorio"))
        assertEquals("cat-transport", matcher.matchCategoryId("Uber Trip"))
    }

    @Test
    fun merchantCategoryMatcherIgnoresOutrosFallbackWhenLearningUserPreference() {
        val categories =
            listOf(
                Category("cat-housing", "Moradia", CategoryType.ESSENTIAL),
                Category("cat-other", "Outros", CategoryType.VARIABLE),
            )
        val history =
            listOf(
                Expense(
                    id = "e1",
                    occurredAt = LocalDate(2026, 9, 27),
                    amountCents = 231_500L,
                    categoryId = "cat-other",
                    note = "Pix • Proprietaria Aluguel",
                    paymentMethod = PaymentMethod.PIX,
                    createdAt = Instant.parse("2026-09-27T10:00:00Z"),
                ),
                Expense(
                    id = "e2",
                    occurredAt = LocalDate(2026, 10, 27),
                    amountCents = 231_500L,
                    categoryId = "cat-other",
                    note = "Pix • Proprietaria Aluguel",
                    paymentMethod = PaymentMethod.PIX,
                    createdAt = Instant.parse("2026-10-27T10:00:00Z"),
                ),
                Expense(
                    id = "e3",
                    occurredAt = LocalDate(2026, 11, 27),
                    amountCents = 231_500L,
                    categoryId = "cat-housing",
                    note = "Pix • Proprietaria Aluguel",
                    paymentMethod = PaymentMethod.PIX,
                    createdAt = Instant.parse("2026-11-27T10:00:00Z"),
                ),
            )

        val matcher = MerchantCategoryMatcher(history, categories)
        assertEquals("cat-housing", matcher.matchLearnedCategoryId("Pix • Proprietaria Aluguel"))
    }
}
