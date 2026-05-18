package com.armankrgr.ethpricetracker.ai

data class AiFeatureVector(
    val rsi: Double,
    val macdLine: Double,
    val macdSignal: Double,
    val macdHistogram: Double,
    val ma20Distance: Double,
    val ma50Distance: Double,
    val longScore: Int,
    val shortScore: Int,
    val supportDistance: Double?,
    val resistanceDistance: Double?,
    val volume: Double,
    val recentRangePercent: Double,
)
