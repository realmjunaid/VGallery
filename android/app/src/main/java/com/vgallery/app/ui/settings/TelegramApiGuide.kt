package com.vgallery.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vgallery.app.ui.theme.TextButton
import com.vgallery.app.ui.theme.TextMuted
import com.vgallery.app.ui.theme.TextPrimary
import com.vgallery.app.ui.theme.Violet400

private val STEPS = listOf(
    "Open my.telegram.org and enter your phone number with the country code (+880…).",
    "Telegram sends a code to your Telegram app, not by SMS. Enter it on the site.",
    "Tap \"API development tools\".",
    "First time only: set App title to VGallery Drive, pick any short name (letters and " +
        "numbers, 5–32), choose Android, then tap \"Create application\".",
    "Copy \"App api_id\" and \"App api_hash\".",
    "Paste them in the two boxes above and tap Save.",
    "Sign in below with your phone number, the Telegram code, and your two-step password " +
        "if you have one.",
)

/** Step-by-step help for getting api_id and api_hash. Open until a key has been saved. */
@Composable
fun TelegramApiGuide(hasKey: Boolean) {
    var toggled by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val open = toggled ?: !hasKey
    val uriHandler = LocalUriHandler.current

    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        TextButton(onClick = { toggled = !open }) {
            Text(if (open) "Hide guide" else "How to get api_id and api_hash", color = Violet400)
        }
        if (open) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                STEPS.forEachIndexed { index, step ->
                    Row {
                        Text(
                            text = "${index + 1}.",
                            color = Violet400,
                            fontSize = 12.sp,
                            modifier = Modifier.width(20.dp),
                        )
                        Text(text = step, color = TextPrimary, fontSize = 12.sp, lineHeight = 17.sp)
                    }
                }
                Text(
                    text = "If the site only shows \"ERROR\", turn off your VPN or try another " +
                        "browser. Keep api_hash private.",
                    color = TextMuted,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                )
            }
            TextButton(onClick = { uriHandler.openUri("https://my.telegram.org") }) {
                Text("Open my.telegram.org", color = Violet400)
            }
        }
    }
}
