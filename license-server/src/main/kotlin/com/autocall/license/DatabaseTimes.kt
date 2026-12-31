package com.autocall.license

import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

internal fun Instant.toDatabaseTime(): OffsetDateTime = atOffset(ZoneOffset.UTC)
