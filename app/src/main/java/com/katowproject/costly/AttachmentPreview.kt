package com.katowproject.costly

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.webkit.MimeTypeMap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import com.katowproject.costly.ui.theme.Ink
import com.katowproject.costly.ui.theme.Line
import com.katowproject.costly.ui.theme.Muted
import com.katowproject.costly.ui.theme.Page
import com.katowproject.costly.ui.theme.Purple
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

internal fun attachmentMimeType(context: android.content.Context, attachment: String): String {
    val uriType = if (attachment.startsWith("/")) null else runCatching {
        context.contentResolver.getType(Uri.parse(attachment))
    }.getOrNull()
    val extension = if (attachment.startsWith("/")) {
        File(attachment).extension
    } else {
        MimeTypeMap.getFileExtensionFromUrl(Uri.parse(attachment).lastPathSegment.orEmpty())
    }
    return uriType
        ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension.lowercase())
        ?: "application/octet-stream"
}

internal fun openAttachmentExternally(context: android.content.Context, attachment: String) {
    val uri = if (attachment.startsWith("/")) {
        FileProvider.getUriForFile(context, "${context.packageName}.files", File(attachment))
    } else {
        Uri.parse(attachment)
    }
    val mime = attachmentMimeType(context, attachment)
    context.startActivity(
        android.content.Intent(android.content.Intent.ACTION_VIEW)
            .setDataAndType(uri, mime)
            .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
    )
}

@Composable
internal fun AttachmentPreviewDialog(attachment: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val strings = LocalStrings.current
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val mime = remember(attachment) { attachmentMimeType(context, attachment) }
    val maxWidthPx = with(density) { (configuration.screenWidthDp - 48).coerceAtLeast(240).dp.roundToPx() }
        .coerceAtMost(1400)
    var page by remember(attachment) { mutableStateOf(0) }
    var bitmap by remember(attachment, page) { mutableStateOf<Bitmap?>(null) }
    var pageCount by remember(attachment) { mutableStateOf(1) }
    var loadFailed by remember(attachment, page) { mutableStateOf(false) }

    LaunchedEffect(attachment, page, mime, maxWidthPx) {
        bitmap = null
        loadFailed = false
        try {
            val loaded = withContext(Dispatchers.IO) {
                if (mime == "application/pdf") {
                    val descriptor = openAttachmentDescriptor(context, attachment)
                    descriptor.use { fileDescriptor ->
                        PdfRenderer(fileDescriptor).use { renderer ->
                            val pageIndex = page.coerceIn(0, renderer.pageCount - 1)
                            renderer.openPage(pageIndex).use { pdfPage ->
                                val width = maxWidthPx
                                val height = (width.toFloat() * pdfPage.height / pdfPage.width).toInt().coerceAtLeast(1)
                                val image = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                                pdfPage.render(image, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                Triple(image, renderer.pageCount, pageIndex)
                            }
                        }
                    }
                } else {
                    val image = decodeAttachmentImage(context, attachment)
                    Triple(image, 1, 0)
                }
            }
            bitmap = loaded.first
            pageCount = loaded.second
            page = loaded.third
        } catch (_: Exception) {
            loadFailed = true
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(.96f),
            shape = RoundedCornerShape(20.dp),
            color = Page
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        strings.previewAttachment,
                        modifier = Modifier.weight(1f),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = Ink
                    )
                    IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                        Glyph("close", Modifier.size(18.dp), Muted, strings.close)
                    }
                }
                when {
                    bitmap != null -> Image(
                        bitmap = bitmap!!.asImageBitmap(),
                        contentDescription = strings.previewAttachment,
                        modifier = Modifier.fillMaxWidth().heightIn(max = 620.dp),
                        contentScale = ContentScale.Fit
                    )
                    loadFailed -> Text(strings.attachmentUnreadable, color = Muted, fontSize = 13.sp)
                    else -> CircularProgressIndicator(
                        modifier = Modifier.align(Alignment.CenterHorizontally),
                        color = Purple
                    )
                }
                if (mime == "application/pdf" && pageCount > 1) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = { page = (page - 1).coerceAtLeast(0) }, enabled = page > 0) {
                            Glyph("chevron", Modifier.size(18.dp).rotate(180f), if (page > 0) Purple else Line)
                        }
                        Text(strings.attachmentPage(page + 1, pageCount), fontSize = 12.sp, color = Muted)
                        IconButton(onClick = { page = (page + 1).coerceAtMost(pageCount - 1) }, enabled = page < pageCount - 1) {
                            Glyph("chevron", Modifier.size(18.dp), if (page < pageCount - 1) Purple else Line)
                        }
                    }
                }
            }
        }
    }
}

private fun openAttachmentDescriptor(context: android.content.Context, attachment: String): ParcelFileDescriptor {
    return if (attachment.startsWith("/")) {
        ParcelFileDescriptor.open(File(attachment), ParcelFileDescriptor.MODE_READ_ONLY)
    } else {
        context.contentResolver.openFileDescriptor(Uri.parse(attachment), "r")
            ?: error("Attachment cannot be opened")
    }
}

private fun decodeAttachmentImage(context: android.content.Context, attachment: String): Bitmap {
    fun openStream() = if (attachment.startsWith("/")) {
        File(attachment).inputStream()
    } else {
        context.contentResolver.openInputStream(Uri.parse(attachment))
    } ?: error("Attachment cannot be read")

    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    openStream().use { BitmapFactory.decodeStream(it, null, bounds) }
    require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Invalid image" }
    var sampleSize = 1
    while (bounds.outWidth / sampleSize > 2400 || bounds.outHeight / sampleSize > 3200) {
        sampleSize *= 2
    }
    val options = BitmapFactory.Options().apply { inSampleSize = sampleSize }
    return openStream().use { BitmapFactory.decodeStream(it, null, options) }
        ?: error("Image cannot be decoded")
}
