package com.armankrgr.ethpricetracker.market

import java.time.Instant

data class MarketSnapshot(
    val quote: PriceQuote,
    val rsi: RsiIndicator,
    val macd: MacdIndicator,
    val movingAverages: List<MovingAverageIndicator>,
    val correction: CorrectionAnalysis,
    val candlePattern: CandlePatternAnalysis,
    val resistance: ResistanceAnalysis,
    val support: SupportAnalysis,
    val decision: TradingDecision,
    val signal: TradingSignal,
    val shortSignal: TradingSignal,
    val generatedAt: Instant,
    val warning: String? = null,
)

data class TradingDecision(
    val title: String,
    val color: SignalColor,
    val direction: TradeDirection,
    val riskLevel: TradeRiskLevel,
    val tradable: Boolean,
    val explanation: String,
    val plan: TradePlan?,
)

data class TradePlan(
    val direction: TradeDirection,
    val entryReference: Double,
    val stopLoss: Double,
    val targets: List<TradeTarget>,
    val explanation: String,
)

data class TradeTarget(
    val label: String,
    val price: Double,
    val rewardRisk: Double,
)

data class RsiIndicator(
    val period: Int,
    val value: Double,
    val status: String,
    val recoveredAbove30: Boolean,
    val movingUpward: Boolean,
    val rejectedBelow70: Boolean,
    val movingDownward: Boolean,
)

data class MacdIndicator(
    val fastPeriod: Int,
    val slowPeriod: Int,
    val signalPeriod: Int,
    val macdLine: Double,
    val signalLine: Double,
    val histogram: Double,
    val status: String,
    val bullishCrossover: Boolean,
    val bearishCrossover: Boolean,
    val histogramImproving: Boolean,
    val histogramWeakening: Boolean,
    val bearish: Boolean,
)

data class MovingAverageIndicator(
    val period: Int,
    val value: Double,
    val status: String,
)

data class CorrectionAnalysis(
    val swingHigh: Double,
    val swingLow: Double,
    val correctionPercent: Double,
    val inPullbackZone: Boolean,
    val status: String,
)

data class CandlePatternAnalysis(
    val latestGreen: Boolean,
    val hammerDetected: Boolean,
    val bullishEngulfingDetected: Boolean,
    val status: String,
)

data class ResistanceAnalysis(
    val nearestResistance: Double?,
    val upsidePercent: Double?,
    val nearResistance: Boolean,
    val status: String,
)

data class SupportAnalysis(
    val nearestSupport: Double?,
    val downsidePercent: Double?,
    val nearSupport: Boolean,
    val status: String,
)

data class TradingSignal(
    val score: Int,
    val color: SignalColor,
    val title: String,
    val riskLevel: TradeRiskLevel,
    val keyConfirmation: Boolean,
    val explanation: String,
    val riskWarning: String?,
    val checklist: List<SignalChecklistItem>,
    val categoryScores: List<SignalCategoryScore>,
)

data class SignalChecklistItem(
    val category: SignalCategory,
    val label: String,
    val passed: Boolean,
    val weight: Int,
    val contribution: Int,
    val explanation: String,
)

data class SignalCategoryScore(
    val category: SignalCategory,
    val score: Int,
    val maxScore: Int,
)

enum class TradeDirection {
    LONG,
    SHORT,
    NONE,
}

enum class TradeRiskLevel {
    NO_TRADE,
    WATCH,
    RISKY_SETUP,
    CONFIRMED_SETUP,
    STRONG_SETUP,
}

enum class SignalCategory {
    TREND,
    MOMENTUM,
    MEAN_REVERSION,
    RISK_REWARD,
    CANDLE,
    VOLUME_LIQUIDITY,
}

enum class SignalColor {
    GREEN,
    YELLOW,
    RED,
}
