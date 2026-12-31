package com.morfpix.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.morfpix.app.BatchItem
import com.morfpix.app.BatchItemStatus
import com.morfpix.app.FileUtils
import com.morfpix.app.R
import java.util.Locale
import kotlin.math.abs

@Composable
fun BatchQueueView(
    items: List<BatchItem>,
    isConverting: Boolean,
    currentIndex: Int,
    onAddMore: () -> Unit,
    onRemove: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val doneItems = items.mapNotNull { it.output }
    val totalSaved = doneItems.sumOf { it.meta.savedBytes }

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.batch_title, items.size),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    if (isConverting && currentIndex > 0) {
                        Text(
                            text = stringResource(R.string.batch_progress, currentIndex, items.size),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    } else if (doneItems.isNotEmpty()) {
                        val deltaLabel = if (totalSaved >= 0) {
                            "−${FileUtils.formatBytes(totalSaved)}"
                        } else {
                            "+${FileUtils.formatBytes(abs(totalSaved))}"
                        }
                        Text(
                            text = stringResource(R.string.batch_done, doneItems.size, deltaLabel),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                TextButton(
                    onClick = onAddMore,
                    enabled = !isConverting,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_add),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = stringResource(R.string.action_add_more),
                        modifier = Modifier.padding(start = 4.dp),
                    )
                }
            }

            items.forEach { item ->
                BatchItemRow(
                    item = item,
                    canRemove = !isConverting,
                    onRemove = { onRemove(item.id) },
                )
            }
        }
    }
}

@Composable
private fun BatchItemRow(
    item: BatchItem,
    canRemove: Boolean,
    onRemove: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val bitmap = item.input.preview
            if (bitmap != null) {
                val img = remember(bitmap) { bitmap.asImageBitmap() }
                Image(
                    bitmap = img,
                    contentDescription = stringResource(R.string.cd_batch_thumb, item.input.name),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(10.dp)),
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_photo),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.input.name,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val statusText = when (item.status) {
                    BatchItemStatus.PENDING -> "${FileUtils.formatBytes(item.input.sizeBytes)} · ${stringResource(R.string.batch_status_pending)}"
                    BatchItemStatus.WORKING -> stringResource(R.string.batch_status_working)
                    BatchItemStatus.ERROR -> item.error ?: stringResource(R.string.error_conversion_failed)
                    BatchItemStatus.DONE -> {
                        val out = item.output
                        if (out != null) {
                            val pct = String.format(Locale.US, "%.0f", abs(out.meta.savedPercent))
                            val sign = if (out.meta.savedBytes >= 0) "−" else "+"
                            "${FileUtils.formatBytes(out.meta.inputSizeBytes)} → ${FileUtils.formatBytes(out.meta.outputSizeBytes)} ($sign$pct%)"
                        } else {
                            stringResource(R.string.batch_status_done)
                        }
                    }
                }
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (item.status == BatchItemStatus.ERROR) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            when (item.status) {
                BatchItemStatus.WORKING -> CircularProgressIndicator(
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(22.dp),
                )
                BatchItemStatus.DONE -> Icon(
                    painter = painterResource(R.drawable.ic_check),
                    contentDescription = stringResource(R.string.batch_status_done),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                else -> Unit
            }

            if (canRemove) {
                IconButton(
                    onClick = onRemove,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_close),
                        contentDescription = stringResource(R.string.action_remove),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}
