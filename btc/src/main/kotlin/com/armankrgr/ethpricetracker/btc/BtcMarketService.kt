package com.armankrgr.ethpricetracker.btc

import com.armankrgr.ethpricetracker.market.MarketInstrument
import com.armankrgr.ethpricetracker.market.MarketModule
import com.armankrgr.ethpricetracker.market.MarketSnapshot
import com.armankrgr.ethpricetracker.market.MarketSnapshotService
import org.springframework.stereotype.Service

@Service
class BtcMarketService(
    private val marketSnapshotService: MarketSnapshotService,
) : MarketModule {
    override val instrument = MarketInstrument(
        code = "BTC",
        displayName = "Bitcoin",
        krakenPair = "BTCUSD",
        symbol = "BTC/USD",
        routeSegment = "btc",
        displayOrder = 20,
    )

    override fun snapshot(): MarketSnapshot = marketSnapshotService.snapshot(instrument)
}
