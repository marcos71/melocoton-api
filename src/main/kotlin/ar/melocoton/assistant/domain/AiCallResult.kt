package ar.melocoton.assistant.domain

/** How an assistant query ended; it is IN_PROGRESS from the moment it is reserved until it is finished (RF-68). */
enum class AiCallResult { IN_PROGRESS, OK, DEGRADED_PROVIDER, DEGRADED_BUDGET, REJECTED_QUOTA }
