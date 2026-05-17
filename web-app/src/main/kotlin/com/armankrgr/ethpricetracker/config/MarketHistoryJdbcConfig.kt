package com.armankrgr.ethpricetracker.config

import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.datasource.DriverManagerDataSource

@Configuration
@ConditionalOnProperty(prefix = "market.history.jdbc", name = ["enabled"], havingValue = "true")
class MarketHistoryJdbcConfig(
    @Value("\${market.history.jdbc.url}") private val jdbcUrl: String,
    @Value("\${market.history.jdbc.username}") private val username: String,
    @Value("\${market.history.jdbc.password}") private val password: String,
) {
    @Bean
    fun marketHistoryJdbcClient(): JdbcClient {
        val dataSource = DriverManagerDataSource().apply {
            setDriverClassName("org.postgresql.Driver")
            url = jdbcUrl
            this.username = this@MarketHistoryJdbcConfig.username
            this.password = this@MarketHistoryJdbcConfig.password
        }
        return JdbcClient.create(dataSource)
    }
}
