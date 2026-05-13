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
    @Value("\${market.coinbase.base-url}") coinbaseBaseUrl: String,
) {
    private val restClient = restClientBuilder
        .baseUrl(coinbaseBaseUrl)
        .defaultHeader(HttpHeaders.USER_AGENT, "eth-price-tracker")
        .build()

    fun ethUsd(): PriceQuote {
        val ticker = restClient.get()
            .uri("/products/{productId}/ticker", "ETH-USD")
            .retrieve()
            .body(CoinbaseTickerResponse::class.java)
            ?: error("Coinbase returned an empty ticker response")

        return PriceQuote(
            symbol = "ETH/USD",
            price = ticker.price,
            bid = ticker.bid,
            ask = ticker.ask,
            volume = ticker.volume,
            tradeId = ticker.tradeId,
            quotedAt = ticker.time ?: Instant.now(clock),
        )
    }

    fun ethUsdCandles(): List<MarketCandle> {
        val candles = restClient.get()
            .uri("/products/{productId}/candles?granularity={granularity}", "ETH-USD", 3600)
            .retrieve()
            .body(Array<Array<BigDecimal>>::class.java)
            ?: error("Coinbase returned an empty candle response")

        return candles.map { row ->
            require(row.size >= 6) { "Coinbase returned a candle with ${row.size} fields" }
            MarketCandle(
                openedAt = Instant.ofEpochSecond(row[0].toLong()),
                low = row[1],
                high = row[2],
                open = row[3],
                close = row[4],
                volume = row[5],
            )
        }.sortedBy { it.openedAt }
    }
}
