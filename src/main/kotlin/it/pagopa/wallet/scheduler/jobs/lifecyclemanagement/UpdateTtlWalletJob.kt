package it.pagopa.wallet.scheduler.jobs.lifecyclemanagement

import it.pagopa.wallet.scheduler.common.tracing.TracingUtils
import it.pagopa.wallet.scheduler.config.properties.LifecycleManagementQueryConfig
import it.pagopa.wallet.scheduler.jobs.ScheduledJob
import it.pagopa.wallet.scheduler.jobs.config.LifecycleManagementJobConfiguration
import it.pagopa.wallet.scheduler.services.LifecycleManagementService
import it.pagopa.wallet.scheduler.services.RedisResumePolicyService
import it.pagopa.wallet.scheduler.utils.LifeCycleTracerUtils
import java.time.Instant
import java.time.LocalTime
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import reactor.core.publisher.Mono
import reactor.core.scheduler.Schedulers
import reactor.kotlin.core.util.function.component1
import reactor.kotlin.core.util.function.component2

/**
 * Lifecycle management job: this job will scan all payment wallets without the ttl field and will
 * set it based on the status and validationOperationResult
 */
@Component
class UpdateTtlWalletJob(
    private val lifecycleManagementService: LifecycleManagementService,
    private val queryConfig: LifecycleManagementQueryConfig,
    private val tracingUtils: TracingUtils,
    private val redisResumePolicyService: RedisResumePolicyService
) : ScheduledJob<LifecycleManagementJobConfiguration, Int> {

    private val logger = LoggerFactory.getLogger(javaClass)

    override fun id(): String = "lifecycle-management-wallet-job"

    override fun process(configuration: LifecycleManagementJobConfiguration): Mono<Int> {
        val endDate = configuration.endDate
        val batchTime = LocalTime.now()
        val rateSchedule = queryConfig.lifeCycleManagementTimeBasedRate
        val queryLimit = rateSchedule.calculateRate(batchTime)
        val invocationDelay = queryConfig.contractDeactivationInvocationDelay(batchTime)

        return redisResumePolicyService
            .getResumeTimestamp(id())
            .doOnNext { logger.info("Retrieved: $it") }
            .subscribeOn(Schedulers.boundedElastic())
            .defaultIfEmpty(Instant.EPOCH)
            .flatMap { startDate ->
                lifecycleManagementService
                    .setWalletsTtl(startDate, endDate, queryLimit, invocationDelay)
                    .doFirst {
                        logger.info(
                            "Starting wallet lifecycle processing. Start date: [{}], End date [{}] - Burst window [{} - {}] - Query limits [{} -> {}] - Calculated query limit [{}] - Contract deactivation delay [{} ms]",
                            startDate,
                            endDate,
                            rateSchedule.from,
                            rateSchedule.to,
                            rateSchedule.lowRate,
                            rateSchedule.highRate,
                            queryLimit,
                            invocationDelay.toMillis()
                        )
                    }
                    .elapsed()
                    .flatMap { (elapsedMs, setWalletsTtlResult) ->
                        val count = setWalletsTtlResult.updatedWallets
                        tracingUtils.addSpan(
                            LifeCycleTracerUtils.SESSION_SPAN_NAME,
                            LifeCycleTracerUtils.sessionAttributes(
                                totalItems = count.toLong(),
                                elapsedMs = elapsedMs,
                                lastProcessedTimestamp = setWalletsTtlResult.lastProcessedTimestamp
                            )
                        )
                        Mono.just(setWalletsTtlResult)
                            .filter { setWalletsTtlResult.batchFirstUpdateDate.isNotBlank() }
                            .flatMap {
                                redisResumePolicyService.saveResumeTimestamp(
                                    id(),
                                    Instant.parse(setWalletsTtlResult.batchFirstUpdateDate)
                                )
                            }
                            .thenReturn(count)
                    }
            }
    }
}
