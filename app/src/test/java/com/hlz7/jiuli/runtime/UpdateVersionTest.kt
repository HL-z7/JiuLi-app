package com.hlz7.jiuli.runtime

import org.junit.Assert.*
import org.junit.Test

class UpdateVersionTest {
    @Test fun comparesNumericComponentsAndIgnoresTagPrefix() {
        assertEquals(1, UpdateVersion.compare("v0.13.10", "0.13.9"))
        assertEquals(0, UpdateVersion.compare("v0.13.0", "0.13.0"))
        assertEquals(-1, UpdateVersion.compare("v0.12.8", "0.13.0"))
        assertNull(UpdateVersion.compare("v0.13.1-rc.1", "0.13.0"))
        assertNull(UpdateVersion.compare("latest", "0.13.0"))
    }
}
