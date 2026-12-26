package ai.valen.openskydive

import ai.valen.openskydive.agent.ActionParser
import ai.valen.openskydive.agent.AppRegistry
import ai.valen.openskydive.model.AgentAction
import ai.valen.openskydive.network.VisionClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionParserTest {
    @Test
    fun parsesFencedJsonAndScalesCoordinates() {
        val raw = """
            ```json
            {"actions":[{"name":"click","x":500,"y":250},{"name":"type","text":"Sunset"}]}
            ```
        """.trimIndent()
        val parsed = ActionParser.parse(raw)
        assertEquals(2, parsed.size)
        val tap = parsed[0] as AgentAction.Tap
        assertEquals(500, tap.x)
        assertEquals(250, tap.y)
        assertEquals(540f, ActionParser.toScreenPx(tap.x, 1080), 0.1f)
        assertEquals(600f, ActionParser.toScreenPx(tap.y, 2400), 0.1f)
    }

    @Test
    fun parsesMobileOpenAppAndSettingsActions() {
        val raw = """{"actions":[{"name":"openApp","app":"WhatsApp"},{"name":"openSettings","panel":"wifi"}]}"""
        val parsed = ActionParser.parse(raw)
        assertEquals(2, parsed.size)
        assertEquals("WhatsApp", (parsed[0] as AgentAction.OpenApp).app)
        assertEquals("wifi", (parsed[1] as AgentAction.OpenSettings).panel)
    }

    @Test
    fun matchesLocalAppAndNavigationShortcuts() {
        val openWa = AppRegistry.tryLocalShortcut("Open WhatsApp") as AppRegistry.LocalShortcut.App
        assertEquals("WhatsApp", openWa.name)
        assertNull(AppRegistry.tryLocalShortcut("Open WhatsApp and message Mom"))
        val home = AppRegistry.tryLocalShortcut("go home") as AppRegistry.LocalShortcut.Key
        assertEquals("home", home.key)
    }

    @Test
    fun normalizesPixelCoordinatesAndHandlesAliases() {
        val raw = """{"actions":[{"name":"tap","x":360,"y":1200},{"name":"scroll","dy":0},{"name":"swipe","x":500,"y":1550,"x2":500,"y2":300}]}"""
        val parsed = ActionParser.parse(raw, screenWidth = 720, screenHeight = 1600)
        assertEquals(3, parsed.size)
        val tap = parsed[0] as AgentAction.Tap
        assertEquals(500, tap.x)
        assertEquals(750, tap.y)
        val scroll = parsed[1] as AgentAction.Scroll
        assertEquals(480, scroll.dy)
        val drag = parsed[2] as AgentAction.Drag
        assertTrue(drag.y in 900..1000)
    }

    @Test
    fun repairsMissingClosingBracketAndAcceptsLongPrompt() {
        val longText = "Build a complete app. ".repeat(35).trim()
        val broken = """{"actions":[{"name":"type","text":"$longText"}"""
        val parsed = ActionParser.parse(broken)
        assertEquals(1, parsed.size)
        assertEquals(longText, (parsed[0] as AgentAction.TypeText).text)
    }

    @Test(expected = IllegalStateException::class)
    fun guideOnlyBlocksInteractiveActions() {
        ActionParser.parse("""{"actions":[{"name":"click","x":100,"y":100}]}""", guideOnly = true)
    }

    @Test
    fun resolvesVersionedAndRootEndpoints() {
        assertEquals(
            "https://integrate.api.nvidia.com/v1/chat/completions",
            VisionClient.resolveChatEndpoint("https://integrate.api.nvidia.com/v1")
        )
        assertEquals(
            "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions",
            VisionClient.resolveChatEndpoint("https://generativelanguage.googleapis.com/v1beta/openai")
        )
        assertTrue(
            VisionClient.resolveChatEndpoint("http://127.0.0.1:11434").endsWith("/v1/chat/completions")
        )
        assertEquals(
            "https://integrate.api.nvidia.com/v1/models",
            VisionClient.resolveModelsEndpoint("https://integrate.api.nvidia.com/v1")
        )
        assertEquals(
            "https://openrouter.ai/api/v1/models",
            VisionClient.resolveModelsEndpoint("https://openrouter.ai/api/v1")
        )
    }

    @Test
    fun stripsReasoningThinkBlocksBeforeParsingJson() {
        val raw = "<think>Maybe {\"bad\":true} first</think>\n{\"actions\":[{\"name\":\"done\",\"text\":\"Finished\"}]}"
        val parsed = ActionParser.parse(raw)
        assertEquals(1, parsed.size)
        assertEquals("Finished", (parsed[0] as AgentAction.Done).text)
    }
}
