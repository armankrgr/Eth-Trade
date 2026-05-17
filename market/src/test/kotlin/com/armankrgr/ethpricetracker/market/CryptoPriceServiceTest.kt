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
    private val ethInstrument = MarketInstrument(
        code = "ETH",
        displayName = "Ethereum",
        krakenPair = "ETHUSD",
        symbol = "ETH/USD",
        routeSegment = "eth",
    )
    private val btcInstrument = MarketInstrument(
        code = "BTC",
        displayName = "Bitcoin",
        krakenPair = "BTCUSD",
        symbol = "BTC/USD",
        routeSegment = "btc",
    )

    @Test
    fun `loads ETH USD ticker from Kraken`() {
        val restClientBuilder = RestClient.builder()
        val server = MockRestServiceServer.bindTo(restClientBuilder).build()
        val service = CryptoPriceService(restClientBuilder, clock, "https://api.kraken.com")

        server.expect(requestTo("https://api.kraken.com/0/public/Ticker?pair=ETHUSD"))
            .andExpect(header("User-Agent", "market-signal-dashboard"))
            .andRespond(
                withSuccess(
                    """
                    {
                      "error": [],
                      "result": {
                        "XETHZUSD": {
                          "a": ["3125.45", "1", "1.000"],
                          "b": ["3125.43", "2", "2.000"],
                          "c": ["3125.44", "0.00334418"],
                          "v": ["2437.30", "12345.67"]
                        }
                      }
                    }
                    """.trimIndent(),
                    MediaType.APPLICATION_JSON,
                ),
            )

        val quote = service.quote(ethInstrument)

        assertThat(quote.symbol).isEqualTo("ETH/USD")
        assertThat(quote.price).isEqualByComparingTo(BigDecimal("3125.44"))
        assertThat(quote.bid).isEqualByComparingTo(BigDecimal("3125.43"))
        assertThat(quote.ask).isEqualByComparingTo(BigDecimal("3125.45"))
        assertThat(quote.volume).isEqualByComparingTo(BigDecimal("12345.67"))
        assertThat(quote.tradeId).isNull()
        assertThat(quote.quotedAt).isEqualTo(Instant.parse("2026-05-13T12:00:00Z"))
        server.verify()
    }

    @Test
    fun `loads BTC USD ticker from Kraken`() {
        val restClientBuilder = RestClient.builder()
        val server = MockRestServiceServer.bindTo(restClientBuilder).build()
        val service = CryptoPriceService(restClientBuilder, clock, "https://api.kraken.com")

        server.expect(requestTo("https://api.kraken.com/0/public/Ticker?pair=BTCUSD"))
            .andExpect(header("User-Agent", "market-signal-dashboard"))
            .andRespond(
                withSuccess(
                    """
                    {
                      "error": [],
                      "result": {
                        "XXBTZUSD": {
                          "a": ["65001.10", "1", "1.000"],
                          "b": ["65000.90", "2", "2.000"],
                          "c": ["65001.00", "0.00334418"],
                          "v": ["1437.30", "9876.54"]
                        }
                      }
                    }
                    """.trimIndent(),
                    MediaType.APPLICATION_JSON,
                ),
            )

        val quote = service.quote(btcInstrument)

        assertThat(quote.symbol).isEqualTo("BTC/USD")
        assertThat(quote.price).isEqualByComparingTo(BigDecimal("65001.00"))
        assertThat(quote.bid).isEqualByComparingTo(BigDecimal("65000.90"))
        assertThat(quote.ask).isEqualByComparingTo(BigDecimal("65001.10"))
        assertThat(quote.volume).isEqualByComparingTo(BigDecimal("9876.54"))
        assertThat(quote.tradeId).isNull()
        assertThat(quote.quotedAt).isEqualTo(Instant.parse("2026-05-13T12:00:00Z"))
        server.verify()
    }

    @Test
    fun `loads ETH USD candles from Kraken oldest first`() {
        val restClientBuilder = RestClient.builder()
        val server = MockRestServiceServer.bindTo(restClientBuilder).build()
        val service = CryptoPriceService(restClientBuilder, clock, "https://api.kraken.com")

        server.expect(requestTo("https://api.kraken.com/0/public/OHLC?pair=ETHUSD&interval=60"))
            .andExpect(header("User-Agent", "market-signal-dashboard"))
            .andRespond(
                withSuccess(
                    """
                    {
                      "error": [],
                      "result": {
                        "XETHZUSD": [
                          [1770003600, "3010.00", "3025.00", "3002.00", "3020.00", "3018.00", "50.00", 25],
                          [1770000000, "2990.00", "3010.00", "2980.00", "3005.00", "3001.00", "45.00", 20]
                        ],
                        "last": 1770003600
                      }
                    }
                    """.trimIndent(),
                    MediaType.APPLICATION_JSON,
                ),
            )

        val candles = service.candles(ethInstrument)

        assertThat(candles).hasSize(2)
        assertThat(candles.first().openedAt).isEqualTo(Instant.ofEpochSecond(1770000000))
        assertThat(candles.first().open).isEqualByComparingTo(BigDecimal("2990.00"))
        assertThat(candles.first().high).isEqualByComparingTo(BigDecimal("3010.00"))
        assertThat(candles.first().low).isEqualByComparingTo(BigDecimal("2980.00"))
        assertThat(candles.first().close).isEqualByComparingTo(BigDecimal("3005.00"))
        assertThat(candles.first().volume).isEqualByComparingTo(BigDecimal("45.00"))
        assertThat(candles.last().openedAt).isEqualTo(Instant.ofEpochSecond(1770003600))
        assertThat(candles.last().close).isEqualByComparingTo(BigDecimal("3020.00"))
        server.verify()
    }

    @Test
    fun `drops incomplete latest Kraken candle`() {
        val restClientBuilder = RestClient.builder()
        val server = MockRestServiceServer.bindTo(restClientBuilder).build()
        val service = CryptoPriceService(restClientBuilder, clock, "https://api.kraken.com")

        server.expect(requestTo("https://api.kraken.com/0/public/OHLC?pair=ETHUSD&interval=60"))
            .andExpect(header("User-Agent", "market-signal-dashboard"))
            .andRespond(
                withSuccess(
                    """
                    {
                      "error": [],
                      "result": {
                        "XETHZUSD": [
                          [1778670000, "2990.00", "3010.00", "2980.00", "3005.00", "3001.00", "45.00", 20],
                          [1778673600, "3005.00", "3025.00", "3002.00", "3020.00", "3018.00", "50.00", 25]
                        ],
                        "last": 1778673600
                      }
                    }
                    """.trimIndent(),
                    MediaType.APPLICATION_JSON,
                ),
            )

        val candles = service.candles(ethInstrument)

        assertThat(candles).hasSize(1)
        assertThat(candles.single().openedAt).isEqualTo(Instant.ofEpochSecond(1778670000))
        server.verify()
    }
}
