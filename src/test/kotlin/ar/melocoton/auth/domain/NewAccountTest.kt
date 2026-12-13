package ar.melocoton.auth.domain

import ar.melocoton.shared.domain.Role
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant

class NewAccountTest {

    private val now = Instant.parse("2026-11-16T13:00:00Z")

    @Test
    fun `D30 the lead teacher account keeps the given password hash and the other factories keep none`() {
        val lead = NewAccount.leadTeacher(" Nana ", " nana@test.local ", " 1100000000 ", "hash-value", now)

        assertThat(lead.role).isEqualTo(Role.LEAD_TEACHER)
        assertThat(lead.name).isEqualTo("Nana")
        assertThat(lead.email).isEqualTo("nana@test.local")
        assertThat(lead.passwordHash).isEqualTo("hash-value")
        assertThat(lead.active).isTrue()
        assertThat(NewAccount.assistantTeacher("Martín", "m@test.local", "1100000000", now).passwordHash).isNull()
        assertThat(NewAccount.student("Ana", "a@test.local", "1100000000", now).passwordHash).isNull()
    }
}
