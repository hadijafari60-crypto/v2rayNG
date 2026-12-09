package com.v2ray.ang.dto.entities

data class ServerAffiliationInfo(
    var testDelayMillis: Long = 0L,
    var downloadSpeedMbps: Double = 0.0,
    var downloadStability: Double = 0.0,
    var downloadTtfbMillis: Long = 0L,
    var downloadTestedAt: Long = 0L,
)
