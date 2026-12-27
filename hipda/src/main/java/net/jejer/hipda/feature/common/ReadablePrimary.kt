package net.jejer.hipda.feature.common

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import net.jejer.hipda.feature.threaddetail.body.TextColorContrastAdjuster

/** 链接和小字按实际底色校准，图标与实色控件保留主题原色。 */
@Composable
internal fun ColorScheme.readablePrimaryOn(background: Color, backdrop: Color = surface): Color =
    remember(primary, background, backdrop) {
        TextColorContrastAdjuster.adjustForBackground(primary, background.compositeOver(backdrop))
    }
