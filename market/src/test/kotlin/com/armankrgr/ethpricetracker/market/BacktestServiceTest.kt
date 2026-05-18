package com.armankrgr.ethpricetracker.market

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant

class BacktestServiceTest {
    private val service = BacktestService()

    @Test
    fun `runs a backtest report over historical candles`() {
        val candles = (1..140).map { index ->
            val trend = 1_900 + index * 3
            val wave = if (index % 18 < 9) index % 9 else -(index % 9)
            val close = BigDecimal(trend + wave * 6)
            MarketCandle(
                openedAt = Instant.parse("2020-01-01T00:00:00Z").plusSeconds(index.toLong() * 86_400),
                low = close.minus(BigDecimal("18")),
                high = close.plus(BigDecimal("24")),
                open = close.minus(BigDecimal("4")),
                close = close,
                volume = BigDecimal("100"),
            )
        }

        val report = service.run("ETH/USD", candles, maxHoldingCandles = 12)

        assertThat(report.symbol).isEqualTo("ETH/USD")
        assertThat(report.candlesAnalyzed).isEqualTo(candles.size)
        assertThat(report.totalSetups).isGreaterThanOrEqualTo(0)
        assertThat(report.winRate).isBetween(0.0, 1.0)
        assertThat(report.setupWinRate).isBetween(0.0, 1.0)
        assertThat(report.expiredRate).isBetween(0.0, 1.0)
    }

    @Test
    fun `marks same candle stop and target touch as ambiguous when configured`() {
        val simulateTrade = BacktestService::class.java.getDeclaredMethod(
            "simulateTrade",
            String::class.java,
            TradeDirection::class.java,
            TradeRiskLevel::class.java,
            Int::class.javaPrimitiveType,
            Instant::class.java,
            Double::class.javaPrimitiveType,
            Double::class.javaPrimitiveType,
            Double::class.javaObjectType,
            List::class.java,
            SameCandlePolicy::class.java,
        ).apply { isAccessible = true }
        val futureCandles = listOf(
            MarketCandle(
                openedAt = Instant.parse("2020-01-01T01:00:00Z"),
                low = BigDecimal("94.00"),
                high = BigDecimal("108.00"),
                open = BigDecimal("100.00"),
                close = BigDecimal("101.00"),
                volume = BigDecimal("100"),
            ),
        )

        val trade = simulateTrade.invoke(
            service,
            "ETH/USD",
            TradeDirection.LONG,
            TradeRiskLevel.CONFIRMED_SETUP,
            70,
            Instant.parse("2020-01-01T00:00:00Z"),
            100.0,
            95.0,
            107.5,
            futureCandles,
            SameCandlePolicy.AMBIGUOUS,
        ) as BacktestTrade

        assertThat(trade.outcome).isEqualTo(BacktestOutcome.AMBIGUOUS)
    }
}
