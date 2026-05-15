package com.armankrgr.ethpricetracker.market

import java.math.BigDecimal
import java.time.Instant

data class MarketCandle(
    val openedAt: Instant,
    val low: BigDecimal,
    val high: BigDecimal,
    val open: BigDecimal,
    val close: BigDecimal,
    val volume: BigDecimal,
)
