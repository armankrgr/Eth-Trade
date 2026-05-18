package com.armankrgr.ethpricetracker.market

import org.springframework.boot.autoconfigure.condition.ConditionalOnBean
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import java.math.BigDecimal
import java.sql.ResultSet
import java.time.Instant

@Repository
@ConditionalOnBean(JdbcClient::class)
class JdbcMarketCandleRepository(
    private val jdbcClient: JdbcClient,
) : MarketCandleRepository {
    override fun latest(
        symbol: String,
        source: String,
        intervalSeconds: Int,
        limit: Int,
    ): List<MarketCandle> =
        jdbcClient.sql(
            """
            select opened_at, open, high, low, close, volume
            from market_candles
            where symbol = :symbol
              and source = :source
              and interval_seconds = :intervalSeconds
            order by opened_at desc
            limit :limit
            """.trimIndent(),
        )
            .param("symbol", symbol)
            .param("source", source)
            .param("intervalSeconds", intervalSeconds)
            .param("limit", limit.coerceIn(1, 5_000))
            .query { rs, _ -> rs.toMarketCandle() }
            .list()
            .asReversed()

    override fun between(
        symbol: String,
        start: Instant,
        end: Instant,
    ): List<MarketCandle> =
        jdbcClient.sql(
            """
            select opened_at, open, high, low, close, volume
            from market_candles
            where symbol = :symbol
              and opened_at >= :start
              and opened_at < :end
            order by opened_at asc
            """.trimIndent(),
        )
            .param("symbol", symbol)
            .param("start", start)
            .param("end", end)
            .query { rs, _ -> rs.toMarketCandle() }
            .list()

    private fun ResultSet.toMarketCandle() = MarketCandle(
        openedAt = getObject("opened_at", Instant::class.java),
        open = getBigDecimal("open").orZero(),
        high = getBigDecimal("high").orZero(),
        low = getBigDecimal("low").orZero(),
        close = getBigDecimal("close").orZero(),
        volume = getBigDecimal("volume").orZero(),
    )

    private fun BigDecimal?.orZero(): BigDecimal = this ?: BigDecimal.ZERO
}
