package com.agrotech.oviapp.notifications.infrastructure

import com.agrotech.oviapp.infrastructure.persistence.UsuarioJpaRepository
import com.agrotech.oviapp.infrastructure.persistence.entity.UsuarioEntity
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.BDDMockito.given
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.springframework.data.jpa.repository.Query
import java.util.UUID

class NotificationPersistenceAdaptersTest {

    private val deviceTokenRepository = mock(DeviceTokenJpaRepository::class.java)
    private val usuarioRepository = mock(UsuarioJpaRepository::class.java)
    private val adapter = DeviceTokenJpaAdapter(deviceTokenRepository, usuarioRepository)

    @Test
    fun `findTokensByRanchId query excludes deactivated users`() {
        val method = DeviceTokenJpaRepository::class.java.getMethod("findTokensByRanchId", UUID::class.java)
        val query = method.getAnnotation(Query::class.java)!!
        assertTrue(query.nativeQuery)
        assertTrue(
            Regex("\\bu\\.activo\\s*=\\s*true\\b", RegexOption.IGNORE_CASE).containsMatchIn(query.value),
            "Expected findTokensByRanchId SQL to filter out inactive users via u.activo = true, got: ${query.value}",
        )
    }

    @Test
    fun `findTokensByRanch delegates to repository and register deduplicates token across devices`() {
        val ranchId = UUID.randomUUID()
        val userId = UUID.randomUUID()
        given(deviceTokenRepository.findTokensByRanchId(ranchId)).willReturn(listOf("fcm-active-1"))
        given(usuarioRepository.findByUsuario("owner_1")).willReturn(
            UsuarioEntity(
                id = userId,
                ranchoId = ranchId,
                usuario = "owner_1",
                contrasenaHash = "hash",
                rol = "OWNER",
                activo = true,
            ),
        )

        assertEquals(listOf("fcm-active-1"), adapter.findTokensByRanch(ranchId))

        adapter.register("owner_1", "device-1", "fcm-active-1")
        verify(deviceTokenRepository).deleteTokenFromOtherDevices("fcm-active-1", userId, "device-1")
    }
}
