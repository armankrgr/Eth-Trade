package com.armankrgr.ethpricetracker.market

import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Service
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

@Service
class TechnicalIndicatorService(
    @Value("\${market.signals.weights.trend:25}") private val trendWeight: Int = 25,
    @Value("\${market.signals.weights.momentum:25}") private val momentumWeight: Int = 25,
    @Value("\${market.signals.weights.mean-reversion:15}") private val meanReversionWeight: Int = 15,
    @Value("\${market.signals.weights.risk-reward:20}") private val riskRewardWeight: Int = 20,
    @Value("\${market.signals.weights.candle:10}") private val candleWeight: Int = 10,
    @Value("\${market.signals.weights.volume-liquidity:5}") private val volumeLiquidityWeight: Int = 5,
) {
    fun calculate(quote: PriceQuote, candles: List<MarketCandle>): MarketSnapshot {
        val closes = candles.map { it.close.toDouble() }
        require(closes.size >= 50) { "At least 50 candles are required to calculate indicators" }
        val context = indicators(quote, closes, candles)
        val longSignal = signal(context)
        val shortSignal = shortSignal(context)

        return MarketSnapshot(
            quote = quote,
            rsi = context.rsi,
            macd = context.macd,
            movingAverages = listOf(context.ma20, context.ma50),
            correction = context.correction,
            candlePattern = context.candle,
            resistance = context.resistance,
            support = context.support,
            decision = decision(longSignal, shortSignal, quote, candles),
            signal = longSignal,
            shortSignal = shortSignal,
            generatedAt = quote.quotedAt,
        )
    }

    private fun indicators(
        quote: PriceQuote,
        closes: List<Double>,
        candles: List<MarketCandle>,
    ): IndicatorContext {
        val price = quote.price.toDouble()
        return IndicatorContext(
            quote = quote,
            price = price,
            rsi = rsi(closes),
            macd = macd(closes),
            ma20 = movingAverage(20, quote.price, closes),
            ma50 = movingAverage(50, quote.price, closes),
            correction = correction(price, candles),
            candle = candlePattern(candles),
            resistance = resistance(price, candles),
            support = support(price, candles),
        )
    }

    private fun decision(
        longSignal: TradingSignal,
        shortSignal: TradingSignal,
        quote: PriceQuote,
        candles: List<MarketCandle>,
    ): TradingDecision {
        val scoreGap = 15
        val selected = when {
            longSignal.riskLevel != TradeRiskLevel.NO_TRADE &&
                longSignal.score >= shortSignal.score + scoreGap -> TradeDirection.LONG
            shortSignal.riskLevel != TradeRiskLevel.NO_TRADE &&
                shortSignal.score >= longSignal.score + scoreGap -> TradeDirection.SHORT
            longSignal.score >= 40 && longSignal.score > shortSignal.score -> TradeDirection.LONG
            shortSignal.score >= 40 && shortSignal.score > longSignal.score -> TradeDirection.SHORT
            else -> TradeDirection.NONE
        }

        val selectedSignal = when (selected) {
            TradeDirection.LONG -> longSignal
            TradeDirection.SHORT -> shortSignal
            TradeDirection.NONE -> null
        }
        val tradable = selectedSignal?.riskLevel in setOf(
            TradeRiskLevel.RISKY_SETUP,
            TradeRiskLevel.CONFIRMED_SETUP,
            TradeRiskLevel.STRONG_SETUP,
        )

        return when (selected) {
            TradeDirection.LONG -> TradingDecision(
                title = when (selectedSignal!!.riskLevel) {
                    TradeRiskLevel.WATCH -> "Watch buy"
                    TradeRiskLevel.RISKY_SETUP -> "Risky buy setup"
                    TradeRiskLevel.CONFIRMED_SETUP -> "Confirmed buy setup"
                    TradeRiskLevel.STRONG_SETUP -> "Strong buy setup"
                    TradeRiskLevel.NO_TRADE -> "Wait"
                },
                color = selectedSignal.color,
                direction = TradeDirection.LONG,
                riskLevel = selectedSignal.riskLevel,
                tradable = tradable,
                explanation = decisionExplanation(TradeDirection.LONG, selectedSignal, shortSignal),
                plan = if (tradable) tradePlan(TradeDirection.LONG, quote.price.toDouble(), candles) else null,
            )
            TradeDirection.SHORT -> TradingDecision(
                title = when (selectedSignal!!.riskLevel) {
                    TradeRiskLevel.WATCH -> "Watch sell"
                    TradeRiskLevel.RISKY_SETUP -> "Risky sell setup"
                    TradeRiskLevel.CONFIRMED_SETUP -> "Confirmed sell setup"
                    TradeRiskLevel.STRONG_SETUP -> "Strong sell setup"
                    TradeRiskLevel.NO_TRADE -> "Wait"
                },
                color = selectedSignal.color,
                direction = TradeDirection.SHORT,
                riskLevel = selectedSignal.riskLevel,
                tradable = tradable,
                explanation = decisionExplanation(TradeDirection.SHORT, selectedSignal, longSignal),
                plan = if (tradable) tradePlan(TradeDirection.SHORT, quote.price.toDouble(), candles) else null,
            )
            TradeDirection.NONE -> TradingDecision(
                title = "Wait",
                color = SignalColor.RED,
                direction = TradeDirection.NONE,
                riskLevel = TradeRiskLevel.NO_TRADE,
                tradable = false,
                explanation = "No clear trade. A weak buy score does not create a sell signal, and a weak sell score does not create a buy signal.",
                plan = null,
            )
        }
    }

    private fun rsi(closes: List<Double>, period: Int = 14): RsiIndicator {
        val values = rsiSeries(closes, period)
        val current = values.last()
        val previous = values.getOrNull(values.lastIndex - 1)
        val recoveredAbove30 = previous != null && previous < 30.0 && current >= 30.0
        val movingUpward = previous != null && current > previous
        val rejectedBelow70 = previous != null && previous > 70.0 && current <= 70.0
        val movingDownward = previous != null && current < previous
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
            rejectedBelow70 = rejectedBelow70,
            movingDownward = movingDownward,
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
        val bearishCrossover = previousMacd >= previousSignal && currentMacd < currentSignal
        val histogramImproving = histogram > previousHistogram
        val histogramWeakening = histogram < previousHistogram

        return MacdIndicator(
            fastPeriod = fastPeriod,
            slowPeriod = slowPeriod,
            signalPeriod = signalPeriod,
            macdLine = currentMacd,
            signalLine = currentSignal,
            histogram = histogram,
            status = if (currentMacd >= currentSignal) "Bullish momentum" else "Bearish momentum",
            bullishCrossover = bullishCrossover,
            bearishCrossover = bearishCrossover,
            histogramImproving = histogramImproving,
            histogramWeakening = histogramWeakening,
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
        val nearResistance = upside != null && upside <= 3.0

        return ResistanceAnalysis(
            nearestResistance = nearest,
            upsidePercent = upside,
            nearResistance = nearResistance,
            status = if (nearest == null) "No clear nearby resistance found" else "Potential upside to nearest resistance",
        )
    }

    private fun support(price: Double, candles: List<MarketCandle>): SupportAnalysis {
        val recent = candles.takeLast(80)
        val localLows = recent.windowed(3)
            .mapNotNull { window ->
                val middle = window[1].low.toDouble()
                if (middle < price && middle <= window[0].low.toDouble() && middle <= window[2].low.toDouble()) middle else null
            }
        val nearest = (localLows.ifEmpty {
            recent.map { it.low.toDouble() }.filter { it < price }
        }).maxOrNull()
        val downside = nearest?.let { ((price - it) / price) * 100.0 }
        val nearSupport = downside != null && downside <= 3.0

        return SupportAnalysis(
            nearestSupport = nearest,
            downsidePercent = downside,
            nearSupport = nearSupport,
            status = if (nearest == null) "No clear nearby support found" else "Potential downside to nearest support",
        )
    }

    private fun signal(context: IndicatorContext): TradingSignal {
        val quote = context.quote
        val price = context.price
        val rsi = context.rsi
        val macd = context.macd
        val ma20 = context.ma20
        val ma50 = context.ma50
        val correction = context.correction
        val candle = context.candle
        val resistance = context.resistance
        val support = context.support

        val priceAboveMa20 = price >= ma20.value
        val ma20AboveMa50 = ma20.value >= ma50.value
        val priceBelowMa20AndMa50 = price < ma20.value && price < ma50.value
        val macdBullish = !macd.bearish
        val roomToResistance = resistance.upsidePercent?.let { it >= 2.0 } ?: true
        val notTooCloseToSupport = support.downsidePercent?.let { it >= 1.0 } ?: true
        val spreadOk = acceptableSpreadPercent(quote, price)

        val scoringItems = listOf(
            SignalScore(SignalCategory.TREND, "Price above MA20", priceAboveMa20, 9, "Current price is above the short-term average."),
            SignalScore(SignalCategory.TREND, "MA20 above MA50", ma20AboveMa50, 10, "Short-term average is above the medium-term average."),
            SignalScore(SignalCategory.TREND, "Price below MA20 and MA50", priceBelowMa20AndMa50, -8, "Price is below both tracked moving averages."),
            SignalScore(SignalCategory.MOMENTUM, "MACD bullish", macdBullish, 8, "MACD line is above the signal line."),
            SignalScore(SignalCategory.MOMENTUM, "MACD bullish crossover", macd.bullishCrossover, 9, "MACD line crossed above the signal line."),
            SignalScore(SignalCategory.MOMENTUM, "MACD histogram improving", macd.histogramImproving, 8, "MACD histogram is increasing."),
            SignalScore(SignalCategory.MEAN_REVERSION, "RSI recovered above 30", rsi.recoveredAbove30, 8, "RSI crossed upward above the oversold line."),
            SignalScore(SignalCategory.MEAN_REVERSION, "RSI moving upward", rsi.movingUpward && rsi.value >= 30.0, 4, "RSI is improving compared with the previous candle."),
            SignalScore(SignalCategory.MEAN_REVERSION, "Price corrected into 50%-78.6% pullback zone", correction.inPullbackZone, 3, "Current price is inside the Fibonacci-style pullback zone."),
            SignalScore(SignalCategory.MEAN_REVERSION, "RSI overbought above 70", rsi.value > 70.0, -6, "RSI is in an overbought risk zone."),
            SignalScore(SignalCategory.RISK_REWARD, "Room to nearest resistance", roomToResistance, 10, "There is at least 2% room before the nearest resistance area."),
            SignalScore(SignalCategory.RISK_REWARD, "Price not too close to support", notTooCloseToSupport, 5, "Price is not sitting directly on the nearest support area."),
            SignalScore(SignalCategory.RISK_REWARD, "Price near resistance", resistance.nearResistance, -7, "Current price is close to a recent resistance area."),
            SignalScore(SignalCategory.CANDLE, "Latest candle is green", candle.latestGreen, 4, "Latest candle closed above its open."),
            SignalScore(SignalCategory.CANDLE, "Hammer candle detected", candle.hammerDetected, 3, "Latest candle has a small body and long lower wick."),
            SignalScore(SignalCategory.CANDLE, "Bullish engulfing detected", candle.bullishEngulfingDetected, 3, "Latest candle engulfed the previous red candle."),
            SignalScore(SignalCategory.VOLUME_LIQUIDITY, "Volume available", quote.volume != null && quote.volume > BigDecimal.ZERO, 3, "The exchange provided recent traded volume."),
            SignalScore(SignalCategory.VOLUME_LIQUIDITY, "Bid ask spread is acceptable", spreadOk, 2, "Bid and ask are close enough for cleaner execution."),
        )

        return buildSignal(
            direction = TradeDirection.LONG,
            scoringItems = scoringItems,
            keyConfirmation = (priceAboveMa20 && ma20AboveMa50 && macdBullish) ||
                (macd.bullishCrossover && rsi.movingUpward),
        )
    }

    private fun buildSignal(
        direction: TradeDirection,
        scoringItems: List<SignalScore>,
        keyConfirmation: Boolean,
    ): TradingSignal {
        val categoryScores = SignalCategory.entries.map { category ->
            val score = scoringItems
                .filter { it.category == category && it.active }
                .sumOf { it.points }
                .coerceIn(0, categoryWeight(category))

            SignalCategoryScore(
                category = category,
                score = score,
                maxScore = categoryWeight(category),
            )
        }
        val score = categoryScores.sumOf { it.score }.coerceIn(0, 100)
        val riskLevel = riskLevel(score, keyConfirmation)
        val color = when (riskLevel) {
            TradeRiskLevel.STRONG_SETUP,
            TradeRiskLevel.CONFIRMED_SETUP -> SignalColor.GREEN
            TradeRiskLevel.RISKY_SETUP,
            TradeRiskLevel.WATCH -> SignalColor.YELLOW
            TradeRiskLevel.NO_TRADE -> SignalColor.RED
        }
        val activePositive = scoringItems
            .filter { it.active && it.points > 0 }
            .sortedByDescending { it.points }
            .take(4)
        val activeRisk = scoringItems
            .filter { it.active && it.points < 0 }
            .sortedBy { it.points }
            .take(2)
        val title = title(direction, riskLevel)
        val explanation = signalExplanation(direction, activePositive, activeRisk, riskLevel, keyConfirmation)
        val riskWarning = when (riskLevel) {
            TradeRiskLevel.NO_TRADE -> "Conditions are weak or incomplete. Informational only, not financial advice."
            TradeRiskLevel.WATCH -> "Some signals are aligned, but this is still watchlist quality. Informational only, not financial advice."
            TradeRiskLevel.RISKY_SETUP -> "Tradable only with higher risk because confirmation is not broad. Informational only, not financial advice."
            TradeRiskLevel.CONFIRMED_SETUP -> "Multiple weighted confirmations are aligned. Informational only, not financial advice."
            TradeRiskLevel.STRONG_SETUP -> "Strong weighted alignment, but risk control is still required. Informational only, not financial advice."
        }

        return TradingSignal(
            score = score,
            color = color,
            title = title,
            riskLevel = riskLevel,
            keyConfirmation = keyConfirmation,
            explanation = explanation,
            riskWarning = riskWarning,
            checklist = scoringItems.map {
                SignalChecklistItem(
                    category = it.category,
                    label = it.label,
                    passed = it.active,
                    weight = abs(it.points),
                    contribution = if (it.active) it.points else 0,
                    explanation = it.explanation,
                )
            },
            categoryScores = categoryScores,
        )
    }

    private fun shortSignal(context: IndicatorContext): TradingSignal {
        val quote = context.quote
        val price = context.price
        val rsi = context.rsi
        val macd = context.macd
        val ma20 = context.ma20
        val ma50 = context.ma50
        val resistance = context.resistance
        val support = context.support
        val candle = context.candle

        val priceBelowMa20 = price < ma20.value
        val ma20BelowMa50 = ma20.value < ma50.value
        val priceAboveMa20AndMa50 = price > ma20.value && price > ma50.value
        val latestRed = !candle.latestGreen
        val roomToSupport = support.downsidePercent?.let { it >= 3.0 } ?: false
        val spreadOk = acceptableSpreadPercent(quote, price)

        val scoringItems = listOf(
            SignalScore(SignalCategory.TREND, "Price below MA20", priceBelowMa20, 9, "Current price is below the short-term average."),
            SignalScore(SignalCategory.TREND, "MA20 below MA50", ma20BelowMa50, 10, "Short-term average is below the medium-term average."),
            SignalScore(SignalCategory.TREND, "Price above MA20 and MA50", priceAboveMa20AndMa50, -8, "Price is above both tracked moving averages."),
            SignalScore(SignalCategory.MOMENTUM, "MACD bearish", macd.bearish, 8, "MACD line is below the signal line."),
            SignalScore(SignalCategory.MOMENTUM, "MACD bearish crossover", macd.bearishCrossover, 9, "MACD line crossed below the signal line."),
            SignalScore(SignalCategory.MOMENTUM, "MACD histogram weakening", macd.histogramWeakening, 8, "MACD histogram is decreasing."),
            SignalScore(SignalCategory.MEAN_REVERSION, "RSI rejected below 70", rsi.rejectedBelow70, 8, "RSI fell back below the overbought line."),
            SignalScore(SignalCategory.MEAN_REVERSION, "RSI moving downward", rsi.movingDownward, 4, "RSI is weakening compared with the previous candle."),
            SignalScore(SignalCategory.MEAN_REVERSION, "RSI oversold below 30", rsi.value < 30.0, -6, "RSI is already oversold, so downside entries can be late."),
            SignalScore(SignalCategory.RISK_REWARD, "Room to nearest support", roomToSupport, 10, "There is at least 3% room before the nearest support area."),
            SignalScore(SignalCategory.RISK_REWARD, "Price near resistance", resistance.nearResistance, 5, "Current price is close to a recent resistance area."),
            SignalScore(SignalCategory.RISK_REWARD, "Price already near support", support.nearSupport, -7, "Current price is already close to support, so downside reward may be limited."),
            SignalScore(SignalCategory.CANDLE, "Latest candle is red", latestRed, 5, "Latest candle closed below its open."),
            SignalScore(SignalCategory.VOLUME_LIQUIDITY, "Volume available", quote.volume != null && quote.volume > BigDecimal.ZERO, 3, "The exchange provided recent traded volume."),
            SignalScore(SignalCategory.VOLUME_LIQUIDITY, "Bid ask spread is acceptable", spreadOk, 2, "Bid and ask are close enough for cleaner execution."),
        )

        return buildSignal(
            direction = TradeDirection.SHORT,
            scoringItems = scoringItems,
            keyConfirmation = (priceBelowMa20 && ma20BelowMa50 && macd.bearish) ||
                (macd.bearishCrossover && rsi.movingDownward),
        )
    }

    private fun decisionExplanation(
        direction: TradeDirection,
        selectedSignal: TradingSignal,
        otherSignal: TradingSignal,
    ): String {
        val selectedSide = if (direction == TradeDirection.LONG) "buy/long" else "sell/short"
        val otherSide = if (direction == TradeDirection.LONG) "sell/short" else "buy/long"
        val strongest = selectedSignal.checklist
            .filter { it.passed && it.contribution > 0 }
            .sortedByDescending { it.contribution }
            .take(3)
            .joinToString(", ") { it.label }
            .ifBlank { "no major confirmations" }
        val riskNotes = selectedSignal.checklist
            .filter { it.passed && it.contribution < 0 }
            .take(2)
            .joinToString(", ") { it.label }

        return buildString {
            append("The $selectedSide side is stronger because these weighted signals are aligned: $strongest.")
            append(" The $otherSide side is not strong enough on its own (${otherSignal.score}%).")
            if (riskNotes.isNotBlank()) {
                append(" Active risk notes: $riskNotes.")
            }
            append(" This is informational only, not financial advice.")
        }
    }

    private fun tradePlan(direction: TradeDirection, price: Double, candles: List<MarketCandle>): TradePlan {
        val correction = correction(price, candles)
        val support = support(price, candles)
        val resistance = resistance(price, candles)
        val recentRange = max(correction.swingHigh - correction.swingLow, price * 0.01)
        val stopLoss = when (direction) {
            TradeDirection.LONG -> {
                val baseSupport = support.nearestSupport ?: correction.swingLow
                min(baseSupport * 0.9975, price - recentRange * 0.12).takeIf { it < price } ?: price * 0.985
            }
            TradeDirection.SHORT -> {
                val baseResistance = resistance.nearestResistance ?: correction.swingHigh
                max(baseResistance * 1.0025, price + recentRange * 0.12).takeIf { it > price } ?: price * 1.015
            }
            TradeDirection.NONE -> price
        }
        val risk = max(abs(price - stopLoss), price * 0.005)
        val candidates = when (direction) {
            TradeDirection.LONG -> listOfNotNull(
                price + risk * 1.5,
                resistance.nearestResistance?.takeIf { it > price && abs(it - price) / risk >= 1.2 },
                correction.swingHigh.takeIf { it > price && abs(it - price) / risk >= 1.2 },
                price + risk * 2.0,
                price + risk * 3.0,
            ).filter { it > price }.sorted()
            TradeDirection.SHORT -> listOfNotNull(
                price - risk * 1.5,
                support.nearestSupport?.takeIf { it < price && abs(it - price) / risk >= 1.2 },
                correction.swingLow.takeIf { it < price && abs(it - price) / risk >= 1.2 },
                price - risk * 2.0,
                price - risk * 3.0,
            ).filter { it < price }.sortedDescending()
            TradeDirection.NONE -> emptyList()
        }
        val targets = candidates
            .distinctBy { roundPrice(it) }
            .take(4)
            .mapIndexed { index, target ->
                TradeTarget(
                    label = "Target ${index + 1}",
                    price = roundPrice(target),
                    rewardRisk = roundRatio(abs(target - price) / risk),
                )
            }

        return TradePlan(
            direction = direction,
            entryReference = roundPrice(price),
            stopLoss = roundPrice(stopLoss),
            targets = targets,
            explanation = "Stop and targets use nearby support/resistance, swing range, and simple reward/risk levels. Informational only, not financial advice.",
        )
    }

    private fun riskLevel(score: Int, keyConfirmation: Boolean): TradeRiskLevel =
        when {
            score < 35 -> TradeRiskLevel.NO_TRADE
            score < 55 || !keyConfirmation -> TradeRiskLevel.WATCH
            score < 70 -> TradeRiskLevel.RISKY_SETUP
            score < 85 -> TradeRiskLevel.CONFIRMED_SETUP
            else -> TradeRiskLevel.STRONG_SETUP
        }

    private fun title(direction: TradeDirection, riskLevel: TradeRiskLevel): String =
        when (direction) {
            TradeDirection.LONG -> when (riskLevel) {
                TradeRiskLevel.NO_TRADE -> "Long no trade"
                TradeRiskLevel.WATCH -> "Watch buy"
                TradeRiskLevel.RISKY_SETUP -> "Risky buy setup"
                TradeRiskLevel.CONFIRMED_SETUP -> "Confirmed buy setup"
                TradeRiskLevel.STRONG_SETUP -> "Strong buy setup"
            }
            TradeDirection.SHORT -> when (riskLevel) {
                TradeRiskLevel.NO_TRADE -> "Short no trade"
                TradeRiskLevel.WATCH -> "Watch sell"
                TradeRiskLevel.RISKY_SETUP -> "Risky sell setup"
                TradeRiskLevel.CONFIRMED_SETUP -> "Confirmed sell setup"
                TradeRiskLevel.STRONG_SETUP -> "Strong sell setup"
            }
            TradeDirection.NONE -> "Wait"
        }

    private fun signalExplanation(
        direction: TradeDirection,
        confirmations: List<SignalScore>,
        risks: List<SignalScore>,
        riskLevel: TradeRiskLevel,
        keyConfirmation: Boolean,
    ): String {
        val side = if (direction == TradeDirection.LONG) "buy/long" else "sell/short"
        val confirmationText = confirmations.joinToString(", ") { it.label }.ifBlank { "no strong confirmations yet" }
        val keyText = if (keyConfirmation) {
            "Key confirmation is present."
        } else {
            "Key trend or momentum confirmation is still missing."
        }
        val riskText = risks.joinToString(", ") { it.label }.ifBlank { "no major penalty signal is active" }
        return "$side score is ${riskLevel.name.lowercase().replace('_', ' ')}. Confirmations: $confirmationText. $keyText Risk notes: $riskText. Informational only, not financial advice."
    }

    private fun categoryWeight(category: SignalCategory): Int =
        when (category) {
            SignalCategory.TREND -> trendWeight
            SignalCategory.MOMENTUM -> momentumWeight
            SignalCategory.MEAN_REVERSION -> meanReversionWeight
            SignalCategory.RISK_REWARD -> riskRewardWeight
            SignalCategory.CANDLE -> candleWeight
            SignalCategory.VOLUME_LIQUIDITY -> volumeLiquidityWeight
        }.coerceAtLeast(0)

    private fun roundPrice(value: Double): Double =
        BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP).toDouble()

    private fun roundRatio(value: Double): Double =
        BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP).toDouble()

    private fun acceptableSpreadPercent(quote: PriceQuote, price: Double): Boolean {
        if (price <= 0.0) {
            return false
        }
        val bid = quote.bid
        val ask = quote.ask
        return if (bid != null && ask != null) {
            ((ask.toDouble() - bid.toDouble()) / price) * 100.0 <= 0.35
        } else {
            quote.syntheticSpreadPercent?.let { it <= 0.35 } ?: false
        }
    }

    private data class SignalScore(
        val category: SignalCategory,
        val label: String,
        val active: Boolean,
        val points: Int,
        val explanation: String,
    )

    private data class IndicatorContext(
        val quote: PriceQuote,
        val price: Double,
        val rsi: RsiIndicator,
        val macd: MacdIndicator,
        val ma20: MovingAverageIndicator,
        val ma50: MovingAverageIndicator,
        val correction: CorrectionAnalysis,
        val candle: CandlePatternAnalysis,
        val resistance: ResistanceAnalysis,
        val support: SupportAnalysis,
    )
}
