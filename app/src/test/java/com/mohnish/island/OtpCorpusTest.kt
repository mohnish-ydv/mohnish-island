package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/**
 * OTP v2 corpus gate (v4.2.43): fake data only, 0 false
 * positives and 0 false negatives. Columns:
 * id, expect, code, pkg, category, template, actions, sender,
 * isSms, title, text, bigText (tab-separated, \t \n \\ escaped).
 */
class OtpCorpusTest {

    private fun unescape(s: String): String = s
        .replace("\\n", "\n")
        .replace("\\t", "\t")
        .replace("\\\\", "\\")

    private fun corpusLines(): List<String> {
        val stream = javaClass.getResourceAsStream("/otp-corpus.tsv")
        if (stream != null) {
            return stream.bufferedReader().readLines()
        }
        // Fallback for runners without test resources on the
        // classpath: read the source tree directly.
        val candidates = listOf(
            "src/test/resources/otp-corpus.tsv",
            "app/src/test/resources/otp-corpus.tsv"
        )
        for (path in candidates) {
            val f = File(path)
            if (f.exists()) return f.readLines()
        }
        fail("otp-corpus.tsv not found on classpath or in source tree")
        return emptyList()
    }

    @Test fun corpusZeroFalsePositivesAndNegatives() {
        var positives = 0
        var negatives = 0
        val failures = mutableListOf<String>()
        for (line in corpusLines()) {
            if (line.isBlank() || line.startsWith("#")) continue
            val f = line.split("\t").map { unescape(it) }
            assertEquals("column count for ${f.firstOrNull()}", 12, f.size)
            val id = f[0]; val expect = f[1]; val code = f[2]
            val pkg = f[3]; val category = f[4]
            val template = f[5]; val actions = f[6]
            val sender = f[7]; val isSms = f[8]
            val title = f[9]; val text = f[10]; val bigText = f[11]
            val source = OtpLogicV2.Source(
                pkg = pkg,
                category = category,
                template = template,
                hasCopyAction = "copy" in actions,
                hasReplyAction = "reply" in actions,
                sender = sender,
                isSms = isSms == "1"
            )
            val outcome = OtpLogicV2.parseV2(
                source, title, text, bigText
            )
            if (expect == "otp") {
                positives++
                if (outcome.result?.code != code) {
                    failures += "FN $id expected=$code " +
                        "got=${outcome.result?.code} " +
                        "reject=${outcome.diag.rejectClass}"
                }
            } else {
                negatives++
                if (outcome.result != null) {
                    failures += "FP $id got a code " +
                        "rule=${outcome.diag.rule} " +
                        "trust=${outcome.diag.trust}"
                }
            }
        }
        assertTrue(
            "corpus positives $positives < 200", positives >= 200
        )
        assertTrue(
            "corpus negatives $negatives < 300", negatives >= 300
        )
        assertTrue(
            "corpus failures (${failures.size}):\n" +
                failures.joinToString("\n"),
            failures.isEmpty()
        )
    }
}
