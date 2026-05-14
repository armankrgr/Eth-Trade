package com.armankrgr.ethpricetracker.eth

import com.armankrgr.ethpricetracker.market.MarketInstrument
import com.armankrgr.ethpricetracker.market.MarketSnapshot
import com.armankrgr.ethpricetracker.market.MarketSnapshotService
import org.springframework.stereotype.Service

@Service
class EthMarketService(
    private val marketSnapshotService: MarketSnapshotService,
) {
    val instrument = MarketInstrument(
        code = "ETH",
        displayName = "Ethereum",
        krakenPair = "ETHUSD",
        symbol = "ETH/USD",
        routeSegment = "eth",
    )

    fun snapshot(): MarketSnapshot = marketSnapshotService.snapshot(instrument)
}

