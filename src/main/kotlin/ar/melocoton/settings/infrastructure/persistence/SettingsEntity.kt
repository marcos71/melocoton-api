package ar.melocoton.settings.infrastructure.persistence

import ar.melocoton.settings.domain.Settings
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table

/** The single row of `settings` (V1). It is updated in place by CU-20; the change history goes to `setting_change`. */
@Entity
@Table(name = "settings")
class SettingsEntity(
    @Id
    val id: Short,

    @Column(name = "makeup_horizon_days")
    val makeupHorizonDays: Short,

    @Column(name = "payment_due_day")
    val paymentDueDay: Short,

    @Column(name = "absence_max_age_months")
    val absenceMaxAgeMonths: Short,

    @Column(name = "counter_proposal_ttl_hours")
    val counterProposalTtlHours: Short,
)

fun SettingsEntity.toDomain() = Settings(
    makeupHorizonDays = makeupHorizonDays.toInt(),
    paymentDueDay = paymentDueDay.toInt(),
    absenceMaxAgeMonths = absenceMaxAgeMonths.toInt(),
    counterProposalTtlHours = counterProposalTtlHours.toInt(),
)

/** `toShort()` is safe: the domain has validated every value against its range before it gets here. */
fun Settings.toEntity() = SettingsEntity(
    id = SINGLE_ROW_ID,
    makeupHorizonDays = makeupHorizonDays.toShort(),
    paymentDueDay = paymentDueDay.toShort(),
    absenceMaxAgeMonths = absenceMaxAgeMonths.toShort(),
    counterProposalTtlHours = counterProposalTtlHours.toShort(),
)

internal const val SINGLE_ROW_ID: Short = 1
