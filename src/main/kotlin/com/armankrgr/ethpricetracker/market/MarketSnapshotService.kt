package com.armankrgr.ethpricetracker.market

import org.springframework.stereotype.Service

@Service
class MarketSnapshotService(
    private val cryptoPriceService: CryptoPriceService,
    private val technicalIndicatorService: TechnicalIndicatorService,
) {
    fun ethUsd(): MarketSnapshot {
        val quote = cryptoPriceService.ethUsd()
        val candles = cryptoPriceService.ethUsdCandles()
        return technicalIndicatorService.calculate(quote, candles)
    }
}
