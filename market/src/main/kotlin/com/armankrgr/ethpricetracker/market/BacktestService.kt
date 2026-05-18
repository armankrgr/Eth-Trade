package com.armankrgr.ethpricetracker.market

import java.time.Instant

class BacktestService(
    private val technicalIndicatorService: TechnicalIndicatorService = TechnicalIndicatorService(),
) {
    fun run(
        symbol: String,
        candles: List<MarketCandle>,
        maxHoldingCandles: Int = 30,
        sameCandlePolicy: SameCandlePolicy = SameCandlePolicy.STOP_FIRST,
    ): BacktestReport {
        require(candles.size >= 80) { "At least 80 candles are required to backtest the signal model" }

        val trades = mutableListOf<BacktestTrade>()
        var index = 60
        while (index < candles.lastIndex) {
            val history = candles.subList(0, index + 1)
            val latest = candles[index]
            val quote = PriceQuote(
                symbol = symbol,
                price = latest.close,
                bid = null,
                ask = null,
                volume = latest.volume,
                tradeId = null,
                quotedAt = latest.openedAt,
                syntheticSpreadPercent = syntheticSpreadPercent(history),
            )
            val snapshot = technicalIndicatorService.calculate(quote, history)
            val plan = snapshot.decision.plan

            if (snapshot.decision.tradable && plan != null) {
                val trade = simulateTrade(
                    symbol = symbol,
                    direction = plan.direction,
                    riskLevel = snapshot.decision.riskLevel,
                    score = if (plan.direction == TradeDirection.LONG) snapshot.signal.score else snapshot.shortSignal.score,
                    entryTime = latest.openedAt,
                    entryPrice = latest.close.toDouble(),
                    stopLoss = plan.stopLoss,
                    firstTarget = plan.targets.firstOrNull()?.price,
                    futureCandles = candles.drop(index + 1).take(maxHoldingCandles),
                    sameCandlePolicy = sameCandlePolicy,
                )
                trades += trade
                index += trade.holdingCandles.coerceAtLeast(1)
            } else {
                index++
            }
        }

        val closed = trades.filter { it.outcome != BacktestOutcome.OPEN }
        val wins = closed.count { it.outcome == BacktestOutcome.TARGET_HIT }
        val losses = closed.count { it.outcome == BacktestOutcome.STOP_HIT }

        return BacktestReport(
            symbol = symbol,
            candlesAnalyzed = candles.size,
            trades = trades,
            totalSetups = trades.size,
            wins = wins,
            losses = losses,
            expired = closed.count { it.outcome == BacktestOutcome.EXPIRED },
            winRate = if (wins + losses == 0) 0.0 else wins.toDouble() / (wins + losses).toDouble(),
            setupWinRate = if (closed.isEmpty()) 0.0 else wins.toDouble() / closed.size.toDouble(),
            expiredRate = if (trades.isEmpty()) 0.0 else trades.count { it.outcome == BacktestOutcome.EXPIRED }.toDouble() / trades.size.toDouble(),
            averageR = if (closed.isEmpty()) 0.0 else closed.map { it.resultR }.average(),
        )
    }

    private fun simulateTrade(
        symbol: String,
        direction: TradeDirection,
        riskLevel: TradeRiskLevel,
        score: Int,
        entryTime: Instant,
        entryPrice: Double,
        stopLoss: Double,
        firstTarget: Double?,
        futureCandles: List<MarketCandle>,
        sameCandlePolicy: SameCandlePolicy,
    ): BacktestTrade {
        if (firstTarget == null || direction == TradeDirection.NONE || futureCandles.isEmpty()) {
            return BacktestTrade(
                symbol = symbol,
                direction = direction,
                riskLevel = riskLevel,
                score = score,
                entryTime = entryTime,
                entryPrice = entryPrice,
                stopLoss = stopLoss,
                target = firstTarget,
                outcome = BacktestOutcome.OPEN,
                exitTime = entryTime,
                exitPrice = entryPrice,
                resultR = 0.0,
                holdingCandles = 0,
            )
        }

        val risk = kotlin.math.abs(entryPrice - stopLoss).coerceAtLeast(entryPrice * 0.002)
        futureCandles.forEachIndexed { offset, candle ->
            val low = candle.low.toDouble()
            val high = candle.high.toDouble()
            val stopHit = when (direction) {
                TradeDirection.LONG -> low <= stopLoss
                TradeDirection.SHORT -> high >= stopLoss
                TradeDirection.NONE -> false
            }
            val targetHit = when (direction) {
                TradeDirection.LONG -> high >= firstTarget
                TradeDirection.SHORT -> low <= firstTarget
                TradeDirection.NONE -> false
            }

            val outcome = when {
                stopHit && targetHit -> when (sameCandlePolicy) {
                    SameCandlePolicy.STOP_FIRST -> BacktestOutcome.STOP_HIT
                    SameCandlePolicy.TARGET_FIRST -> BacktestOutcome.TARGET_HIT
                    SameCandlePolicy.AMBIGUOUS -> BacktestOutcome.AMBIGUOUS
                }
                stopHit -> BacktestOutcome.STOP_HIT
                targetHit -> BacktestOutcome.TARGET_HIT
                else -> null
            }
            if (outcome != null) {
                val exitPrice = when (outcome) {
                    BacktestOutcome.STOP_HIT,
                    BacktestOutcome.AMBIGUOUS -> stopLoss
                    BacktestOutcome.TARGET_HIT -> firstTarget
                    BacktestOutcome.EXPIRED,
                    BacktestOutcome.OPEN -> entryPrice
                }
                return BacktestTrade(
                    symbol = symbol,
                    direction = direction,
                    riskLevel = riskLevel,
                    score = score,
                    entryTime = entryTime,
                    entryPrice = entryPrice,
                    stopLoss = stopLoss,
                    target = firstTarget,
                    outcome = outcome,
                    exitTime = candle.openedAt,
                    exitPrice = exitPrice,
                    resultR = resultR(direction, entryPrice, exitPrice, risk),
                    holdingCandles = offset + 1,
                )
            }
        }

        val exit = futureCandles.last()
        return BacktestTrade(
            symbol = symbol,
            direction = direction,
            riskLevel = riskLevel,
            score = score,
            entryTime = entryTime,
            entryPrice = entryPrice,
            stopLoss = stopLoss,
            target = firstTarget,
            outcome = BacktestOutcome.EXPIRED,
            exitTime = exit.openedAt,
            exitPrice = exit.close.toDouble(),
            resultR = resultR(direction, entryPrice, exit.close.toDouble(), risk),
            holdingCandles = futureCandles.size,
        )
    }

    private fun resultR(direction: TradeDirection, entryPrice: Double, exitPrice: Double, risk: Double): Double =
        when (direction) {
            TradeDirection.LONG -> (exitPrice - entryPrice) / risk
            TradeDirection.SHORT -> (entryPrice - exitPrice) / risk
            TradeDirection.NONE -> 0.0
        }

    private fun syntheticSpreadPercent(candles: List<MarketCandle>): Double {
        val recent = candles.takeLast(20)
        if (recent.isEmpty()) {
            return 0.35
        }
        val averageRangePercent = recent.mapNotNull { candle ->
            val close = candle.close.toDouble()
            if (close <= 0.0) null else ((candle.high.toDouble() - candle.low.toDouble()) / close) * 100.0
        }.ifEmpty { listOf(0.35) }.average()

        return averageRangePercent
            .div(8.0)
            .coerceIn(0.03, 0.35)
    }
}

data class BacktestReport(
    val symbol: String,
    val candlesAnalyzed: Int,
    val trades: List<BacktestTrade>,
    val totalSetups: Int,
    val wins: Int,
    val losses: Int,
    val expired: Int,
    val winRate: Double,
    val setupWinRate: Double,
    val expiredRate: Double,
    val averageR: Double,
)

data class BacktestTrade(
    val symbol: String,
    val direction: TradeDirection,
    val riskLevel: TradeRiskLevel,
    val score: Int,
    val entryTime: Instant,
    val entryPrice: Double,
    val stopLoss: Double,
    val target: Double?,
    val outcome: BacktestOutcome,
    val exitTime: Instant,
    val exitPrice: Double,
    val resultR: Double,
    val holdingCandles: Int,
)

enum class BacktestOutcome {
    TARGET_HIT,
    STOP_HIT,
    AMBIGUOUS,
    EXPIRED,
    OPEN,
}

enum class SameCandlePolicy {
    STOP_FIRST,
    TARGET_FIRST,
    AMBIGUOUS,
}
