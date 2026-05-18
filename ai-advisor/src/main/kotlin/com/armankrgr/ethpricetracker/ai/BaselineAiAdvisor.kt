package com.armankrgr.ethpricetracker.ai

import com.armankrgr.ethpricetracker.market.MarketCandle
import com.armankrgr.ethpricetracker.market.MarketSnapshot
import com.armankrgr.ethpricetracker.market.TradeDirection
import org.springframework.stereotype.Service
import kotlin.math.abs

@Service
class BaselineAiAdvisor(
    private val featureExtractor: AiFeatureExtractor,
    private val heavyAiModelRegistry: HeavyAiModelRegistry? = null,
) : AiAdvisor {
    override fun predict(
        snapshot: MarketSnapshot,
        historicalCandles: List<MarketCandle>,
    ): AiTradePrediction {
        val features = featureExtractor.extract(snapshot, historicalCandles)
        val direction = snapshot.decision.direction
        val selectedScore = when (direction) {
            TradeDirection.LONG -> snapshot.signal.score
            TradeDirection.SHORT -> snapshot.shortSignal.score
            TradeDirection.NONE -> maxOf(snapshot.signal.score, snapshot.shortSignal.score)
        }
        val scoreGap = abs(snapshot.signal.score - snapshot.shortSignal.score)
        val confidence = when (direction) {
            TradeDirection.NONE -> (selectedScore.coerceAtMost(40) / 100.0).coerceIn(0.0, 0.40)
            else -> ((selectedScore * 0.75) + scoreGap.coerceAtMost(20) + features.recentRangePercent.coerceAtMost(5.0))
                .div(100.0)
                .coerceIn(0.0, 0.95)
        }
        val plan = snapshot.decision.plan
        val fallbackPlan = if (plan == null && direction != TradeDirection.NONE) {
            fallbackPlan(snapshot, historicalCandles, direction)
        } else {
            null
        }

        val heavyModel = heavyAiModelRegistry?.loadedModelInfo()
        return AiTradePrediction(
            direction = direction,
            confidence = confidence,
            entry = plan?.entryReference ?: fallbackPlan?.entry,
            stopLoss = plan?.stopLoss ?: fallbackPlan?.stopLoss,
            takeProfit = plan?.targets?.firstOrNull()?.price ?: fallbackPlan?.takeProfit,
            modelVersion = heavyModel?.version ?: "baseline-feature-tradeplan-v2",
            explanation = if (heavyModel == null) {
                "Baseline advisor uses historical OHLCV context and rule-based signal features. Price levels come from the rule plan when available, with a volatility fallback for watch-only predictions."
            } else {
                "Heavy model metadata ${heavyModel.version} is loaded for research tracking with validation win rate ${heavyModel.validationWinRate?.let { "%.2f%%".format(it * 100.0) } ?: "unknown"} and threshold ${heavyModel.recommendedThreshold?.let { "%.2f".format(it) } ?: "unknown"}. Live direction remains rule-primary until a Python or ONNX inference bridge is enabled."
            },
        )
    }

    private fun fallbackPlan(
        snapshot: MarketSnapshot,
        historicalCandles: List<MarketCandle>,
        direction: TradeDirection,
    ): FallbackPlan {
        val entry = snapshot.quote.price.toDouble()
        val range = historicalCandles.takeLast(20)
            .map { it.high.toDouble() - it.low.toDouble() }
            .ifEmpty { listOf(entry * 0.01) }
            .average()
            .coerceAtLeast(entry * 0.005)

        return when (direction) {
            TradeDirection.LONG -> FallbackPlan(
                entry = entry,
                stopLoss = entry - range,
                takeProfit = entry + range * 1.5,
            )
            TradeDirection.SHORT -> FallbackPlan(
                entry = entry,
                stopLoss = entry + range,
                takeProfit = entry - range * 1.5,
            )
            TradeDirection.NONE -> FallbackPlan(entry, entry, entry)
        }
    }

    private data class FallbackPlan(
        val entry: Double,
        val stopLoss: Double,
        val takeProfit: Double,
    )
}
