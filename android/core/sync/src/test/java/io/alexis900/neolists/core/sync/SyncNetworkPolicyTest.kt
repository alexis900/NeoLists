package io.alexis900.neolists.core.sync

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SyncNetworkPolicyTest {
    @Test
    fun `online with any network syncs when wifi only is off`() {
        assertThat(SyncNetworkPolicy.allowed(wifiOnly = false, online = true, unmetered = false))
            .isTrue()
        assertThat(SyncNetworkPolicy.allowed(wifiOnly = false, online = true, unmetered = true))
            .isTrue()
    }

    @Test
    fun `wifi only blocks metered connections`() {
        assertThat(SyncNetworkPolicy.allowed(wifiOnly = true, online = true, unmetered = false))
            .isFalse()
        assertThat(SyncNetworkPolicy.allowed(wifiOnly = true, online = true, unmetered = true))
            .isTrue()
    }

    @Test
    fun `offline never syncs`() {
        assertThat(SyncNetworkPolicy.allowed(wifiOnly = false, online = false, unmetered = false))
            .isFalse()
        assertThat(SyncNetworkPolicy.allowed(wifiOnly = true, online = false, unmetered = true))
            .isFalse()
    }
}
