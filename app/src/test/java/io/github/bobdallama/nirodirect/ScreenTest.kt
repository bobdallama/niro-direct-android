package io.github.bobdallama.nirodirect

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h1500dp-xhdpi")
class ScreenTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val sent = mutableListOf<Command>()
    private val actions = Actions(run = { sent += it })

    private fun shot(name: String) {
        rule.waitForIdle()
        val view = rule.activity.window.decorView
        val picture = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { view.draw(Canvas(picture)) }
        File("build/shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun home() {
        rule.setContent { NiroApp(UiState(Screen.HOME, car = demoCar(), demo = true), actions, dark = true) }
        shot("home_dark")
        rule.onNodeWithText("73%").assertExists()
        rule.onNodeWithContentDescription("Unlock, Lock").performClick()
        assertEquals(listOf(Command.UNLOCK), sent)
        rule.onNodeWithContentDescription("Start, Climate").performClick()
        assertEquals("asks before starting climate", 1, sent.size)
        rule.onNodeWithText("Start climate at 72°F?").assertExists()
        rule.onNode(hasText("Start") and hasAnyAncestor(isDialog())).performClick()
        assertEquals(Command.CLIMATE_ON, sent.last())
    }

    @Test fun homeLight() { rule.setContent { NiroApp(UiState(Screen.HOME, car = demoCar().copy(locked = false, charging = true, pluggedIn = true, chargeKw = 7.2, open = listOf("Trunk"), battery12v = 48)), actions, dark = false) }; shot("home_light") }

    @Test fun busyBlocksCommands() {
        rule.setContent { NiroApp(UiState(Screen.HOME, car = demoCar(), busy = true, message = "Locking…"), actions, dark = true) }
        rule.onNodeWithContentDescription("Unlock, Lock").assertIsNotEnabled()
        rule.onNodeWithContentDescription("Start, Climate").assertIsNotEnabled()
    }

    @Test fun unknownDataShowsNoFalseLock() {
        rule.setContent { NiroApp(UiState(Screen.HOME), actions, dark = true) }
        rule.onNodeWithContentDescription("Unlock, Lock").assertIsNotEnabled()
        rule.onNodeWithText("Locked").assertDoesNotExist()
    }

    @Test fun signIn() {
        rule.setContent { NiroApp(UiState(Screen.SIGN_IN), actions, dark = true) }
        rule.onNodeWithText("Sign in").assertIsNotEnabled()
        rule.onNodeWithContentDescription("Niro Direct").assertExists()
        shot("sign_in")
    }

    @Test fun canadaIsMetric() {
        rule.setContent { NiroApp(UiState(Screen.HOME, Region.CANADA, car = demoCar(km = true)), actions, dark = true) }
        shot("canada_home")
        rule.onNodeWithText("349 km range").assertExists()
        rule.onNodeWithText("32,412 km").assertExists()
        rule.onNodeWithContentDescription("Unlock, Lock").performClick(); assertEquals(listOf(Command.UNLOCK), sent)
        rule.onNodeWithContentDescription("Start, Climate").performClick()
        rule.onNodeWithText("Start climate at 22°C?").assertExists()
    }

    @Test fun canadaAsksForThePin() {
        var typed = ""
        rule.setContent { NiroApp(UiState(Screen.HOME, Region.CANADA, car = demoCar(km = true), pinFor = Command.UNLOCK), Actions(enterPin = { typed = it }), dark = true) }
        shot("canada_pin")
        rule.onNodeWithText("Continue").assertIsNotEnabled()
        rule.onNodeWithContentDescription("Unlock, Lock").assertDoesNotExist()
        rule.onNodeWithText("PIN").performTextInput("12a34")
        rule.onNodeWithText("Continue").performClick()
        assertEquals("1234", typed)
    }

    @Test fun canadaSignIn() {
        rule.setContent { NiroApp(UiState(Screen.SIGN_IN, Region.CANADA), actions, dark = true) }
        shot("canada_sign_in")
    }

    @Test fun canadaSendsTheCodeByEmailOnly() {
        rule.setContent { NiroApp(UiState(Screen.SEND_CODE, Region.CANADA, code = SignIn.NeedsCode("", "x", "", "a***")), actions, dark = true) }
        rule.onNodeWithText("Email a***").assertExists()
        rule.onNodeWithText("Text message", substring = true).assertDoesNotExist()
    }
}
