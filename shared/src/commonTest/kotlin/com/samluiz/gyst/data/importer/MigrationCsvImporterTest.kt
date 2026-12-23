package com.samluiz.gyst.data.importer

import com.samluiz.gyst.domain.importer.CsvMigrationFormat
import com.samluiz.gyst.domain.importer.CsvStatementParser
import com.samluiz.gyst.domain.importer.StatementFormat
import com.samluiz.gyst.domain.importer.StatementRowKind
import com.samluiz.gyst.domain.model.PaymentMethod
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class MigrationCsvImporterTest {
    private val parser = CsvStatementParser()

    @Test
    fun parsesMobillsSemicolonCsvWithBrazilianCurrencyAndCategories() {
        val mobillsCsv =
            """
            Data;Descrição;Categoria;Conta;Valor
            15/07/2026;Supermercado Pão de Açúcar;Alimentação;Nubank;-R$ 1.234,56
            01/07/2026;Salário Empresa LTDA;Salário;Itaú;R$ 8.500,00
            18/07/2026;"Café, Pão e Queijo";Padaria;Carteira;-R$ 32,90
            """.trimIndent()

        val result = parser.parse(mobillsCsv, "export_mobills_julho.csv")
        assertEquals(StatementFormat.CSV, result.format)
        assertEquals(CsvMigrationFormat.MOBILLS, result.detectedSource)
        assertEquals(3, result.rows.size)
        assertEquals(0, result.skippedLines)

        val grocery = result.rows[0]
        assertEquals(LocalDate(2026, 7, 15), grocery.date)
        assertEquals("Supermercado Pão de Açúcar", grocery.description)
        assertEquals(123_456L, grocery.amountCents)
        assertEquals(StatementRowKind.EXPENSE, grocery.kind)
        assertEquals("Alimentação", grocery.categoryHint)

        val salary = result.rows[1]
        assertEquals(LocalDate(2026, 7, 1), salary.date)
        assertEquals("Salário Empresa LTDA", salary.description)
        assertEquals(850_000L, salary.amountCents)
        assertEquals(StatementRowKind.INCOME, salary.kind)
        assertEquals("Salário", salary.categoryHint)

        val bakery = result.rows[2]
        assertEquals(LocalDate(2026, 7, 18), bakery.date)
        assertEquals("Café, Pão e Queijo", bakery.description)
        assertEquals(3_290L, bakery.amountCents)
        assertEquals(StatementRowKind.EXPENSE, bakery.kind)
        assertEquals("Padaria", bakery.categoryHint)
    }

    @Test
    fun parsesMobillsCommaSeparatedVariantWithoutFilenameHint() {
        val csv =
            """
            Data,Descrição,Categoria,Conta,Valor
            10/08/2026,Farmácia Drogasil,Saúde,Inter,"-189,90"
            05/08/2026,Freelance Design,Renda Extra,Nubank,"1500,00"
            """.trimIndent()

        val result = parser.parse(csv, "transacoes.csv")
        assertEquals(CsvMigrationFormat.MOBILLS, result.detectedSource)
        assertEquals(2, result.rows.size)
        assertEquals(18_990L, result.rows[0].amountCents)
        assertEquals(StatementRowKind.EXPENSE, result.rows[0].kind)
        assertEquals("Saúde", result.rows[0].categoryHint)
        assertEquals(150_000L, result.rows[1].amountCents)
        assertEquals(StatementRowKind.INCOME, result.rows[1].kind)
    }

    @Test
    fun parsesOrganizzeCsvWithSituacaoAndBrazilianCurrency() {
        val organizzeCsv =
            """
            Data;Descrição;Categoria;Valor;Situação
            05/07/2026;Aluguel Apartamento;Moradia;-R$ 2.100,00;Pago
            12/07/2026;Restaurante Cantina;Alimentação;-R$ 145,50;Pendente
            01/07/2026;Salário Mensal;Receitas;R$ 7.200,00;Recebido
            20/07/2026;Reembolso Uber;Transporte;R$ 48,00;Recebido
            """.trimIndent()

        val result = parser.parse(organizzeCsv, "lancamentos.csv")
        assertEquals(CsvMigrationFormat.ORGANIZZE, result.detectedSource)
        assertEquals(4, result.rows.size)

        assertEquals(LocalDate(2026, 7, 5), result.rows[0].date)
        assertEquals(210_000L, result.rows[0].amountCents)
        assertEquals(StatementRowKind.EXPENSE, result.rows[0].kind)
        assertEquals("Moradia", result.rows[0].categoryHint)

        assertEquals(14_550L, result.rows[1].amountCents)
        assertEquals(StatementRowKind.EXPENSE, result.rows[1].kind)
        assertEquals("Alimentação", result.rows[1].categoryHint)

        assertEquals(720_000L, result.rows[2].amountCents)
        assertEquals(StatementRowKind.INCOME, result.rows[2].kind)

        assertEquals(4_800L, result.rows[3].amountCents)
        assertEquals(StatementRowKind.REFUND, result.rows[3].kind)
    }

    @Test
    fun parsesNubankAccountAndCreditCardCsvExports() {
        val accountCsv =
            """
            Data,Valor,Identificador,Descrição
            04/07/2026,-65.40,nu-1,"Transferência enviada pelo Pix - Padaria Real"
            01/07/2026,6500.00,nu-2,"Transferência recebida - Tech LTDA"
            """.trimIndent()

        val accountResult = parser.parse(accountCsv, "NU_2026_07.csv")
        assertEquals(CsvMigrationFormat.NUBANK, accountResult.detectedSource)
        assertEquals(2, accountResult.rows.size)
        assertEquals(LocalDate(2026, 7, 4), accountResult.rows[0].date)
        assertEquals(6_540L, accountResult.rows[0].amountCents)
        assertEquals(StatementRowKind.EXPENSE, accountResult.rows[0].kind)
        assertEquals(PaymentMethod.PIX, accountResult.rows[0].paymentMethod)
        assertEquals("nu-1", accountResult.rows[0].externalId)
        assertEquals(650_000L, accountResult.rows[1].amountCents)
        assertEquals(StatementRowKind.INCOME, accountResult.rows[1].kind)

        val cardCsv =
            """
            date,title,amount
            2026-07-08,iFood *Restaurante,79.90
            2026-07-10,Pagamento recebido,-2500.00
            """.trimIndent()

        val cardResult = parser.parse(cardCsv, "nubank-fatura-2026-07.csv")
        assertEquals(CsvMigrationFormat.NUBANK, cardResult.detectedSource)
        assertEquals(2, cardResult.rows.size)
        assertEquals(LocalDate(2026, 7, 8), cardResult.rows[0].date)
        assertEquals(7_990L, cardResult.rows[0].amountCents)
        assertEquals(StatementRowKind.EXPENSE, cardResult.rows[0].kind)
        assertEquals(PaymentMethod.CREDIT, cardResult.rows[0].paymentMethod)
        assertEquals(StatementRowKind.REFUND, cardResult.rows[1].kind)
        assertEquals(250_000L, cardResult.rows[1].amountCents)
    }

    @Test
    fun parsesBancoInterCsvWithMetadataPreambleAndHistorico() {
        val interCsv =
            """
            Extrato Conta Corrente
            Conta ;1234567-8
            Período ;01/07/2026 a 31/07/2026
            Saldo ;R$ 4.321,00

            Data Lançamento;Histórico;Descrição;Valor;Saldo
            03/07/2026;Pix enviado;Mercado Bom Preço;-189,45;4.131,55
            05/07/2026;Compra no debito;Posto Shell;-250,00;3.881,55
            01/07/2026;Crédito em conta;Folha de Pagamento;5.200,00;5.200,00
            15/07/2026;Estorno compra;;42,50;3.924,05
            """.trimIndent()

        val result = parser.parse(interCsv, "Extrato-01-07-2026-a-31-07-2026.csv")
        assertEquals(CsvMigrationFormat.INTER, result.detectedSource)
        assertEquals(4, result.rows.size)

        val pix = result.rows[0]
        assertEquals(LocalDate(2026, 7, 3), pix.date)
        assertEquals("Mercado Bom Preço", pix.description)
        assertEquals(18_945L, pix.amountCents)
        assertEquals(StatementRowKind.EXPENSE, pix.kind)

        val debit = result.rows[1]
        assertEquals(LocalDate(2026, 7, 5), debit.date)
        assertEquals("Posto Shell", debit.description)
        assertEquals(25_000L, debit.amountCents)
        assertEquals(StatementRowKind.EXPENSE, debit.kind)

        val salary = result.rows[2]
        assertEquals(LocalDate(2026, 7, 1), salary.date)
        assertEquals("Folha de Pagamento", salary.description)
        assertEquals(520_000L, salary.amountCents)
        assertEquals(StatementRowKind.INCOME, salary.kind)

        // Falls back to Histórico when Descrição is blank
        val refund = result.rows[3]
        assertEquals(LocalDate(2026, 7, 15), refund.date)
        assertEquals("Estorno compra", refund.description)
        assertEquals(4_250L, refund.amountCents)
        assertEquals(StatementRowKind.REFUND, refund.kind)
    }

    @Test
    fun detectsSourceDirectlyWithoutFullParse() {
        assertEquals(
            CsvMigrationFormat.MOBILLS,
            parser.detectSource("Data;Descrição;Categoria;Conta;Valor\n01/07/2026;A;B;C;-10,00"),
        )
        assertEquals(
            CsvMigrationFormat.ORGANIZZE,
            parser.detectSource("Data;Descrição;Categoria;Valor;Situação\n01/07/2026;A;B;-10,00;Pago"),
        )
        assertEquals(
            CsvMigrationFormat.NUBANK,
            parser.detectSource("Data,Valor,Identificador,Descrição\n01/07/2026,-10.00,id1,A"),
        )
        assertEquals(
            CsvMigrationFormat.INTER,
            parser.detectSource("Data Lançamento;Histórico;Descrição;Valor;Saldo\n01/07/2026;Pix;A;-10,00;100,00"),
        )
    }
}
