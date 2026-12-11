package ar.melocoton.students.application

import ar.melocoton.students.application.port.StudentProfile
import ar.melocoton.students.application.port.StudentQueries
import ar.melocoton.students.domain.StudentNotFound
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** CU-21 step 4, D-33, DI-223: the student's own profile; the web layer exposes only the catalog fields. */
@Service
class GetMyProfile(private val students: StudentQueries) {

    @Transactional(readOnly = true)
    fun get(studentId: Long): StudentProfile = students.findProfile(studentId) ?: throw StudentNotFound()
}
