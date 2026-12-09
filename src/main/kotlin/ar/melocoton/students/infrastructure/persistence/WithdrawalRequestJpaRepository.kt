package ar.melocoton.students.infrastructure.persistence

import org.springframework.data.jpa.repository.JpaRepository

interface WithdrawalRequestJpaRepository : JpaRepository<WithdrawalRequestEntity, Long>
