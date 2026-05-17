package com.armankrgr.ethpricetracker.market

import java.math.BigDecimal
import java.time.Instant

data class PriceQuote(
    val symbol: String,
    val price: BigDecimal,
    val bid: BigDecimal?,
    val ask: BigDecimal?,
    val volume: BigDecimal?,
    val tradeId: Long?,
    val quotedAt: Instant,
    val syntheticSpreadPercent: Double? = null,
)
