package com.armankrgr.ethpricetracker.market

import org.springframework.stereotype.Service

@Service
class MarketSnapshotService(
    private val cryptoPriceService: CryptoPriceService,
    private val technicalIndicatorService: TechnicalIndicatorService,
) {
    fun snapshot(instrument: MarketInstrument): MarketSnapshot {
        val quote = cryptoPriceService.quote(instrument)
        val candles = cryptoPriceService.candles(instrument)
        return technicalIndicatorService.calculate(quote, candles)
    }
}
