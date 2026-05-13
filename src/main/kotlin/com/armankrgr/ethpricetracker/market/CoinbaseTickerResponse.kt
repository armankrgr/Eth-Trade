package com.armankrgr.ethpricetracker.market

import com.fasterxml.jackson.annotation.JsonProperty
import java.math.BigDecimal
import java.time.Instant

data class CoinbaseTickerResponse(
    val price: BigDecimal,
    val bid: BigDecimal? = null,
    val ask: BigDecimal? = null,
    val volume: BigDecimal? = null,
    @JsonProperty("trade_id")
    val tradeId: Long? = null,
    val time: Instant? = null,
)
