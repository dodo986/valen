/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.profile

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import app.valen.ui.theme.LocalLowEndDevice
import app.valen.ui.theme.LocalReducedMotion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import valen.ui.generated.resources.Res

/**
 * A profile picture or banner, as something to draw. A GIF moves — every frame, at its own
 * timing — and anything else is a still image; null while there is no picture. The painter
 * redraws whoever draws it as the frames change, so the television's tube plays a GIF too.
 */
@Composable
expect fun rememberPicturePainter(uri: String?): Painter?

/** Decodes an animated GIF already held in memory and plays it when [animate] is true. */
@Composable
internal expect fun rememberGifBytesPainter(
    key: Any,
    bytes: ByteArray?,
    maxEdge: Int = 560,
    animate: Boolean = true,
): Painter?

/** Loads a bundled Compose Resource GIF (e.g. `files/nav_preview_sidebar.gif`) and plays it. */
@Composable
internal fun rememberResourceGifPainter(
    resourcePath: String,
    maxEdge: Int = 560,
    animate: Boolean = true,
): Painter? {
    val reduced = LocalReducedMotion.current
    val lowEnd = LocalLowEndDevice.current
    val bytes by produceState<ByteArray?>(null, resourcePath) {
        value = withContext(Dispatchers.IO) {
            runCatching { Res.readBytes(resourcePath) }.getOrNull()
        }
    }
    return rememberGifBytesPainter(
        key = resourcePath,
        bytes = bytes,
        maxEdge = maxEdge,
        animate = animate && !reduced && !lowEnd,
    )
}

/** A profile picture filling [modifier]'s bounds, cropped to fill, moving if it is a GIF. */
@Composable
fun PictureImage(uri: String?, modifier: Modifier = Modifier, contentDescription: String? = null) {
    val painter = rememberPicturePainter(uri) ?: return
    Image(painter = painter, contentDescription = contentDescription, contentScale = ContentScale.Crop, modifier = modifier)
}

/** Whether a stored picture is an animation to decode frame by frame. */
internal fun isGif(uri: String): Boolean = uri.substringBefore('?').endsWith(".gif", ignoreCase = true)

/** Deletes Valen's own copy of a picture that is being removed; a picture elsewhere is never touched. */
internal fun forgetPicture(uri: String?) {
    if (uri == null || !uri.startsWith("file:")) return
    runCatching {
        val file = java.io.File(java.net.URI(uri))
        if (file.parentFile?.name == "profile") file.delete()
    }
}
