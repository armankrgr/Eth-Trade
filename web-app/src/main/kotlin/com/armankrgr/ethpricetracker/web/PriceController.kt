package com.armankrgr.ethpricetracker.web

import com.armankrgr.ethpricetracker.ai.AiAdvisor
import com.armankrgr.ethpricetracker.ai.AiTradePrediction
import com.armankrgr.ethpricetracker.market.GetMarketSnapshotUseCase
import com.armankrgr.ethpricetracker.market.ListMarketModulesUseCase
import com.armankrgr.ethpricetracker.market.MacdIndicator
import com.armankrgr.ethpricetracker.market.MarketInstrument
import com.armankrgr.ethpricetracker.market.MarketSnapshot
import com.armankrgr.ethpricetracker.market.MovingAverageIndicator
import com.armankrgr.ethpricetracker.market.PriceQuote
import com.armankrgr.ethpricetracker.market.RsiIndicator
import com.armankrgr.ethpricetracker.market.SignalColor
import com.armankrgr.ethpricetracker.market.SignalCategory
import com.armankrgr.ethpricetracker.market.TradeDirection
import com.armankrgr.ethpricetracker.market.TradePlan
import com.armankrgr.ethpricetracker.market.TradingDecision
import com.armankrgr.ethpricetracker.market.UnknownMarketModuleException
import org.springframework.context.i18n.LocaleContextHolder
import org.slf4j.LoggerFactory
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.ResponseBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.server.ResponseStatusException
import java.math.BigDecimal
import java.text.DecimalFormat
import java.text.NumberFormat
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

@Controller
class PriceController(
    private val listMarketModules: ListMarketModulesUseCase,
    private val getMarketSnapshot: GetMarketSnapshotUseCase,
    private val tradeTracker: TradeTrackerService,
    private val aiAdvisor: AiAdvisor,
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
        model.addAttribute("markets", listMarketModules.execute().map { it.toView() })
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

    @PostMapping("/{marketRoute:[a-z][a-z0-9-]*}/trade/enter")
    fun enterTrade(@PathVariable marketRoute: String): String {
        val instrument = findInstrument(marketRoute)
        val snapshot = findSnapshot(marketRoute)
        val plan = snapshot.decision.plan ?: throw ResponseStatusException(
            HttpStatus.BAD_REQUEST,
            "No tradable setup is available for ${instrument.symbol}.",
        )
        if (!snapshot.decision.tradable || snapshot.decision.direction == TradeDirection.NONE) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "The current setup is not tradable.")
        }

        tradeTracker.enter(instrument.symbol, plan, snapshot.generatedAt)
        return "redirect:/${instrument.routeSegment}"
    }

    @PostMapping("/{marketRoute:[a-z][a-z0-9-]*}/trade/manual-enter")
    fun enterManualTrade(
        @PathVariable marketRoute: String,
        @RequestParam direction: String,
        @RequestParam(defaultValue = "1") quantity: BigDecimal,
    ): String {
        val instrument = findInstrument(marketRoute)
        val snapshot = findSnapshot(marketRoute)
        val tradeDirection = when (direction.uppercase(Locale.US)) {
            "SHORT" -> TradeDirection.SHORT
            else -> TradeDirection.LONG
        }
        val entryPrice = snapshot.quote.price
        val supportPrice = snapshot.support.nearestSupport?.let { BigDecimal.valueOf(it) }
        val resistancePrice = snapshot.resistance.nearestResistance?.let { BigDecimal.valueOf(it) }
        val fallbackRisk = entryPrice.multiply(BigDecimal("0.02"))
        val stopLoss = when (tradeDirection) {
            TradeDirection.LONG -> supportPrice ?: entryPrice.subtract(fallbackRisk)
            TradeDirection.SHORT -> resistancePrice ?: entryPrice.add(fallbackRisk)
            TradeDirection.NONE -> entryPrice
        }
        val targetPrice = when (tradeDirection) {
            TradeDirection.LONG -> resistancePrice
            TradeDirection.SHORT -> supportPrice
            TradeDirection.NONE -> null
        }

        tradeTracker.enterManual(
            symbol = instrument.symbol,
            direction = tradeDirection,
            quantity = quantity,
            entryPrice = entryPrice,
            enteredAt = snapshot.generatedAt,
            stopLoss = stopLoss,
            targetPrice = targetPrice,
            supportPrice = supportPrice,
            resistancePrice = resistancePrice,
        )
        return "redirect:/${instrument.routeSegment}"
    }

    @PostMapping("/{marketRoute:[a-z][a-z0-9-]*}/trade/close")
    fun closeTrade(@PathVariable marketRoute: String): String {
        val instrument = findInstrument(marketRoute)
        tradeTracker.close(instrument.symbol)
        return "redirect:/${instrument.routeSegment}"
    }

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
                logger.warn("Failed to load $routeSegment market data for the API", exception)
                throw ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Could not load the latest $routeSegment market data. Check internet/proxy settings.",
                    exception,
                )
            }

    private fun addMarketModel(
        model: Model,
        instrument: MarketInstrument,
        snapshotProvider: () -> MarketSnapshot,
    ) {
        model.addAttribute("instrument", instrument.toView())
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
            .onSuccess { snapshot ->
                val activeTrade = tradeTracker.active(instrument.symbol)
                val aiPrediction = aiAdvisor.predict(snapshot)
                model.addAttribute("market", snapshot.toView(aiPrediction))
                model.addAttribute("trade", activeTrade?.toView(snapshot))
                model.addAttribute(
                    "canEnterTrade",
                    snapshot.decision.tradable &&
                        snapshot.decision.plan != null &&
                        activeTrade == null,
                )
                model.addAttribute("enterTradeUrl", "/${instrument.routeSegment}/trade/enter")
                model.addAttribute("manualEnterTradeUrl", "/${instrument.routeSegment}/trade/manual-enter")
                model.addAttribute("closeTradeUrl", "/${instrument.routeSegment}/trade/close")
            }
            .onFailure { exception ->
                logger.warn("Failed to load ${instrument.symbol} market data for the price card", exception)
                model.addAttribute(
                    "error",
                    text(
                        "Could not load the latest ${instrument.symbol} market data. Check internet/proxy settings and refresh.",
                        "دریافت آخرین داده‌های ${instrument.symbol} ممکن نشد. اینترنت یا تنظیمات پراکسی را بررسی کنید و دوباره تلاش کنید.",
                    ),
                )
            }
    }

    private fun MarketInstrument.toView() = MarketInstrumentView(
        code = code,
        displayName = when (code) {
            "ETH" -> text("Ethereum", "اتریوم")
            "BTC" -> text("Bitcoin", "بیت‌کوین")
            else -> displayName
        },
        symbol = symbol,
        routeSegment = routeSegment,
    )

    private fun MarketSnapshot.toView(aiPrediction: AiTradePrediction) = MarketSnapshotView(
        warning = warning?.let { localizeStatus(it) },
        isFallback = isFallback,
        decision = decision.toView(signal.score, shortSignal.score),
        aiPrediction = aiPrediction.toView(),
        timeframePlans = timeframePlans(),
        quote = quote.toView(),
        rsi = rsi.toView(),
        macd = macd.toView(),
        movingAverages = movingAverages.map { it.toView() },
        correction = CorrectionView(
            swingHigh = moneyFormat.format(correction.swingHigh),
            swingLow = moneyFormat.format(correction.swingLow),
            correctionPercent = percentFormat.format(correction.correctionPercent / 100.0),
            status = localizeStatus(correction.status),
            tip = text(
                "Pullback shows how far price has retraced from a recent swing high. The 50%-78.6% zone can be interesting only when momentum starts confirming.",
                "پولبک نشان می‌دهد قیمت از سقف اخیر چقدر عقب‌نشینی کرده است. محدوده ۵۰٪ تا ۷۸.۶٪ فقط وقتی جذاب‌تر می‌شود که مومنتوم هم تایید بدهد.",
            ),
            swingHighTip = text(
                "Highest recent price in the analyzed candles. It is used to measure how deep the pullback is.",
                "بالاترین قیمت اخیر در کندل‌های بررسی‌شده. برای اندازه‌گیری عمق پولبک استفاده می‌شود.",
            ),
            swingLowTip = text(
                "Lowest recent price in the analyzed candles. It defines the recent range for pullback analysis.",
                "پایین‌ترین قیمت اخیر در کندل‌های بررسی‌شده. محدوده تحلیل پولبک را مشخص می‌کند.",
            ),
            statusTip = text(
                "Inside the zone means price is in a deeper pullback area; it still needs RSI, MACD, candle, and trend confirmation.",
                "داخل این محدوده یعنی قیمت در پولبک عمیق‌تری قرار دارد؛ اما هنوز به تایید RSI، MACD، کندل و روند نیاز دارد.",
            ),
        ),
        candle = CandlePatternView(
            latestGreen = candlePattern.latestGreen,
            hammerDetected = candlePattern.hammerDetected,
            bullishEngulfingDetected = candlePattern.bullishEngulfingDetected,
            status = localizeStatus(candlePattern.status),
            tip = text(
                "Candle patterns are short-term confirmation. Green, hammer, or bullish engulfing can support a buy setup, but they are weak alone.",
                "الگوهای کندلی تایید کوتاه‌مدت هستند. کندل سبز، چکش یا پوشای صعودی می‌تواند سناریوی خرید را تقویت کند، اما به تنهایی کافی نیست.",
            ),
            latestGreenTip = text(
                "Yes means the latest candle closed above its open. This is constructive, but not enough by itself.",
                "بله یعنی آخرین کندل بالاتر از قیمت باز شدن بسته شده است. این مثبت است، اما به تنهایی کافی نیست.",
            ),
        ),
        resistance = ResistanceView(
            nearestResistance = resistance.nearestResistance?.let { moneyFormat.format(it) }
                ?: text("No clear nearby resistance found", "مقاومت نزدیک و واضحی پیدا نشد"),
            upsidePercent = resistance.upsidePercent?.let { percentFormat.format(it / 100.0) } ?: "-",
            status = localizeStatus(resistance.status),
            tip = text(
                "Resistance is a nearby area where sellers previously appeared. A buy setup is cleaner when there is enough room before resistance.",
                "مقاومت محدوده‌ای است که قبلا فروشنده‌ها در آن فعال شده‌اند. موقعیت خرید وقتی بهتر است که تا مقاومت فضای کافی وجود داشته باشد.",
            ),
            upsidePercentTip = text(
                "Estimated distance from current price to nearest resistance. Small upside means reward may be limited.",
                "فاصله تقریبی قیمت فعلی تا نزدیک‌ترین مقاومت. اگر این فاصله کم باشد، پاداش احتمالی محدودتر است.",
            ),
        ),
        support = SupportView(
            nearestSupport = support.nearestSupport?.let { moneyFormat.format(it) }
                ?: text("No clear nearby support found", "حمایت نزدیک و واضحی پیدا نشد"),
            downsidePercent = support.downsidePercent?.let { percentFormat.format(it / 100.0) } ?: "-",
            status = localizeStatus(support.status),
            tip = text(
                "Support is a nearby area where buyers previously appeared. A short setup is cleaner when there is enough room before support.",
                "حمایت محدوده‌ای است که قبلا خریدارها در آن فعال شده‌اند. سناریوی شورت وقتی بهتر است که تا حمایت فضای کافی وجود داشته باشد.",
            ),
            downsidePercentTip = text(
                "Estimated distance from current price to nearest support. Small downside means short reward may be limited.",
                "فاصله تقریبی قیمت فعلی تا نزدیک‌ترین حمایت. اگر این فاصله کم باشد، پاداش احتمالی فروش یا شورت محدودتر است.",
            ),
        ),
        signal = SignalView(
            score = "${signal.score}%",
            colorClass = when (signal.color) {
                SignalColor.GREEN -> "signal-green"
                SignalColor.YELLOW -> "signal-yellow"
                SignalColor.RED -> "signal-red"
            },
            title = localizeStatus(signal.title),
            explanation = localizeSignalExplanation(signal.explanation),
            riskWarning = signal.riskWarning?.let { localizeStatus(it) },
            tip = text(
                "The score combines RSI, MACD, moving averages, pullback, candles, and resistance. Green means aligned signals, not a guarantee.",
                "امتیاز از ترکیب RSI، MACD، میانگین‌های متحرک، پولبک، کندل‌ها و مقاومت ساخته می‌شود. سبز بودن یعنی هم‌راستایی سیگنال‌ها، نه تضمین.",
            ),
            scoreTip = text(
                "Higher confidence means more conditions are aligned. Still confirm risk, stop loss, and market news before acting.",
                "اعتماد بالاتر یعنی شرایط بیشتری هم‌راستا هستند. قبل از هر تصمیم، ریسک، حد ضرر و اخبار بازار را بررسی کنید.",
            ),
            categoryScores = signal.categoryScores.map { it.toView() },
            checklist = signal.checklist.map {
                ChecklistItemView(
                    label = localizeChecklistLabel(it.label),
                    passed = it.passed,
                    mark = if (it.passed) text("OK", "تایید") else text("No", "خیر"),
                    explanation = localizeChecklistExplanation(it.explanation),
                    tip = localizeChecklistExplanation(it.explanation),
                )
            },
        ),
        shortSignal = SignalView(
            score = "${shortSignal.score}%",
            colorClass = when (shortSignal.color) {
                SignalColor.GREEN -> "signal-green"
                SignalColor.YELLOW -> "signal-yellow"
                SignalColor.RED -> "signal-red"
            },
            title = localizeStatus(shortSignal.title),
            explanation = localizeSignalExplanation(shortSignal.explanation),
            riskWarning = shortSignal.riskWarning?.let { localizeStatus(it) },
            tip = text(
                "The sell/short score combines RSI, MACD, moving averages, resistance, support, and candles. Green means aligned short-side signals, not a guarantee.",
                "امتیاز فروش/شورت از ترکیب RSI، MACD، میانگین‌های متحرک، مقاومت، حمایت و کندل‌ها ساخته می‌شود. سبز بودن یعنی سیگنال‌های سمت فروش هم‌راستا هستند، نه تضمین.",
            ),
            scoreTip = text(
                "Higher sell confidence means more downside conditions are aligned. Still confirm risk, stop loss, and market news before acting.",
                "اعتماد فروش بالاتر یعنی شرایط نزولی بیشتری هم‌راستا هستند. قبل از هر تصمیم، ریسک، حد ضرر و اخبار بازار را بررسی کنید.",
            ),
            categoryScores = shortSignal.categoryScores.map { it.toView() },
            checklist = shortSignal.checklist.map {
                ChecklistItemView(
                    label = localizeChecklistLabel(it.label),
                    passed = it.passed,
                    mark = if (it.passed) text("OK", "تایید") else text("No", "خیر"),
                    explanation = localizeChecklistExplanation(it.explanation),
                    tip = localizeChecklistExplanation(it.explanation),
                )
            },
        ),
    )

    private fun AiTradePrediction.toView() = AiPredictionView(
        direction = direction.displayName(),
        confidence = percentFormat.format(confidence),
        entry = entry?.let { moneyFormat.format(it) } ?: "-",
        stopLoss = stopLoss?.let { moneyFormat.format(it) } ?: "-",
        takeProfit = takeProfit?.let { moneyFormat.format(it) } ?: "-",
        modelVersion = modelVersion,
        explanation = explanation,
    )

    private fun MarketSnapshot.timeframePlans(): List<TimeframePlanView> =
        listOf(
            timeframePlan(
                label = "1H",
                horizon = "Next 1 hour",
                riskPercent = 0.006,
                rewardRisk = 1.1,
                scoreAdjustment = 1.0,
            ),
            timeframePlan(
                label = "4H",
                horizon = "Next 4 hours",
                riskPercent = 0.014,
                rewardRisk = 1.4,
                scoreAdjustment = 0.9,
            ),
            timeframePlan(
                label = "1D",
                horizon = "Next 1 day",
                riskPercent = 0.035,
                rewardRisk = 1.8,
                scoreAdjustment = 0.75,
            ),
        )

    private fun MarketSnapshot.timeframePlan(
        label: String,
        horizon: String,
        riskPercent: Double,
        rewardRisk: Double,
        scoreAdjustment: Double,
    ): TimeframePlanView {
        val selectedDirection = when {
            decision.direction != TradeDirection.NONE -> decision.direction
            signal.score >= shortSignal.score -> TradeDirection.LONG
            else -> TradeDirection.SHORT
        }
        val selectedScore = when (selectedDirection) {
            TradeDirection.LONG -> signal.score
            TradeDirection.SHORT -> shortSignal.score
            TradeDirection.NONE -> 0
        }
        val currentPrice = quote.price.toDouble()
        val risk = max(currentPrice * riskPercent, currentPrice * 0.0025)
        val supportLevel = support.nearestSupport
        val resistanceLevel = resistance.nearestResistance
        val stop = when (selectedDirection) {
            TradeDirection.LONG -> min(supportLevel ?: (currentPrice - risk), currentPrice - risk)
            TradeDirection.SHORT -> max(resistanceLevel ?: (currentPrice + risk), currentPrice + risk)
            TradeDirection.NONE -> currentPrice
        }
        val target = when (selectedDirection) {
            TradeDirection.LONG -> max(resistanceLevel ?: (currentPrice + risk * rewardRisk), currentPrice + risk * rewardRisk)
            TradeDirection.SHORT -> min(supportLevel ?: (currentPrice - risk * rewardRisk), currentPrice - risk * rewardRisk)
            TradeDirection.NONE -> currentPrice
        }
        val confidence = (selectedScore / 100.0 * scoreAdjustment).coerceIn(0.0, 0.95)
        val bias = if (decision.direction == TradeDirection.NONE) {
            text("Bias only", "ÙÙ‚Ø· ØªÙ…Ø§ÛŒÙ„")
        } else {
            localizeStatus(decision.title)
        }
        val note = when (selectedDirection) {
            TradeDirection.LONG -> text(
                "$label estimates use the current buy-side bias with nearby support as risk.",
                "Ø¨Ø±Ø¢ÙˆØ±Ø¯ $label Ø§Ø² ØªÙ…Ø§ÛŒÙ„ Ø®Ø±ÛŒØ¯ ÙØ¹Ù„ÛŒ Ùˆ Ø­Ù…Ø§ÛŒØª Ù†Ø²Ø¯ÛŒÚ© Ø¨Ø±Ø§ÛŒ Ø±ÛŒØ³Ú© Ø§Ø³ØªÙØ§Ø¯Ù‡ Ù…ÛŒâ€ŒÚ©Ù†Ø¯.",
            )
            TradeDirection.SHORT -> text(
                "$label estimates use the current sell-side bias with nearby resistance as risk.",
                "Ø¨Ø±Ø¢ÙˆØ±Ø¯ $label Ø§Ø² ØªÙ…Ø§ÛŒÙ„ ÙØ±ÙˆØ´ ÙØ¹Ù„ÛŒ Ùˆ Ù…Ù‚Ø§ÙˆÙ…Øª Ù†Ø²Ø¯ÛŒÚ© Ø¨Ø±Ø§ÛŒ Ø±ÛŒØ³Ú© Ø§Ø³ØªÙØ§Ø¯Ù‡ Ù…ÛŒâ€ŒÚ©Ù†Ø¯.",
            )
            TradeDirection.NONE -> text(
                "$label has no active direction.",
                "Ø¨Ø±Ø§ÛŒ $label Ø¬Ù‡Øª ÙØ¹Ø§Ù„ÛŒ ÙˆØ¬ÙˆØ¯ Ù†Ø¯Ø§Ø±Ø¯.",
            )
        }

        return TimeframePlanView(
            label = label,
            horizon = horizon,
            direction = selectedDirection.displayName(),
            confidence = percentFormat.format(confidence),
            entry = moneyFormat.format(currentPrice),
            stopLoss = moneyFormat.format(stop),
            takeProfit = moneyFormat.format(target),
            support = supportLevel?.let { moneyFormat.format(it) } ?: "-",
            resistance = resistanceLevel?.let { moneyFormat.format(it) } ?: "-",
            riskReward = "${decimalFormat.format(rewardRisk)}R",
            status = bias,
            note = note,
        )
    }

    private fun TradingDecision.toView(buyScore: Int, sellScore: Int) = DecisionView(
        colorClass = color.toCssClass(),
        title = localizeStatus(title),
        explanation = localizeDecisionExplanation(explanation),
        comparison = text(
            "Buy $buyScore% / Sell $sellScore%",
            "خرید $buyScore٪ / فروش $sellScore٪",
        ),
        tip = text(
            "Main decision compares both sides. Buy or sell appears only when one side is strong and clearly stronger than the other. Low scores mean wait.",
            "تصمیم اصلی هر دو سمت را مقایسه می‌کند. خرید یا فروش فقط وقتی نمایش داده می‌شود که یک سمت قوی و واضحاً از سمت دیگر بهتر باشد. امتیاز پایین یعنی صبر.",
        ),
        plan = plan?.toView(),
    )

    private fun TradePlan.toView() = TradePlanView(
        direction = direction.displayName(),
        entryReference = moneyFormat.format(entryReference),
        stopLoss = moneyFormat.format(stopLoss),
        targets = targets.map {
            TradeTargetView(
                label = it.label,
                price = moneyFormat.format(it.price),
                rewardRisk = "${decimalFormat.format(it.rewardRisk)}R",
                distance = percentDistance(entryReference, it.price),
            )
        },
        explanation = localizeStatus(explanation),
    )

    private fun ActiveTrade.toView(snapshot: MarketSnapshot): ActiveTradeView {
        val current = snapshot.quote.price
        val signedProfit = when (direction) {
            TradeDirection.LONG -> current - entryPrice
            TradeDirection.SHORT -> entryPrice - current
            TradeDirection.NONE -> BigDecimal.ZERO
        }
        val positionProfit = signedProfit.multiply(quantity)
        val profitPercent = if (entryPrice.compareTo(BigDecimal.ZERO) == 0) {
            0.0
        } else {
            signedProfit.toDouble() / entryPrice.toDouble()
        }
        val stopDistance = percentDistance(current.toDouble(), stopLoss.toDouble())
        val planDirectionStillSupported = snapshot.decision.direction == direction &&
            snapshot.decision.riskLevel != com.armankrgr.ethpricetracker.market.TradeRiskLevel.NO_TRADE
        val targetViews = targets.map {
            TradeTargetView(
                label = it.label,
                price = moneyFormat.format(it.price),
                rewardRisk = "${decimalFormat.format(it.rewardRisk)}R",
                distance = percentDistance(current.toDouble(), it.price.toDouble()),
            )
        }
        val nearestTarget = targetViews.minByOrNull { it.distance.percentNumber() ?: Double.MAX_VALUE }
        val becomingRisky = stopDistance.percentNumber()?.let { it <= 1.0 } == true || !planDirectionStillSupported

        return ActiveTradeView(
            symbol = symbol,
            direction = direction.displayName(),
            quantity = decimalFormat.format(quantity),
            entryPrice = moneyFormat.format(entryPrice),
            currentPrice = moneyFormat.format(current),
            enteredAt = timeFormat.format(enteredAt),
            profitLoss = moneyFormat.format(positionProfit),
            profitLossPercent = percentFormat.format(profitPercent),
            stopLoss = moneyFormat.format(stopLoss),
            stopDistance = stopDistance,
            targets = targetViews,
            nearestSupport = supportPrice?.let { moneyFormat.format(it) }
                ?: snapshot.support.nearestSupport?.let { moneyFormat.format(it) }
                ?: "-",
            nearestResistance = resistancePrice?.let { moneyFormat.format(it) }
                ?: snapshot.resistance.nearestResistance?.let { moneyFormat.format(it) }
                ?: "-",
            holdStatus = if (planDirectionStillSupported) {
                text(
                    "Current price action still supports holding the tracked ${direction.displayName()} trade.",
                    "رفتار فعلی قیمت هنوز با نگهداری این معامله ${direction.displayName()} هم‌راستا است.",
                )
            } else {
                text(
                    "The latest setup no longer strongly supports holding this tracked ${direction.displayName()} trade.",
                    "سناریوی فعلی دیگر حمایت قوی برای نگهداری این معامله ${direction.displayName()} نشان نمی‌دهد.",
                )
            },
            riskStatus = if (becomingRisky) {
                text(
                    "Risk is increasing. Stop distance or signal support needs attention.",
                    "ریسک در حال بیشتر شدن است. فاصله تا حد ضرر یا ضعف سیگنال نیاز به توجه دارد.",
                )
            } else {
                text(
                    "Risk is currently within the simple tracked plan.",
                    "ریسک فعلاً در محدوده برنامه ساده پیگیری قرار دارد.",
                )
            },
            closeWarning = nearestTarget?.let {
                text("Nearest target distance: ${it.distance}.", "فاصله تا نزدیک‌ترین هدف: ${it.distance}.")
            } ?: text("No target is close yet.", "هنوز هیچ هدفی خیلی نزدیک نیست."),
            planExplanation = localizeStatus(planExplanation),
        )
    }

    private fun PriceQuote.toView() = PriceQuoteView(
        symbol = symbol,
        price = moneyFormat.format(price),
        bid = bid?.asDecimal(),
        ask = ask?.asDecimal(),
        volume = volume?.asDecimal(),
        tradeId = tradeId?.toString(),
        quotedAt = timeFormat.format(quotedAt),
        priceTip = text(
            "Latest traded price from Kraken. A possible buy setup needs this price to agree with trend and momentum signals.",
            "آخرین قیمت معامله‌شده در Kraken. برای یک سناریوی خرید بهتر، قیمت باید با روند و مومنتوم هم‌راستا باشد.",
        ),
        bidTip = text(
            "Highest price buyers are currently offering. A wide gap to ask can mean weaker liquidity.",
            "بالاترین قیمتی که خریداران پیشنهاد داده‌اند. فاصله زیاد تا قیمت فروش می‌تواند نشانه نقدشوندگی ضعیف‌تر باشد.",
        ),
        askTip = text(
            "Lowest price sellers are currently asking. Buy orders near ask usually fill faster but may pay more.",
            "پایین‌ترین قیمتی که فروشندگان پیشنهاد کرده‌اند. خرید نزدیک این قیمت سریع‌تر انجام می‌شود اما ممکن است گران‌تر باشد.",
        ),
        volumeTip = text(
            "Recent traded amount reported by Kraken. Higher volume gives more confidence that a move has participation.",
            "حجم معاملات اخیر گزارش‌شده توسط Kraken. حجم بالاتر یعنی حرکت بازار مشارکت بیشتری داشته است.",
        ),
        tradeIdTip = text(
            "Exchange trade identifier when available. Kraken ticker data does not provide it here, so this is usually empty.",
            "شناسه معامله در صرافی در صورت وجود. داده ticker کراکن این مقدار را اینجا ارائه نمی‌کند، پس معمولا خالی است.",
        ),
    )

    private fun BigDecimal.asDecimal(): String = decimalFormat.format(this)

    private fun percentDistance(from: Double, to: Double): String =
        if (from == 0.0) "-" else percentFormat.format(abs(to - from) / from)

    private fun String.percentNumber(): Double? =
        removeSuffix("%").replace(",", "").toDoubleOrNull()

    private fun TradeDirection.displayName(): String =
        if (LocaleContextHolder.getLocale().language == "fa") {
            when (this) {
                TradeDirection.LONG -> "لانگ"
                TradeDirection.SHORT -> "شورت"
                TradeDirection.NONE -> "بدون جهت"
            }
        } else {
            when (this) {
                TradeDirection.LONG -> "Long"
                TradeDirection.SHORT -> "Short"
                TradeDirection.NONE -> "None"
            }
        }

    private fun com.armankrgr.ethpricetracker.market.SignalCategoryScore.toView() = CategoryScoreView(
        label = category.displayName(),
        score = "$score/$maxScore",
    )

    private fun SignalCategory.displayName(): String =
        if (LocaleContextHolder.getLocale().language == "fa") {
            when (this) {
                SignalCategory.TREND -> "روند"
                SignalCategory.MOMENTUM -> "مومنتوم"
                SignalCategory.MEAN_REVERSION -> "پولبک"
                SignalCategory.RISK_REWARD -> "ریسک/بازده"
                SignalCategory.CANDLE -> "کندل"
                SignalCategory.VOLUME_LIQUIDITY -> "حجم"
            }
        } else {
            when (this) {
                SignalCategory.TREND -> "Trend"
                SignalCategory.MOMENTUM -> "Momentum"
                SignalCategory.MEAN_REVERSION -> "Pullback"
                SignalCategory.RISK_REWARD -> "Risk/reward"
                SignalCategory.CANDLE -> "Candle"
                SignalCategory.VOLUME_LIQUIDITY -> "Volume"
            }
        }

    private fun SignalColor.toCssClass(): String =
        when (this) {
            SignalColor.GREEN -> "signal-green"
            SignalColor.YELLOW -> "signal-yellow"
            SignalColor.RED -> "signal-red"
        }

    private fun RsiIndicator.toView() = RsiIndicatorView(
        label = "RSI $period",
        value = indicatorFormat.format(value),
        status = localizeStatus(status),
        tip = text(
            "RSI below 30 means oversold, not an automatic sell. A better bullish scenario is RSI recovering back above 30 and moving upward. Above 70 is overbought risk.",
            "RSI زیر ۳۰ یعنی اشباع فروش، نه فروش خودکار. سناریوی بهتر برای خرید وقتی است که RSI دوباره بالای ۳۰ برگردد و رو به بالا حرکت کند. بالای ۷۰ ریسک اشباع خرید است.",
        ),
    )

    private fun MacdIndicator.toView() = MacdIndicatorView(
        label = "MACD $fastPeriod/$slowPeriod/$signalPeriod",
        macdLine = signedIndicatorFormat.format(macdLine),
        signalLine = signedIndicatorFormat.format(signalLine),
        histogram = signedIndicatorFormat.format(histogram),
        status = localizeStatus(status),
        tip = text(
            "MACD compares fast and slow momentum. A bullish scenario is the MACD line crossing above the signal line while the histogram improves.",
            "MACD مومنتوم سریع و کند را مقایسه می‌کند. سناریوی مثبت وقتی است که خط MACD بالای خط سیگنال برود و هیستوگرام بهتر شود.",
        ),
        macdLineTip = text(
            "The momentum line. Above the signal line is constructive; below it is bearish.",
            "خط مومنتوم. بالاتر از خط سیگنال مثبت‌تر است و پایین‌تر از آن حالت نزولی‌تری دارد.",
        ),
        signalLineTip = text(
            "Smoothed MACD line used as confirmation. Crossovers are more useful with trend and volume support.",
            "خط صاف‌شده MACD برای تایید. کراس‌ها وقتی مفیدترند که روند و حجم هم حمایت کنند.",
        ),
        histogramTip = text(
            "Distance between MACD and signal. Rising histogram means momentum is improving; falling histogram means momentum is weakening.",
            "فاصله بین MACD و خط سیگنال. هیستوگرام رو به رشد یعنی مومنتوم بهتر می‌شود؛ افت آن یعنی مومنتوم ضعیف‌تر می‌شود.",
        ),
    )

    private fun MovingAverageIndicator.toView() = MovingAverageIndicatorView(
        label = "MA $period",
        value = moneyFormat.format(value),
        status = localizeStatus(status),
        tip = text(
            "Moving averages show trend. Price above MA20 and MA20 above MA50 is a stronger bullish scenario; price below both is weaker.",
            "میانگین‌های متحرک جهت روند را نشان می‌دهند. قیمت بالای MA20 و MA20 بالای MA50 سناریوی مثبت‌تری است؛ قیمت زیر هر دو ضعیف‌تر است.",
        ),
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

    private fun text(english: String, persian: String): String =
        if (LocaleContextHolder.getLocale().language == "fa") persian else english

    private fun localizeStatus(value: String): String =
        if (LocaleContextHolder.getLocale().language != "fa") {
            value
        } else {
            when (value) {
                "Possible recovery from oversold" -> "احتمال برگشت از اشباع فروش"
                "Oversold" -> "اشباع فروش"
                "Overbought" -> "اشباع خرید"
                "Stronger momentum" -> "مومنتوم قوی‌تر"
                "Weak recovery" -> "برگشت ضعیف"
                "Neutral" -> "خنثی"
                "Bullish momentum" -> "مومنتوم صعودی"
                "Bearish momentum" -> "مومنتوم نزولی"
                "Above trend" -> "بالاتر از روند"
                "Below trend" -> "پایین‌تر از روند"
                "Price corrected into 50%-78.6% pullback zone" -> "قیمت وارد محدوده پولبک ۵۰٪ تا ۷۸.۶٪ شده است"
                "Outside pullback zone" -> "خارج از محدوده پولبک"
                "Bullish engulfing detected" -> "الگوی پوشای صعودی دیده شد"
                "Hammer candle detected" -> "کندل چکش دیده شد"
                "Latest candle is green" -> "آخرین کندل سبز است"
                "Latest candle is not bullish" -> "آخرین کندل صعودی نیست"
                "No clear nearby resistance found" -> "مقاومت نزدیک و واضحی پیدا نشد"
                "Potential upside to nearest resistance" -> "فاصله احتمالی تا نزدیک‌ترین مقاومت"
                "No clear nearby support found" -> "حمایت نزدیک و واضحی پیدا نشد"
                "Potential downside to nearest support" -> "فاصله احتمالی تا نزدیک‌ترین حمایت"
                "Favorable setup" -> "چیدمان مطلوب"
                "Waiting for confirmation" -> "در انتظار تایید"
                "Risky / not confirmed" -> "پرریسک / تایید نشده"
                "Short setup aligned" -> "سناریوی فروش هم‌راستا است"
                "Short waiting for confirmation" -> "فروش در انتظار تایید"
                "Short risky / not confirmed" -> "فروش پرریسک / تایید نشده"
                "Conditions are weak or incomplete. Informational only, not financial advice." ->
                    "شرایط ضعیف یا ناقص است. فقط اطلاع‌رسانی است، توصیه مالی نیست."
                "Short conditions are weak or incomplete. Informational only, not financial advice." ->
                    "شرایط فروش ضعیف یا ناقص است. فقط اطلاع‌رسانی است، توصیه مالی نیست."
                "Live Kraken data is unavailable. Showing offline fallback data so the dashboard can still run; check proxy or internet before trading." ->
                    "داده زنده Kraken در دسترس نیست. برای اینکه داشبورد همچنان کار کند، داده آفلاین نمونه نمایش داده می‌شود؛ قبل از معامله پروکسی یا اینترنت را بررسی کنید."
                "Buy setup" -> "سناریوی خرید"
                "Sell setup" -> "سناریوی فروش"
                "Watch buy" -> "زیر نظر گرفتن خرید"
                "Watch sell" -> "زیر نظر گرفتن فروش"
                "Long no trade" -> "لانگ؛ فعلاً معامله نه"
                "Short no trade" -> "شورت؛ فعلاً معامله نه"
                "Risky buy setup" -> "سناریوی خرید پرریسک"
                "Confirmed buy setup" -> "سناریوی خرید تایید شده"
                "Strong buy setup" -> "سناریوی خرید قوی"
                "Risky sell setup" -> "سناریوی فروش پرریسک"
                "Confirmed sell setup" -> "سناریوی فروش تایید شده"
                "Strong sell setup" -> "سناریوی فروش قوی"
                "Wait" -> "صبر"
                "Some signals are aligned, but this is still watchlist quality. Informational only, not financial advice." ->
                    "بعضی سیگنال‌ها هم‌راستا هستند، اما هنوز فقط در حد زیر نظر گرفتن است. این متن توصیه مالی نیست."
                "Tradable only with higher risk because confirmation is not broad. Informational only, not financial advice." ->
                    "قابل بررسی است، اما ریسک بالاتری دارد چون تاییدها هنوز کامل و گسترده نیستند. این متن توصیه مالی نیست."
                "Multiple weighted confirmations are aligned. Informational only, not financial advice." ->
                    "چند تایید وزن‌دار هم‌راستا هستند. این متن فقط برای اطلاع‌رسانی است و توصیه مالی نیست."
                "Strong weighted alignment, but risk control is still required. Informational only, not financial advice." ->
                    "هم‌راستایی وزن‌دار قوی است، اما مدیریت ریسک همچنان لازم است. این متن توصیه مالی نیست."
                "Stop and targets use nearby support/resistance, swing range, and simple reward/risk levels. Informational only, not financial advice." ->
                    "حد ضرر و هدف‌ها بر اساس حمایت/مقاومت نزدیک، محدوده نوسان و نسبت ساده ریسک به بازده ساخته شده‌اند. این متن توصیه مالی نیست."
                "Buy has strong confirmation and is clearly stronger than sell. Review risk before any trade." ->
                    "خرید تایید قوی‌تری دارد و واضحاً از فروش بهتر است. قبل از معامله ریسک را بررسی کنید."
                "Sell has strong confirmation and is clearly stronger than buy. Review risk before any trade." ->
                    "فروش تایید قوی‌تری دارد و واضحاً از خرید بهتر است. قبل از معامله ریسک را بررسی کنید."
                "Buy is stronger than sell, but confirmation is incomplete. Wait for stronger alignment." ->
                    "خرید از فروش قوی‌تر است، اما تایید کامل نیست. برای هم‌راستایی بیشتر صبر کنید."
                "Sell is stronger than buy, but confirmation is incomplete. Wait for stronger alignment." ->
                    "فروش از خرید قوی‌تر است، اما تایید کامل نیست. برای هم‌راستایی بیشتر صبر کنید."
                "No clear trade. Low sell score means weak sell pressure, not a sell signal." ->
                    "معامله واضحی نیست. امتیاز فروش پایین یعنی فشار فروش ضعیف است، نه سیگنال فروش."
                else -> value
            }
        }

    private fun localizeChecklistLabel(value: String): String =
        if (LocaleContextHolder.getLocale().language != "fa") {
            value
        } else {
            when (value) {
                "RSI recovered above 30" -> "RSI بالای ۳۰ برگشته است"
                "RSI moving upward" -> "RSI رو به بالا حرکت می‌کند"
                "MACD bullish crossover" -> "کراس صعودی MACD"
                "MACD histogram improving" -> "هیستوگرام MACD بهتر می‌شود"
                "Price above MA20" -> "قیمت بالای MA20 است"
                "MA20 above MA50" -> "MA20 بالای MA50 است"
                "Price corrected into 50%-78.6% pullback zone" -> "قیمت در محدوده پولبک ۵۰٪ تا ۷۸.۶٪ است"
                "Latest candle is green" -> "آخرین کندل سبز است"
                "Hammer candle detected" -> "کندل چکش دیده شد"
                "Bullish engulfing detected" -> "پوشای صعودی دیده شد"
                "RSI still below 30" -> "RSI هنوز زیر ۳۰ است"
                "RSI overbought above 70" -> "RSI بالای ۷۰ و در اشباع خرید است"
                "Price below MA20 and MA50" -> "قیمت زیر MA20 و MA50 است"
                "MACD bearish" -> "MACD نزولی است"
                "RSI rejected below 70" -> "RSI از بالای ۷۰ برگشته است"
                "RSI moving downward" -> "RSI رو به پایین حرکت می‌کند"
                "MACD bearish crossover" -> "کراس نزولی MACD"
                "MACD histogram weakening" -> "هیستوگرام MACD ضعیف‌تر می‌شود"
                "Price below MA20" -> "قیمت زیر MA20 است"
                "MA20 below MA50" -> "MA20 زیر MA50 است"
                "Price near resistance" -> "قیمت نزدیک مقاومت است"
                "Room to nearest support" -> "تا حمایت بعدی فضای حرکت وجود دارد"
                "Latest candle is red" -> "آخرین کندل قرمز است"
                "RSI oversold below 30" -> "RSI زیر ۳۰ و در اشباع فروش است"
                "Price already near support" -> "قیمت همین حالا نزدیک حمایت است"
                "Price above MA20 and MA50" -> "قیمت بالای MA20 و MA50 است"
                "MACD bullish" -> "MACD صعودی است"
                else -> value
            }
        }

    private fun localizeChecklistExplanation(value: String): String =
        if (LocaleContextHolder.getLocale().language != "fa") {
            value
        } else {
            when (value) {
                "RSI crossed upward above the oversold line." -> "RSI از محدوده اشباع فروش رو به بالا عبور کرده است."
                "RSI is improving compared with the previous candle." -> "RSI نسبت به کندل قبلی بهتر شده است."
                "MACD line crossed above the signal line." -> "خط MACD بالای خط سیگنال رفته است."
                "MACD histogram is increasing." -> "هیستوگرام MACD در حال افزایش است."
                "Current price is above the short-term average." -> "قیمت فعلی بالاتر از میانگین کوتاه‌مدت است."
                "Short-term average is above the medium-term average." -> "میانگین کوتاه‌مدت بالاتر از میانگین میان‌مدت است."
                "Current price is inside the Fibonacci-style pullback zone." -> "قیمت فعلی داخل محدوده پولبک شبیه فیبوناچی است."
                "Latest candle closed above its open." -> "آخرین کندل بالاتر از قیمت باز شدن بسته شده است."
                "Latest candle has a small body and long lower wick." -> "آخرین کندل بدنه کوچک و سایه پایینی بلند دارد."
                "Latest candle engulfed the previous red candle." -> "آخرین کندل، کندل قرمز قبلی را پوشش داده است."
                "RSI is oversold, but weakness can continue until price confirms recovery." ->
                    "RSI در اشباع فروش است، اما تا وقتی قیمت برگشت را تایید نکند ضعف می‌تواند ادامه داشته باشد."
                "RSI is in an overbought risk zone." -> "RSI در محدوده ریسک اشباع خرید است."
                "Price is below both tracked moving averages." -> "قیمت زیر هر دو میانگین متحرک دنبال‌شده است."
                "MACD line is below the signal line." -> "خط MACD پایین‌تر از خط سیگنال است."
                "RSI fell back below the overbought line." -> "RSI از محدوده اشباع خرید به پایین برگشته است."
                "RSI is weakening compared with the previous candle." -> "RSI نسبت به کندل قبلی ضعیف‌تر شده است."
                "MACD line crossed below the signal line." -> "خط MACD زیر خط سیگنال رفته است."
                "MACD histogram is decreasing." -> "هیستوگرام MACD در حال کاهش است."
                "Current price is below the short-term average." -> "قیمت فعلی پایین‌تر از میانگین کوتاه‌مدت است."
                "Short-term average is below the medium-term average." -> "میانگین کوتاه‌مدت پایین‌تر از میانگین میان‌مدت است."
                "Current price is close to a recent resistance area." -> "قیمت فعلی نزدیک یک ناحیه مقاومت اخیر است."
                "There is at least 3% room before the nearest support area." -> "تا نزدیک‌ترین حمایت حداقل ۳٪ فضای حرکت وجود دارد."
                "Latest candle closed below its open." -> "آخرین کندل پایین‌تر از قیمت باز شدن بسته شده است."
                "RSI is already oversold, so downside entries can be late." -> "RSI همین حالا در اشباع فروش است، پس ورود فروش می‌تواند دیر باشد."
                "Current price is already close to support, so downside reward may be limited." ->
                    "قیمت همین حالا نزدیک حمایت است، بنابراین پاداش فروش ممکن است محدود باشد."
                "Price is above both tracked moving averages." -> "قیمت بالای هر دو میانگین متحرک دنبال‌شده است."
                "MACD line is above the signal line." -> "خط MACD بالاتر از خط سیگنال است."
                else -> value
            }
        }

    private fun localizeSignalExplanation(value: String): String {
        if (LocaleContextHolder.getLocale().language != "fa") {
            return value
        }

        return localizeChecklistLabelsIn(value)
            .replace("buy/long score is no trade.", "امتیاز خرید/لانگ فعلاً قابل معامله نیست.")
            .replace("buy/long score is watch.", "سناریوی خرید/لانگ در حد زیر نظر گرفتن است.")
            .replace("buy/long score is risky setup.", "سناریوی خرید/لانگ پرریسک است.")
            .replace("buy/long score is confirmed setup.", "سناریوی خرید/لانگ تایید شده است.")
            .replace("buy/long score is strong setup.", "سناریوی خرید/لانگ قوی است.")
            .replace("sell/short score is no trade.", "امتیاز فروش/شورت فعلاً قابل معامله نیست.")
            .replace("sell/short score is watch.", "سناریوی فروش/شورت در حد زیر نظر گرفتن است.")
            .replace("sell/short score is risky setup.", "سناریوی فروش/شورت پرریسک است.")
            .replace("sell/short score is confirmed setup.", "سناریوی فروش/شورت تایید شده است.")
            .replace("sell/short score is strong setup.", "سناریوی فروش/شورت قوی است.")
            .replace("Confirmations:", "تاییدها:")
            .replace("Key confirmation is present.", "تایید اصلی وجود دارد.")
            .replace("Key trend or momentum confirmation is still missing.", "تایید اصلی روند یا مومنتوم هنوز کامل نیست.")
            .replace("Risk notes:", "نکات ریسک:")
            .replace("no strong confirmations yet", "هنوز تایید قوی وجود ندارد")
            .replace("no major penalty signal is active", "فعلاً ریسک منفی مهمی فعال نیست")
            .replace("Informational only, not financial advice.", "این متن فقط برای اطلاع‌رسانی است و توصیه مالی نیست.")
            .replace("Several confirmation signals are aligned:", "چند سیگنال تاییدی هم‌راستا هستند:")
            .replace("This is a watchlist-quality setup, not a guaranteed buy.", "این فقط موقعیت مناسب برای زیر نظر گرفتن است، نه خرید قطعی.")
            .replace("Some conditions are constructive, but confirmation is incomplete:", "بعضی شرایط مثبت هستند، اما تایید کامل نیست:")
            .replace("watching momentum and trend", "بررسی مومنتوم و روند")
            .replace("Risk conditions are active:", "شرایط ریسک فعال است:")
            .replace("confirmation signals are weak", "سیگنال‌های تایید ضعیف هستند")
            .replace("Several sell-side confirmation signals are aligned:", "چند سیگنال تاییدی فروش هم‌راستا هستند:")
            .replace("This is a watchlist-quality short setup, not a guaranteed sell.", "این فقط موقعیت مناسب برای زیر نظر گرفتن فروش/شورت است، نه فروش قطعی.")
            .replace("Some sell-side conditions are constructive, but confirmation is incomplete:", "بعضی شرایط سمت فروش مناسب هستند، اما تایید کامل نیست:")
            .replace("watching downside momentum and trend", "بررسی مومنتوم نزولی و روند")
            .replace("Short-side risk conditions are active:", "شرایط ریسک سمت فروش فعال است:")
            .replace("sell-side confirmation signals are weak", "سیگنال‌های تایید فروش ضعیف هستند")
    }

    private fun localizeDecisionExplanation(value: String): String {
        if (LocaleContextHolder.getLocale().language != "fa") {
            return value
        }

        return localizeChecklistLabelsIn(value)
            .replace("The buy/long side is stronger because these weighted signals are aligned:", "سمت خرید/لانگ قوی‌تر است چون این سیگنال‌های وزن‌دار هم‌راستا هستند:")
            .replace("The sell/short side is stronger because these weighted signals are aligned:", "سمت فروش/شورت قوی‌تر است چون این سیگنال‌های وزن‌دار هم‌راستا هستند:")
            .replace("The sell/short side is not strong enough on its own", "سمت فروش/شورت به‌تنهایی به اندازه کافی قوی نیست")
            .replace("The buy/long side is not strong enough on its own", "سمت خرید/لانگ به‌تنهایی به اندازه کافی قوی نیست")
            .replace("Active risk notes:", "نکات ریسک فعال:")
            .replace("This is informational only, not financial advice.", "این متن فقط برای اطلاع‌رسانی است و توصیه مالی نیست.")
            .replace("No clear trade. A weak buy score does not create a sell signal, and a weak sell score does not create a buy signal.", "معامله واضحی دیده نمی‌شود. ضعیف بودن امتیاز خرید به معنی سیگنال فروش نیست و ضعیف بودن امتیاز فروش هم به معنی سیگنال خرید نیست.")
    }

    private fun localizeChecklistLabelsIn(value: String): String =
        listOf(
            "Price corrected into 50%-78.6% pullback zone",
            "RSI recovered above 30",
            "RSI moving upward",
            "MACD bullish crossover",
            "MACD histogram improving",
            "Price above MA20",
            "MA20 above MA50",
            "Latest candle is green",
            "Hammer candle detected",
            "Bullish engulfing detected",
            "RSI still below 30",
            "RSI overbought above 70",
            "Price below MA20 and MA50",
            "MACD bearish",
            "RSI rejected below 70",
            "RSI moving downward",
            "MACD bearish crossover",
            "MACD histogram weakening",
            "Price below MA20",
            "MA20 below MA50",
            "Price near resistance",
            "Room to nearest support",
            "Latest candle is red",
            "RSI oversold below 30",
            "Price already near support",
            "Price above MA20 and MA50",
            "MACD bullish",
        ).fold(value) { result, label -> result.replace(label, localizeChecklistLabel(label)) }
}

data class MarketInstrumentView(
    val code: String,
    val displayName: String,
    val symbol: String,
    val routeSegment: String,
)

data class MarketSnapshotView(
    val warning: String?,
    val isFallback: Boolean,
    val decision: DecisionView,
    val aiPrediction: AiPredictionView,
    val timeframePlans: List<TimeframePlanView>,
    val quote: PriceQuoteView,
    val rsi: RsiIndicatorView,
    val macd: MacdIndicatorView,
    val movingAverages: List<MovingAverageIndicatorView>,
    val correction: CorrectionView,
    val candle: CandlePatternView,
    val resistance: ResistanceView,
    val support: SupportView,
    val signal: SignalView,
    val shortSignal: SignalView,
)

data class TimeframePlanView(
    val label: String,
    val horizon: String,
    val direction: String,
    val confidence: String,
    val entry: String,
    val stopLoss: String,
    val takeProfit: String,
    val support: String,
    val resistance: String,
    val riskReward: String,
    val status: String,
    val note: String,
)

data class AiPredictionView(
    val direction: String,
    val confidence: String,
    val entry: String,
    val stopLoss: String,
    val takeProfit: String,
    val modelVersion: String,
    val explanation: String,
)

data class DecisionView(
    val colorClass: String,
    val title: String,
    val explanation: String,
    val comparison: String,
    val tip: String,
    val plan: TradePlanView?,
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

data class SupportView(
    val nearestSupport: String,
    val downsidePercent: String,
    val status: String,
    val tip: String,
    val downsidePercentTip: String,
)

data class SignalView(
    val score: String,
    val colorClass: String,
    val title: String,
    val explanation: String,
    val riskWarning: String?,
    val tip: String,
    val scoreTip: String,
    val categoryScores: List<CategoryScoreView>,
    val checklist: List<ChecklistItemView>,
)

data class CategoryScoreView(
    val label: String,
    val score: String,
)

data class ChecklistItemView(
    val label: String,
    val passed: Boolean,
    val mark: String,
    val explanation: String,
    val tip: String,
)

data class TradePlanView(
    val direction: String,
    val entryReference: String,
    val stopLoss: String,
    val targets: List<TradeTargetView>,
    val explanation: String,
)

data class ActiveTradeView(
    val symbol: String,
    val direction: String,
    val quantity: String,
    val entryPrice: String,
    val currentPrice: String,
    val enteredAt: String,
    val profitLoss: String,
    val profitLossPercent: String,
    val stopLoss: String,
    val stopDistance: String,
    val targets: List<TradeTargetView>,
    val nearestSupport: String,
    val nearestResistance: String,
    val holdStatus: String,
    val riskStatus: String,
    val closeWarning: String,
    val planExplanation: String,
)

data class TradeTargetView(
    val label: String,
    val price: String,
    val rewardRisk: String,
    val distance: String,
)
