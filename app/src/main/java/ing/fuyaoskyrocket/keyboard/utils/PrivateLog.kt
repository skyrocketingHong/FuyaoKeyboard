// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.utils

// Log only known events. Exception messages and arbitrary platform logcat lines
// may contain editor text, clipboard content, package names, filenames or URLs.
private val liveEvent = Regex(
    "on(?:BindInput|UnbindInput|FinishInput|StartInput(View)?: restarting=(true|false)|FinishInputView: finishingInput=(true|false))" +
        "|RemoteInput: (no input connection|route=(keyEvent|commitText) accepted=(true|false))" +
        "|RimeDaemon (start|stop) Rime|Selection changed|Move Rime cursor|Update composing text" +
        "|Update Android selection|Composing range updated|Cursor prediction did not match" +
        "|Unhandled (Rime|virtual) key event|Skipped key event|Input method subtype changed" +
        "|Could not prepare Rime data|Rime repository operation failed|Rime config update failed" +
        "|Failed to refresh the rime schemas|HyperOS keyboard shortcuts unavailable" +
        "|State (changed|unchanged)|Event|Failure"
)
internal fun safeEvent(message: String, failure: Boolean) =
    message.substringBefore('\n').takeIf(liveEvent::matches) ?: if (failure) "Failure" else "Event"

private val ownLine = Regex("""([VDIWEF])/FuyaoKeyboard\s*\(\s*\d+\): (.{1,128})""")
internal fun liveEntry(line: String): String? {
    val (priority, event) = ownLine.matchEntire(line)?.destructured ?: return null
    if (!liveEvent.matches(event)) return null
    return "$priority/FuyaoKeyboard $event"
}

private val frame = Regex("""at [A-Za-z0-9_.$<>-]{1,240}\([A-Za-z0-9_.$: -]{1,100}\)""")
private val exception = Regex("""[A-Za-z0-9_.$]{1,200}(Exception|Error|Throwable)""")

internal fun safeTrace(error: Throwable): String = buildString {
    var current: Throwable? = error
    repeat(8) {
        val cause = current ?: return@buildString
        appendLine(cause.javaClass.name.takeIf(exception::matches) ?: "java.lang.Throwable")
        for (element in cause.stackTrace.take(80)) {
            val line = "at $element"
            if (frame.matches(line)) appendLine(line)
        }
        current = cause.cause
    }
}

// Older releases stored exception messages and arbitrary context. Filter again
// before viewing or exporting old reports, without rewriting the saved file.
internal fun crashEntries(trace: String): List<String> = trace.lineSequence().map(String::trim)
    .mapNotNull { line ->
        if (frame.matches(line)) line
        else line.removePrefix("Caused by: ").substringBefore(':').takeIf(exception::matches)
    }.take(650).toList()
