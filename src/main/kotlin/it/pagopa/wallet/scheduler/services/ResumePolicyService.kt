package it.pagopa.wallet.scheduler.services

import it.pagopa.wallet.scheduler.repositories.redis.documents.TimeWindow
import reactor.core.publisher.Mono

interface ResumePolicyService {
    fun getResumeTimestamp(target: String): Mono<TimeWindow>

    fun saveResumeTimestamp(target: String, timeWindow: TimeWindow): Mono<Boolean>
}
