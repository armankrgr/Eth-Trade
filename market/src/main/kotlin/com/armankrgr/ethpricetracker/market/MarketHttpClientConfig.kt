package com.armankrgr.ethpricetracker.market

import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.web.client.RestClient
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket

@Configuration
class MarketHttpClientConfig(
    @Value("\${market.http.proxy.enabled:false}") private val proxyEnabled: Boolean,
    @Value("\${market.http.proxy.type:HTTP}") private val proxyType: String,
    @Value("\${market.http.proxy.host:}") private val proxyHost: String,
    @Value("\${market.http.proxy.port:0}") private val proxyPort: Int,
) {
    @Bean
    fun restClientBuilder(): RestClient.Builder {
        val requestFactory = SimpleClientHttpRequestFactory()
        requestFactory.setConnectTimeout(4_000)
        requestFactory.setReadTimeout(4_000)

        if (proxyEnabled && proxyHost.isNotBlank() && proxyPort > 0 && proxyIsReachable()) {
            requestFactory.setProxy(
                Proxy(
                    proxyType.toJavaProxyType(),
                    InetSocketAddress(proxyHost, proxyPort),
                ),
            )
        }

        return RestClient.builder().requestFactory(requestFactory)
    }

    private fun proxyIsReachable(): Boolean =
        runCatching {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(proxyHost, proxyPort), 300)
            }
        }.isSuccess

    private fun String.toJavaProxyType(): Proxy.Type =
        when (trim().uppercase()) {
            "HTTP" -> Proxy.Type.HTTP
            "SOCKS", "SOCKS5" -> Proxy.Type.SOCKS
            else -> error("Unsupported market.http.proxy.type '$this'. Use HTTP or SOCKS.")
        }
}
