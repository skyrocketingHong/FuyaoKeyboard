// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.profiles

import android.content.Context
import androidx.core.content.edit
import ing.fuyaoskyrocket.keyboard.KeyboardApplication
import ing.fuyaoskyrocket.keyboard.core.InputMethodEntry
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.input.keyboard.InputProfile
import ing.fuyaoskyrocket.keyboard.lm.InputMode
import ing.fuyaoskyrocket.keyboard.lm.LanguageBinding
import ing.fuyaoskyrocket.keyboard.nativeime.NativeLexicons
import ing.fuyaoskyrocket.keyboard.rime.RimeRepository
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The profile ID identifies a user's setup, even when several setups use the same dictionary. */
@Serializable
internal data class KeyboardProfile(
    val id: String,
    val name: String,
    val schemaId: String = "",
    val method: String = "pinyin",
    val language: String = "zh-Hans",
    val enabled: Boolean = true,
    val model: Boolean = false,
    val rank: Boolean = true,
    val predict: Boolean = true,
    val fuzzy: Set<String> = emptySet(),
    val abbreviate: Boolean = true,
    val correct: Boolean = true,
    val conversions: Boolean = true,
    val learn: Boolean = false,
    val modelId: String = "",
    val mixed: Boolean = true,
    val localizedPunctuation: Boolean = true,
    val fuzzyPriority: String = "smart",
) {
    val native get() = schemaId.isEmpty()
    val isCopy get() = id.startsWith("copy:")

    /** A previously disabled model may still remember both switches. Turn on only the requested feature. */
    fun ranking(on: Boolean) = if (native) copy(rank = on)
        else copy(model = on || model && predict, rank = on, predict = model && predict)

    fun prediction(on: Boolean) = if (native) copy(predict = on)
        else copy(model = on || model && rank, predict = on, rank = model && rank)
}

@Serializable
internal data class ProfileCatalog(
    val items: List<KeyboardProfile> = emptyList(),
    val defaultId: String? = null,
    val schemas: Set<String> = emptySet(),
    val migrated: Boolean = false,
    val cycleEnglish: Boolean = true,
    val rememberLast: Boolean = true,
) {
    fun available(profile: KeyboardProfile, installed: (String) -> Boolean) =
        if (profile.native) installed(profile.method) else profile.schemaId in schemas

    fun resolve(id: String?, installed: (String) -> Boolean): KeyboardProfile? {
        fun get(key: String?) = items.firstOrNull { it.id == key && it.enabled && available(it, installed) }
        return get(id) ?: get(defaultId) ?: items.firstOrNull { it.enabled && available(it, installed) }
    }

    /** Never erase a customization when a package is temporarily missing or a schema is disabled. */
    fun merge(additions: List<KeyboardProfile>, initialId: String? = null): ProfileCatalog {
        val seen = items.mapTo(mutableSetOf()) { it.id }
        val combined = items + additions.filter { seen.add(it.id) }
        return copy(items = combined, defaultId = defaultId ?: initialId?.takeIf { it in seen }
            ?: combined.firstOrNull { it.enabled }?.id)
    }

    fun move(id: String, by: Int): ProfileCatalog {
        val index = items.indexOfFirst { it.id == id }
        if (index < 0 || index + by !in items.indices) return this
        val next = items.toMutableList()
        next.add(index + by, next.removeAt(index))
        return copy(items = next)
    }
}

/** Settings and the IME share this instance. Keep the hot path free of JSON parsing and disk writes. */
internal object Profiles {
    private const val KEY = "keyboard_profiles_v1"
    private val settings get() = AppPrefs.getInstance().keyboard
    private val prefs get() = settings.inputModel.sharedPreferences
    private val local by lazy {
        KeyboardApplication.getInstance().directBootAwareContext
            .getSharedPreferences("keyboard_profile_apps", Context.MODE_PRIVATE)
    }
    private val json = Json { ignoreUnknownKeys = true }
    private val changes = MutableStateFlow(0L)
    val revision: StateFlow<Long> = changes.asStateFlow()
    private var catalog = read()
    private var active: String? = lastSelection()
    private var editor: String? = null

    private fun lastSelection() = if (catalog.rememberLast) prefs.getString("last_keyboard_profile", null) else null

    private fun read(): ProfileCatalog = runCatching {
        val raw = prefs.getString(KEY, null) ?: return ProfileCatalog()
        json.decodeFromString<ProfileCatalog>(raw).also { data ->
            require(data.items.all { it.id.isNotBlank() && it.name.isNotBlank() })
            require(data.items.distinctBy { it.id }.size == data.items.size)
        }.let { data ->
            // Settings can be restored without the Rime package. Do not offer stale profiles
            // before the engine has started, even if the restored default is a native profile.
            data.copy(schemas = data.schemas.filterTo(mutableSetOf()) {
                RimeRepository.files.hasDeployedSchema(listOf(it))
            })
        }
    }.getOrDefault(ProfileCatalog())

    private fun publish(next: ProfileCatalog, force: Boolean = false) {
        if (next != catalog) {
            prefs.edit { putString(KEY, json.encodeToString(next)) }
            catalog = next
        } else if (!force) return
        changes.value++
    }

    @Synchronized fun all() = catalog.items
    @Synchronized fun enabled() = catalog.items.filter { it.enabled && available(it) }
    @Synchronized fun available(profile: KeyboardProfile) = catalog.available(profile, NativeLexicons::available)
    @Synchronized fun current() = catalog.resolve(active, NativeLexicons::available)
    @Synchronized fun default() = catalog.resolve(null, NativeLexicons::available)

    /** Null is mandatory for a private or non-learning editor. Never record that application's ID. */
    @Synchronized fun forEditor(packageName: String?) {
        val next = packageName?.takeIf { it.isNotBlank() && rememberApps && settings.lmLearning.getValue() }
        if (next == editor) return
        editor = next
        if (rememberApps) select(next?.let { local.getString("app:$it", null) } ?: lastSelection())
    }

    var rememberLast: Boolean
        @Synchronized get() = catalog.rememberLast
        @Synchronized set(value) {
            prefs.edit { putString("last_keyboard_profile", if (value) current()?.id else null) }
            publish(catalog.copy(rememberLast = value))
        }

    var cycleEnglish: Boolean
        @Synchronized get() = catalog.cycleEnglish
        @Synchronized set(value) = publish(catalog.copy(cycleEnglish = value))

    var rememberApps: Boolean
        get() = local.getBoolean("remember", false)
        @Synchronized set(value) {
            if (value == rememberApps) return
            editor = null
            local.edit { clear(); putBoolean("remember", value) }
            changes.value++
        }

    private fun select(id: String?) {
        val old = current()
        active = id
        if (old != current()) changes.value++
    }

    @Synchronized fun activate(id: String): Boolean {
        if (catalog.resolve(id, NativeLexicons::available)?.id != id) return false
        if (rememberApps && settings.lmLearning.getValue()) {
            editor?.let { local.edit { putString("app:$it", id) } }
        }
        if (catalog.rememberLast) prefs.edit { putString("last_keyboard_profile", id) }
        select(id)
        return true
    }

    @Synchronized fun setDefault(id: String) {
        if (catalog.resolve(id, NativeLexicons::available)?.id != id) return
        val changed = active != id
        active = id
        if (catalog.rememberLast) prefs.edit { putString("last_keyboard_profile", id) }
        publish(catalog.copy(defaultId = id), force = changed)
    }

    @Synchronized fun move(id: String, by: Int) = publish(catalog.move(id, by))

    @Synchronized fun update(id: String, edit: (KeyboardProfile) -> KeyboardProfile): Boolean {
        val item = catalog.items.firstOrNull { it.id == id } ?: return false
        val changed = edit(item)
        require(changed.id == id && changed.schemaId == item.schemaId && changed.name.isNotBlank())
        return replace(id, changed)
    }

    private fun replace(id: String, next: KeyboardProfile?): Boolean {
        var result = catalog.copy(items = catalog.items.mapNotNull { if (it.id == id) next else it })
        if (next?.enabled != true || !available(next)) {
            val replacement = result.resolve(null, NativeLexicons::available)
            if (replacement == null && current() != null) return false
            if (result.defaultId == id) result = result.copy(defaultId = replacement?.id)
            if (active == id) active = null
            if (lastSelection() == id) prefs.edit { remove("last_keyboard_profile") }
        }
        publish(result)
        return true
    }

    @Synchronized fun remove(id: String): Boolean {
        if (catalog.items.none { it.id == id && it.isCopy } || !replace(id, null)) return false
        val obsolete = local.all.filter { (key, value) -> key.startsWith("app:") && value == id }
        if (obsolete.isNotEmpty()) local.edit { obsolete.keys.forEach { remove(it) } }
        return true
    }

    @Synchronized fun duplicate(id: String, name: String): String? {
        val index = catalog.items.indexOfFirst { it.id == id }
        if (index < 0 || name.isBlank()) return null
        val copy = catalog.items[index].copy(id = "copy:${UUID.randomUUID()}", name = name)
        publish(catalog.copy(items = catalog.items.toMutableList().apply { add(index + 1, copy) }))
        return copy.id
    }

    @Synchronized fun sync(schemas: List<InputMethodEntry>, initialSchema: String? = null) {
        val inputs = schemas.filter { !it.ascii && it.schemaId.isNotBlank() }.distinctBy { it.schemaId }
        val ids = inputs.mapTo(linkedSetOf()) { it.schemaId }
        val known = catalog.items.mapTo(hashSetOf()) { it.id }
        if (catalog.migrated && ids == catalog.schemas && ids.all { "rime:$it" in known }) return
        val saved = settings.schemaProfiles.getValue()
        val oldModel = !catalog.migrated && settings.inputModel.getValue().local
        val excluded = settings.modelExclusions.getValue()
        val additions = inputs.filterNot { "rime:${it.schemaId}" in known }.map { entry ->
            val id = entry.schemaId
            val name = entry.schemaName.ifBlank { id }
            val profile = InputProfile.resolve(id, name, saved)
            val eligible = LanguageBinding.eligible(id, name, saved)
            val language = if (profile == InputProfile.Other && eligible) "zh-Hans" else profile.tag
            val allow = oldModel && id !in excluded && eligible
            KeyboardProfile(id = "rime:$id", name = name, schemaId = id,
                method = if (profile == InputProfile.Numeric) "t9" else "rime",
                language = language, model = allow, rank = allow, predict = allow && settings.lmNext.getValue(),
                conversions = false, abbreviate = false, correct = false)
        }
        val initial = initialSchema?.takeIf { it in ids }?.let { "rime:$it" }
        if (!catalog.migrated && inputs.isNotEmpty()) {
            // Preserve the effective deployed grammar, including the old Smart preset.
            settings.traditionalWanxiang.setValue(InputMode.current().wanxiang)
        }
        publish(catalog.copy(schemas = ids, migrated = true).merge(additions, initial))
    }

    @Synchronized fun installed(methods: Set<String>) {
        val context = KeyboardApplication.getInstance()
        val additions = nativeMethods.filter { it in methods && NativeLexicons.available(it) }.mapIndexed { i, method ->
            KeyboardProfile("native:$method", context.getString(methodLabel(method)), method = method,
                language = nativeLanguage(method), enabled = i == 0, model = nativeLanguage(method) == "zh-Hans",
                correct = settings.lmCorrection.getValue(), predict = settings.lmNext.getValue(),
                conversions = settings.automaticConversions.getValue())
        }
        var result = catalog.copy(migrated = true).merge(additions)
        if (result.resolve(null, NativeLexicons::available) == null && additions.isNotEmpty()) {
            val first = additions.first().id
            result = result.copy(items = result.items.map { if (it.id == first) it.copy(enabled = true) else it },
                defaultId = first)
        }
        publish(result, force = true)
    }
}
