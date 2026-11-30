package com.agrotech.oviapp.infrastructure.persistence

internal fun toContainsLikePattern(raw: String?): String? {
    val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val escaped = trimmed
        .replace("!", "!!")
        .replace("%", "!%")
        .replace("_", "!_")
    return "%$escaped%"
}
