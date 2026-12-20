package com.cressu.screendock.logs

/**
 * Pure rules for log lines that carry no information but arrive by the thousand. On a Galaxy A03s
 * the system's IMGMapper logged SMPTE2086 / CTA861_3 (HDR metadata) lines several times a second,
 * which pushed every real ScreenDock line out of the 2000-line buffer within a minute.
 */
object LogNoise {
    /** Log tags written by ScreenDock itself (Kotlin + native), matched by prefix. */
    val APP_TAG_PREFIXES = listOf("Airplay", "AirPlay", "ScreenDock", "UsbMdns")

    fun isAppTag(tag: String): Boolean = APP_TAG_PREFIXES.any { tag.startsWith(it) }

    /** HDR-metadata spam from the vendor's IMGMapper (tag + payload both checked). */
    fun isDroppedNoise(line: LogLine): Boolean =
        line.tag.startsWith("IMGMapper") &&
            (line.raw.contains("SMPTE2086") || line.raw.contains("CTA861_3"))

    /** Lines worth keeping in the small ring that floods cannot evict: our own tags at INFO and up. */
    fun isKeyEvent(line: LogLine): Boolean = line.level >= LogLevel.INFO && isAppTag(line.tag)

    /** The text after `TAG     : ` in a threadtime line; the whole raw line when it does not parse. */
    fun message(line: LogLine): String {
        val i = line.raw.indexOf(": ", line.raw.indexOf(line.tag).coerceAtLeast(0))
        return if (i < 0) line.raw else line.raw.substring(i + 2)
    }
}
