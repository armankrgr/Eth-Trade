package com.armankrgr.ethpricetracker.web

import com.armankrgr.ethpricetracker.market.GetMarketSnapshotUseCase
import com.armankrgr.ethpricetracker.market.ListMarketModulesUseCase
import com.armankrgr.ethpricetracker.market.MacdIndicator
import com.armankrgr.ethpricetracker.market.MarketInstrument
import com.armankrgr.ethpricetracker.market.MarketSnapshot
import com.armankrgr.ethpricetracker.market.MovingAverageIndicator
import com.armankrgr.ethpricetracker.market.PriceQuote
import com.armankrgr.ethpricetracker.market.RsiIndicator
import com.armankrgr.ethpricetracker.market.SignalColor
import com.armankrgr.ethpricetracker.market.UnknownMarketModuleException
import org.slf4j.LoggerFactory
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.ResponseBody
import org.springframework.web.server.ResponseStatusException
import java.math.BigDecimal
import java.text.DecimalFormat
import java.text.NumberFormat
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@Controller
class PriceController(
    private val listMarketModules: ListMarketModulesUseCase,
    private val getMarketSnapshot: GetMarketSnapshotUseCase,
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
        model.addAttribute("markets", listMarketModules.execute())
        return "index"
    }

    @GetMapping("/{marketRoute:[a-z][a-z0-9-]*}")
    fun market(@PathVariable marketRoute: String, model: Model): String {
        val instrument = findInstrument(marketRoute)
        addMarketModel(
            model = model,
            instrument = instrument,
            snapshotProvider = { getMarketSnapshot.snapshot(marketRoute) },
        )
        return "market"
    }

    @GetMapping("/{marketRoute:[a-z][a-z0-9-]*}/price")
    fun price(@PathVariable marketRoute: String, model: Model): String {
        val instrument = findInstrument(marketRoute)
        addQuoteModel(model, instrument) { getMarketSnapshot.snapshot(marketRoute) }
        return "fragments/price-card :: priceCard"
    }

    @ResponseBody
    @GetMapping("/api/market/{marketRoute}-usd")
    fun marketSnapshot(@PathVariable marketRoute: String): MarketSnapshot = findSnapshot(marketRoute)

    private fun findInstrument(routeSegment: String): MarketInstrument =
        runCatching { getMarketSnapshot.instrument(routeSegment) }
            .getOrElse { exception ->
                if (exception is UnknownMarketModuleException) {
                    throw ResponseStatusException(HttpStatus.NOT_FOUND, exception.message, exception)
                }
                throw exception
            }

    private fun findSnapshot(routeSegment: String): MarketSnapshot =
        runCatching { getMarketSnapshot.snapshot(routeSegment) }
            .getOrElse { exception ->
                if (exception is UnknownMarketModuleException) {
                    throw ResponseStatusException(HttpStatus.NOT_FOUND, exception.message, exception)
                }
                throw exception
            }

    private fun addMarketModel(
        model: Model,
        instrument: MarketInstrument,
        snapshotProvider: () -> MarketSnapshot,
    ) {
        model.addAttribute("instrument", instrument)
        model.addAttribute("refreshUrl", "/${instrument.routeSegment}/price")
        addQuoteModel(model, instrument, snapshotProvider)
    }

    private fun addQuoteModel(
        model: Model,
        instrument: MarketInstrument,
        snapshotProvider: () -> MarketSnapshot,
    ) {
        model.addAttribute("refreshUrl", "/${instrument.routeSegment}/price")
        runCatching { snapshotProvider() }
            .onSuccess { snapshot -> model.addAttribute("market", snapshot.toView()) }
            .onFailure { exception ->
                logger.warn("Failed to load ${instrument.symbol} market data for the price card", exception)
                model.addAttribute("error", "Could not load the latest ${instrument.symbol} market data.")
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
            tip = "Pullback shows how far price has retraced from a recent swing high. The 50%-78.6% zone can be interesting only when momentum starts confirming.",
            swingHighTip = "Highest recent price in the analyzed candles. It is used to measure how deep the pullback is.",
            swingLowTip = "Lowest recent price in the analyzed candles. It defines the recent range for pullback analysis.",
            statusTip = "Inside the zone means price is in a deeper pullback area; it still needs RSI, MACD, candle, and trend confirmation.",
        ),
        candle = CandlePatternView(
            latestGreen = candlePattern.latestGreen,
            hammerDetected = candlePattern.hammerDetected,
            bullishEngulfingDetected = candlePattern.bullishEngulfingDetected,
            status = candlePattern.status,
            tip = "Candle patterns are short-term confirmation. Green, hammer, or bullish engulfing can support a buy setup, but they are weak alone.",
            latestGreenTip = "Yes means the latest candle closed above its open. This is constructive, but not enough by itself.",
        ),
        resistance = ResistanceView(
            nearestResistance = resistance.nearestResistance?.let { moneyFormat.format(it) } ?: "No clear nearby resistance found",
            upsidePercent = resistance.upsidePercent?.let { percentFormat.format(it / 100.0) } ?: "-",
            status = resistance.status,
            tip = "Resistance is a nearby area where sellers previously appeared. A buy setup is cleaner when there is enough room before resistance.",
            upsidePercentTip = "Estimated distance from current price to nearest resistance. Small upside means reward may be limited.",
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
            tip = "The score combines RSI, MACD, moving averages, pullback, candles, and resistance. Green means aligned signals, not a guarantee.",
            scoreTip = "Higher confidence means more conditions are aligned. Still confirm risk, stop loss, and market news before acting.",
            checklist = signal.checklist.map {
                ChecklistItemView(
                    label = it.label,
                    passed = it.passed,
                    mark = if (it.passed) "OK" else "No",
                    explanation = it.explanation,
                    tip = it.explanation,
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
        priceTip = "Latest traded price from Kraken. A possible buy setup needs this price to agree with trend and momentum signals.",
        bidTip = "Highest price buyers are currently offering. A wide gap to ask can mean weaker liquidity.",
        askTip = "Lowest price sellers are currently asking. Buy orders near ask usually fill faster but may pay more.",
        volumeTip = "Recent traded amount reported by Kraken. Higher volume gives more confidence that a move has participation.",
        tradeIdTip = "Exchange trade identifier when available. Kraken ticker data does not provide it here, so this is usually empty.",
    )

    private fun BigDecimal.asDecimal(): String = decimalFormat.format(this)

    private fun RsiIndicator.toView() = RsiIndicatorView(
        label = "RSI $period",
        value = indicatorFormat.format(value),
        status = status,
        tip = "RSI below 30 means oversold, not an automatic sell. A better bullish scenario is RSI recovering back above 30 and moving upward. Above 70 is overbought risk.",
    )

    private fun MacdIndicator.toView() = MacdIndicatorView(
        label = "MACD $fastPeriod/$slowPeriod/$signalPeriod",
        macdLine = signedIndicatorFormat.format(macdLine),
        signalLine = signedIndicatorFormat.format(signalLine),
        histogram = signedIndicatorFormat.format(histogram),
        status = status,
        tip = "MACD compares fast and slow momentum. A bullish scenario is the MACD line crossing above the signal line while the histogram improves.",
        macdLineTip = "The momentum line. Above the signal line is constructive; below it is bearish.",
        signalLineTip = "Smoothed MACD line used as confirmation. Crossovers are more useful with trend and volume support.",
        histogramTip = "Distance between MACD and signal. Rising histogram means momentum is improving; falling histogram means momentum is weakening.",
    )

    private fun MovingAverageIndicator.toView() = MovingAverageIndicatorView(
        label = "MA $period",
        value = moneyFormat.format(value),
        status = status,
        tip = "Moving averages show trend. Price above MA20 and MA20 above MA50 is a stronger bullish scenario; price below both is weaker.",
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
    val priceTip: String,
    val bidTip: String,
    val askTip: String,
    val volumeTip: String,
    val tradeIdTip: String,
)

data class RsiIndicatorView(
    val label: String,
    val value: String,
    val status: String,
    val tip: String,
)

data class MacdIndicatorView(
    val label: String,
    val macdLine: String,
    val signalLine: String,
    val histogram: String,
    val status: String,
    val tip: String,
    val macdLineTip: String,
    val signalLineTip: String,
    val histogramTip: String,
)

data class MovingAverageIndicatorView(
    val label: String,
    val value: String,
    val status: String,
    val tip: String,
)

data class CorrectionView(
    val swingHigh: String,
    val swingLow: String,
    val correctionPercent: String,
    val status: String,
    val tip: String,
    val swingHighTip: String,
    val swingLowTip: String,
    val statusTip: String,
)

data class CandlePatternView(
    val latestGreen: Boolean,
    val hammerDetected: Boolean,
    val bullishEngulfingDetected: Boolean,
    val status: String,
    val tip: String,
    val latestGreenTip: String,
)

data class ResistanceView(
    val nearestResistance: String,
    val upsidePercent: String,
    val status: String,
    val tip: String,
    val upsidePercentTip: String,
)

data class SignalView(
    val score: String,
    val colorClass: String,
    val title: String,
    val explanation: String,
    val riskWarning: String?,
    val tip: String,
    val scoreTip: String,
    val checklist: List<ChecklistItemView>,
)

data class ChecklistItemView(
    val label: String,
    val passed: Boolean,
    val mark: String,
    val explanation: String,
    val tip: String,
)
