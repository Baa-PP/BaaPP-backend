package com.agrotech.oviapp.auth.application

import java.security.SecureRandom
import java.util.Base64

internal object OpaqueTokenGenerator {
    private const val TOKEN_BYTES = 32
    private val secureRandom = SecureRandom()

    fun generate(): String {
        val bytes = ByteArray(TOKEN_BYTES)
        secureRandom.nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }
}
