package com.armankrgr.ethpricetracker.ai

import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import java.nio.file.Files
import java.nio.file.Path

@Component
class HeavyAiModelRegistry(
    @Value("\${ai.advisor.heavy.metadata-path:}") private val metadataPath: String,
    @Value("\${ai.advisor.heavy.latest-pointer:E:/Project/heavy-hourly/exports/latest-selective-model.json}") private val latestPointerPath: String = "E:/Project/heavy-hourly/exports/latest-selective-model.json",
) {
    private val logger = LoggerFactory.getLogger(javaClass)
    private val versionPattern = Regex(""""modelVersion"\s*:\s*"([^"]+)"""")
    private val metadataPointerPattern = Regex(""""metadata"\s*:\s*"([^"]+)"""")
    private val winRatePattern = Regex(""""winRate"\s*:\s*([0-9.]+)""")
    private val thresholdPattern = Regex(""""default"\s*:\s*([0-9.]+)""")

    fun loadedModelVersion(): String? {
        return loadedModelInfo()?.version
    }

    fun loadedModelInfo(): HeavyAiModelInfo? {
        val path = resolveMetadataPath() ?: return null
        if (!Files.exists(path)) {
            logger.warn("Heavy AI metadata file is configured but does not exist: {}", path)
            return null
        }
        return runCatching {
            val metadata = Files.readString(path)
            val version = versionPattern.find(metadata)?.groupValues?.get(1) ?: return@runCatching null
            HeavyAiModelInfo(
                version = version,
                validationWinRate = winRatePattern.find(metadata)?.groupValues?.get(1)?.toDoubleOrNull(),
                recommendedThreshold = thresholdPattern.find(metadata)?.groupValues?.get(1)?.toDoubleOrNull(),
            )
        }.onFailure {
            logger.warn("Could not read heavy AI metadata from {}", path, it)
        }.getOrNull()
    }

    private fun resolveMetadataPath(): Path? {
        if (metadataPath.isNotBlank()) {
            return Path.of(metadataPath)
        }
        val pointer = Path.of(latestPointerPath)
        if (!Files.exists(pointer)) {
            return null
        }
        return runCatching {
            val pointerJson = Files.readString(pointer)
            metadataPointerPattern.find(pointerJson)
                ?.groupValues
                ?.get(1)
                ?.let { Path.of(it) }
        }.onFailure {
            logger.warn("Could not read heavy AI latest pointer from {}", latestPointerPath, it)
        }.getOrNull()
    }
}

data class HeavyAiModelInfo(
    val version: String,
    val validationWinRate: Double?,
    val recommendedThreshold: Double?,
)
