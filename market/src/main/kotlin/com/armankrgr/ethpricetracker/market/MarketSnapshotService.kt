package com.armankrgr.ethpricetracker.market

import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Service
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

@Service
class MarketSnapshotService(
    private val cryptoPriceService: CryptoPriceService,
    private val technicalIndicatorService: TechnicalIndicatorService,
    private val clock: Clock,
    @Value("\${market.snapshot.cache-seconds:15}") private val cacheSeconds: Long = 15,
    @Value("\${market.snapshot.fallback.enabled:true}") private val fallbackEnabled: Boolean = true,
) {
    private val logger = LoggerFactory.getLogger(javaClass)
    private val cache = ConcurrentHashMap<String, CachedSnapshot>()

    fun snapshot(instrument: MarketInstrument): MarketSnapshot {
        val now = Instant.now(clock)
        cache[instrument.code]?.takeIf { Duration.between(it.cachedAt, now).seconds < cacheSeconds }?.let {
            return it.snapshot
        }

        val snapshot = runCatching {
            val quote = cryptoPriceService.quote(instrument)
            val candles = cryptoPriceService.candles(instrument)
            technicalIndicatorService.calculate(quote, candles)
        }.getOrElse {
            if (!fallbackEnabled) {
                throw it
            }
            logger.warn("Falling back to offline ${instrument.symbol} market data", it)
            fallbackSnapshot(instrument)
        }
        cache[instrument.code] = CachedSnapshot(snapshot, now)
        return snapshot
    }

    private fun fallbackSnapshot(instrument: MarketInstrument): MarketSnapshot {
        val now = Instant.now(clock)
        val basePrice = when (instrument.code) {
            "BTC" -> BigDecimal("65000.00")
            "ETH" -> BigDecimal("2200.00")
            else -> BigDecimal("1000.00")
        }
        val candles = fallbackCandles(basePrice, now)
        val quote = PriceQuote(
            symbol = instrument.symbol,
            price = candles.last().close,
            bid = candles.last().close.minus(basePrice.multiply(BigDecimal("0.0002"))).money(),
            ask = candles.last().close.plus(basePrice.multiply(BigDecimal("0.0002"))).money(),
            volume = when (instrument.code) {
                "BTC" -> BigDecimal("1250.00")
                "ETH" -> BigDecimal("18000.00")
                else -> BigDecimal("1000.00")
            },
            tradeId = null,
            quotedAt = now,
        )

        return technicalIndicatorService.calculate(quote, candles).copy(
            warning = "Live Kraken data is unavailable. Showing offline fallback data so the dashboard can still run; check proxy or internet before trading.",
            isFallback = true,
        )
    }

    private fun fallbackCandles(basePrice: BigDecimal, now: Instant): List<MarketCandle> =
        (79 downTo 0).map { hoursAgo ->
            val index = 79 - hoursAgo
            val trend = BigDecimal(index - 40).multiply(basePrice).multiply(BigDecimal("0.00045"))
            val wave = BigDecimal((index % 9) - 4).multiply(basePrice).multiply(BigDecimal("0.0007"))
            val close = basePrice.plus(trend).plus(wave).money()
            val open = close.minus(BigDecimal((index % 5) - 2).multiply(basePrice).multiply(BigDecimal("0.00035"))).money()
            val high = open.max(close).plus(basePrice.multiply(BigDecimal("0.0015"))).money()
            val low = open.min(close).minus(basePrice.multiply(BigDecimal("0.0015"))).money()
            MarketCandle(
                openedAt = now.minusSeconds(hoursAgo.toLong() * 3600),
                open = open,
                high = high,
                low = low,
                close = close,
                volume = BigDecimal("100.00").plus(BigDecimal(index)),
            )
        }

    private fun BigDecimal.money(): BigDecimal = setScale(2, RoundingMode.HALF_UP)

    private data class CachedSnapshot(
        val snapshot: MarketSnapshot,
        val cachedAt: Instant,
    )
}
