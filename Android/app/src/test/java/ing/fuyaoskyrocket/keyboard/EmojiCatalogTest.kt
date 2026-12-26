// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.data.emoji.EmojiCatalog
import ing.fuyaoskyrocket.keyboard.input.picker.EmojiKeywords
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class EmojiCatalogTest {
    private val baseline = listOf("😀", "👩‍💻", "🐼", "🍏", "🚀", "🎯", "🎸", "#️⃣", "🇨🇳").map { arrayOf(it) }
    private val release = """
        # emoji-test.txt
        # Version: 19.0
        # group: Smileys & Emotion
        1F600 ; fully-qualified # 😀 E1.0
        1F601 ; fully-qualified # 😁 E0.6 beaming face with smiling eyes
        # group: People & Body
        1F469 200D 1F4BB ; fully-qualified # 👩‍💻 E4.0
        1F469 1F3FF 200D 1F4BB ; fully-qualified # 👩🏿‍💻 E4.0
        # group: Component
        1F3FF ; component # 🏿 E1.0
        # group: Animals & Nature
        1F43C ; fully-qualified # 🐼 E1.0
        # group: Food & Drink
        1F34F ; fully-qualified # 🍏 E1.0
        # group: Travel & Places
        1F680 ; fully-qualified # 🚀 E1.0
        # group: Activities
        1F3AF ; fully-qualified # 🎯 E1.0
        # group: Objects
        1F3B8 ; fully-qualified # 🎸 E1.0
        # group: Symbols
        0023 FE0F 20E3 ; fully-qualified # #️⃣ E1.0
        0023 20E3 ; unqualified # #⃣ E1.0
        # group: Flags
        1F1E8 1F1F3 ; fully-qualified # 🇨🇳 E1.0
        # fully-qualified : 11
        #EOF
    """.trimIndent()

    @Test fun preservesSequencesAndKeepsToneVariantsOffTheGrid() {
        val parsed = EmojiCatalog.parse(release.encodeToByteArray(), baseline)
        assertEquals("19.0", parsed.version)
        assertEquals(listOf("😁"), EmojiKeywords(emptySequence()).search("beam", parsed.groups.first().toList(), parsed.names))
        assertEquals(10, parsed.size)
        assertEquals(listOf("😀", "😁"), parsed.groups.first().toList())
        assertEquals("👩‍💻", parsed.groups[1].single())
        assertEquals("👩🏿‍💻", parsed.tones["👩‍💻"]?.get("🏿"))
        assertEquals("#️⃣", parsed.groups[7].single())
        assertEquals("🇨🇳", parsed.groups.last().single())
    }

    @Test fun rejectsDowngradesIncompleteOrTamperedData() {
        listOf(
            release.replace("19.0", "17.0"),
            release.removeSuffix("#EOF"),
            release.replace("1F601", "1F600"),
            release.replace("1F601", "000A").replace("😁", "\n"),
            release.replace("1F601", "202E").replace("😁", "\u202E"),
            release.replace("1F601", "D800"),
            release.replace("Flags", "Not a category"),
            release.replace(": 11", ": 12"),
            release.replace("1F600 ; fully-qualified # 😀", "1F604 ; fully-qualified # 😄")
        ).forEach {
            assertThrows(IllegalArgumentException::class.java) {
                EmojiCatalog.parse(it.encodeToByteArray(), baseline)
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            EmojiCatalog.parse(release.encodeToByteArray(), baseline, minimum = "19.1")
        }
    }

    @Test fun boundsTheStreamEvenWithoutAContentLength() {
        assertThrows(IllegalArgumentException::class.java) {
            EmojiCatalog.readBounded(ByteArray(EmojiCatalog.BYTE_LIMIT + 1).inputStream())
        }
        assertThrows(IllegalStateException::class.java) {
            EmojiCatalog.readBounded(release.byteInputStream()) { error("timeout") }
        }
    }
}
