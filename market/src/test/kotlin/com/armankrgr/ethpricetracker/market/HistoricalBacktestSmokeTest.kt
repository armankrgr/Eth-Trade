package com.armankrgr.ethpricetracker.market

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant

class HistoricalBacktestSmokeTest {
    private val service = BacktestService()

    @Test
    fun `runs optional ETH and BTC hourly backtest from downloaded history`() {
        val root = Path.of("..", "data", "historical").normalize()
        val eth = root.resolve("eth-usd-3600.csv")
        val btc = root.resolve("btc-usd-3600.csv")
        assumeTrue(Files.exists(eth) && Files.exists(btc), "Run scripts/sync-coinbase-history.ps1 to enable this smoke test")

        val ethReport = service.run("ETH/USD", readCandles(eth), maxHoldingCandles = 30)
        val btcReport = service.run("BTC/USD", readCandles(btc), maxHoldingCandles = 30)

        println("ETH/USD 2020-now hourly backtest: setups=${ethReport.totalSetups}, wins=${ethReport.wins}, losses=${ethReport.losses}, expired=${ethReport.expired}, winRate=${ethReport.winRate}, setupWinRate=${ethReport.setupWinRate}, expiredRate=${ethReport.expiredRate}, averageR=${ethReport.averageR}")
        println("BTC/USD 2020-now hourly backtest: setups=${btcReport.totalSetups}, wins=${btcReport.wins}, losses=${btcReport.losses}, expired=${btcReport.expired}, winRate=${btcReport.winRate}, setupWinRate=${btcReport.setupWinRate}, expiredRate=${btcReport.expiredRate}, averageR=${btcReport.averageR}")

        assertThat(ethReport.candlesAnalyzed).isGreaterThan(40_000)
        assertThat(btcReport.candlesAnalyzed).isGreaterThan(40_000)
    }

    private fun readCandles(path: Path): List<MarketCandle> =
        Files.readAllLines(path)
            .drop(1)
            .map { line ->
                val columns = line.split(",")
                MarketCandle(
                    openedAt = Instant.parse(columns[3]),
                    open = BigDecimal(columns[4]),
                    high = BigDecimal(columns[5]),
                    low = BigDecimal(columns[6]),
                    close = BigDecimal(columns[7]),
                    volume = BigDecimal(columns[8]),
                )
            }
            .sortedBy { it.openedAt }
}
