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
}
