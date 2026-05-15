package com.armankrgr.ethpricetracker.market

interface MarketModule {
    val instrument: MarketInstrument

    fun snapshot(): MarketSnapshot
}
