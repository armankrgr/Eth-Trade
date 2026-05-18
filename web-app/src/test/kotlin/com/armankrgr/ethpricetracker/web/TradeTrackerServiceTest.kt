package com.armankrgr.ethpricetracker.web

import com.armankrgr.ethpricetracker.market.TradeDirection
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant

class TradeTrackerServiceTest {
    private val service = TradeTrackerService()

    @Test
    fun `manual entry does not overwrite an active trade`() {
        val first = service.enterManual(
            symbol = "ETH/USD",
            direction = TradeDirection.LONG,
            quantity = BigDecimal("0.5"),
            entryPrice = BigDecimal("2200"),
            enteredAt = Instant.parse("2026-05-17T10:00:00Z"),
            stopLoss = BigDecimal("2180"),
            targetPrice = BigDecimal("2240"),
            supportPrice = BigDecimal("2180"),
            resistancePrice = BigDecimal("2240"),
        )

        val second = service.enterManual(
            symbol = "ETH/USD",
            direction = TradeDirection.SHORT,
            quantity = BigDecimal("2"),
            entryPrice = BigDecimal("2300"),
            enteredAt = Instant.parse("2026-05-17T11:00:00Z"),
            stopLoss = BigDecimal("2350"),
            targetPrice = BigDecimal("2200"),
            supportPrice = BigDecimal("2200"),
            resistancePrice = BigDecimal("2350"),
        )

        assertThat(second).isSameAs(first)
        assertThat(service.active("ETH/USD")).isSameAs(first)
        assertThat(service.active("ETH/USD")?.direction).isEqualTo(TradeDirection.LONG)
        assertThat(service.active("ETH/USD")?.entryPrice).isEqualByComparingTo(BigDecimal("2200"))
    }
}
