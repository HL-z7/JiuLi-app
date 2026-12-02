package com.hlz7.jiuli.runtime

import org.junit.Assert.*
import org.junit.Test

class MaintenanceRuntimeTest {
    @Test fun packageVersionsRejectRangesOptionsAndShellSyntax() {
        val defaults = PackageSelection.decode(null)
        assertTrue(defaults.any { it.packageId == MaintenancePackage.GIT })
        assertTrue(defaults.any { it.packageId == MaintenancePackage.REDIS })
        assertFalse(defaults.any { it.packageId == MaintenancePackage.NPM })
        assertEquals("1:7.0.15-1~deb12u5", PackageSelection.decode(listOf("REDIS=1:7.0.15-1~deb12u5")).single().version)
        assertEquals("10.11.0", PackageSelection.decode(listOf("PNPM=10.11.0")).single().version)
        listOf("PNPM=^10.0.0", "GIT=2.0;exit", "NPM=--force", "BUILD=1", "GIT=2.43 GIT=2.44").forEach { invalid ->
            assertThrows(IllegalArgumentException::class.java) { PackageSelection.decode(listOf(invalid)) }
        }
        assertThrows(IllegalArgumentException::class.java) { PackageSelection.decode(listOf("GIT", "GIT=2")) }
    }

    @Test fun unboundedProcessLinesAreTruncatedWithoutDroppingLaterOutput() {
        val input = "before\r\n" + "x".repeat(120_000) + "\r\nafter\rLAST"
        val lines = mutableListOf<String>()
        input.reader().use { it.forEachBoundedLine(12, lines::add) }
        assertEquals(listOf("before", "xxxxxxxxxxxx …[本行过长，已截断]", "after", "LAST"), lines)
    }
}
