package com.jarvis.assistant.ui.components

import android.content.ActivityNotFoundException
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.core.net.toUri
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.assistant.model.ConversationMessage
import com.jarvis.assistant.model.MessageSender
import com.jarvis.assistant.ui.theme.Cyan
import com.jarvis.assistant.ui.theme.Muted
import com.jarvis.assistant.ui.theme.Panel
import java.net.URI
import java.net.URISyntaxException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class ParsedMessageContent(
    val answer: String,
    val sources: List<SourceLink>,
)

private data class SourceLink(
    val title: String,
    val url: String,
)

private fun splitSources(text: String): ParsedMessageContent {
    val lines = text.lines()
    val sourceStart = lines.indexOf("Sources:")
    if (sourceStart < 0) return ParsedMessageContent(text, emptyList())

    val sources = lines.drop(sourceStart + 1).mapNotNull { line ->
        if (!line.startsWith("Source: ")) return@mapNotNull null
        val separator = line.lastIndexOf(" | ")
        if (separator <= "Source: ".length) return@mapNotNull null
        val title = line.substring("Source: ".length, separator).trim()
        val url = line.substring(separator + 3).trim()
        val uri = try {
            URI(url)
        } catch (_: URISyntaxException) {
            return@mapNotNull null
        }
        if (title.isBlank() || !uri.scheme.equals("https", ignoreCase = true) ||
            uri.host.isNullOrBlank() || uri.userInfo != null
        ) {
            return@mapNotNull null
        }
        SourceLink(title, url)
    }
    return ParsedMessageContent(
        answer = lines.take(sourceStart).joinToString("\n").trim(),
        sources = sources,
    )
}

@Composable
fun ConversationBubble(message: ConversationMessage) {
    val isUser = message.sender == MessageSender.USER
    val context = LocalContext.current
    val content = remember(message.text) { splitSources(message.text) }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.88f)
                .background(
                    color = if (isUser) Color(0xFF12364A) else Panel,
                    shape = RoundedCornerShape(
                        topStart = 16.dp,
                        topEnd = 16.dp,
                        bottomEnd = if (isUser) 4.dp else 16.dp,
                        bottomStart = if (isUser) 16.dp else 4.dp,
                    ),
                )
                .padding(horizontal = 14.dp, vertical = 11.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                if (isUser) "YOU" else "FRIDAY",
                color = if (isUser) Cyan else Color(0xFF81AFFF),
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.4.sp,
            )
            Text(content.answer, color = Color(0xFFEAF4FF), fontSize = 14.sp, lineHeight = 20.sp)
            if (content.sources.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF0B1421), RoundedCornerShape(12.dp))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Text(
                        "SOURCES",
                        color = Cyan,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.2.sp,
                    )
                    content.sources.forEach { source ->
                        val sourceUri = source.url.toUri()
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    try {
                                        context.startActivity(
                                            Intent(Intent.ACTION_VIEW, sourceUri),
                                        )
                                    } catch (_: ActivityNotFoundException) {
                                        Toast.makeText(
                                            context,
                                            "No browser is available to open this source.",
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                    }
                                }
                                .padding(vertical = 3.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                source.title,
                                color = Color(0xFFB7D9FF),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                sourceUri.host.orEmpty(),
                                color = Muted,
                                fontSize = 10.sp,
                            )
                        }
                    }
                }
            }
            Text(
                SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(message.timestamp)),
                color = Muted,
                fontSize = 10.sp,
            )
        }
    }
}
