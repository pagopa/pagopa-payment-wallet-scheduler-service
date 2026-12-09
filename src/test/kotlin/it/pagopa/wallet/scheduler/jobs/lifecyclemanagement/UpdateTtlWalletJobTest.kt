package it.pagopa.wallet.scheduler.jobs.lifecyclemanagement

import io.opentelemetry.api.common.AttributeKey
import io.opentelemetry.api.common.Attributes
import it.pagopa.wallet.scheduler.common.tracing.TracingUtils
import it.pagopa.wallet.scheduler.config.properties.LifecycleManagementQueryConfig
import it.pagopa.wallet.scheduler.config.properties.QuerySettings
import it.pagopa.wallet.scheduler.jobs.config.LifecycleManagementJobConfiguration
import it.pagopa.wallet.scheduler.services.LifecycleManagementService
import it.pagopa.wallet.scheduler.services.RedisResumePolicyService
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import org.junit.jupiter.api.Test
import org.mockito.kotlin.*
import reactor.core.publisher.Mono
import reactor.test.StepVerifier

class UpdateTtlWalletJobTest {

    private val lifecycleManagementService: LifecycleManagementService = mock()
    private val tracingUtils: TracingUtils = mock()
    private val redisResumePolicyService: RedisResumePolicyService = mock()

    private val queryConfig =
        LifecycleManagementQueryConfig(
            QuerySettings(10, 10, 60, LocalTime.of(10, 0), LocalTime.of(12, 0)),
            contractDeactivationMaxRetries = 3,
            contractDeactivationLowRateDelayMs = 750,
            contractDeactivationHighRateDelayMs = 750,
            ttlSeconds = 600
        )
    private val updateTtlWalletJob =
        UpdateTtlWalletJob(
            lifecycleManagementService,
            queryConfig,
            tracingUtils,
            redisResumePolicyService
        )

    @Test
    fun `Should execute process successfully`() {
        // pre-requisites
        val endDate = Instant.now()
        val batchFirstUpdateTimestamp = endDate.plus(Duration.ofHours(1))
        val lastProcessedTimestamp = batchFirstUpdateTimestamp.plus(Duration.ofHours(1))
        val lifecycleManagementJobConfiguration = LifecycleManagementJobConfiguration(endDate)
        val invocationDelay = Duration.ofMillis(750)

        given(redisResumePolicyService.getResumeTimestamp(any()))
            .willReturn(Mono.just(Instant.EPOCH))
        given(redisResumePolicyService.saveResumeTimestamp(any(), any()))
            .willReturn(Mono.just(true))

        given(lifecycleManagementService.setWalletsTtl(Instant.EPOCH, endDate, 10, invocationDelay))
            .willReturn(
                Mono.just(
                    LifecycleManagementService.SetWalletsTtlResult(
                        updatedWallets = 1,
                        lastProcessedTimestamp = lastProcessedTimestamp.toString(),
                        batchFirstUpdateDate = batchFirstUpdateTimestamp.toString()
                    )
                )
            )
        doNothing().`when`(tracingUtils).addSpan(anyOrNull(), anyOrNull())

        // Test
        StepVerifier.create(updateTtlWalletJob.process(lifecycleManagementJobConfiguration))
            .expectNext(1)
            .verifyComplete()

        // verifications
        verify(lifecycleManagementService)
            .setWalletsTtl(Instant.EPOCH, endDate, 10, invocationDelay)
        val attributesCaptor = argumentCaptor<Attributes>()
        verify(tracingUtils, times(1))
            .addSpan(eq("payWalletLifeCycleSession"), attributesCaptor.capture())
        verify(redisResumePolicyService, times(1))
            .getResumeTimestamp("lifecycle-management-wallet-job")
        verify(redisResumePolicyService, times(1))
            .saveResumeTimestamp("lifecycle-management-wallet-job", batchFirstUpdateTimestamp)

        val attrs = attributesCaptor.firstValue
        assertEquals(3, attrs.size())
        assertEquals(1L, attrs.get(AttributeKey.longKey("payWallet.lifeCycle.session.totalItems")))
        assertNotNull(attrs.get(AttributeKey.longKey("payWallet.lifeCycle.session.elapsedTime")))
        assertEquals(
            lastProcessedTimestamp.toString(),
            attrs.get(AttributeKey.stringKey("payWallet.lifeCycle.session.lastProcessedTimestamp"))
        )
    }

    @Test
    fun `Should return the id of the job`() {
        // Test
        assertEquals(updateTtlWalletJob.id(), "lifecycle-management-wallet-job")
    }
}
