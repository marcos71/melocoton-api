package ar.melocoton.settings.domain

import java.time.Instant

/** The editable parameters of the workshop (CU-20). */
data class Settings(
    /** How many days ahead a make-up can be requested; it also sets the end of the rolling window (DI-42). */
    val makeupHorizonDays: Int,
    /** Day of the month a monthly fee falls due (RN-12); 1..31, so a short month clamps it (DI-123). */
    val paymentDueDay: Int,
    /** How many months back an absence can still be recovered with a make-up (RN-14). */
    val absenceMaxAgeMonths: Int,
    /** Hours a counter-proposal waits for the student's answer before it expires (RN-19). */
    val counterProposalTtlHours: Int,
) {
    /**
     * The settings after [update], with one [SettingChange] for each value that really differs.
     * A change applies going forward: nothing already created is recalculated.
     */
    fun update(update: SettingsUpdate, changedAt: Instant, userId: Long): SettingsUpdated {
        val updated = copy(
            paymentDueDay = update.paymentDueDay ?: paymentDueDay,
            absenceMaxAgeMonths = update.absenceMaxAgeMonths ?: absenceMaxAgeMonths,
            counterProposalTtlHours = update.counterProposalTtlHours ?: counterProposalTtlHours,
            makeupHorizonDays = update.makeupHorizonDays ?: makeupHorizonDays,
        )
        val changes = Setting.entries.mapNotNull { setting ->
            val previous = valueOf(setting)
            val new = updated.valueOf(setting)
            if (previous == new) null else SettingChange(setting, previous, new, changedAt, userId)
        }
        return SettingsUpdated(updated, changes)
    }

    private fun valueOf(setting: Setting): Int = when (setting) {
        Setting.PAYMENT_DUE_DAY -> paymentDueDay
        Setting.ABSENCE_MAX_AGE_MONTHS -> absenceMaxAgeMonths
        Setting.COUNTER_PROPOSAL_TTL_HOURS -> counterProposalTtlHours
        Setting.MAKEUP_HORIZON_DAYS -> makeupHorizonDays
    }
}

const val MAX_PAYMENT_DUE_DAY = 31
const val MAX_ABSENCE_MAX_AGE_MONTHS = 12
const val MAX_COUNTER_PROPOSAL_TTL_HOURS = 168
const val MAX_MAKEUP_HORIZON_DAYS = 180

/** The editable parameters, each with the range it accepts (DI-196). */
enum class Setting(val range: IntRange) {
    PAYMENT_DUE_DAY(1..MAX_PAYMENT_DUE_DAY),
    ABSENCE_MAX_AGE_MONTHS(1..MAX_ABSENCE_MAX_AGE_MONTHS),
    COUNTER_PROPOSAL_TTL_HOURS(1..MAX_COUNTER_PROPOSAL_TTL_HOURS),
    MAKEUP_HORIZON_DAYS(1..MAX_MAKEUP_HORIZON_DAYS),
}

/**
 * The values a PATCH changes: at least one, each inside its [Setting.range].
 *
 * @throws InvalidSettings nothing to change, or a value out of range
 */
class SettingsUpdate(
    val paymentDueDay: Int?,
    val absenceMaxAgeMonths: Int?,
    val counterProposalTtlHours: Int?,
    val makeupHorizonDays: Int?,
) {
    init {
        val values = mapOf(
            Setting.PAYMENT_DUE_DAY to paymentDueDay,
            Setting.ABSENCE_MAX_AGE_MONTHS to absenceMaxAgeMonths,
            Setting.COUNTER_PROPOSAL_TTL_HOURS to counterProposalTtlHours,
            Setting.MAKEUP_HORIZON_DAYS to makeupHorizonDays,
        )
        if (values.values.all { it == null }) {
            throw InvalidSettings("Tenés que indicar al menos un parámetro para cambiar.")
        }
        values.forEach { (setting, value) ->
            if (value != null && value !in setting.range) throw InvalidSettings(setting.outOfRangeMessage())
        }
    }
}

/** The result of [Settings.update]: the new values and the changes to record (empty when nothing differs). */
data class SettingsUpdated(val settings: Settings, val changes: List<SettingChange>)
