package com.armankrgr.ethpricetracker.market

import org.springframework.beans.factory.annotation.Value
import org.springframework.http.HttpHeaders
import org.springframework.stereotype.Service
import org.springframework.web.client.RestClient
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant

@Service
class CryptoPriceService(
    restClientBuilder: RestClient.Builder,
    private val clock: Clock,
    @Value("\${market.kraken.base-url}") krakenBaseUrl: String,
) {
    private val candleIntervalSeconds = 60L * 60L
    private val restClient = restClientBuilder
        .baseUrl(krakenBaseUrl)
        .defaultHeader(HttpHeaders.USER_AGENT, "market-signal-dashboard")
        .build()

    fun quote(instrument: MarketInstrument): PriceQuote {
        val tickerResponse = restClient.get()
            .uri("/0/public/Ticker?pair={pair}", instrument.krakenPair)
            .retrieve()
            .body(KrakenTickerResponse::class.java)
            ?: error("Kraken returned an empty ticker response")

        require(tickerResponse.error.isEmpty()) { "Kraken ticker error: ${tickerResponse.error.joinToString()}" }
        val ticker = tickerResponse.result.values.firstOrNull()
            ?: error("Kraken returned no ${instrument.symbol} ticker data")

        return PriceQuote(
            symbol = instrument.symbol,
            price = ticker.lastTrade.firstOrNull() ?: error("Kraken returned no last ${instrument.symbol} trade price"),
            bid = ticker.bid.firstOrNull(),
            ask = ticker.ask.firstOrNull(),
            volume = ticker.volume.getOrNull(1),
            tradeId = null,
            quotedAt = Instant.now(clock),
        )
    }

    fun candles(instrument: MarketInstrument): List<MarketCandle> {
        val ohlcResponse = restClient.get()
            .uri("/0/public/OHLC?pair={pair}&interval={interval}", instrument.krakenPair, 60)
            .retrieve()
            .body(KrakenOhlcResponse::class.java)
            ?: error("Kraken returned an empty OHLC response")

        require(ohlcResponse.error.isEmpty()) { "Kraken OHLC error: ${ohlcResponse.error.joinToString()}" }
        val candles = ohlcResponse.result
            .properties()
            .asSequence()
            .firstOrNull { it.key != "last" }
            ?.value
            ?: error("Kraken returned no ${instrument.symbol} candle data")

        val now = Instant.now(clock)
        return candles.map { row ->
            require(row.size() >= 7) { "Kraken returned an OHLC candle with ${row.size()} fields" }
            MarketCandle(
                openedAt = Instant.ofEpochSecond(row[0].asLong()),
                open = row[1].asBigDecimal(),
                high = row[2].asBigDecimal(),
                low = row[3].asBigDecimal(),
                close = row[4].asBigDecimal(),
                volume = row[6].asBigDecimal(),
            )
        }
            .filter { it.openedAt.plusSeconds(candleIntervalSeconds) <= now }
            .sortedBy { it.openedAt }
    }

    private fun com.fasterxml.jackson.databind.JsonNode.asBigDecimal(): BigDecimal = BigDecimal(asText())
}
