package com.agrotech.oviapp.infrastructure.persistence

import org.hibernate.exception.ConstraintViolationException

private const val PG_UNIQUE_VIOLATION = "23505"

internal fun Throwable.findUniqueViolationConstraintName(): String? =
    generateSequence(this) { it.cause }
        .filterIsInstance<ConstraintViolationException>()
        .firstOrNull { it.sqlState == PG_UNIQUE_VIOLATION }
        ?.constraintName
