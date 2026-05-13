package com.armankrgr.ethpricetracker.web

import com.armankrgr.ethpricetracker.market.MacdIndicator
import com.armankrgr.ethpricetracker.market.MarketSnapshot
import com.armankrgr.ethpricetracker.market.MarketSnapshotService
import com.armankrgr.ethpricetracker.market.MovingAverageIndicator
import com.armankrgr.ethpricetracker.market.PriceQuote
import com.armankrgr.ethpricetracker.market.RsiIndicator
import com.armankrgr.ethpricetracker.market.SignalColor
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.ResponseBody
import java.math.BigDecimal
import java.text.DecimalFormat
import java.text.NumberFormat
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@Controller
class PriceController(
    private val marketSnapshotService: MarketSnapshotService,
) {
    private val logger = LoggerFactory.getLogger(javaClass)
    private val moneyFormat = NumberFormat.getCurrencyInstance(Locale.US)
    private val decimalFormat = NumberFormat.getNumberInstance(Locale.US).apply {
        minimumFractionDigits = 2
        maximumFractionDigits = 8
    }
    private val timeFormat = DateTimeFormatter.ofPattern("HH:mm:ss 'UTC'")
        .withZone(ZoneId.of("UTC"))

    @GetMapping("/")
    fun index(model: Model): String {
        addQuoteModel(model)
        return "index"
    }

    @GetMapping("/price")
    fun price(model: Model): String {
        addQuoteModel(model)
        return "fragments/price-card :: priceCard"
    }

    @ResponseBody
    @GetMapping("/api/market/eth-usd")
    fun ethUsdMarketSnapshot(): MarketSnapshot = marketSnapshotService.ethUsd()

    private fun addQuoteModel(model: Model) {
        runCatching { marketSnapshotService.ethUsd() }
            .onSuccess { snapshot -> model.addAttribute("market", snapshot.toView()) }
            .onFailure { exception ->
                logger.warn("Failed to load ETH/USD market data for the price card", exception)
                model.addAttribute("error", "Could not load the latest ETH/USD market data.")
            }
    }

    private fun MarketSnapshot.toView() = MarketSnapshotView(
        quote = quote.toView(),
        rsi = rsi.toView(),
        macd = macd.toView(),
        movingAverages = movingAverages.map { it.toView() },
        correction = CorrectionView(
            swingHigh = moneyFormat.format(correction.swingHigh),
            swingLow = moneyFormat.format(correction.swingLow),
            correctionPercent = percentFormat.format(correction.correctionPercent / 100.0),
            status = correction.status,
        ),
        candle = CandlePatternView(
            latestGreen = candlePattern.latestGreen,
            hammerDetected = candlePattern.hammerDetected,
            bullishEngulfingDetected = candlePattern.bullishEngulfingDetected,
            status = candlePattern.status,
        ),
        resistance = ResistanceView(
            nearestResistance = resistance.nearestResistance?.let { moneyFormat.format(it) } ?: "No clear nearby resistance found",
            upsidePercent = resistance.upsidePercent?.let { percentFormat.format(it / 100.0) } ?: "-",
            status = resistance.status,
        ),
        signal = SignalView(
            score = "${signal.score}%",
            colorClass = when (signal.color) {
                SignalColor.GREEN -> "signal-green"
                SignalColor.YELLOW -> "signal-yellow"
                SignalColor.RED -> "signal-red"
            },
            title = signal.title,
            explanation = signal.explanation,
            riskWarning = signal.riskWarning,
            checklist = signal.checklist.map {
                ChecklistItemView(
                    label = it.label,
                    passed = it.passed,
                    mark = if (it.passed) "OK" else "No",
                    explanation = it.explanation,
                )
            },
        ),
    )

    private fun PriceQuote.toView() = PriceQuoteView(
        symbol = symbol,
        price = moneyFormat.format(price),
        bid = bid?.asDecimal(),
        ask = ask?.asDecimal(),
        volume = volume?.asDecimal(),
        tradeId = tradeId?.toString(),
        quotedAt = timeFormat.format(quotedAt),
    )

    private fun BigDecimal.asDecimal(): String = decimalFormat.format(this)

    private fun RsiIndicator.toView() = RsiIndicatorView(
        label = "RSI $period",
        value = indicatorFormat.format(value),
        status = status,
    )

    private fun MacdIndicator.toView() = MacdIndicatorView(
        label = "MACD $fastPeriod/$slowPeriod/$signalPeriod",
        macdLine = signedIndicatorFormat.format(macdLine),
        signalLine = signedIndicatorFormat.format(signalLine),
        histogram = signedIndicatorFormat.format(histogram),
        status = status,
    )

    private fun MovingAverageIndicator.toView() = MovingAverageIndicatorView(
        label = "MA $period",
        value = moneyFormat.format(value),
        status = status,
    )

    private val indicatorFormat = NumberFormat.getNumberInstance(Locale.US).apply {
        minimumFractionDigits = 2
        maximumFractionDigits = 2
    }

    private val percentFormat = NumberFormat.getPercentInstance(Locale.US).apply {
        minimumFractionDigits = 2
        maximumFractionDigits = 2
    }

    private val signedIndicatorFormat = (NumberFormat.getNumberInstance(Locale.US) as DecimalFormat).apply {
        minimumFractionDigits = 2
        maximumFractionDigits = 2
        positivePrefix = "+"
    }
}

data class MarketSnapshotView(
    val quote: PriceQuoteView,
    val rsi: RsiIndicatorView,
    val macd: MacdIndicatorView,
    val movingAverages: List<MovingAverageIndicatorView>,
    val correction: CorrectionView,
    val candle: CandlePatternView,
    val resistance: ResistanceView,
    val signal: SignalView,
)

data class PriceQuoteView(
    val symbol: String,
    val price: String,
    val bid: String?,
    val ask: String?,
    val volume: String?,
    val tradeId: String?,
    val quotedAt: String,
)

data class RsiIndicatorView(
    val label: String,
    val value: String,
    val status: String,
)

data class MacdIndicatorView(
    val label: String,
    val macdLine: String,
    val signalLine: String,
    val histogram: String,
    val status: String,
)

data class MovingAverageIndicatorView(
    val label: String,
    val value: String,
    val status: String,
)

data class CorrectionView(
    val swingHigh: String,
    val swingLow: String,
    val correctionPercent: String,
    val status: String,
)

data class CandlePatternView(
    val latestGreen: Boolean,
    val hammerDetected: Boolean,
    val bullishEngulfingDetected: Boolean,
    val status: String,
)

data class ResistanceView(
    val nearestResistance: String,
    val upsidePercent: String,
    val status: String,
)

data class SignalView(
    val score: String,
    val colorClass: String,
    val title: String,
    val explanation: String,
    val riskWarning: String?,
    val checklist: List<ChecklistItemView>,
)

data class ChecklistItemView(
    val label: String,
    val passed: Boolean,
    val mark: String,
    val explanation: String,
)
