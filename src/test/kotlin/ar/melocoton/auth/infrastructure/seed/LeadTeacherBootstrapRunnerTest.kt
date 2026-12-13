package ar.melocoton.auth.infrastructure.seed

import ar.melocoton.auth.application.BootstrapLeadTeacher
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.boot.DefaultApplicationArguments
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension

@ExtendWith(OutputCaptureExtension::class)
class LeadTeacherBootstrapRunnerTest {

    private val useCase = mockk<BootstrapLeadTeacher>()
    private val arguments = DefaultApplicationArguments()

    private fun runner(name: String = "Nana", email: String = "nana@test.local", phone: String = "1100000000", password: String = "SECRET-PASSWORD-1") =
        LeadTeacherBootstrapRunner(useCase, name, email, phone, password)

    @Test
    fun `D30 no variables, no bootstrap`() {
        runner(name = "", email = "", phone = "", password = "").run(arguments)

        verify(exactly = 0) { useCase.bootstrap(any(), any(), any(), any()) }
    }

    @Test
    fun `D30 partial variables fail naming the missing ones`() {
        assertThatThrownBy { runner(phone = "", password = " ").run(arguments) }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("BOOTSTRAP_LEAD_TEACHER_PHONE", "BOOTSTRAP_LEAD_TEACHER_PASSWORD")
            .message().doesNotContain("BOOTSTRAP_LEAD_TEACHER_NAME", "BOOTSTRAP_LEAD_TEACHER_EMAIL")
        verify(exactly = 0) { useCase.bootstrap(any(), any(), any(), any()) }
    }

    @Test
    fun `D30 all variables create the account and an existing lead teacher only warns`(output: CapturedOutput) {
        every { useCase.bootstrap("Nana", "nana@test.local", "1100000000", "SECRET-PASSWORD-1") } returns true andThen false

        runner().run(arguments)
        runner().run(arguments)

        assertThat(output.all).contains("Lead teacher account created", "A lead teacher already exists")
    }

    @Test
    fun `RNF23 the password never reaches the log`(output: CapturedOutput) {
        every { useCase.bootstrap(any(), any(), any(), any()) } returns true

        runner().run(arguments)

        assertThat(output.all).doesNotContain("SECRET-PASSWORD-1", "nana@test.local")
    }
}
