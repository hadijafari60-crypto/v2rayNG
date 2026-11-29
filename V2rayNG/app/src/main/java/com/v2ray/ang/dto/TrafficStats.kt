package com.v2ray.ang.dto

import java.io.Serializable

/**
 * Traffic counters sampled from the running Xray core.
 *
 * Speeds are bytes per second; totals are accumulated for the current core session.
 */
data class TrafficStats(
    val uploadBytesPerSecond: Long = 0L,
    val downloadBytesPerSecond: Long = 0L,
    val uploadedBytes: Long = 0L,
    val downloadedBytes: Long = 0L,
) : Serializable
