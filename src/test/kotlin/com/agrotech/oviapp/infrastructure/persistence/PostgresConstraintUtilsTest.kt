package com.agrotech.oviapp.infrastructure.persistence

import org.hibernate.exception.ConstraintViolationException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.springframework.dao.DataIntegrityViolationException
import java.sql.SQLException

class PostgresConstraintUtilsTest {

    @Test
    fun `extracts constraint name only for SQL state 23505 across cause chain`() {
        val uniqueViolation = ConstraintViolationException(
            "duplicate",
            SQLException("duplicate", "23505"),
            "animales_pkey",
        )
        val wrapped = DataIntegrityViolationException("wrapper", RuntimeException(uniqueViolation))
        assertEquals("animales_pkey", wrapped.findUniqueViolationConstraintName())
        assertEquals("animales_pkey", uniqueViolation.findUniqueViolationConstraintName())

        val fkViolation = ConstraintViolationException(
            "fk",
            SQLException("fk", "23503"),
            "animales_padre_id_fkey",
        )
        assertNull(DataIntegrityViolationException("wrapper", fkViolation).findUniqueViolationConstraintName())
        assertNull(IllegalStateException("other").findUniqueViolationConstraintName())
    }
}
