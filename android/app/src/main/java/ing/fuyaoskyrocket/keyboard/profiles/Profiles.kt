// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.profiles

import android.content.Context
import androidx.core.content.edit
import ing.fuyaoskyrocket.keyboard.KeyboardApplication
import ing.fuyaoskyrocket.keyboard.R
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

/** Only these two sets of automatic names existed before explicit rename tracking. */
private fun legacyName(method: String, name: String): Boolean = when (method) {
    "pinyin" -> name == "普通话全拼" || name == "Mandarin Pinyin"
    "flypy" -> name == "普通话小鹤双拼" || name == "Mandarin Flypy"
    "t9" -> name == "普通话九键" || name == "Mandarin T9"
    "jyutping" -> name == "粤语粤拼" || name == "Cantonese Jyutping"
    "romaji" -> name == "日语罗马音" || name == "Japanese Romaji"
    "english" -> name == "英语" || name == "English"
    else -> false
}

/** The profile ID identifies a user's setup, even when several setups use the same dictionary. */
@Serializable
internal data class KeyboardProfile(
    val id: String,
    val name: String,
    val schemaId: String = "",
    val method: String = "pinyin",
    val language: String = "zh-Hans-CN",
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
    val layout: String = if (method == "t9") "nine" else "qwerty",
    val outputScript: String = "auto",
    val namedByUser: Boolean = id.startsWith("copy:") || schemaId.isEmpty() && !legacyName(method, name),
) {
    val native get() = schemaId.isEmpty()
    val isCopy get() = id.startsWith("copy:")
    val generatedName get() = native && !isCopy && !namedByUser

    // Old releases generated one disabled T9 entry under these two localized names.
    // Keep every user edit, enabled entry and copy when T9 becomes a layout.
    fun unusedT9Template(): Boolean = id == "native:t9" && method == "t9" &&
        !namedByUser && legacyName(method, name) && language in setOf("zh-Hans", "zh-Hans-CN") &&
        this == KeyboardProfile(id, name, method = "t9", language = language, enabled = false, model = true)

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
    // Only IDs generated from installed resources need suppression. Copies are never auto-created.
    val removedTemplates: Set<String> = emptySet(),
) {
    fun available(profile: KeyboardProfile, installed: (String) -> Boolean) =
        if (profile.native) installed(profile.method) else profile.schemaId in schemas

    fun enabled(installed: (String) -> Boolean) = items.filter { it.enabled && available(it, installed) }

    private fun find(id: String?, installed: (String) -> Boolean) =
        if (id == null) null else items.firstOrNull { it.id == id && it.enabled && available(it, installed) }

    fun resolve(id: String?, installed: (String) -> Boolean): KeyboardProfile? =
        find(id, installed) ?: find(defaultId, installed) ?: items.firstOrNull { it.enabled && available(it, installed) }

    fun savedSelection(id: String?) =
        id?.takeIf { key -> rememberLast && items.any { it.id == key && it.enabled } }

    fun remembered(appId: String?, lastId: String?, installed: (String) -> Boolean): KeyboardProfile? =
        find(appId, installed) ?: resolve(lastId.takeIf { rememberLast }, installed)

    fun withDefault(id: String, installed: (String) -> Boolean): ProfileCatalog =
        if (id == defaultId || find(id, installed) == null) this else copy(defaultId = id)

    /** Never erase a customization when a package is temporarily missing or a schema is disabled. */
    fun merge(additions: List<KeyboardProfile>, initialId: String? = null): ProfileCatalog {
        val seen = items.mapTo(mutableSetOf()) { it.id }
        val combined = items + additions.filter { it.id !in removedTemplates && seen.add(it.id) }
        fun valid(id: String?) = id?.takeIf { key -> combined.any { it.id == key && it.enabled } }
        return copy(items = combined, defaultId = valid(defaultId) ?: valid(initialId)
            ?: combined.firstOrNull { it.enabled }?.id)
    }

    /** A settings-only restore may omit the corresponding dictionaries. Keep customizations
     * and the preferred ID, but never trust the saved availability of a Rime schema. */
    fun restored(deployed: (String) -> Boolean): ProfileCatalog {
        val valid = items.filter { it.id.isNotBlank() && it.name.isNotBlank() && it.id !in removedTemplates }
            .filterNot { it.unusedT9Template() }.distinctBy { it.id }.map { it.normalized() }
        return copy(items = valid, schemas = schemas.filterTo(mutableSetOf(), deployed)).merge(emptyList())
    }

    /** Reserve user, copy and schema names before choosing localized names for templates. */
    fun localized(label: (String) -> String): ProfileCatalog {
        val used = items.filterNot { it.generatedName }.mapTo(hashSetOf()) { it.name }
        return copy(items = items.map { item ->
            if (!item.generatedName) return@map item
            val method = if (item.id == "native:t9" && item.method == "pinyin" && item.layout == "nine")
                "t9" else item.method
            val name = suggestedName(label(method), used)
            used.add(name)
            if (name == item.name) item else item.copy(name = name)
        })
    }

    /** Drag offsets refer to visible rows only. Missing and disabled items keep their exact slots. */
    fun move(id: String, by: Int, installed: (String) -> Boolean = { true }): ProfileCatalog {
        val visible = enabled(installed).toMutableList()
        val from = visible.indexOfFirst { it.id == id }
        if (from < 0 || by == 0 || from + by !in visible.indices) return this
        visible.add(from + by, visible.removeAt(from))
        val ids = visible.mapTo(hashSetOf()) { it.id }
        val ordered = visible.iterator()
        return copy(items = items.map { if (it.id in ids) ordered.next() else it })
    }

    /** Disabling the last usable profile is rejected. Rejoining always appends to the switcher. */
    fun replace(id: String, next: KeyboardProfile?, installed: (String) -> Boolean): ProfileCatalog? {
        val index = items.indexOfFirst { it.id == id }
        if (index < 0) return null
        val old = items[index]
        if (next != null) {
            require(next.id == id && next.schemaId == old.schemaId && next.name.isNotBlank())
            if (!old.enabled && next.enabled && !available(next, installed)) return null
        }
        val updated = items.toMutableList()
        when {
            next == null -> updated.removeAt(index)
            !old.enabled && next.enabled -> { updated.removeAt(index); updated.add(next) }
            else -> updated[index] = next
        }
        val removed = if (next == null && !old.isCopy) removedTemplates + id else removedTemplates
        val result = copy(items = updated, removedTemplates = removed)
        val fallback = result.resolve(null, installed)
        if (fallback == null && resolve(null, installed) != null) return null
        if (updated.any { it.id == defaultId && it.enabled }) return result
        return result.copy(defaultId = fallback?.id ?: updated.firstOrNull { it.enabled }?.id)
    }

    /** A user can add a deleted template again, with fresh settings and no previous app bindings. */
    fun addTemplate(template: KeyboardProfile, installed: (String) -> Boolean): ProfileCatalog? {
        if (!available(template, installed) || template.isCopy || items.any { it.id == template.id }) return null
        return copy(removedTemplates = removedTemplates - template.id).merge(
            listOf(template.copy(name = suggestedName(template.name), enabled = true)))
    }

    fun suggestedName(name: String, used: Set<String> = items.mapTo(hashSetOf()) { it.name }): String {
        val base = name.trim()
        var candidate = base
        var number = 2
        while (candidate in used) candidate = "$base ${number++}"
        return candidate
    }

    fun appendCopy(source: KeyboardProfile, name: String, installed: (String) -> Boolean): ProfileCatalog {
        val copy = source.copy(id = "copy:${UUID.randomUUID()}", name = suggestedName(name),
            namedByUser = true, enabled = available(source, installed))
        return merge(listOf(copy))
    }
}

/** Settings and the IME share this instance. Keep the hot path free of JSON parsing and disk writes. */
internal object Profiles {
    private const val KEY = "keyboard_profiles_v1"
    private const val LAST = "last_keyboard_profile"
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
    private var schemaNames = emptyMap<String, String>()
    private var nativeNames = emptyMap<String, String>()
    private var active: String? = lastSelection()
    private var editor: String? = null

    init {
        if (catalog.items.any { it.generatedName }) refreshNames(KeyboardApplication.getInstance())
    }

    private fun titles(context: Context) = (nativeMethods + "t9").associateWith { method ->
        context.getString(if (method == "t9") R.string.profiles_t9 else methodLabel(method))
    }

    @Synchronized fun refreshNames(context: Context) {
        nativeNames = titles(context)
        val localized = catalog.localized(::nativeTitle)
        if (localized == catalog) return
        catalog = localized
        changes.value++
    }

    private fun nativeTitle(method: String): String {
        if (nativeNames.isEmpty()) nativeNames = titles(KeyboardApplication.getInstance())
        return nativeNames[method] ?: method
    }

    private fun lastSelection() = catalog.savedSelection(runCatching { prefs.getString(LAST, null) }.getOrNull())

    private fun read(): ProfileCatalog = runCatching {
        val raw = prefs.getString(KEY, null) ?: return ProfileCatalog()
        json.decodeFromString<ProfileCatalog>(raw).restored { id ->
            RimeRepository.files.hasDeployedSchema(listOf(id))
        }
    }.getOrDefault(ProfileCatalog())

    private fun publish(updated: ProfileCatalog, force: Boolean = false, last: String? = lastSelection()) {
        val next = if (updated.items == catalog.items) updated else updated.localized(::nativeTitle)
        val saved = next.savedSelection(last)
        if (next != catalog) {
            prefs.edit {
                putString(KEY, json.encodeToString(next))
                putString(LAST, saved)
            }
            catalog = next
        } else if (!force) return
        changes.value++
    }

    @Synchronized fun all() = catalog.items
    @Synchronized fun enabled() = catalog.enabled(NativeLexicons::available)
    @Synchronized fun hasResources() = catalog.schemas.isNotEmpty() || nativeMethods.any(NativeLexicons::available)
    @Synchronized fun available(profile: KeyboardProfile) = catalog.available(profile, NativeLexicons::available)
    @Synchronized fun current() = catalog.resolve(active, NativeLexicons::available)
    @Synchronized fun default() = catalog.resolve(null, NativeLexicons::available)

    /** Null is mandatory for a private or non-learning editor. Never record that application's ID. */
    @Synchronized fun forEditor(packageName: String?) {
        val next = packageName?.takeIf { it.isNotBlank() && rememberApps && settings.lmLearning.getValue() }
        if (next == editor) return
        editor = next
        if (rememberApps) {
            val appId = next?.let { local.getString("app:$it", null) }
            select(catalog.remembered(appId, lastSelection(), NativeLexicons::available)?.id)
        }
    }

    var rememberLast: Boolean
        @Synchronized get() = catalog.rememberLast
        @Synchronized set(value) {
            if (catalog.rememberLast != value) publish(catalog.copy(rememberLast = value), last = current()?.id)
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
        if (catalog.rememberLast) prefs.edit { putString(LAST, id) }
        select(id)
        return true
    }

    @Synchronized fun setDefault(id: String) {
        val next = catalog.withDefault(id, NativeLexicons::available)
        if (next == catalog) return
        // Changing the fallback is not an intentional keyboard switch. Pin the
        // old effective choice for this session if it only came from the default.
        active = current()?.id
        publish(next)
    }

    @Synchronized fun move(id: String, by: Int) = publish(catalog.move(id, by, NativeLexicons::available))

    @Synchronized fun update(id: String, edit: (KeyboardProfile) -> KeyboardProfile): Boolean {
        val item = catalog.items.firstOrNull { it.id == id } ?: return false
        return replace(id, edit(item))
    }

    private fun replace(id: String, next: KeyboardProfile?): Boolean {
        val result = catalog.replace(id, next, NativeLexicons::available) ?: return false
        if (next == null || catalog.items.first { it.id == id }.enabled != next.enabled) {
            // A disabled item from an older build may still have local app entries.
            // Never revive them on re-enable. A temporarily absent dictionary keeps them.
            if (active == id) active = null
            val obsolete = local.all.filter { (key, value) -> key.startsWith("app:") && value == id }
            if (obsolete.isNotEmpty()) local.edit { obsolete.keys.forEach { remove(it) } }
        }
        publish(result)
        return true
    }

    @Synchronized fun remove(id: String) = replace(id, null)

    @Synchronized fun suggestedName(name: String): String = catalog.suggestedName(name)

    @Synchronized fun duplicate(id: String, name: String): String? {
        val source = catalog.items.firstOrNull { it.id == id } ?: return null
        if (name.isBlank()) return null
        return appendCopy(source, name)
    }

    /** Some older templates changed method without changing ID. Always key a new setup independently. */
    @Synchronized fun addNative(method: String): String? {
        if (method !in nativeMethods || !NativeLexicons.available(method)) return null
        val template = nativeTemplate(method)
        if (catalog.items.any { it.id == template.id }) return appendCopy(template, template.name)
        return addTemplate(template)
    }

    @Synchronized fun missingNativeTemplates(): List<KeyboardProfile> = nativeMethods.filter { method ->
        NativeLexicons.available(method) && catalog.items.none { it.id == "native:$method" && it.method == method }
    }.map(::nativeTemplate)

    @Synchronized fun removedRime(): List<KeyboardProfile> = catalog.schemas.mapNotNull { id ->
        if ("rime:$id" in catalog.removedTemplates) rimeTemplate(id) else null
    }

    @Synchronized fun addRime(id: String): String? {
        if ("rime:$id" !in catalog.removedTemplates) return null
        return addTemplate(rimeTemplate(id))
    }

    private fun addTemplate(template: KeyboardProfile): String? {
        val next = catalog.addTemplate(template, NativeLexicons::available) ?: return null
        publish(next)
        return template.id
    }

    private fun appendCopy(source: KeyboardProfile, name: String): String {
        val next = catalog.appendCopy(source, name, NativeLexicons::available)
        publish(next)
        return next.items.last().id
    }

    private fun rimeTemplate(id: String, migrate: Boolean = false): KeyboardProfile {
        val name = schemaNames[id] ?: id
        val saved = if (migrate) settings.schemaProfiles.getValue() else emptyMap()
        val profile = InputProfile.resolve(id, name, saved)
        val eligible = LanguageBinding.eligible(id, name, saved)
        val language = if (profile == InputProfile.Other && eligible) "zh-Hans-CN" else profile.tag
        val allow = migrate && settings.inputModel.getValue().local &&
            id !in settings.modelExclusions.getValue() && eligible
        return KeyboardProfile(id = "rime:$id", name = name, schemaId = id, method = "rime",
            layout = if (profile == InputProfile.Numeric) "nine" else "qwerty", language = language,
            model = allow, rank = allow, predict = allow && settings.lmNext.getValue(),
            conversions = false, abbreviate = false, correct = false).normalized()
    }

    @Synchronized fun sync(schemas: List<InputMethodEntry>, initialSchema: String? = null) {
        val inputs = schemas.filter { !it.ascii && it.schemaId.isNotBlank() }.distinctBy { it.schemaId }
        val ids = inputs.mapTo(linkedSetOf()) { it.schemaId }
        val names = inputs.associate { it.schemaId to it.schemaName.ifBlank { it.schemaId } }
        val labelsChanged = names != schemaNames
        schemaNames = names
        val known = catalog.items.mapTo(hashSetOf()) { it.id } + catalog.removedTemplates
        if (!labelsChanged && catalog.migrated && ids == catalog.schemas && ids.all { "rime:$it" in known }) return
        val additions = ids.filterNot { "rime:$it" in known }.map { rimeTemplate(it, migrate = !catalog.migrated) }
        val initial = initialSchema?.takeIf { it in ids }?.let { "rime:$it" }
        if (!catalog.migrated && inputs.isNotEmpty()) {
            // Preserve the effective deployed grammar, including the old Smart preset.
            settings.traditionalWanxiang.setValue(InputMode.current().wanxiang)
        }
        publish(catalog.copy(schemas = ids, migrated = true).merge(additions, initial), force = labelsChanged)
    }

    private fun nativeTemplate(method: String): KeyboardProfile {
        val language = nativeLanguage(method)
        return KeyboardProfile("native:$method", nativeTitle(method),
            method = method, language = language, model = language == "zh-Hans-CN", namedByUser = false,
            correct = settings.lmCorrection.getValue(),
            predict = settings.lmNext.getValue(), conversions = settings.automaticConversions.getValue())
    }

    @Synchronized fun installed(methods: Collection<String>) {
        val additions = nativeMethods.filter { it in methods && NativeLexicons.available(it) }.mapIndexed { i, method ->
            nativeTemplate(method).copy(enabled = i == 0)
        }
        // A reinstall refreshes resources only. Disabled entries and deleted templates must stay out.
        publish(catalog.copy(migrated = true).merge(additions), force = true)
    }
}
