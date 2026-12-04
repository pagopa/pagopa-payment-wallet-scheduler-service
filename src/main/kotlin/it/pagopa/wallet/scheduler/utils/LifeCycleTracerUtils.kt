package it.pagopa.wallet.scheduler.utils

import io.opentelemetry.api.common.AttributeKey
import io.opentelemetry.api.common.Attributes

object LifeCycleTracerUtils {
    const val SESSION_SPAN_NAME = "payWalletLifeCycleSession"
    const val ITEM_SPAN_NAME = "payWalletLifeCycleItem"
    const val DEADLETTER_WRITE_SPAN_NAME = "payWalletLifeCycleDeadLetterWrite"

    private val SESSION_ELAPSED_TIME_MS_KEY =
        AttributeKey.longKey("payWallet.lifeCycle.session.elapsedTime")
    private val SESSION_TOTAL_ITEMS_KEY =
        AttributeKey.longKey("payWallet.lifeCycle.session.totalItems")
    private val SESSION_LAST_PROCESSED_TIMESTAMP_KEY =
        AttributeKey.stringKey("payWallet.lifeCycle.session.lastProcessedTimestamp")
    private val ITEM_STATUS_KEY = AttributeKey.stringKey("payWallet.lifeCycle.item.walletStatus")
    private val ITEM_ID_KEY = AttributeKey.stringKey("payWallet.lifeCycle.item.walletId")
    private val DEADLETTER_WALLET_ID_KEY =
        AttributeKey.stringKey("payWallet.lifeCycle.deadLetter.walletId")

    fun sessionAttributes(
        totalItems: Long,
        elapsedMs: Long,
        lastProcessedTimestamp: String
    ): Attributes =
        Attributes.of(
            SESSION_TOTAL_ITEMS_KEY,
            totalItems,
            SESSION_ELAPSED_TIME_MS_KEY,
            elapsedMs,
            SESSION_LAST_PROCESSED_TIMESTAMP_KEY,
            lastProcessedTimestamp
        )

    fun itemAttributes(status: String, walletId: String): Attributes =
        Attributes.of(ITEM_STATUS_KEY, status, ITEM_ID_KEY, walletId)

    fun deadLetterWriteAttributes(walletId: String): Attributes =
        Attributes.of(DEADLETTER_WALLET_ID_KEY, walletId)
}
