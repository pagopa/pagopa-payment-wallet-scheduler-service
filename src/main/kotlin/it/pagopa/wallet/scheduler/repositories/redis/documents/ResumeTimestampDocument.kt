package it.pagopa.wallet.scheduler.repositories.redis.documents

import java.time.Instant
import org.springframework.data.annotation.Id
import org.springframework.lang.NonNull

data class ResumeTimestampDocument(
    @param:NonNull @Id val id: String,
    val timeWindow: TimeWindow,
)

data class TimeWindow(
    val startTimestamp: Instant = Instant.EPOCH,
    val endTimestamp: Instant = Instant.EPOCH,
)
