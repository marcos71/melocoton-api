package ar.melocoton.shared.infrastructure.persistence

import org.springframework.dao.DataIntegrityViolationException
import java.sql.SQLException

private const val UNIQUE_VIOLATION = "23505"

/** True when this failure is a violation of the unique index [indexName]. */
fun DataIntegrityViolationException.violatesUniqueIndex(indexName: String): Boolean =
    generateSequence<Throwable>(this) { it.cause }
        .filterIsInstance<SQLException>()
        .any { it.sqlState == UNIQUE_VIOLATION && it.message?.contains(indexName) == true }
