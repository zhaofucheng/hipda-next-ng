package net.jejer.hipda.feature.settings

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.size.Size
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.jejer.hipda.R
import net.jejer.hipda.feature.common.currentHiImageLoader
import net.jejer.hipda.feature.threaddetail.body.TextColorContrastAdjuster
import net.jejer.hipda.feature.imageviewer.requiresLegacyStoragePermission
import net.jejer.hipda.feature.imageviewer.savePictureToGallery
import net.jejer.hipda.ui.designsystem.HiShapeTokens

internal suspend fun saveSupportCode(context: Context): Boolean = withContext(Dispatchers.IO) {
    savePictureToGallery(context, "HiPDA_WeChat_${System.currentTimeMillis()}.jpg", "image/jpeg") {
        context.resources.openRawResource(R.drawable.wechat_support)
    }
}

@Composable
internal fun SupportDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    val accent = remember(colors.primary, colors.surfaceContainerHigh) {
        TextColorContrastAdjuster.adjustForBackground(colors.primary, colors.surfaceContainerHigh)
    }
    var saving by remember { mutableStateOf(false) }
    var hint by remember { mutableIntStateOf(R.string.settings_support_hint) }
    fun save() {
        if (saving) return
        saving = true
        scope.launch {
            try {
                hint = if (saveSupportCode(context)) R.string.settings_support_saved else R.string.image_viewer_save_failed
            } finally {
                saving = false
            }
        }
    }
    val permission = if (requiresLegacyStoragePermission() && LocalActivityResultRegistryOwner.current != null) {
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) save() else hint = R.string.image_viewer_save_failed
        }
    } else null
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = HiShapeTokens.Large,
        title = { Text(stringResource(R.string.settings_support)) },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(stringResource(R.string.settings_support_message), style = MaterialTheme.typography.bodyMedium)
                // 原始微信卡片的码心在 (576, 420) / 1152。只在展示时放大码区，保存仍使用完整原件。
                AsyncImage(
                    model = remember(context) {
                        ImageRequest.Builder(context).data(R.drawable.wechat_support).size(Size.ORIGINAL).build()
                    },
                    imageLoader = currentHiImageLoader(),
                    contentDescription = stringResource(R.string.settings_support_code),
                    modifier = Modifier.size(208.dp).clipToBounds().background(Color.White).graphicsLayer {
                        scaleX = 2f
                        scaleY = 2f
                        translationY = size.height * (2f * (576f - 420f) / 1152f)
                    },
                )
                Text(stringResource(hint), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
            }
        },
        dismissButton = {
            TextButton(onClick = {
                if (requiresLegacyStoragePermission() &&
                    ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
                ) {
                    if (permission != null) permission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    else hint = R.string.image_viewer_save_failed
                } else save()
            }, enabled = !saving) { Text(stringResource(R.string.settings_support_save), color = accent) }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.settings_action_close), color = accent) } },
    )
}
