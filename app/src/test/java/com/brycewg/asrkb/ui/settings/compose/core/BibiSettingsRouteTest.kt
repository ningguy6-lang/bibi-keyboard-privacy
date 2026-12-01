// Modified for the independent BiBi Keyboard Privacy edition.
package com.brycewg.asrkb.ui.settings.compose.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BibiSettingsRouteTest {
    @Test
    fun knownRouteHasStableId() {
        assertEquals(BibiSettingsRoute.About, BibiSettingsRoute.fromId("about"))
    }

    @Test
    fun removedPaywallRouteIsIgnored() {
        assertNull(BibiSettingsRoute.fromId("paywall"))
    }

    @Test
    fun unknownRouteIsIgnored() {
        assertNull(BibiSettingsRoute.fromId("not-a-route"))
    }
}
