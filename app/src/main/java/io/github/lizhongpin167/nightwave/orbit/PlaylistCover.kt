package io.github.lizhongpin167.nightwave.orbit

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.core.graphics.drawable.toBitmap
import coil.imageLoader
import coil.request.CachePolicy
import coil.request.ImageRequest
import java.io.ByteArrayOutputStream
import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Re-encode a picked image, stripping EXIF. The 256 KB limit applies to the encoded request.
internal suspend fun playlistCover(context: Context, uri: Uri) = withContext(Dispatchers.IO) {
    require(uri.scheme=="content")
    val request=ImageRequest.Builder(context).data(uri).size(640)
        .memoryCachePolicy(CachePolicy.DISABLED).diskCachePolicy(CachePolicy.DISABLED)
        .allowHardware(false).build()
    val image=context.imageLoader.execute(request).drawable?.toBitmap()
        ?: throw PlaylistProblem("图片无法读取，请重新选择")
    val side=minOf(image.width,image.height)
    val square=Bitmap.createBitmap(image,(image.width-side)/2,(image.height-side)/2,side,side)
    val bytes=ByteArrayOutputStream()
    for(quality in listOf(90,78,65,50,36)) {
        bytes.reset()
        if(square.compress(Bitmap.CompressFormat.JPEG,quality,bytes) && bytes.size()<=192000)
            return@withContext Base64.getEncoder().encodeToString(bytes.toByteArray())
    }
    throw PlaylistProblem("封面过大，请换一张图片")
}
