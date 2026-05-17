package com.armankrgr.ethpricetracker.market

import java.time.Instant

interface MarketCandleRepository {
    fun latest(
        symbol: String,
        source: String,
        intervalSeconds: Int,
        limit: Int,
    ): List<MarketCandle>

    fun between(
        symbol: String,
        start: Instant,
        end: Instant,
    ): List<MarketCandle>
}
