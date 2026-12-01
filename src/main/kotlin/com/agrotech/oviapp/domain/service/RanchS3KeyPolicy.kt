package com.agrotech.oviapp.domain.service

import com.agrotech.oviapp.domain.exception.DomainException
import com.agrotech.oviapp.domain.exception.DomainValidationException
import java.util.UUID

object RanchS3KeyPolicy {
    fun validate(
        s3Key: String,
        ranchId: UUID,
        invalidCode: String,
        onWrongRanch: () -> DomainException,
    ): String {
        if (s3Key.isBlank() ||
            s3Key != s3Key.trim() ||
            s3Key.contains("..") ||
            s3Key.contains("\\") ||
            s3Key.contains("\u0000") ||
            s3Key.contains("//")
        ) {
            throw DomainValidationException(
                code = invalidCode,
                message = "La clave S3 contiene caracteres o secuencias inválidas.",
            )
        }
        val expectedPrefix = "$ranchId/"
        if (!s3Key.startsWith(expectedPrefix)) {
            throw onWrongRanch()
        }
        val relativeKey = s3Key.removePrefix(expectedPrefix)
        if (relativeKey.isBlank() || relativeKey.endsWith("/")) {
            throw DomainValidationException(
                code = invalidCode,
                message = "La clave S3 es inválida.",
            )
        }
        return s3Key
    }
}
