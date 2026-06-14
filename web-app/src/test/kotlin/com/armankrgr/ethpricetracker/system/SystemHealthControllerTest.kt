package com.armankrgr.ethpricetracker.system

import org.hamcrest.Matchers.hasSize
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get

@SpringBootTest
@AutoConfigureMockMvc
class SystemHealthControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @Test
    fun `health endpoint reports configured market modules and disabled database`() {
        mockMvc.get("/api/system/health")
            .andExpect {
                status { isOk() }
                jsonPath("$.status") { value("UP") }
                jsonPath("$.application") { value("market-signal-dashboard") }
                jsonPath("$.marketData.provider") { value("Kraken") }
                jsonPath("$.marketData.configuredModules") { value(2) }
                jsonPath("$.marketData.modules", hasSize<Any>(2))
                jsonPath("$.marketData.modules[0].code") { value("ETH") }
                jsonPath("$.marketData.modules[0].route") { value("/eth") }
                jsonPath("$.marketData.modules[1].code") { value("BTC") }
                jsonPath("$.marketData.modules[1].route") { value("/btc") }
                jsonPath("$.database.status") { value("DISABLED") }
            }
    }
}
