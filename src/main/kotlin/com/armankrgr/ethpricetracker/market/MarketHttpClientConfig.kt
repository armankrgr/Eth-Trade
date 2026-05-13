package com.armankrgr.ethpricetracker.market

import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.web.client.RestClient
import java.net.InetSocketAddress
import java.net.Proxy

@Configuration
class MarketHttpClientConfig(
    @Value("\${market.http.proxy.enabled:false}") private val proxyEnabled: Boolean,
    @Value("\${market.http.proxy.host:}") private val proxyHost: String,
    @Value("\${market.http.proxy.port:0}") private val proxyPort: Int,
) {
    @Bean
    fun restClientBuilder(): RestClient.Builder {
        val builder = RestClient.builder()

        if (proxyEnabled && proxyHost.isNotBlank() && proxyPort > 0) {
            val requestFactory = SimpleClientHttpRequestFactory()
            requestFactory.setProxy(
                Proxy(
                    Proxy.Type.HTTP,
                    InetSocketAddress(proxyHost, proxyPort),
                ),
            )
            builder.requestFactory(requestFactory)
        }

        return builder
    }
}
