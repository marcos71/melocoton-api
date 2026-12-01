package ar.melocoton.payments.application

import ar.melocoton.payments.application.port.PaymentCursor
import ar.melocoton.payments.application.port.PaymentFilter
import ar.melocoton.payments.application.port.PaymentPage
import ar.melocoton.payments.application.port.PaymentQueries
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** CU-17 2a: the lead teacher lists payments, newest first, filtered by student, concept and month (DI-115). */
@Service
@Transactional(readOnly = true)
class ListPayments(private val queries: PaymentQueries) {

    fun list(filter: PaymentFilter, after: PaymentCursor?, limit: Int): PaymentPage = queries.findPage(filter, after, limit)
}
