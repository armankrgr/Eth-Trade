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

    fun close(symbol: String) {
        activeTrades.remove(symbol)
    }
}

data class ActiveTrade(
    val symbol: String,
    val direction: TradeDirection,
    val entryPrice: BigDecimal,
    val enteredAt: Instant,
    val stopLoss: BigDecimal,
    val targets: List<ActiveTradeTarget>,
    val planExplanation: String,
)

data class ActiveTradeTarget(
    val label: String,
    val price: BigDecimal,
    val rewardRisk: Double,
)
