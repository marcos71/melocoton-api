package ar.melocoton.makeups.infrastructure.persistence

import org.springframework.data.jpa.repository.JpaRepository

interface MakeupRequestJpaRepository : JpaRepository<MakeupRequestEntity, Long>
