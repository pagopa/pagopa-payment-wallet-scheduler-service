package it.pagopa.wallet.scheduler.services

import it.pagopa.generated.walletservice.model.WalletStatus
import it.pagopa.wallet.documents.wallets.ContractDeactivationDlqDocument
import it.pagopa.wallet.documents.wallets.Wallet
import it.pagopa.wallet.scheduler.client.WalletServiceClient
import it.pagopa.wallet.scheduler.common.tracing.TracingUtils
import it.pagopa.wallet.scheduler.config.properties.LifecycleManagementQueryConfig
import it.pagopa.wallet.scheduler.repositories.WalletBulkRepository
import it.pagopa.wallet.scheduler.repositories.WalletContractDeactivationDlqRepository
import it.pagopa.wallet.scheduler.repositories.WalletRepository
import it.pagopa.wallet.scheduler.utils.LifeCycleTracerUtils
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.stereotype.Service
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono

@Service
class LifecycleManagementService(
    @param:Autowired val repository: WalletRepository,
    @param:Autowired
    val walletContractDeactivationDlqRepository: WalletContractDeactivationDlqRepository,
    @param:Autowired val walletBulkRepository: WalletBulkRepository,
    @param:Autowired val walletServiceClient: WalletServiceClient,
    private val queryConfig: LifecycleManagementQueryConfig,
    private val tracingUtils: TracingUtils
) {
    companion object {
        // All possible statuses except for "VALIDATED"
        private val ALLOWED_STATUSES = WalletStatus.entries.toSet().minus(WalletStatus.VALIDATED)
    }

    val logger: Logger = LoggerFactory.getLogger(this.javaClass)

    data class SetWalletsTtlResult(
        val updatedWallets: Int,
        val lastProcessedTimestamp: String,
        val batchFirstUpdateDate: String
    )

    private data class WalletEvaluation(val walletToDelete: Wallet?, val updateDate: String)

    fun setWalletsTtl(
        startDate: Instant,
        endDate: Instant,
        queryLimit: Int,
        invocationDelay: Duration
    ): Mono<SetWalletsTtlResult> {
        return repository
            .findWalletToDelete(
                ALLOWED_STATUSES,
                startDate.toString(),
                endDate.toString(),
                queryConfig.contractDeactivationMaxRetries,
                queryLimit
            )
            .doOnError { logger.error("Wallets search query failed!", it) }
            .publish { shared ->
                val directDeletes =
                    shared
                        .filter { !it.requiresContractDeactivation() }
                        .map {
                            WalletEvaluation(
                                walletToDelete = it,
                                updateDate = it.updateDate.toString()
                            )
                        }

                val apiDeletes =
                    shared
                        .filter { it.requiresContractDeactivation() }
                        .delayElements(invocationDelay)
                        .flatMap(::deactivateContract)

                Flux.merge(directDeletes, apiDeletes)
            }
            .collectList()
            .filter { it.isNotEmpty() }
            .flatMap { evaluations ->
                val lastProcessedTimestamp = evaluations.maxOf { it.updateDate }
                val batchFirstUpdateDate = evaluations.minOf { it.updateDate }
                val walletsToDelete = evaluations.mapNotNull { it.walletToDelete }
                val idsToDelete = walletsToDelete.map { it.id }
                val ttl = queryConfig.ttlSeconds

                walletBulkRepository
                    .bulkUpdateTtl(idsToDelete, ttl)
                    .doOnNext {
                        walletsToDelete.forEach { wallet ->
                            tracingUtils.addSpan(
                                LifeCycleTracerUtils.ITEM_SPAN_NAME,
                                LifeCycleTracerUtils.itemAttributes(wallet.status, wallet.id)
                            )
                        }
                    }
                    .map { updatedCount ->
                        SetWalletsTtlResult(
                            updatedWallets = updatedCount,
                            lastProcessedTimestamp = lastProcessedTimestamp,
                            batchFirstUpdateDate = batchFirstUpdateDate
                        )
                    }
            }
            .defaultIfEmpty(
                SetWalletsTtlResult(
                    updatedWallets = 0,
                    lastProcessedTimestamp = "",
                    batchFirstUpdateDate = ""
                )
            )
    }

    private fun deactivateContract(wallet: Wallet): Mono<WalletEvaluation> {
        val updateDate = wallet.updateDate.toString()
        return Mono.defer { walletServiceClient.deactivateContract(wallet.id) }
            .thenReturn(WalletEvaluation(wallet, updateDate))
            .onErrorResume {
                recordDeactivationFailure(wallet).thenReturn(WalletEvaluation(null, updateDate))
            }
    }

    private fun recordDeactivationFailure(wallet: Wallet): Mono<Void> {
        val attemptNumber = (wallet.deactivationRetryCount ?: 0) + 1
        val dlqWrite =
            if (attemptNumber == queryConfig.contractDeactivationMaxRetries)
                saveDeactivationDlqEntry(wallet.id)
            else Mono.empty()
        return dlqWrite.then(
            Mono.defer {
                repository
                    .updateDeactivationRetryCount(wallet.id, wallet.version, attemptNumber)
                    .doOnError {
                        logger.error(
                            "Could not update deactivation retry count for wallet ${wallet.id}",
                            it
                        )
                    }
                    .then()
            }
        )
    }

    private fun saveDeactivationDlqEntry(walletId: String): Mono<Void> =
        walletContractDeactivationDlqRepository
            .save(ContractDeactivationDlqDocument(walletId, OffsetDateTime.now().toString()))
            .doOnNext {
                tracingUtils.addErrorSpan(
                    LifeCycleTracerUtils.DEADLETTER_WRITE_SPAN_NAME,
                    LifeCycleTracerUtils.deadLetterWriteAttributes(walletId)
                )
                logger.info(
                    "Wallet $walletId reached the deactivation retry limit and was added to the DLQ"
                )
            }
            .doOnError { logger.error("Could not write DLQ entry for wallet $walletId", it) }
            .then()

    private fun Wallet.requiresContractDeactivation(): Boolean =
        contractId != null &&
            (validationOperationResult == null ||
                validationOperationResult == "EXECUTED" ||
                (validationOperationType == "CARD_VERIFICATION" &&
                    validationOperationResult == "AUTHORIZED"))
}
