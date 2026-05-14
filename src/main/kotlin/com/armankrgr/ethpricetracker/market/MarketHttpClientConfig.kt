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
        val requestFactory = SimpleClientHttpRequestFactory()
        requestFactory.setConnectTimeout(10_000)
        requestFactory.setReadTimeout(10_000)

        if (proxyEnabled && proxyHost.isNotBlank() && proxyPort > 0) {
            requestFactory.setProxy(
                Proxy(
                    Proxy.Type.HTTP,
                    InetSocketAddress(proxyHost, proxyPort),
                ),
            )
        }

        return RestClient.builder().requestFactory(requestFactory)
    }
}
