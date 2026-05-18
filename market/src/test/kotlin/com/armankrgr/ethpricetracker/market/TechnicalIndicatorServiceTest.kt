package com.armankrgr.ethpricetracker.market

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant

class TechnicalIndicatorServiceTest {
    private val service = TechnicalIndicatorService()

    @Test
    fun `calculates indicators from historical closes`() {
        val candles = (1..60).map { index ->
            val close = BigDecimal(2000 + index)
            MarketCandle(
                openedAt = Instant.ofEpochSecond(index.toLong() * 3600),
                low = close.minus(BigDecimal("5")),
                high = close.plus(BigDecimal("5")),
                open = close.minus(BigDecimal.ONE),
                close = close,
                volume = BigDecimal("10"),
            )
        }
        val quote = PriceQuote(
            symbol = "ETH/USD",
            price = BigDecimal("2061"),
            bid = BigDecimal("2060"),
            ask = BigDecimal("2062"),
            volume = BigDecimal("1000"),
            tradeId = 123,
            quotedAt = Instant.parse("2026-05-13T12:00:00Z"),
        )

        val snapshot = service.calculate(quote, candles)

        assertThat(snapshot.rsi.period).isEqualTo(14)
        assertThat(snapshot.rsi.value).isBetween(0.0, 100.0)
        assertThat(snapshot.macd.fastPeriod).isEqualTo(12)
        assertThat(snapshot.macd.slowPeriod).isEqualTo(26)
        assertThat(snapshot.macd.signalPeriod).isEqualTo(9)
        assertThat(snapshot.movingAverages.map { it.period }).containsExactly(20, 50)
        assertThat(snapshot.movingAverages).allSatisfy { average ->
            assertThat(average.value).isGreaterThan(0.0)
            assertThat(average.status).isIn("Above trend", "Below trend")
        }
        assertThat(snapshot.correction.swingHigh).isGreaterThan(snapshot.correction.swingLow)
        assertThat(snapshot.candlePattern.status).isNotBlank()
        assertThat(snapshot.resistance.status).isNotBlank()
        assertThat(snapshot.support.status).isNotBlank()
        assertThat(snapshot.decision.title).isIn(
            "Watch buy",
            "Risky buy setup",
            "Confirmed buy setup",
            "Strong buy setup",
            "Watch sell",
            "Risky sell setup",
            "Confirmed sell setup",
            "Strong sell setup",
            "Wait",
        )
        assertThat(snapshot.decision.explanation).isNotBlank()
        assertThat(snapshot.decision.riskLevel).isNotNull()
        assertThat(snapshot.signal.score).isBetween(0, 100)
        assertThat(snapshot.signal.title).isIn(
            "Long no trade",
            "Watch buy",
            "Risky buy setup",
            "Confirmed buy setup",
            "Strong buy setup",
        )
        assertThat(snapshot.signal.categoryScores.map { it.category }).containsExactly(
            SignalCategory.TREND,
            SignalCategory.MOMENTUM,
            SignalCategory.MEAN_REVERSION,
            SignalCategory.RISK_REWARD,
            SignalCategory.CANDLE,
            SignalCategory.VOLUME_LIQUIDITY,
        )
        assertThat(snapshot.signal.checklist.map { it.label }).contains(
            "RSI recovered above 30",
            "MACD bullish crossover",
            "Price corrected into 50%-78.6% pullback zone",
            "Latest candle is green",
        )
        assertThat(snapshot.shortSignal.score).isBetween(0, 100)
        assertThat(snapshot.shortSignal.title).isIn(
            "Short no trade",
            "Watch sell",
            "Risky sell setup",
            "Confirmed sell setup",
            "Strong sell setup",
        )
        assertThat(snapshot.shortSignal.checklist.map { it.label }).contains(
            "RSI rejected below 70",
            "MACD bearish crossover",
            "Room to nearest support",
            "Latest candle is red",
        )
    }
}
