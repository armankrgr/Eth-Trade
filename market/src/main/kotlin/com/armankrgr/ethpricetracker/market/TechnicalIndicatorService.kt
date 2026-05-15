package com.armankrgr.ethpricetracker.market

import org.springframework.stereotype.Service
import java.math.BigDecimal
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

@Service
class TechnicalIndicatorService {
    fun calculate(quote: PriceQuote, candles: List<MarketCandle>): MarketSnapshot {
        val closes = candles.map { it.close.toDouble() }
        require(closes.size >= 50) { "At least 50 candles are required to calculate indicators" }

        return MarketSnapshot(
            quote = quote,
            rsi = rsi(closes),
            macd = macd(closes),
            movingAverages = listOf(
                movingAverage(20, quote.price, closes),
                movingAverage(50, quote.price, closes),
            ),
            correction = correction(quote.price.toDouble(), candles),
            candlePattern = candlePattern(candles),
            resistance = resistance(quote.price.toDouble(), candles),
            signal = signal(quote.price.toDouble(), closes, candles),
            generatedAt = quote.quotedAt,
        )
    }

    private fun rsi(closes: List<Double>, period: Int = 14): RsiIndicator {
        val values = rsiSeries(closes, period)
        val current = values.last()
        val previous = values.getOrNull(values.lastIndex - 1)
        val recoveredAbove30 = previous != null && previous < 30.0 && current >= 30.0
        val movingUpward = previous != null && current > previous
        val status = when {
            recoveredAbove30 -> "Possible recovery from oversold"
            current < 30.0 -> "Oversold"
            current > 70.0 -> "Overbought"
            current > 50.0 -> "Stronger momentum"
            current >= 30.0 -> "Weak recovery"
            else -> "Neutral"
        }

        return RsiIndicator(
            period = period,
            value = current,
            status = status,
            recoveredAbove30 = recoveredAbove30,
            movingUpward = movingUpward,
        )
    }

    private fun rsiSeries(closes: List<Double>, period: Int): List<Double> {
        require(closes.size > period) { "At least ${period + 1} closes are required to calculate RSI" }

        val values = mutableListOf<Double>()
        for (index in period until closes.size) {
            val window = closes.subList(index - period, index + 1)
            var gains = 0.0
            var losses = 0.0

            for (windowIndex in 1 until window.size) {
                val change = window[windowIndex] - window[windowIndex - 1]
                if (change >= 0.0) {
                    gains += change
                } else {
                    losses += -change
                }
            }

            val averageGain = gains / period
            val averageLoss = losses / period
            values += if (averageLoss == 0.0) 100.0 else 100.0 - (100.0 / (1.0 + averageGain / averageLoss))
        }

        return values
    }

    private fun macd(closes: List<Double>): MacdIndicator {
        val fastPeriod = 12
        val slowPeriod = 26
        val signalPeriod = 9
        val fastEma = ema(closes, fastPeriod)
        val slowEma = ema(closes, slowPeriod)
        val offset = fastEma.size - slowEma.size
        val macdSeries = slowEma.mapIndexed { index, slow -> fastEma[index + offset] - slow }
        val signalSeries = ema(macdSeries, signalPeriod)
        val currentMacd = macdSeries.last()
        val currentSignal = signalSeries.last()
        val histogram = currentMacd - currentSignal
        val previousMacd = macdSeries[macdSeries.lastIndex - 1]
        val previousSignal = signalSeries[signalSeries.lastIndex - 1]
        val previousHistogram = macdSeries[macdSeries.lastIndex - 1] - signalSeries[signalSeries.lastIndex - 1]
        val bullishCrossover = previousMacd <= previousSignal && currentMacd > currentSignal
        val histogramImproving = histogram > previousHistogram

        return MacdIndicator(
            fastPeriod = fastPeriod,
            slowPeriod = slowPeriod,
            signalPeriod = signalPeriod,
            macdLine = currentMacd,
            signalLine = currentSignal,
            histogram = histogram,
            status = if (currentMacd >= currentSignal) "Bullish momentum" else "Bearish momentum",
            bullishCrossover = bullishCrossover,
            histogramImproving = histogramImproving,
            bearish = currentMacd < currentSignal,
        )
    }

    private fun ema(values: List<Double>, period: Int): List<Double> {
        require(values.size >= period) { "At least $period values are required to calculate EMA" }

        val multiplier = 2.0 / (period + 1)
        val first = values.take(period).average()
        val results = mutableListOf(first)

        for (index in period until values.size) {
            results += (values[index] - results.last()) * multiplier + results.last()
        }

        return results
    }

    private fun movingAverage(period: Int, price: BigDecimal, closes: List<Double>): MovingAverageIndicator {
        require(closes.size >= period) { "At least $period closes are required to calculate MA $period" }

        val value = closes.takeLast(period).average()
        return MovingAverageIndicator(
            period = period,
            value = value,
            status = if (price.toDouble() >= value) "Above trend" else "Below trend",
        )
    }

    private fun correction(price: Double, candles: List<MarketCandle>): CorrectionAnalysis {
        val recent = candles.takeLast(80)
        val swingHigh = recent.maxOf { it.high.toDouble() }
        val swingLow = recent.minOf { it.low.toDouble() }
        val range = swingHigh - swingLow
        val correctionPercent = if (range <= 0.0) 0.0 else ((swingHigh - price) / range) * 100.0
        val inZone = correctionPercent in 50.0..78.6

        return CorrectionAnalysis(
            swingHigh = swingHigh,
            swingLow = swingLow,
            correctionPercent = correctionPercent.coerceIn(0.0, 100.0),
            inPullbackZone = inZone,
            status = if (inZone) "Price corrected into 50%-78.6% pullback zone" else "Outside pullback zone",
        )
    }

    private fun candlePattern(candles: List<MarketCandle>): CandlePatternAnalysis {
        require(candles.size >= 2) { "At least 2 candles are required to detect candle patterns" }

        val previous = candles[candles.lastIndex - 1]
        val latest = candles.last()
        val open = latest.open.toDouble()
        val close = latest.close.toDouble()
        val high = latest.high.toDouble()
        val low = latest.low.toDouble()
        val body = abs(close - open)
        val range = max(high - low, 0.000001)
        val lowerWick = min(open, close) - low
        val upperWick = high - max(open, close)
        val latestGreen = close > open
        val hammer = body <= range * 0.35 && lowerWick >= max(body * 2.0, range * 0.35) && upperWick <= range * 0.35
        val previousRed = previous.close < previous.open
        val bullishEngulfing = latestGreen &&
            previousRed &&
            latest.open <= previous.close &&
            latest.close >= previous.open

        val status = when {
            bullishEngulfing -> "Bullish engulfing detected"
            hammer -> "Hammer candle detected"
            latestGreen -> "Latest candle is green"
            else -> "Latest candle is not bullish"
        }

        return CandlePatternAnalysis(
            latestGreen = latestGreen,
            hammerDetected = hammer,
            bullishEngulfingDetected = bullishEngulfing,
            status = status,
        )
    }

    private fun resistance(price: Double, candles: List<MarketCandle>): ResistanceAnalysis {
        val recent = candles.takeLast(80)
        val localHighs = recent.windowed(3)
            .mapNotNull { window ->
                val middle = window[1].high.toDouble()
                if (middle > price && middle >= window[0].high.toDouble() && middle >= window[2].high.toDouble()) middle else null
            }
        val nearest = (localHighs.ifEmpty {
            recent.map { it.high.toDouble() }.filter { it > price }
        }).minOrNull()
        val upside = nearest?.let { ((it - price) / price) * 100.0 }

        return ResistanceAnalysis(
            nearestResistance = nearest,
            upsidePercent = upside,
            status = if (nearest == null) "No clear nearby resistance found" else "Potential upside to nearest resistance",
        )
    }

    private fun signal(price: Double, closes: List<Double>, candles: List<MarketCandle>): TradingSignal {
        val rsi = rsi(closes)
        val macd = macd(closes)
        val ma20 = movingAverage(20, BigDecimal.valueOf(price), closes)
        val ma50 = movingAverage(50, BigDecimal.valueOf(price), closes)
        val correction = correction(price, candles)
        val candle = candlePattern(candles)

        val priceAboveMa20 = price >= ma20.value
        val ma20AboveMa50 = ma20.value >= ma50.value
        val priceBelowMa20AndMa50 = price < ma20.value && price < ma50.value

        val scoringItems = listOf(
            SignalScore("RSI recovered above 30", rsi.recoveredAbove30, 20, "RSI crossed upward above the oversold line."),
            SignalScore("RSI moving upward", rsi.movingUpward, 10, "RSI is improving compared with the previous candle."),
            SignalScore("MACD bullish crossover", macd.bullishCrossover, 20, "MACD line crossed above the signal line."),
            SignalScore("MACD histogram improving", macd.histogramImproving, 10, "MACD histogram is increasing."),
            SignalScore("Price above MA20", priceAboveMa20, 10, "Current price is above the short-term average."),
            SignalScore("MA20 above MA50", ma20AboveMa50, 10, "Short-term average is above the medium-term average."),
            SignalScore("Price corrected into 50%-78.6% pullback zone", correction.inPullbackZone, 10, "Current price is inside the Fibonacci-style pullback zone."),
            SignalScore("Latest candle is green", candle.latestGreen, 5, "Latest candle closed above its open."),
            SignalScore("Hammer candle detected", candle.hammerDetected, 10, "Latest candle has a small body and long lower wick."),
            SignalScore("Bullish engulfing detected", candle.bullishEngulfingDetected, 10, "Latest candle engulfed the previous red candle."),
            SignalScore("RSI still below 30", rsi.value < 30.0, -10, "RSI is oversold, but weakness can continue until price confirms recovery."),
            SignalScore("RSI overbought above 70", rsi.value > 70.0, -20, "RSI is in an overbought risk zone."),
            SignalScore("Price below MA20 and MA50", priceBelowMa20AndMa50, -20, "Price is below both tracked moving averages."),
            SignalScore("MACD bearish", macd.bearish, -20, "MACD line is below the signal line."),
        )

        val score = scoringItems
            .filter { it.active }
            .sumOf { it.points }
            .coerceIn(0, 100)
        val color = when (score) {
            in 70..100 -> SignalColor.GREEN
            in 40..69 -> SignalColor.YELLOW
            else -> SignalColor.RED
        }
        val title = when (color) {
            SignalColor.GREEN -> "Favorable setup"
            SignalColor.YELLOW -> "Waiting for confirmation"
            SignalColor.RED -> "Risky / not confirmed"
        }
        val positiveReasons = scoringItems.filter { it.active && it.points > 0 }.take(3).joinToString { it.label }
        val negativeReasons = scoringItems.filter { it.active && it.points < 0 }.take(2).joinToString { it.label }
        val explanation = when {
            color == SignalColor.GREEN -> "Several confirmation signals are aligned: $positiveReasons. This is a watchlist-quality setup, not a guaranteed buy."
            color == SignalColor.YELLOW -> "Some conditions are constructive, but confirmation is incomplete: ${positiveReasons.ifBlank { "watching momentum and trend" }}."
            else -> "Risk conditions are active: ${negativeReasons.ifBlank { "confirmation signals are weak" }}."
        }

        return TradingSignal(
            score = score,
            color = color,
            title = title,
            explanation = explanation,
            riskWarning = if (color == SignalColor.GREEN) null else "Conditions are weak or incomplete. Informational only, not financial advice.",
            checklist = scoringItems.map {
                SignalChecklistItem(
                    label = it.label,
                    passed = it.active,
                    explanation = it.explanation,
                )
            },
        )
    }

    private data class SignalScore(
        val label: String,
        val active: Boolean,
        val points: Int,
        val explanation: String,
    )
}
