package ar.melocoton.settings.infrastructure.persistence

import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query

interface SettingsJpaRepository : JpaRepository<SettingsEntity, Short> {

    // PESSIMISTIC_WRITE adds FOR UPDATE.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM SettingsEntity s WHERE s.id = :id")
    fun lockById(id: Short): SettingsEntity?
}
