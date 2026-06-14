package com.armankrgr.ethpricetracker.system

import com.armankrgr.ethpricetracker.market.ListMarketModulesUseCase
import org.springframework.beans.factory.ObjectProvider
import org.springframework.beans.factory.annotation.Value
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import java.time.Instant

@Service
class AppHealthService(
    private val listMarketModules: ListMarketModulesUseCase,
    private val jdbcClientProvider: ObjectProvider<JdbcClient>,
    @Value("\${market.kraken.base-url}") private val marketDataBaseUrl: String,
    @Value("\${market.history.jdbc.enabled:false}") private val historyJdbcEnabled: Boolean,
) {
    fun snapshot(now: Instant = Instant.now()): AppHealthResponse {
        val modules = listMarketModules.execute().map {
            MarketModuleHealth(
                code = it.code,
                symbol = it.symbol,
                route = "/${it.routeSegment}",
                providerPair = it.krakenPair,
                status = ModuleStatus.CONFIGURED,
            )
        }

        return AppHealthResponse(
            status = AppStatus.UP,
            application = "market-signal-dashboard",
            timestamp = now,
            marketData = MarketDataHealth(
                provider = "Kraken",
                baseUrl = marketDataBaseUrl,
                configuredModules = modules.size,
                modules = modules,
            ),
            database = databaseHealth(),
        )
    }

    private fun databaseHealth(): DatabaseHealth {
        if (!historyJdbcEnabled) {
            return DatabaseHealth(
                status = DatabaseStatus.DISABLED,
                detail = "Historical candle storage is disabled.",
            )
        }

        val jdbcClient = jdbcClientProvider.ifAvailable
            ?: return DatabaseHealth(
                status = DatabaseStatus.UNAVAILABLE,
                detail = "Historical candle storage is enabled, but no JdbcClient bean is available.",
            )

        return try {
            jdbcClient.sql("select 1").query(Int::class.java).single()
            DatabaseHealth(
                status = DatabaseStatus.CONNECTED,
                detail = "Historical candle database responded to a simple validation query.",
            )
        } catch (ex: RuntimeException) {
            DatabaseHealth(
                status = DatabaseStatus.UNAVAILABLE,
                detail = ex.message ?: "Historical candle database validation failed.",
            )
        }
    }
}

data class AppHealthResponse(
    val status: AppStatus,
    val application: String,
    val timestamp: Instant,
    val marketData: MarketDataHealth,
    val database: DatabaseHealth,
)

data class MarketDataHealth(
    val provider: String,
    val baseUrl: String,
    val configuredModules: Int,
    val modules: List<MarketModuleHealth>,
)

data class MarketModuleHealth(
    val code: String,
    val symbol: String,
    val route: String,
    val providerPair: String,
    val status: ModuleStatus,
)

data class DatabaseHealth(
    val status: DatabaseStatus,
    val detail: String,
)

enum class AppStatus {
    UP,
}

enum class ModuleStatus {
    CONFIGURED,
}

enum class DatabaseStatus {
    DISABLED,
    CONNECTED,
    UNAVAILABLE,
}
