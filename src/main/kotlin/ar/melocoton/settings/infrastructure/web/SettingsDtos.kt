package ar.melocoton.settings.infrastructure.web

import ar.melocoton.settings.domain.InvalidSettings
import ar.melocoton.settings.domain.MAX_ABSENCE_MAX_AGE_MONTHS
import ar.melocoton.settings.domain.MAX_COUNTER_PROPOSAL_TTL_HOURS
import ar.melocoton.settings.domain.MAX_MAKEUP_HORIZON_DAYS
import ar.melocoton.settings.domain.MAX_PAYMENT_DUE_DAY
import ar.melocoton.settings.domain.Settings
import ar.melocoton.settings.domain.SettingsUpdate
import ar.melocoton.shared.domain.WorkshopTime
import com.fasterxml.jackson.annotation.JsonAnySetter
import io.swagger.v3.oas.annotations.media.Schema

/** The parameters now in force. The time zone is shown but not editable (D-18, CU-20 step 2a). */
data class SettingsResponse(
    val paymentDueDay: Int,
    val absenceMaxAgeMonths: Int,
    val counterProposalTtlHours: Int,
    val makeupHorizonDays: Int,
    @field:Schema(description = "Fixed, read only")
    val timeZone: String,
)

/**
 * Body of PATCH /api/v1/settings: at least one parameter (CU-20). Any other field, the time zone included,
 * is rejected with 400 instead of being ignored.
 */
class UpdateSettingsRequest(
    @field:Schema(minimum = "1", maximum = "${MAX_PAYMENT_DUE_DAY}")
    val paymentDueDay: Int? = null,
    @field:Schema(minimum = "1", maximum = "${MAX_ABSENCE_MAX_AGE_MONTHS}")
    val absenceMaxAgeMonths: Int? = null,
    @field:Schema(minimum = "1", maximum = "${MAX_COUNTER_PROPOSAL_TTL_HOURS}")
    val counterProposalTtlHours: Int? = null,
    @field:Schema(minimum = "1", maximum = "${MAX_MAKEUP_HORIZON_DAYS}")
    val makeupHorizonDays: Int? = null,
) {
    /**
     * Jackson calls this for every JSON field the class does not declare. It throws [InvalidSettings]
     * (a 400 validation_error); the exception handler unwraps it from Jackson's wrapper.
     */
    @JsonAnySetter
    @Schema(hidden = true)
    fun rejectUnknownField(field: String, value: Any?) {
        throw InvalidSettings(
            if (field == TIME_ZONE_FIELD) "La zona horaria es fija y no se puede cambiar."
            else "El campo '$field' no se puede cambiar.",
        )
    }

    private companion object {
        const val TIME_ZONE_FIELD = "timeZone"
    }
}

fun UpdateSettingsRequest.toDomain() = SettingsUpdate(
    paymentDueDay = paymentDueDay,
    absenceMaxAgeMonths = absenceMaxAgeMonths,
    counterProposalTtlHours = counterProposalTtlHours,
    makeupHorizonDays = makeupHorizonDays,
)

fun Settings.toResponse() = SettingsResponse(
    paymentDueDay = paymentDueDay,
    absenceMaxAgeMonths = absenceMaxAgeMonths,
    counterProposalTtlHours = counterProposalTtlHours,
    makeupHorizonDays = makeupHorizonDays,
    timeZone = WorkshopTime.ZONE.id,
)
