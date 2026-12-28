package com.mohnish.island

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * OTP poison guard: JVM unit tests compile regexes with
 * java.util.regex, but the phone compiles them with Android
 * ICU, which rejects JVM-only inline flags (the unicode
 * character-class / unicode-case / unix-lines flags) at
 * Pattern.compile time. One such flag in a precompiled
 * pattern poisons its whole object: ExceptionInInitializerError
 * on first touch, NoClassDefFoundError for every later
 * notification. That shipped once (OtpLogicV2, v4.2.43) while
 * the JVM corpus stayed green, so this scan fails the build
 * instead of the phone.
 *
 * Raw-text scan of src/main, comments included: do not write
 * a forbidden flag literally even in a comment.
 */
class OtpAndroidRegexGuardTest {

    // Inline flag group containing U, u or d, e.g. the
    // unicode-character-class flag alone or combined with i,
    // scoped "(?flags:...)" or bare "(?flags)".
    private val forbiddenFlagRe =
        Regex("""\(\?[-a-zA-Z]*[Uud][-a-zA-Z]*[:)]""")

    private val forbiddenTokens = listOf(
        "UNICODE_CHARACTER_CLASS",
        "UNICODE_CASE",
        "CANON_EQ",
        "UNIX_LINES"
    )

    private fun mainDir(): File {
        var dir: File? =
            File(System.getProperty("user.dir") ?: ".")
        repeat(6) {
            val d = dir ?: return@repeat
            for (rel in listOf("src/main", "app/src/main")) {
                val f = File(d, rel)
                if (File(
                        f,
                        "java/com/mohnish/island/OtpLogicV2.kt"
                    ).isFile
                ) return f
            }
            dir = d.parentFile
        }
        error("src/main not found from user.dir")
    }

    @Test fun guardPatternItself() {
        // Forbidden shapes are caught...
        assertTrue(forbiddenFlagRe.containsMatchIn("(?U)\\b"))
        assertTrue(forbiddenFlagRe.containsMatchIn("(?iU:x)"))
        assertTrue(forbiddenFlagRe.containsMatchIn("(?u)"))
        assertTrue(forbiddenFlagRe.containsMatchIn("(?-d:x)"))
        // ...and ICU-supported shapes are not flagged.
        assertFalse(forbiddenFlagRe.containsMatchIn("(?i)\\b"))
        assertFalse(forbiddenFlagRe.containsMatchIn("(?:x)"))
        assertFalse(forbiddenFlagRe.containsMatchIn("(?=x)"))
        assertFalse(
            forbiddenFlagRe.containsMatchIn("(?<![\\p{L}\\p{N}_])")
        )
    }

    @Test fun noJvmOnlyRegexFlagsInMain() {
        val files = mainDir().walkTopDown()
            .filter { it.isFile && it.extension in setOf("kt", "java") }
            .toList()
        // An empty/short scan must never pass silently.
        assertTrue(
            "scanned only ${files.size} main sources",
            files.size >= 50
        )
        assertTrue(files.any { it.name == "OtpLogicV2.kt" })

        val hits = mutableListOf<String>()
        for (file in files) {
            file.readLines().forEachIndexed { i, line ->
                if (forbiddenFlagRe.containsMatchIn(line)) {
                    hits += "${file.name}:${i + 1} JVM-only " +
                        "inline regex flag: ${line.trim()}"
                }
                for (token in forbiddenTokens) {
                    if (token in line) {
                        hits += "${file.name}:${i + 1} JVM-only " +
                            "regex token $token: ${line.trim()}"
                    }
                }
            }
        }
        assertTrue(
            "Android ICU rejects these at compile time:\n" +
                hits.joinToString("\n"),
            hits.isEmpty()
        )
    }
}
