package io.github.lizhongpin167.nightwave.ui

import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lizhongpin167.nightwave.R

internal const val developerProfile = "https://github.com/liZhongpin167"

@Composable internal fun DeveloperCard() {
    val handler = LocalUriHandler.current
    val context = LocalContext.current
    val error = word(R.string.browser_error)
    Column(Modifier.widthIn(max = 490.dp).fillMaxWidth()) {
        Text(word(R.string.about_developer), Modifier.padding(start = 16.dp, top = 20.dp, bottom = 8.dp),
            fontSize = 14.sp, fontWeight = FontWeight.Medium, color = Accent)
        GlassGroup(23.dp, MaterialTheme.colorScheme.surface, PaddingValues(0.dp)) {
            Row(Modifier.fillMaxWidth().waveClick(word(R.string.about_open_profile)) {
                try {
                    handler.openUri(developerProfile)
                } catch (_: IllegalArgumentException) {
                    Toast.makeText(context, error, Toast.LENGTH_SHORT).show()
                } catch (_: SecurityException) {
                    Toast.makeText(context, error, Toast.LENGTH_SHORT).show()
                }
            }.padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Image(painterResource(R.drawable.developer_avatar), null, Modifier.size(44.dp).clip(CircleShape))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("ZhongLiJan", fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 21.sp)
                    Text(developerProfile.removePrefix("https://"), fontSize = 13.sp, lineHeight = 18.sp,
                        color = LocalContentColor.current.copy(alpha = .70f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Icon(Icons.AutoMirrored.Filled.OpenInNew, null, Modifier.size(20.dp), tint = Accent)
            }
        }
    }
}
