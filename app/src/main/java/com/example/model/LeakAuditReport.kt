package com.example.model

enum class AuditVerdict {
    IDLE,
    RUNNING,
    PASS_NO_LEAKS,
    LOCKDOWN_BLOCKED,
    WARNING_DIRECT_EXPOSURE,
    ERROR,
}

data class LeakCheckItem(
    val title: String,
    val statusText: String,
    val passed: Boolean,
    val detail: String,
)

data class LeakAuditReport(
    val verdict: AuditVerdict = AuditVerdict.IDLE,
    val checkedAtMs: Long? = null,
    val observedIpv4: String? = null,
    val observedLocation: String? = null,
    val observedIsp: String? = null,
    val ipv6Reachable: Boolean? = null,
    val dnsResolverTrace: String? = null,
    val checks: List<LeakCheckItem> = emptyList(),
    val errorMessage: String? = null,
)
