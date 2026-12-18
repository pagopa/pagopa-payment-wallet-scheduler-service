package it.pagopa.wallet.scheduler.repositories.redis

import it.pagopa.wallet.scheduler.repositories.redis.documents.ResumeTimestampDocument
import org.springframework.data.redis.core.ReactiveRedisTemplate

/** Redis template wrapper instance for handling resume timestamps */
class ReactiveResumeTimestampWrapper(
    reactiveRedisTemplate: ReactiveRedisTemplate<String, ResumeTimestampDocument>,
    keyspace: String
) : ReactiveRedisTemplateWrapper<ResumeTimestampDocument>(reactiveRedisTemplate, keyspace) {

    override fun getKeyFromEntity(value: ResumeTimestampDocument): String {
        return value.id
    }
}
