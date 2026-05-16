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
    fun `runs optional ETH and BTC daily backtest from downloaded history`() {
        val root = Path.of("..", "data", "historical").normalize()
        val eth = root.resolve("eth-usd-86400.csv")
        val btc = root.resolve("btc-usd-86400.csv")
        assumeTrue(Files.exists(eth) && Files.exists(btc), "Run scripts/sync-coinbase-history.ps1 to enable this smoke test")

        val ethReport = service.run("ETH/USD", readCandles(eth), maxHoldingCandles = 14)
        val btcReport = service.run("BTC/USD", readCandles(btc), maxHoldingCandles = 14)

        println("ETH/USD 2020-now daily backtest: setups=${ethReport.totalSetups}, wins=${ethReport.wins}, losses=${ethReport.losses}, expired=${ethReport.expired}, winRate=${ethReport.winRate}, averageR=${ethReport.averageR}")
        println("BTC/USD 2020-now daily backtest: setups=${btcReport.totalSetups}, wins=${btcReport.wins}, losses=${btcReport.losses}, expired=${btcReport.expired}, winRate=${btcReport.winRate}, averageR=${btcReport.averageR}")

        assertThat(ethReport.candlesAnalyzed).isGreaterThan(1_500)
        assertThat(btcReport.candlesAnalyzed).isGreaterThan(1_500)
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
