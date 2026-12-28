package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Test

class Logic452Test {
    private data class Copy(
        val name: String, val uri: String, val ms: Long)

    @Test fun duplicatePhotoCopiesMerged() {
        val copies = listOf(
            Copy("Scan_20261219_011500.jpg", "gallery", 3000),
            Copy("Scan_20261219_011500.jpg", "docs", 2000),
            Copy("Scan_20261219_011500.pdf", "pdf", 2500))
        assertEquals(listOf("docs"),
            ScanLogic.duplicateUris(copies,
                { it.name }, { it.uri }, { it.ms }))
        val capped = ScanLogic.cappedCopies(copies,
            { it.name }, { it.ms })
        assertEquals(setOf("gallery", "pdf"),
            capped.map { it.uri }.toSet())
    }

    @Test fun distinctScansNeverMerged() {
        val copies = listOf(
            Copy("Scan_20261219_011500.jpg", "a", 3000),
            Copy("Scan_20261219_011600.jpg", "b", 4000),
            Copy("Scan_20261219_011600.pdf", "c", 4000))
        assertEquals(emptyList<String>(),
            ScanLogic.duplicateUris(copies,
                { it.name }, { it.uri }, { it.ms }))
    }
}
