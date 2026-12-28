package com.samluiz.gyst.demo

import com.samluiz.gyst.domain.usecase.DefaultCategoryCatalog

/** Fictional, brand-free names used by the seeded data, in both demo languages. */
internal enum class DemoLabel(
    val pt: String,
    val en: String,
) {
    CARD_BLUE("Cartão Azul", "Blue Card"),
    CARD_GREEN("Cartão Verde", "Green Card"),
    SALARY("Salário", "Salary"),
    FREELANCE("Projeto avulso", "Freelance project"),
    RENT("Aluguel", "Rent"),
    GYM("Academia", "Gym"),
    POWER("Conta de luz", "Electricity bill"),
    INTERNET("Internet residencial", "Home internet"),
    MOBILE("Plano de celular", "Phone plan"),
    STREAMING("Streaming de filmes", "Movie streaming"),
    LAPTOP("Notebook", "Laptop"),
    SOFA("Sofá", "Sofa"),
    CAR_INSURANCE("Seguro do carro", "Car insurance"),
    GROCERIES("Compra do mês", "Monthly groceries"),
    MARKET("Feira do bairro", "Farmers market"),
    BAKERY("Padaria da esquina", "Corner bakery"),
    LUNCH("Almoço com a equipe", "Team lunch"),
    DINNER("Jantar japonês", "Japanese dinner"),
    RIDE("Corrida por aplicativo", "Ride share"),
    FUEL("Posto de combustível", "Gas station"),
    PHARMACY("Farmácia", "Pharmacy"),
    CINEMA("Cinema", "Movie theater"),
    BOOKS("Livraria", "Bookstore"),
    CLOTHES("Loja de roupas", "Clothing store"),
    EMERGENCY_GOAL("Reserva de emergência", "Emergency fund"),
    TRIP_GOAL("Viagem de férias", "Vacation trip"),
    EMERGENCY_RESERVE("Investimento com resgate diário", "Daily-liquidity savings"),
    TRIP_RESERVE("Cofrinho da viagem", "Trip savings jar"),
    ;

    fun text(languageCode: String): String = if (languageCode == LANGUAGE_EN) en else pt

    companion object {
        /** Maps any seeded label or default category, in either language, to [languageCode]. */
        fun translator(languageCode: String): (String) -> String {
            val pairs = entries.map { it.pt to it.en } + DefaultCategoryCatalog.templates.map { it.ptName to it.enName }
            val target = if (languageCode == LANGUAGE_EN) pairs.toMap() else pairs.associate { (pt, en) -> en to pt }
            return { label -> target[label] ?: label }
        }
    }
}

internal const val LANGUAGE_PT = "pt"
internal const val LANGUAGE_EN = "en"
