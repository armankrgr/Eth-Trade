package com.armankrgr.ethpricetracker.ai

import com.armankrgr.ethpricetracker.market.CandlePatternAnalysis
import com.armankrgr.ethpricetracker.market.CorrectionAnalysis
import com.armankrgr.ethpricetracker.market.MacdIndicator
import com.armankrgr.ethpricetracker.market.MarketSnapshot
import com.armankrgr.ethpricetracker.market.MarketCandle
import com.armankrgr.ethpricetracker.market.MovingAverageIndicator
import com.armankrgr.ethpricetracker.market.PriceQuote
import com.armankrgr.ethpricetracker.market.ResistanceAnalysis
import com.armankrgr.ethpricetracker.market.RsiIndicator
import com.armankrgr.ethpricetracker.market.SignalCategory
import com.armankrgr.ethpricetracker.market.SignalCategoryScore
import com.armankrgr.ethpricetracker.market.SignalColor
import com.armankrgr.ethpricetracker.market.SupportAnalysis
import com.armankrgr.ethpricetracker.market.TradeDirection
import com.armankrgr.ethpricetracker.market.TradePlan
import com.armankrgr.ethpricetracker.market.TradeRiskLevel
import com.armankrgr.ethpricetracker.market.TradeTarget
import com.armankrgr.ethpricetracker.market.TradingDecision
import com.armankrgr.ethpricetracker.market.TradingSignal
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.nio.file.Files
import java.time.Instant

class BaselineAiAdvisorTest {
    private val advisor = BaselineAiAdvisor(AiFeatureExtractor())

    @Test
    fun `returns complete trade plan prediction from rule plan`() {
        val prediction = advisor.predict(snapshot())

        assertThat(prediction.direction).isEqualTo(TradeDirection.LONG)
        assertThat(prediction.confidence).isBetween(0.0, 1.0)
        assertThat(prediction.entry).isEqualTo(2_500.0)
        assertThat(prediction.stopLoss).isEqualTo(2_450.0)
        assertThat(prediction.takeProfit).isEqualTo(2_575.0)
        assertThat(prediction.modelVersion).isEqualTo("baseline-feature-tradeplan-v2")
    }

    @Test
    fun `uses configured heavy model metadata version when present`() {
        val metadata = Files.createTempFile("heavy-ai-model", ".json")
        Files.writeString(metadata, """{"modelVersion":"heavy-hourly-test"}""")
        val heavyAdvisor = BaselineAiAdvisor(
            featureExtractor = AiFeatureExtractor(),
            heavyAiModelRegistry = HeavyAiModelRegistry(metadata.toString()),
        )

        val prediction = heavyAdvisor.predict(snapshot())

        assertThat(prediction.modelVersion).isEqualTo("heavy-hourly-test")
        assertThat(prediction.explanation).contains("Heavy model metadata heavy-hourly-test is loaded")
    }

    private fun snapshot(): MarketSnapshot {
        val now = Instant.parse("2026-05-17T12:00:00Z")
        val plan = TradePlan(
            direction = TradeDirection.LONG,
            entryReference = 2_500.0,
            stopLoss = 2_450.0,
            targets = listOf(TradeTarget("Target 1", 2_575.0, 1.5)),
            explanation = "Test plan",
        )
        return MarketSnapshot(
            quote = PriceQuote("ETH/USD", BigDecimal("2500"), BigDecimal("2499"), BigDecimal("2501"), BigDecimal("1000"), null, now),
            rsi = RsiIndicator(14, 58.0, "Stronger momentum", false, true, false, false),
            macd = MacdIndicator(12, 26, 9, 18.0, 12.0, 6.0, "Bullish momentum", false, false, true, false, false),
            movingAverages = listOf(MovingAverageIndicator(20, 2_470.0, "Above trend"), MovingAverageIndicator(50, 2_430.0, "Above trend")),
            correction = CorrectionAnalysis(2_600.0, 2_350.0, 40.0, false, "Outside pullback zone"),
            candlePattern = CandlePatternAnalysis(true, false, false, "Latest candle is green"),
            resistance = ResistanceAnalysis(2_620.0, 4.8, false, "Potential upside to nearest resistance"),
            support = SupportAnalysis(2_430.0, 2.8, true, "Potential downside to nearest support"),
            decision = TradingDecision("Confirmed buy setup", SignalColor.GREEN, TradeDirection.LONG, TradeRiskLevel.CONFIRMED_SETUP, true, "Test decision", plan),
            signal = signal(78),
            shortSignal = signal(32),
            generatedAt = now,
        )
    }

    private fun signal(score: Int) = TradingSignal(
        score = score,
        color = SignalColor.GREEN,
        title = "Confirmed buy setup",
        riskLevel = TradeRiskLevel.CONFIRMED_SETUP,
        keyConfirmation = true,
        explanation = "Test signal",
        riskWarning = null,
        checklist = emptyList(),
        categoryScores = SignalCategory.entries.map { SignalCategoryScore(it, 0, 25) },
    )
}
