package com.armankrgr.ethpricetracker

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.runApplication

@SpringBootApplication
class EthPriceTrackerApplication

fun main(args: Array<String>) {
	runApplication<EthPriceTrackerApplication>(*args)
}
