package ar.melocoton.students.infrastructure.persistence

import ar.melocoton.schema.SchemaFixtures
import ar.melocoton.students.application.port.StudentAuditRepository
import ar.melocoton.students.application.port.StudentQueries
import ar.melocoton.students.application.port.StudentRepository
import ar.melocoton.students.application.port.WithdrawalRequestQueries
import ar.melocoton.students.application.port.WithdrawalRequestRepository
import ar.melocoton.students.domain.ClosedMonthlySpan
import ar.melocoton.students.domain.EnrollmentType
import ar.melocoton.students.domain.StudentAuditEntry
import ar.melocoton.students.domain.StudentAuditEvent
import ar.melocoton.students.domain.WithdrawalAlreadyRequested
import ar.melocoton.students.domain.WithdrawalCloseReason
import ar.melocoton.students.domain.WithdrawalRequestStatus
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.LocalDate

/** The student, withdrawal-request and audit adapters of iteration 7a against the test database; each test is rolled back. */
@SpringBootTest
@Transactional
class StudentWithdrawalPersistenceTest(
    @Autowired private val students: StudentRepository,
    @Autowired private val studentQueries: StudentQueries,
    @Autowired private val requests: WithdrawalRequestRepository,
    @Autowired private val requestQueries: WithdrawalRequestQueries,
    @Autowired private val audit: StudentAuditRepository,
    @Autowired private val jdbc: JdbcTemplate,
) {
    private val fixtures = SchemaFixtures(jdbc)
    private val today = LocalDate.of(2001, 3, 12)
    private val createdAt = Instant.parse("2001-03-12T15:00:00Z")

    @Test
    fun `RF22_saveWritesTheTypeTheSlotTheStartDateAndTheAccountState`() {
        val slot = fixtures.slot()
        val id = fixtures.monthlyStudent(slot, startDate = LocalDate.of(2001, 1, 1))
        val student = checkNotNull(students.lockById(id))

        student.withdraw(today)
        students.save(student)

        val reloaded = checkNotNull(students.lockById(id))
        assertThat(reloaded.active).isFalse()
        assertThat(reloaded.fixedSlotId).isNull()
        assertThat(reloaded.monthlyStartDate).isEqualTo(LocalDate.of(2001, 1, 1))

        reloaded.reactivate(EnrollmentType.DROP_IN, today)
        students.save(reloaded)

        val again = checkNotNull(students.lockById(id))
        assertThat(again.active).isTrue()
        assertThat(again.enrollmentType).isEqualTo(EnrollmentType.DROP_IN)
        assertThat(again.monthlyStartDate).isNull()
    }

    @Test
    fun `RF06_findIdsByFixedSlotListsActiveAndInactiveStudentsAscending`() {
        val slot = fixtures.slot()
        val first = fixtures.monthlyStudent(slot)
        val second = fixtures.monthlyStudent(slot)
        jdbc.update("UPDATE app_user SET active = false WHERE id = ?", second)
        fixtures.monthlyStudent(fixtures.slot())

        assertThat(students.findIdsByFixedSlot(slot)).containsExactly(first, second)
    }

    @Test
    fun `RF20_secondPendingRequestFailsWithWithdrawalAlreadyRequested`() {
        val student = fixtures.monthlyStudent(fixtures.slot())
        requests.create(student, "me mudo", student, createdAt)

        assertThatThrownBy { requests.create(student, null, student, createdAt) }.isInstanceOf(WithdrawalAlreadyRequested::class.java)
    }

    @Test
    fun `RF21_savingAResolvedRequestWritesItAndFreesThePendingSlot`() {
        val student = fixtures.monthlyStudent(fixtures.slot())
        val teacher = fixtures.user("LEAD_TEACHER")
        val created = requests.create(student, "me mudo", student, createdAt)
        val locked = checkNotNull(requests.lockPendingByStudent(student))
        assertThat(locked.id).isEqualTo(created.id)

        locked.cancel(by = student, at = createdAt.plusSeconds(60))
        requests.save(locked)

        assertThat(requests.lockPendingByStudent(student)).isNull()
        val stored = checkNotNull(requests.findById(created.id))
        assertThat(stored.status).isEqualTo(WithdrawalRequestStatus.CANCELLED)
        assertThat(stored.closeReason).isEqualTo(WithdrawalCloseReason.CANCELLATION)
        assertThat(stored.resolvedAt).isEqualTo(createdAt.plusSeconds(60))
        // A new request is allowed again once the previous one is resolved.
        assertThat(requests.create(student, null, teacher, createdAt).status).isEqualTo(WithdrawalRequestStatus.PENDING)
    }

    @Test
    fun `DI96_pendingRequestsComeOldestFirstWithTheStudentName`() {
        val newer = fixtures.monthlyStudent(fixtures.slot())
        val older = fixtures.monthlyStudent(fixtures.slot())
        val applied = fixtures.monthlyStudent(fixtures.slot())
        val newerId = requests.create(newer, null, newer, createdAt.plusSeconds(10)).id
        val olderId = requests.create(older, "razón", older, createdAt).id
        requests.create(applied, null, applied, createdAt).also {
            it.apply(by = applied, at = createdAt)
            requests.save(it)
        }

        val ours = setOf(newerId, olderId)
        val pending = requestQueries.findPending().filter { it.id in ours }

        assertThat(pending.map { it.id }).containsExactly(olderId, newerId)
        assertThat(pending.first().studentId).isEqualTo(older)
        assertThat(pending.first().reason).isEqualTo("razón")
        assertThat(pending.first().studentName).isEqualTo("Test")
    }

    @Test
    fun `RF20_aStudentsRequestsComeNewestFirstAndTheDetailHasThePhone`() {
        val student = fixtures.monthlyStudent(fixtures.slot())
        val first = requests.create(student, null, student, createdAt).also {
            it.cancel(by = student, at = createdAt)
            requests.save(it)
        }
        val second = requests.create(student, null, student, createdAt.plusSeconds(5))

        assertThat(requestQueries.findByStudent(student).map { it.id }).containsExactly(second.id, first.id)
        val detail = checkNotNull(requestQueries.findDetail(second.id))
        assertThat(detail.studentPhone).isEqualTo("1100000000")
        assertThat(detail.request.status).isEqualTo(WithdrawalRequestStatus.PENDING)
        assertThat(requestQueries.findDetail(-1)).isNull()
    }

    @Test
    fun `DI111_appendStoresTheEventWithItsClosedSpan`() {
        val student = fixtures.monthlyStudent(fixtures.slot())
        val teacher = fixtures.user("LEAD_TEACHER")

        audit.append(
            StudentAuditEntry(
                studentId = student, event = StudentAuditEvent.WITHDRAWAL, occurredAt = createdAt, userId = teacher,
                withdrawalRequestId = null, reason = "se fue", enrollmentType = null,
                closedSpan = ClosedMonthlySpan(LocalDate.of(2001, 1, 1), LocalDate.of(2001, 3, 11)),
            ),
        )
        audit.append(
            StudentAuditEntry(
                studentId = student, event = StudentAuditEvent.REACTIVATION, occurredAt = createdAt, userId = teacher,
                withdrawalRequestId = null, reason = null, enrollmentType = EnrollmentType.MONTHLY, closedSpan = null,
            ),
        )

        val rows = jdbc.queryForList(
            "SELECT event, enrollment_type, closed_span_start, closed_span_end, reason FROM student_audit WHERE student_id = ? ORDER BY id",
            student,
        )
        assertThat(rows.map { it["event"] }).containsExactly("WITHDRAWAL", "REACTIVATION")
        assertThat(rows[0]["closed_span_end"].toString()).isEqualTo("2001-03-11")
        assertThat(rows[0]["reason"]).isEqualTo("se fue")
        assertThat(rows[1]["enrollment_type"]).isEqualTo("MONTHLY")
        assertThat(rows[1]["closed_span_start"]).isNull()
    }

    @Test
    fun `DI187_scheduledDateRoundTripsAndTheDueIdsOnlyHaveActiveStudentsOnOrAfterTheDate`() {
        val due = fixtures.monthlyStudent(fixtures.slot(), startDate = LocalDate.of(2001, 1, 1))
        val later = fixtures.monthlyStudent(fixtures.slot(), startDate = LocalDate.of(2001, 1, 1))
        val none = fixtures.monthlyStudent(fixtures.slot(), startDate = LocalDate.of(2001, 1, 1))
        checkNotNull(students.lockById(due)).also { it.scheduleWithdrawal(LocalDate.of(2001, 4, 1)); students.save(it) }
        checkNotNull(students.lockById(later)).also { it.scheduleWithdrawal(LocalDate.of(2001, 5, 1)); students.save(it) }

        assertThat(checkNotNull(students.findById(due)).withdrawalEffectiveDate).isEqualTo(LocalDate.of(2001, 4, 1))
        assertThat(checkNotNull(students.findById(none)).withdrawalEffectiveDate).isNull()
        assertThat(checkNotNull(studentQueries.findProfile(due)).withdrawalEffectiveDate).isEqualTo(LocalDate.of(2001, 4, 1))
        assertThat(students.findIdsWithWithdrawalDue(LocalDate.of(2001, 3, 31))).doesNotContain(due, later, none)
        assertThat(students.findIdsWithWithdrawalDue(LocalDate.of(2001, 4, 3))).contains(due).doesNotContain(later, none)
        assertThat(students.findIdsWithWithdrawalDue(LocalDate.of(2001, 5, 1))).contains(due, later)
    }

    @Test
    fun `DI187_auditStoresTheScheduleAndAJobWithdrawalWithoutUser`() {
        val student = fixtures.monthlyStudent(fixtures.slot())
        val teacher = fixtures.user("LEAD_TEACHER")

        audit.append(
            StudentAuditEntry(
                studentId = student, event = StudentAuditEvent.WITHDRAWAL_SCHEDULED, occurredAt = createdAt, userId = teacher,
                withdrawalRequestId = null, reason = null, enrollmentType = null, closedSpan = null,
                withdrawalEffectiveDate = LocalDate.of(2001, 4, 1),
            ),
        )
        audit.append(
            StudentAuditEntry(
                studentId = student, event = StudentAuditEvent.WITHDRAWAL, occurredAt = createdAt, userId = null,
                withdrawalRequestId = null, reason = null, enrollmentType = null, closedSpan = null,
            ),
        )

        val rows = jdbc.queryForList("SELECT event, user_id, withdrawal_effective_date FROM student_audit WHERE student_id = ? ORDER BY id", student)
        assertThat(rows.map { it["event"] }).containsExactly("WITHDRAWAL_SCHEDULED", "WITHDRAWAL")
        assertThat(rows[0]["withdrawal_effective_date"].toString()).isEqualTo("2001-04-01")
        assertThat(rows[1]["user_id"]).isNull()
    }

    @Test
    fun `DI187_theSchemaRejectsADateOnADropInStudent`() {
        val dropIn = fixtures.dropInStudent()

        assertThatThrownBy { jdbc.update("UPDATE student SET withdrawal_effective_date = '2001-04-01' WHERE user_id = ?", dropIn) }
            .isInstanceOf(DataIntegrityViolationException::class.java)
    }

    @Test
    fun `DI187_theSchemaRejectsADateThatIsNotTheFirstOfAMonth`() {
        val monthly = fixtures.monthlyStudent(fixtures.slot())

        assertThatThrownBy { jdbc.update("UPDATE student SET withdrawal_effective_date = '2001-04-02' WHERE user_id = ?", monthly) }
            .isInstanceOf(DataIntegrityViolationException::class.java)
    }

    @Test
    fun `CU11_unfinishedPiecesSkipFinishedAndVoidedOnes`() {
        val student = fixtures.monthlyStudent(fixtures.slot())
        val teacher = fixtures.user("LEAD_TEACHER")
        val inProgress = fixtures.piece(student, status = "IN_PROGRESS")
        val glazed = fixtures.piece(student, status = "GLAZED")
        fixtures.piece(student, status = "FINISHED")
        val voided = fixtures.piece(student)
        jdbc.update("UPDATE piece SET voided_at = now(), voided_by = ?, void_reason = 'duplicada' WHERE id = ?", teacher, voided)

        assertThat(studentQueries.findUnfinishedPieces(student).map { it.id }).containsExactlyInAnyOrder(inProgress, glazed)
    }

    @Test
    fun `DI59_findOwnerByEmailIgnoresCaseAndOnlyFindsStudents`() {
        val email = "Ana.${System.nanoTime()}@Test.local"
        val student = fixtures.user("STUDENT", email)
        jdbc.update("INSERT INTO student (user_id, enrollment_type) VALUES (?, 'DROP_IN')", student)
        val teacherEmail = "teacher.${System.nanoTime()}@test.local"
        fixtures.user("LEAD_TEACHER", teacherEmail)

        assertThat(studentQueries.findOwnerByEmail(email.lowercase())?.studentId).isEqualTo(student)
        assertThat(studentQueries.findOwnerByEmail(email.uppercase())?.studentId).isEqualTo(student)
        assertThat(studentQueries.findOwnerByEmail(teacherEmail)).isNull()
        assertThat(studentQueries.findOwnerByEmail("nobody@test.local")).isNull()
    }
}
