package ar.melocoton.settings.infrastructure.web

import ar.melocoton.auth.infrastructure.security.JwtSessionTokens
import ar.melocoton.shared.domain.Role
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.patch
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.util.UUID

/** The workshop parameters, end to end against the test database (CU-20; RF-54; DI-172, DI-196). Each test is rolled back. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class SettingsEndpointTest(
    @Autowired private val mvc: MockMvc,
    @Autowired private val jdbc: JdbcTemplate,
    @Autowired private val tokens: JwtSessionTokens,
) {
    private class Session(val userId: Long, val token: String)

    private fun sessionFor(role: Role): Session {
        val id = jdbc.queryForObject(
            """INSERT INTO app_user (name, email, password_hash, role, phone, active)
               VALUES ('Ana', ?, 'hash', ?, '1100000000', true) RETURNING id""",
            Long::class.javaObjectType, "${UUID.randomUUID()}@test.local", role.name,
        )!!
        val validFrom = jdbc.queryForObject("SELECT sessions_valid_from FROM app_user WHERE id = ?", Instant::class.java, id)!!
        return Session(id, tokens.issue(id, role, validFrom, Instant.now()).value)
    }

    private fun read(token: String?) = mvc.get("/api/v1/settings") {
        token?.let { header(HttpHeaders.AUTHORIZATION, "Bearer $it") }
    }

    private fun change(token: String?, rawJson: String): ResultActionsDsl = mvc.patch("/api/v1/settings") {
        token?.let { header(HttpHeaders.AUTHORIZATION, "Bearer $it") }
        contentType = MediaType.APPLICATION_JSON
        content = rawJson
    }

    private fun recordedBy(userId: Long) = jdbc.queryForList(
        "SELECT setting, previous_value, new_value, changed_at FROM setting_change WHERE user_id = ? ORDER BY id", userId,
    )

    private fun storedSettings() = jdbc.queryForList(
        "SELECT payment_due_day, absence_max_age_months, counter_proposal_ttl_hours, makeup_horizon_days FROM settings",
    ).single().values.map { (it as Number).toInt() }

    @Test
    fun `RF54_leadTeacherReadsTheFourSettingsAndTheTimeZone`() {
        read(sessionFor(Role.LEAD_TEACHER).token).andExpect {
            status { isOk() }
            jsonPath("$.paymentDueDay") { value(10) }
            jsonPath("$.absenceMaxAgeMonths") { value(3) }
            jsonPath("$.counterProposalTtlHours") { value(24) }
            jsonPath("$.makeupHorizonDays") { value(60) }
            jsonPath("$.timeZone") { value("America/Argentina/Buenos_Aires") }
        }
    }

    @Test
    fun `RF54_assistantTeacherAndStudentGet403OnReadAndChange`() {
        for (role in listOf(Role.ASSISTANT_TEACHER, Role.STUDENT)) {
            val token = sessionFor(role).token
            for (result in listOf(read(token), change(token, """{"paymentDueDay": 15}"""))) {
                result.andExpect {
                    status { isForbidden() }
                    jsonPath("$.error.code") { value("role_not_allowed") }
                }
            }
        }
        assertThat(storedSettings()).containsExactly(10, 3, 24, 60)
    }

    @Test
    fun `RF54_withoutSessionGets401`() {
        read(null).andExpect { status { isUnauthorized() } }
        change(null, """{"paymentDueDay": 15}""").andExpect { status { isUnauthorized() } }
    }

    @Test
    fun `RF54_validChangeIsSavedAndRecordedWithPreviousNewDateAndUser`() {
        val lead = sessionFor(Role.LEAD_TEACHER)
        val before = Instant.now()

        change(lead.token, """{"counterProposalTtlHours": 48}""").andExpect {
            status { isOk() }
            jsonPath("$.counterProposalTtlHours") { value(48) }
            jsonPath("$.paymentDueDay") { value(10) }
        }

        read(lead.token).andExpect { jsonPath("$.counterProposalTtlHours") { value(48) } }
        val row = recordedBy(lead.userId).single()
        assertThat(row["setting"]).isEqualTo("counter_proposal_ttl_hours")
        assertThat(row["previous_value"]).isEqualTo("24")
        assertThat(row["new_value"]).isEqualTo("48")
        assertThat((row["changed_at"] as java.sql.Timestamp).toInstant()).isBetween(before, Instant.now())
    }

    @Test
    fun `RF54_onlyChangedFieldsAreRecorded`() {
        val lead = sessionFor(Role.LEAD_TEACHER)

        change(lead.token, """{"paymentDueDay": 10, "makeupHorizonDays": 90}""").andExpect { status { isOk() } }

        assertThat(recordedBy(lead.userId).map { it["setting"] }).containsExactly("makeup_horizon_days")
    }

    @Test
    fun `RF54_patchWithTheSameValueRecordsNothing`() {
        val lead = sessionFor(Role.LEAD_TEACHER)

        change(lead.token, """{"paymentDueDay": 10}""").andExpect {
            status { isOk() }
            jsonPath("$.paymentDueDay") { value(10) }
        }

        assertThat(recordedBy(lead.userId)).isEmpty()
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            """{"paymentDueDay": 0}""",
            """{"paymentDueDay": -1}""",
            """{"paymentDueDay": 32}""",
            """{"absenceMaxAgeMonths": 13}""",
            """{"counterProposalTtlHours": 169}""",
            """{"makeupHorizonDays": 181}""",
            """{"paymentDueDay": "abc"}""",
            """{"paymentDueDay": 10.5}""",
            """{}""",
        ],
    )
    fun `RF54_invalidValuesAreRejectedAndNothingChanges`(body: String) {
        val lead = sessionFor(Role.LEAD_TEACHER)

        change(lead.token, body).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("validation_error") }
        }

        assertThat(storedSettings()).containsExactly(10, 3, 24, 60)
        assertThat(recordedBy(lead.userId)).isEmpty()
    }

    @Test
    fun `RF54_changingTheTimeZoneIsRejectedWithItsOwnMessageAndNothingChanges`() {
        val lead = sessionFor(Role.LEAD_TEACHER)

        change(lead.token, """{"timeZone": "UTC"}""").andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("validation_error") }
            jsonPath("$.error.message") { value("La zona horaria es fija y no se puede cambiar.") }
        }

        assertThat(storedSettings()).containsExactly(10, 3, 24, 60)
        assertThat(recordedBy(lead.userId)).isEmpty()
    }

    @Test
    fun `RF54_unknownFieldIsRejectedNamingTheFieldAndNothingChanges`() {
        val lead = sessionFor(Role.LEAD_TEACHER)

        change(lead.token, """{"paymentDueDay": 15, "color": "red"}""").andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("validation_error") }
            jsonPath("$.error.message") { value("El campo 'color' no se puede cambiar.") }
        }

        assertThat(storedSettings()).containsExactly(10, 3, 24, 60)
        assertThat(recordedBy(lead.userId)).isEmpty()
    }
}
