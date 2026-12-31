package com.morfpix.app.ui

import android.content.res.Configuration
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.morfpix.app.CustomPreset
import com.morfpix.app.EncodeOptions
import com.morfpix.app.MorfpixUiState
import com.morfpix.app.OutputFormat
import com.morfpix.app.SelectedInput
import com.morfpix.app.ui.theme.MorfpixTheme
import java.io.File

private fun sampleInput() = SelectedInput(
    name = "vacation_sunset_photo.jpg",
    file = File("/tmp/sample.jpg"),
    format = "jpeg",
    width = 4032,
    height = 3024,
    animated = false,
    sizeBytes = 4_250_000L,
    preview = null,
)

@Preview(name = "Empty - Light", showBackground = true, widthDp = 360, heightDp = 760)
@Composable
private fun EmptyLightPreview() {
    MorfpixTheme(darkTheme = false, dynamicColor = false) {
        Surface {
            EmptyHeroView(
                isLoading = false,
                onPickPhoto = {},
                onPickMultiple = {},
                onBrowseFiles = {},
                onPaste = {},
            )
        }
    }
}

@Preview(
    name = "Empty - AMOLED Dark",
    showBackground = true,
    widthDp = 360,
    heightDp = 760,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun EmptyAmoledPreview() {
    MorfpixTheme(darkTheme = true, amoled = true, dynamicColor = false) {
        Surface {
            EmptyHeroView(
                isLoading = false,
                onPickPhoto = {},
                onPickMultiple = {},
                onBrowseFiles = {},
                onPaste = {},
            )
        }
    }
}

@Preview(name = "ControlDeck - Compact 360dp", showBackground = true, widthDp = 360)
@Preview(name = "ControlDeck - Large Font 1.5x", showBackground = true, widthDp = 360, fontScale = 1.5f)
@Composable
private fun ControlDeckPreview() {
    val state = MorfpixUiState(
        input = sampleInput(),
        options = EncodeOptions(format = OutputFormat.AVIF, quality = 62, width = 1920, height = 1080),
        predictedDims = 1920 to 1440,
        customPresets = listOf(
            CustomPreset("1", "Discord", EncodeOptions(format = OutputFormat.WEBP, quality = 70)),
        ),
        hasUndo = true,
    )
    MorfpixTheme(darkTheme = false, dynamicColor = false) {
        Surface {
            Column(modifier = Modifier.padding(16.dp)) {
                ControlDeck(
                    state = state,
                    input = state.input,
                    onPresetSelected = {},
                    onCustomPresetSelected = {},
                    onCustomPresetDelete = {},
                    onFormatSelected = {},
                    onQualityPreview = {},
                    onQualityCommit = {},
                    onQualityStep = {},
                    onUndo = {},
                    onOpenSheet = {},
                    onClearResizeWithUndo = {},
                )
            }
        }
    }
}

@Preview(name = "PreviewStage - Animated Metadata", showBackground = true, widthDp = 380)
@Composable
private fun PreviewStageAnimatedPreview() {
    val input = sampleInput().copy(name = "reaction.gif", format = "gif", animated = true)
    MorfpixTheme(darkTheme = true, dynamicColor = false) {
        Surface {
            Column(modifier = Modifier.padding(16.dp)) {
                PreviewStage(
                    input = input,
                    output = null,
                    viewMode = 0,
                    onViewModeChanged = {},
                    hapticsEnabled = false,
                )
            }
        }
    }
}
