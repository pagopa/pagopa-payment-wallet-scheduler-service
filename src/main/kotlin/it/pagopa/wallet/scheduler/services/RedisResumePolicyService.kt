package it.pagopa.wallet.scheduler.services

import it.pagopa.wallet.scheduler.config.properties.RedisResumePolicyConfig
import it.pagopa.wallet.scheduler.repositories.redis.ReactiveResumeTimestampWrapper
import it.pagopa.wallet.scheduler.repositories.redis.documents.ResumeTimestampDocument
import it.pagopa.wallet.scheduler.repositories.redis.documents.TimeWindow
import java.time.Duration
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import reactor.core.publisher.Mono

@Service
class RedisResumePolicyService(
    private val reactiveResumeTimestampWrapper: ReactiveResumeTimestampWrapper,
    private val redisResumePolicyConfig: RedisResumePolicyConfig
) : ResumePolicyService {
    private val logger = LoggerFactory.getLogger(RedisResumePolicyService::class.java)

    override fun getResumeTimestamp(target: String): Mono<TimeWindow> {
        return reactiveResumeTimestampWrapper.findById(target).map { it.timeWindow }
    }

    override fun saveResumeTimestamp(target: String, timeWindow: TimeWindow): Mono<Boolean> {
        logger.info("Saving instant: {} with time window: {}", timeWindow, target)
        return reactiveResumeTimestampWrapper.save(
            ResumeTimestampDocument(id = target, timeWindow = timeWindow),
            Duration.ofMinutes(redisResumePolicyConfig.ttlInMin)
        )
    }
}
