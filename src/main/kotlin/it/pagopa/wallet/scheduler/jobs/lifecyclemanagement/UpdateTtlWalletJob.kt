package it.pagopa.wallet.scheduler.jobs.lifecyclemanagement

import it.pagopa.wallet.scheduler.common.tracing.TracingUtils
import it.pagopa.wallet.scheduler.config.properties.LifecycleManagementQueryConfig
import it.pagopa.wallet.scheduler.jobs.ScheduledJob
import it.pagopa.wallet.scheduler.jobs.config.LifecycleManagementJobConfiguration
import it.pagopa.wallet.scheduler.repositories.redis.documents.TimeWindow
import it.pagopa.wallet.scheduler.services.LifecycleManagementService
import it.pagopa.wallet.scheduler.services.RedisResumePolicyService
import it.pagopa.wallet.scheduler.utils.LifeCycleTracerUtils
import java.time.Duration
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
        val configurationEndDate = configuration.endDate
        val batchTime = LocalTime.now()
        val rateSchedule = queryConfig.lifeCycleManagementTimeBasedRate
        val queryLimit = rateSchedule.calculateRate(batchTime)
        val invocationDelay = queryConfig.contractDeactivationInvocationDelay(batchTime)

        return redisResumePolicyService
            .getResumeTimestamp(id())
            .doOnNext { logger.info("Retrieved: $it") }
            .subscribeOn(Schedulers.boundedElastic())
            .defaultIfEmpty(
                TimeWindow(startTimestamp = Instant.EPOCH, endTimestamp = configurationEndDate)
            )
            .map { stored ->
                // never go past the configured threshold, whatever was persisted
                stored.copy(endTimestamp = minOf(stored.endTimestamp, configurationEndDate))
            }
            .flatMap { timeWindow ->
                lifecycleManagementService
                    .setWalletsTtl(
                        timeWindow.startTimestamp,
                        timeWindow.endTimestamp,
                        queryLimit,
                        invocationDelay
                    )
                    .doFirst {
                        logger.info(
                            "Starting wallet lifecycle processing. Start date: [{}], End date [{}] - Burst window [{} - {}] - Query limits [{} -> {}] - Calculated query limit [{}] - Contract deactivation delay [{} ms]",
                            timeWindow.startTimestamp,
                            timeWindow.endTimestamp,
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
                        redisResumePolicyService
                            .saveResumeTimestamp(
                                id(),
                                nextTimeWindow(
                                    timeWindow,
                                    setWalletsTtlResult,
                                    configurationEndDate
                                )
                            )
                            .thenReturn(count)
                    }
            }
    }

    /**
     * Non-empty batch: restart from its oldest wallet (failed deactivations keep their updateDate
     * and must be retried) up to the newest one plus the window step. Empty batch: the current
     * window holds nothing eligible, so move past it. The end never exceeds the threshold.
     */
    private fun nextTimeWindow(
        current: TimeWindow,
        result: LifecycleManagementService.SetWalletsTtlResult,
        configurationEndDate: Instant
    ): TimeWindow {
        return if (
            result.batchFirstUpdateDate.isNotBlank() && result.lastProcessedTimestamp.isNotBlank()
        ) {
            TimeWindow(
                startTimestamp = Instant.parse(result.batchFirstUpdateDate),
                endTimestamp =
                    minOf(
                        Instant.parse(result.lastProcessedTimestamp)
                            .plus(Duration.ofSeconds(queryConfig.windowStepSeconds)),
                        configurationEndDate
                    )
            )
        } else {
            TimeWindow(
                startTimestamp = current.endTimestamp,
                endTimestamp =
                    minOf(
                        current.endTimestamp.plus(
                            Duration.ofSeconds(queryConfig.windowStepSeconds)
                        ),
                        configurationEndDate
                    )
            )
        }
    }
}
