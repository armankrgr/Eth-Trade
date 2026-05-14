package com.armankrgr.ethpricetracker.market

import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.databind.JsonNode
import java.math.BigDecimal

data class KrakenTickerResponse(
    val error: List<String> = emptyList(),
    val result: Map<String, KrakenTicker> = emptyMap(),
)

data class KrakenTicker(
    @JsonProperty("a")
    val ask: List<BigDecimal> = emptyList(),
    @JsonProperty("b")
    val bid: List<BigDecimal> = emptyList(),
    @JsonProperty("c")
    val lastTrade: List<BigDecimal> = emptyList(),
    @JsonProperty("v")
    val volume: List<BigDecimal> = emptyList(),
)

data class KrakenOhlcResponse(
    val error: List<String> = emptyList(),
    val result: JsonNode,
)
