package com.armankrgr.ethpricetracker.btc

import com.armankrgr.ethpricetracker.market.MarketInstrument
import com.armankrgr.ethpricetracker.market.MarketSnapshot
import com.armankrgr.ethpricetracker.market.MarketSnapshotService
import org.springframework.stereotype.Service

@Service
class BtcMarketService(
    private val marketSnapshotService: MarketSnapshotService,
) {
    val instrument = MarketInstrument(
        code = "BTC",
        displayName = "Bitcoin",
        krakenPair = "BTCUSD",
        symbol = "BTC/USD",
        routeSegment = "btc",
    )

    fun snapshot(): MarketSnapshot = marketSnapshotService.snapshot(instrument)
}

