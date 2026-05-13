package com.armankrgr.ethpricetracker.web

import com.armankrgr.ethpricetracker.market.CryptoPriceService
import com.armankrgr.ethpricetracker.market.PriceQuote
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.web.bind.annotation.GetMapping
import java.math.BigDecimal
import java.text.NumberFormat
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@Controller
class PriceController(
    private val cryptoPriceService: CryptoPriceService,
) {
    private val moneyFormat = NumberFormat.getCurrencyInstance(Locale.US)
    private val decimalFormat = NumberFormat.getNumberInstance(Locale.US).apply {
        minimumFractionDigits = 2
        maximumFractionDigits = 8
    }
    private val timeFormat = DateTimeFormatter.ofPattern("HH:mm:ss 'UTC'")
        .withZone(ZoneId.of("UTC"))

    @GetMapping("/")
    fun index(model: Model): String {
        addQuoteModel(model)
        return "index"
    }

    @GetMapping("/price")
    fun price(model: Model): String {
        addQuoteModel(model)
        return "fragments/price-card :: priceCard"
    }

    private fun addQuoteModel(model: Model) {
        runCatching { cryptoPriceService.ethUsd() }
            .onSuccess { model.addAttribute("quote", it.toView()) }
            .onFailure { model.addAttribute("error", "Could not load the latest ETH/USD price.") }
    }

    private fun PriceQuote.toView() = PriceQuoteView(
        symbol = symbol,
        price = moneyFormat.format(price),
        bid = bid?.asDecimal(),
        ask = ask?.asDecimal(),
        volume = volume?.asDecimal(),
        tradeId = tradeId?.toString(),
        quotedAt = timeFormat.format(quotedAt),
    )

    private fun BigDecimal.asDecimal(): String = decimalFormat.format(this)
}

data class PriceQuoteView(
    val symbol: String,
    val price: String,
    val bid: String?,
    val ask: String?,
    val volume: String?,
    val tradeId: String?,
    val quotedAt: String,
)
