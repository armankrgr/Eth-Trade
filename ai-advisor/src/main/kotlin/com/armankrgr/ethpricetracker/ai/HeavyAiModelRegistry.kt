package com.armankrgr.ethpricetracker.ai

import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import java.nio.file.Files
import java.nio.file.Path

@Component
class HeavyAiModelRegistry(
    @Value("\${ai.advisor.heavy.metadata-path:}") private val metadataPath: String,
) {
    private val logger = LoggerFactory.getLogger(javaClass)
    private val versionPattern = Regex(""""modelVersion"\s*:\s*"([^"]+)"""")

    fun loadedModelVersion(): String? {
        if (metadataPath.isBlank()) {
            return null
        }
        val path = Path.of(metadataPath)
        if (!Files.exists(path)) {
            logger.warn("Heavy AI metadata file is configured but does not exist: {}", metadataPath)
            return null
        }
        return runCatching {
            versionPattern.find(Files.readString(path))?.groupValues?.get(1)
        }.onFailure {
            logger.warn("Could not read heavy AI metadata from {}", metadataPath, it)
        }.getOrNull()
    }
}
