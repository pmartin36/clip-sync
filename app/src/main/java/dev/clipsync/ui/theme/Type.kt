package dev.clipsync.ui.theme

import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import dev.clipsync.R

/** Orbitron SemiBold, used only for the CLIP SYNC wordmark. */
@OptIn(ExperimentalTextApi::class)
val WordmarkFont = FontFamily(
    Font(R.font.orbitron, FontWeight.SemiBold, variationSettings = FontVariation.Settings(FontVariation.weight(600))),
)
