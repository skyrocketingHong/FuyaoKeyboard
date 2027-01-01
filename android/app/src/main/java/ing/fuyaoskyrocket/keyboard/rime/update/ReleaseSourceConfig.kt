// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.rime.update

import kotlinx.serialization.Serializable

/** Serialized fields also match previously saved generic GitHub sources. */
@Serializable
data class ReleaseSourceConfig(
    val displayName: String = "",
    val owner: String,
    val repo: String,
    val assetPattern: String,
    // Old saved sources used standard packages. The add form defaults new FuyaoRime sources to keyboard.
    val keyboardEdition: Boolean = false,
) {
    val repository get() = "$owner/$repo"
    val isFuyao get() = repository.equals(FUYAO_REPOSITORY, ignoreCase = true)
    val id get() = when {
        !isFuyao -> "github:$repository"
        keyboardEdition -> FuyaoRimeReleaseSource.KEYBOARD_ID
        else -> FuyaoRimeReleaseSource.ID
    }
    val title get() = displayName.ifBlank { if (isFuyao) repo else repository }

    fun source(proxy: String?): RimeConfigSource = if (isFuyao) {
        FuyaoRimeReleaseSource(owner, repo, proxy, keyboardEdition)
    } else {
        GenericReleaseSource(owner, repo, assetPattern, proxy, title)
    }

    companion object {
        const val FUYAO_REPOSITORY = "skyrocketingHong/FuyaoRime"
        private val repositoryPattern = Regex("[a-zA-Z0-9-]+/[a-zA-Z0-9._-]+")
        private val assetName = Regex("[a-zA-Z0-9._-]+")

        fun repositoryOf(input: String): String? {
            val value = input.trim().trimEnd('/')
            if (value.equals("fuyaorime", ignoreCase = true)) return FUYAO_REPOSITORY
            val repo = value.removePrefix("https://github.com/").removeSuffix(".git")
            if (!repositoryPattern.matches(repo) || repo.substringAfter('/') in setOf(".", "..")) return null
            return if (repo.equals(FUYAO_REPOSITORY, ignoreCase = true)) FUYAO_REPOSITORY else repo
        }

        fun acceptsPattern(pattern: String) =
            "{version}" in pattern && assetName.matches(pattern.replace("{version}", "0"))
    }
}
