package com.armankrgr.ethpricetracker.system

import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController

@RestController
class SystemHealthController(
    private val appHealthService: AppHealthService,
) {
    @GetMapping("/api/system/health")
    fun health(): AppHealthResponse = appHealthService.snapshot()
}
