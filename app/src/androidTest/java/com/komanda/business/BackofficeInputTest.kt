package com.komanda.business

import android.text.InputType
import android.view.inputmethod.EditorInfo
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.atomic.AtomicReference

class BackofficeInputTest {
    @get:Rule val compose = createComposeRule()

    @Test fun loginRequestsEmailWithoutAutocorrectAndNextFocusesPassword() {
        val editor = AtomicReference<EditorInfo>()
        compose.setContent {
            InterceptPlatformTextInput(interceptor = { request, _ ->
                val info = EditorInfo()
                val connection = request.createInputConnection(info)
                try {
                    editor.set(info)
                    awaitCancellation()
                } finally {
                    connection.closeConnection()
                }
            }) {
                BackofficeFlow(
                    tenant = "Local", server = "https://example.org", verify = { _, _ -> null },
                    onServerChange = {}, onLogout = {}, onBack = {}, printers = {}
                )
            }
        }
        val login = compose.onNode(hasSetTextAction() and hasText("Usuario o correo del personal"))
        login.performClick()
        compose.waitUntil { editor.get() != null }
        val type = editor.get().inputType
        assertEquals(InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, type and InputType.TYPE_MASK_VARIATION)
        assertEquals(0, type and InputType.TYPE_TEXT_FLAG_AUTO_CORRECT)
        login.performTextInput("ana.lopez+pos@example.org")
        login.assertTextContains("ana.lopez+pos@example.org").performImeAction()
        compose.onNode(hasSetTextAction() and hasText("Contraseña")).assertIsFocused()
    }
}
