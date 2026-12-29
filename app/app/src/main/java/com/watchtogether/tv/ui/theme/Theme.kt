package com.watchtogether.tv.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.watchtogether.tv.R

private val WatchTogetherColors = darkColorScheme(
    primary = Color(0xFF38BDF8),
    onPrimary = Color(0xFF082F49),
    secondary = Color(0xFFA78BFA),
    background = Color(0xFF0B0F19),
    surface = Color(0xFF131A2A),
    surfaceVariant = Color(0xFF1E293B),
    onBackground = Color(0xFFF8FAFC),
    onSurface = Color(0xFFF1F5F9),
    onSurfaceVariant = Color(0xFFCBD5E1),
    error = Color(0xFFF87171)
)

private val AppBackdropBrush = Brush.radialGradient(
    colors = listOf(
        Color(0xFF162447),
        Color(0xFF0D1424),
        Color(0xFF060911)
    )
)

@Composable
fun WatchTogetherTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = WatchTogetherColors
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = Color.Transparent,
            contentColor = MaterialTheme.colorScheme.onBackground
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(AppBackdropBrush)
            ) {
                AsyncImage(
                    model = R.drawable.default_backdrop,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xFF060911).copy(alpha = 0.62f))
                )
                content()
            }
        }
    }
}

private val FocusedButtonBg = Color(0xFF16A34A)

@Composable
fun TvButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    colors: ButtonColors = ButtonDefaults.buttonColors(),
    content: @Composable RowScope.() -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    Button(
        onClick = onClick,
        modifier = modifier
            .scale(if (focused) 1.07f else 1f)
            .onFocusChanged { focused = it.isFocused },
        colors = if (focused) {
            ButtonDefaults.buttonColors(
                containerColor = FocusedButtonBg,
                contentColor = Color.White
            )
        } else {
            colors
        },
        border = if (focused) BorderStroke(3.dp, Color.White) else null,
        content = content
    )
}

@Composable
fun TvOutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    OutlinedButton(
        onClick = onClick,
        modifier = modifier
            .scale(if (focused) 1.07f else 1f)
            .onFocusChanged { focused = it.isFocused },
        colors = if (focused) {
            ButtonDefaults.outlinedButtonColors(
                containerColor = FocusedButtonBg,
                contentColor = Color.White
            )
        } else {
            ButtonDefaults.outlinedButtonColors()
        },
        border = if (focused) {
            BorderStroke(3.dp, Color.White)
        } else {
            BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
        },
        content = content
    )
}
