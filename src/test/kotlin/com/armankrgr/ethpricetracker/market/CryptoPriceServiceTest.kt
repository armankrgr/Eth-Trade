package com.armankrgr.ethpricetracker.market

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.http.MediaType
import org.springframework.test.web.client.MockRestServiceServer
import org.springframework.test.web.client.match.MockRestRequestMatchers.header
import org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo
import org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess
import org.springframework.web.client.RestClient
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class CryptoPriceServiceTest {
    private val clock = Clock.fixed(Instant.parse("2026-05-13T12:00:00Z"), ZoneOffset.UTC)

    @Test
    fun `loads ETH USD ticker from Coinbase`() {
        val restClientBuilder = RestClient.builder()
        val server = MockRestServiceServer.bindTo(restClientBuilder).build()
        val service = CryptoPriceService(restClientBuilder, clock, "https://api.exchange.coinbase.com")

        server.expect(requestTo("https://api.exchange.coinbase.com/products/ETH-USD/ticker"))
            .andExpect(header("User-Agent", "eth-price-tracker"))
            .andRespond(
                withSuccess(
                    """
                    {
                      "price": "3125.44",
                      "bid": "3125.43",
                      "ask": "3125.45",
                      "volume": "12345.67",
                      "trade_id": 998877,
                      "time": "2026-05-13T11:59:58Z"
                    }
                    """.trimIndent(),
                    MediaType.APPLICATION_JSON,
                ),
            )

        val quote = service.ethUsd()

        assertThat(quote.symbol).isEqualTo("ETH/USD")
        assertThat(quote.price).isEqualByComparingTo(BigDecimal("3125.44"))
        assertThat(quote.bid).isEqualByComparingTo(BigDecimal("3125.43"))
        assertThat(quote.ask).isEqualByComparingTo(BigDecimal("3125.45"))
        assertThat(quote.volume).isEqualByComparingTo(BigDecimal("12345.67"))
        assertThat(quote.tradeId).isEqualTo(998877)
        assertThat(quote.quotedAt).isEqualTo(Instant.parse("2026-05-13T11:59:58Z"))
        server.verify()
    }
}
