package com.armankrgr.ethpricetracker.market

import org.springframework.stereotype.Service

@Service
class ListMarketModulesUseCase(
    marketModules: List<MarketModule>,
) {
    private val modules = marketModules.sortedBy { it.instrument.displayOrder }

    fun execute(): List<MarketInstrument> = modules.map { it.instrument }
}
