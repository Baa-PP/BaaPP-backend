package com.agrotech.oviapp.domain.service

import com.agrotech.oviapp.domain.exception.DomainValidationException
import com.agrotech.oviapp.domain.exception.ForbiddenAccessException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.util.UUID

class RanchS3KeyPolicyTest {

    private val ranchId = UUID.fromString("11111111-1111-1111-1111-111111111111")
    private val otherRanchId = UUID.fromString("99999999-9999-9999-9999-999999999999")

    @Test
    fun `validates ranch prefix and blocks traversal or control chars using caller error contracts`() {
        val validKey = "$ranchId/births/photo.webp"
        assertEquals(
            validKey,
            RanchS3KeyPolicy.validate(validKey, ranchId, "INVALID_S3_KEY") {
                ForbiddenAccessException("MEDIA_ACCESS_DENIED", "denied")
            },
        )

        assertThrows(ForbiddenAccessException::class.java) {
            RanchS3KeyPolicy.validate("$otherRanchId/births/photo.webp", ranchId, "INVALID_S3_KEY") {
                ForbiddenAccessException("MEDIA_ACCESS_DENIED", "denied")
            }
        }

        listOf("", "   ", " $validKey", "$ranchId/", "$ranchId/births/", "$ranchId/../a.webp", "$ranchId\\a.webp", "$ranchId//a.webp", "$ranchId/a\u0000.webp")
            .forEach { badKey ->
                val ex = assertThrows(DomainValidationException::class.java) {
                    RanchS3KeyPolicy.validate(badKey, ranchId, "INVALID_PHOTO_S3_KEY") {
                        DomainValidationException("INVALID_PHOTO_S3_KEY", "wrong ranch")
                    }
                }
                assertEquals("INVALID_PHOTO_S3_KEY", ex.code)
            }
    }
}
