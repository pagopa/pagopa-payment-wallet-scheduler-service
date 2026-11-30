package it.pagopa.wallet.scheduler.jobs.lifecyclemanagement

import io.opentelemetry.api.common.AttributeKey
import io.opentelemetry.api.common.Attributes
import it.pagopa.wallet.scheduler.common.tracing.TracingUtils
import it.pagopa.wallet.scheduler.config.properties.LifecycleManagementQueryConfig
import it.pagopa.wallet.scheduler.config.properties.QuerySettings
import it.pagopa.wallet.scheduler.jobs.config.LifecycleManagementJobConfiguration
import it.pagopa.wallet.scheduler.services.LifecycleManagementService
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import org.junit.jupiter.api.Test
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.doNothing
import org.mockito.kotlin.eq
import org.mockito.kotlin.given
import org.mockito.kotlin.mock
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import reactor.core.publisher.Mono
import reactor.test.StepVerifier

class UpdateTtlWalletJobTest {

    private val lifecycleManagementService: LifecycleManagementService = mock()
    private val tracingUtils: TracingUtils = mock()

    private val queryConfig =
        LifecycleManagementQueryConfig(
            QuerySettings(10, 10, 60, LocalTime.of(10, 0), LocalTime.of(12, 0)),
            contractDeactivationMaxRetries = 3,
            contractDeactivationLowRateDelayMs = 750,
            contractDeactivationHighRateDelayMs = 750,
            ttlSeconds = 600
        )
    private val updateTtlWalletJob =
        UpdateTtlWalletJob(lifecycleManagementService, queryConfig, tracingUtils)

    @Test
    fun `Should execute process successfully`() {
        // pre-requisites
        val endDate = Instant.now()
        val lastProcessedTimestamp = endDate.toString()
        val lifecycleManagementJobConfiguration = LifecycleManagementJobConfiguration(endDate)
        val invocationDelay = Duration.ofMillis(750)

        given(lifecycleManagementService.setWalletsTtl(endDate, 10, invocationDelay))
            .willReturn(
                Mono.just(
                    LifecycleManagementService.SetWalletsTtlResult(
                        updatedWallets = 1,
                        lastProcessedTimestamp = lastProcessedTimestamp
                    )
                )
            )
        doNothing().`when`(tracingUtils).addSpan(anyOrNull(), anyOrNull())

        // Test
        StepVerifier.create(updateTtlWalletJob.process(lifecycleManagementJobConfiguration))
            .expectNext(1)
            .verifyComplete()

        // verifications
        verify(lifecycleManagementService).setWalletsTtl(endDate, 10, invocationDelay)
        val attributesCaptor = argumentCaptor<Attributes>()
        verify(tracingUtils, times(1))
            .addSpan(eq("payWalletLifeCycleSession"), attributesCaptor.capture())

        val attrs = attributesCaptor.firstValue
        assertEquals(3, attrs.size())
        assertEquals(1L, attrs.get(AttributeKey.longKey("payWallet.lifeCycle.session.totalItems")))
        assertNotNull(attrs.get(AttributeKey.longKey("payWallet.lifeCycle.session.elapsedTime")))
        assertEquals(
            lastProcessedTimestamp,
            attrs.get(AttributeKey.stringKey("payWallet.lifeCycle.session.lastProcessedTimestamp"))
        )
    }

    @Test
    fun `Should return the id of the job`() {
        // Test
        assertEquals(updateTtlWalletJob.id(), "lifecycle-management-wallet-job")
    }
}
