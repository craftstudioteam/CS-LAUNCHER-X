package pro.cslauncher.core

import pro.cslauncher.core.settings.*
import pro.cslauncher.core.util.CsJson
import kotlin.test.*

class VoiceGuideSettingTest {
    @Test fun voiceGuideDefaultsToFirstVisitOnlyEvenForBuild71Settings() {
        // Build 71 wrote every default ("voiceGuide": "EVERY_TAP") into settings.json; that old key is ignored now.
        val old = CsJson.decodeFromString(LauncherSettings.serializer(), """{"voiceGuide":"EVERY_TAP"}""")
        assertEquals(VoiceGuideMode.FIRST_TIME, old.voiceGuide)
        val chosen = LauncherSettings(voiceGuide = VoiceGuideMode.EVERY_TAP)
        val text = CsJson.encodeToString(LauncherSettings.serializer(), chosen)
        assertTrue("\"voiceGuideMode\"" in text)
        assertEquals(VoiceGuideMode.EVERY_TAP, CsJson.decodeFromString(LauncherSettings.serializer(), text).voiceGuide)
    }
}
