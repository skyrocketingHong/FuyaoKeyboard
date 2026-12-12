// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.hyperos

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Test
import org.w3c.dom.Element

class ImeManifestTest {
    private val application = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        .parse(File("src/main/AndroidManifest.xml")).getElementsByTagName("application").item(0)

    private fun children(tag: String) = (0 until application.childNodes.length)
        .mapNotNull { application.childNodes.item(it) as? Element }
        .filter { it.tagName == tag }

    @Test fun hyperOsCanReadPrivacySupportFromApplicationMetadata() {
        val marker = children("meta-data").single {
            it.getAttribute("android:name") == "miui_privacy_input_supported"
        }
        assertEquals("false", marker.getAttribute("android:value"))
    }

    @Test fun recordingIsOptionalAndWorkerIsPrivate() {
        val permissions = application.ownerDocument.getElementsByTagName("uses-permission")
        assertEquals(1, (0 until permissions.length).count {
            (permissions.item(it) as Element).getAttribute("android:name") == "android.permission.RECORD_AUDIO"
        })
        val worker = children("service").single { it.getAttribute("android:process") == ":inference" }
        assertEquals("false", worker.getAttribute("android:exported"))
        assertEquals(0, worker.getElementsByTagName("intent-filter").length)
    }

    @Test fun voiceInputDoesNotRegisterAnotherKeyboard() {
        val ime = children("service").single {
            it.getAttribute("android:permission") == "android.permission.BIND_INPUT_METHOD"
        }
        assertEquals("org.fcitx.fcitx5.android.input.FcitxInputMethodService", ime.getAttribute("android:name"))
    }
}
