package com.armankrgr.ethpricetracker.market

import org.springframework.stereotype.Service

@Service
class GetMarketSnapshotUseCase(
    marketModules: List<MarketModule>,
) {
    private val modulesByRoute = marketModules.associateBy { it.instrument.routeSegment }

    fun instrument(routeSegment: String): MarketInstrument = marketModule(routeSegment).instrument

    fun snapshot(routeSegment: String): MarketSnapshot = marketModule(routeSegment).snapshot()

    private fun marketModule(routeSegment: String): MarketModule =
        modulesByRoute[routeSegment] ?: throw UnknownMarketModuleException(routeSegment)
}

class UnknownMarketModuleException(routeSegment: String) : RuntimeException("Unknown market module: $routeSegment")
