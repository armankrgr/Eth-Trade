package com.armankrgr.ethpricetracker.market

data class MarketInstrument(
    val code: String,
    val displayName: String,
    val krakenPair: String,
    val symbol: String,
    val routeSegment: String,
    val displayOrder: Int = 100,
)
