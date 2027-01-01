/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.rime.update

private val PROXY_PREFIX_PATTERN = Regex("^https?://[^/?#\\s]+(/[^?#\\s]*)?$")

/**
 * Whether [prefix] is a usable GitHub proxy prefix: `http(s)://host[:port][/path]` with no query string,
 * fragment or whitespace. Trim user input before calling.
 */
fun isValidProxyPrefix(prefix: String): Boolean = PROXY_PREFIX_PATTERN.matches(prefix)

/**
 * [prefix] without trailing slashes, or null when it is blank.
 * @throws IllegalArgumentException when [prefix] is not blank and fails [isValidProxyPrefix]
 */
fun normalizeProxyPrefix(prefix: String?): String? {
    if (prefix == null || prefix.isBlank()) return null
    require(isValidProxyPrefix(prefix)) { "Invalid proxy prefix: $prefix" }
    return prefix.trimEnd('/')
}

/** [url] routed through [proxyPrefix] as `<prefix>/<url>`, or [url] itself when there is no prefix. */
fun applyProxyPrefix(proxyPrefix: String?, url: String): String =
    if (proxyPrefix == null) url else "$proxyPrefix/$url"
