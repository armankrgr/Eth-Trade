package com.armankrgr.ethpricetracker.web

import com.armankrgr.ethpricetracker.market.TradeDirection
import com.armankrgr.ethpricetracker.market.TradePlan
import org.springframework.stereotype.Service
import java.math.BigDecimal
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

@Service
class TradeTrackerService {
    private val activeTrades = ConcurrentHashMap<String, ActiveTrade>()

    fun active(symbol: String): ActiveTrade? = activeTrades[symbol]

    fun enter(symbol: String, plan: TradePlan, enteredAt: Instant): ActiveTrade {
        val trade = ActiveTrade(
            symbol = symbol,
            direction = plan.direction,
            quantity = BigDecimal.ONE,
            entryPrice = BigDecimal.valueOf(plan.entryReference),
            enteredAt = enteredAt,
            stopLoss = BigDecimal.valueOf(plan.stopLoss),
            targets = plan.targets.map {
                ActiveTradeTarget(
                    label = it.label,
                    price = BigDecimal.valueOf(it.price),
                    rewardRisk = it.rewardRisk,
                )
            },
            planExplanation = plan.explanation,
        )
        return activeTrades.putIfAbsent(symbol, trade) ?: trade
    }

    fun enterManual(
        symbol: String,
        direction: TradeDirection,
        quantity: BigDecimal,
        entryPrice: BigDecimal,
        enteredAt: Instant,
        stopLoss: BigDecimal,
        targetPrice: BigDecimal?,
        supportPrice: BigDecimal?,
        resistancePrice: BigDecimal?,
    ): ActiveTrade {
        val target = targetPrice?.let {
            ActiveTradeTarget(
                label = "Live target",
                price = it,
                rewardRisk = rewardRisk(entryPrice, stopLoss, it, direction),
            )
        }
        val trade = ActiveTrade(
            symbol = symbol,
            direction = direction,
            quantity = quantity.takeIf { it > BigDecimal.ZERO } ?: BigDecimal.ONE,
            entryPrice = entryPrice,
            enteredAt = enteredAt,
            stopLoss = stopLoss,
            targets = listOfNotNull(target),
            supportPrice = supportPrice,
            resistancePrice = resistancePrice,
            planExplanation = "Manual live entry captured from the current market price.",
        )
        return activeTrades.putIfAbsent(symbol, trade) ?: trade
    }

    fun close(symbol: String) {
        activeTrades.remove(symbol)
    }

    private fun rewardRisk(
        entryPrice: BigDecimal,
        stopLoss: BigDecimal,
        targetPrice: BigDecimal,
        direction: TradeDirection,
    ): Double {
        val risk = when (direction) {
            TradeDirection.LONG -> entryPrice - stopLoss
            TradeDirection.SHORT -> stopLoss - entryPrice
            TradeDirection.NONE -> BigDecimal.ZERO
        }.abs()
        if (risk.compareTo(BigDecimal.ZERO) == 0) {
            return 0.0
        }
        val reward = when (direction) {
            TradeDirection.LONG -> targetPrice - entryPrice
            TradeDirection.SHORT -> entryPrice - targetPrice
            TradeDirection.NONE -> BigDecimal.ZERO
        }.abs()
        return reward.divide(risk, 8, java.math.RoundingMode.HALF_UP).toDouble()
    }
}

data class ActiveTrade(
    val symbol: String,
    val direction: TradeDirection,
    val quantity: BigDecimal,
    val entryPrice: BigDecimal,
    val enteredAt: Instant,
    val stopLoss: BigDecimal,
    val targets: List<ActiveTradeTarget>,
    val supportPrice: BigDecimal? = null,
    val resistancePrice: BigDecimal? = null,
    val planExplanation: String,
)

data class ActiveTradeTarget(
    val label: String,
    val price: BigDecimal,
    val rewardRisk: Double,
)
