package ar.melocoton.auth.application

import ar.melocoton.auth.application.port.PasswordHasher
import ar.melocoton.auth.application.port.UserAccountRepository
import ar.melocoton.auth.domain.NewAccount
import ar.melocoton.auth.domain.UserAccount
import ar.melocoton.auth.domain.WeakPassword
import ar.melocoton.shared.domain.Role
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class BootstrapLeadTeacherTest {

    private val now = Instant.parse("2026-11-16T13:00:00Z")
    private val accounts = mockk<UserAccountRepository>()
    private val passwords = mockk<PasswordHasher>()
    private val useCase = BootstrapLeadTeacher(accounts, passwords, Clock.fixed(now, ZoneOffset.UTC))

    private fun existingLead() = UserAccount(
        id = 1, name = "Nana", email = "nana@test.local", phone = "1100000000", role = Role.LEAD_TEACHER,
        passwordHash = "x", active = true, failedLoginAttempts = 0, lockedUntil = null, sessionsValidFrom = now,
    )

    @Test
    fun `D30 creates the first lead teacher with the hashed password`() {
        val created = slot<NewAccount>()
        every { accounts.findAllByRole(Role.LEAD_TEACHER, null) } returns emptyList()
        every { passwords.hash("a-long-enough-password") } returns "hashed"
        every { accounts.create(capture(created)) } returns existingLead()

        val result = useCase.bootstrap("Nana", "nana@test.local", "1100000000", "a-long-enough-password")

        assertThat(result).isTrue()
        assertThat(created.captured.role).isEqualTo(Role.LEAD_TEACHER)
        assertThat(created.captured.passwordHash).isEqualTo("hashed")
        assertThat(created.captured.sessionsValidFrom).isEqualTo(now)
    }

    @Test
    fun `D30 does nothing when a lead teacher already exists`() {
        every { accounts.findAllByRole(Role.LEAD_TEACHER, null) } returns listOf(existingLead())

        val result = useCase.bootstrap("Otra", "otra@test.local", "1100000000", "a-long-enough-password")

        assertThat(result).isFalse()
        verify(exactly = 0) { accounts.create(any()) }
    }

    @Test
    fun `D30 rejects a password outside the policy`() {
        every { accounts.findAllByRole(Role.LEAD_TEACHER, null) } returns emptyList()

        assertThatThrownBy { useCase.bootstrap("Nana", "nana@test.local", "1100000000", "short") }
            .isInstanceOf(WeakPassword::class.java)
        verify(exactly = 0) { accounts.create(any()) }
    }
}
