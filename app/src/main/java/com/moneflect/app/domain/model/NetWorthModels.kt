package com.moneflect.app.domain.model

import java.time.Instant

data class NetWorthBreakdown(
    val bankAssets: Money,
    val cashAssets: Money,
    val fixedDepositAssets: Money,
    val totalAssets: Money,
    val creditCardLiabilities: Money,
    val manualDebtLiabilities: Money,
    val totalLiabilities: Money,
    val netWorth: Money,
    val confidence: BalanceConfidence,
    val oldestSnapshotAt: Instant?,
    val latestSnapshotAt: Instant?,
)
