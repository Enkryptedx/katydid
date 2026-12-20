package com.katydid.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.sp

/**
 * Katydid V1 — Stage 1.
 *
 * One screen, one banner. No map, no location, no data collection.
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                StatusBanner()
            }
        }
    }
}

/** Full-screen green banner reading "Clear". */
@Composable
fun StatusBanner() {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ClearGreen),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "Clear",
            color = Color.White,
            fontSize = 72.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
        )
    }
}

private val ClearGreen = Color(0xFF1B8E3C)

@Preview(showBackground = true)
@Composable
private fun StatusBannerPreview() {
    MaterialTheme {
        StatusBanner()
    }
}
