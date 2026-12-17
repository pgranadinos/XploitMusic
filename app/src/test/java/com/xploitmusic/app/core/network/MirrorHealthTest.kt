package com.xploitmusic.app.core.network

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * P2: un mirror marcado como caído se salta de inmediato, sin esperar su timeout.
 */
class MirrorHealthTest {

    @Test
    fun `P2 un mirror caido se salta sin esperar su timeout`() {
        var now = 1_000L
        val health = MirrorHealth(unhealthyDurationMs = 10_000L, now = { now })
        val host = "pipedapi.example"

        assertThat(health.isHealthy(host)).isTrue()

        health.markUnhealthy(host)
        // Se salta ya, sin avanzar el reloj.
        assertThat(health.isHealthy(host)).isFalse()
        now += 9_999L
        assertThat(health.isHealthy(host)).isFalse()
        now += 1L
        assertThat(health.isHealthy(host)).isTrue()

        health.markUnhealthy(host)
        health.markHealthy(host)
        assertThat(health.isHealthy(host)).isTrue()
    }
}
