package com.armankrgr.ethpricetracker.ai

import com.armankrgr.ethpricetracker.market.MarketCandle
import com.armankrgr.ethpricetracker.market.MarketSnapshot
import com.armankrgr.ethpricetracker.market.TradeDirection

interface AiAdvisor {
    fun predict(
        snapshot: MarketSnapshot,
        historicalCandles: List<MarketCandle> = emptyList(),
    ): AiTradePrediction
}

data class AiTradePrediction(
    val direction: TradeDirection,
    val confidence: Double,
    val entry: Double?,
    val stopLoss: Double?,
    val takeProfit: Double?,
    val modelVersion: String,
    val explanation: String,
)
