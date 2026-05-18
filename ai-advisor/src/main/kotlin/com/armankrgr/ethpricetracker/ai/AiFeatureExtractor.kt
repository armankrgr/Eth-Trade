package com.armankrgr.ethpricetracker.ai

import com.armankrgr.ethpricetracker.market.MarketCandle
import com.armankrgr.ethpricetracker.market.MarketSnapshot
import org.springframework.stereotype.Component

@Component
class AiFeatureExtractor {
    fun extract(
        snapshot: MarketSnapshot,
        historicalCandles: List<MarketCandle> = emptyList(),
    ): AiFeatureVector {
        val price = snapshot.quote.price.toDouble().coerceAtLeast(0.000001)
        val averages = snapshot.movingAverages.associateBy { it.period }
        val ma20Distance = averages[20]?.let { distancePercent(price, it.value) } ?: 0.0
        val ma50Distance = averages[50]?.let { distancePercent(price, it.value) } ?: 0.0

        return AiFeatureVector(
            rsi = snapshot.rsi.value,
            macdLine = snapshot.macd.macdLine,
            macdSignal = snapshot.macd.signalLine,
            macdHistogram = snapshot.macd.histogram,
            ma20Distance = ma20Distance,
            ma50Distance = ma50Distance,
            longScore = snapshot.signal.score,
            shortScore = snapshot.shortSignal.score,
            supportDistance = snapshot.support.nearestSupport?.let { distancePercent(price, it) },
            resistanceDistance = snapshot.resistance.nearestResistance?.let { distancePercent(price, it) },
            volume = snapshot.quote.volume?.toDouble() ?: 0.0,
            recentRangePercent = recentRangePercent(historicalCandles.ifEmpty { listOf(snapshot.quote.toCandle()) }),
        )
    }

    private fun distancePercent(price: Double, level: Double): Double =
        ((price - level) / price) * 100.0

    private fun recentRangePercent(candles: List<MarketCandle>): Double {
        val recent = candles.takeLast(20)
        if (recent.isEmpty()) {
            return 0.0
        }
        return recent.mapNotNull { candle ->
            val close = candle.close.toDouble()
            if (close <= 0.0) null else ((candle.high.toDouble() - candle.low.toDouble()) / close) * 100.0
        }.ifEmpty { listOf(0.0) }.average()
    }

    private fun com.armankrgr.ethpricetracker.market.PriceQuote.toCandle() = MarketCandle(
        openedAt = quotedAt,
        open = price,
        high = price,
        low = price,
        close = price,
        volume = volume ?: java.math.BigDecimal.ZERO,
    )
}
