// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.nativeime

import java.net.URI
import java.net.URISyntaxException

internal val Lexicon.displayName: String get() = customName.ifEmpty { active.name }

internal fun validDictionaryName(value: String): Boolean {
    val trimmed = value.trim()
    return value.none(Char::isISOControl) && trimmed.codePointCount(0, trimmed.length) <= 64
}

internal fun Lexicon.canAutoUpdate(subscribed: Boolean, automatic: Boolean): Boolean =
    subscribed && automatic && autoUpdate && enabled && !paused

internal fun fuyaoDictionaryKind(url: String): String? {
    val uri = try {
        URI(url)
    } catch (_: URISyntaxException) {
        return null
    }
    if (!"https".equals(uri.scheme, ignoreCase = true)) return null
    if (uri.rawUserInfo != null) return null
    if (!"github.com".equals(uri.host, ignoreCase = true)) return null
    if (uri.port != -1) return null
    if (uri.rawQuery != null || uri.rawFragment != null) return null
    val match = OFFICIAL_PATH.matchEntire(uri.rawPath ?: return null) ?: return null
    return CATEGORY_BY_SLUG[match.groupValues[1]]
}

private val OFFICIAL_PATH = Regex(
    "/skyrocketingHong/FuyaoRime/releases/" +
        "(?:latest/download/|download/v\\d{8}(?:-v[1-9][0-9]{0,3})?/)" +
        "fuyaorime-dict-([a-z-]+)\\.zip"
)

private val CATEGORY_BY_SLUG = mapOf(
    "base" to "base",
    "popular-new-words" to "trending",
    "web-slang" to "slang",
    "zhwiki" to "wiki",
    "moegirl" to "moegirl",
)

// Versioned release links identify a snapshot. Switching to latest must be an explicit choice.
internal fun latestDictionaryLink(url: String): String? {
    if (fuyaoDictionaryKind(url) == null || "/releases/latest/download/" in url) return null
    return url.substringBefore("/releases/") + "/releases/latest/download/" + url.substringAfterLast('/')
}
