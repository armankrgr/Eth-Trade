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
    val signal: TradingSignal,
    val shortSignal: TradingSignal,
    val generatedAt: Instant,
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
    val explanation: String,
    val riskWarning: String?,
    val checklist: List<SignalChecklistItem>,
)

data class SignalChecklistItem(
    val label: String,
    val passed: Boolean,
    val explanation: String,
)

enum class SignalColor {
    GREEN,
    YELLOW,
    RED,
}
