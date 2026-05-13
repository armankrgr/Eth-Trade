package com.armankrgr.ethpricetracker.market

import org.springframework.beans.factory.annotation.Value
import org.springframework.http.HttpHeaders
import org.springframework.stereotype.Service
import org.springframework.web.client.RestClient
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
}
