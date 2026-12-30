package com.xnotes.platform

import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.widget.Toast

/**
 * Reliable image clipboard bridge:
 * - Stores copied images in-memory for instant pasting into Ask AI prompts
 * - Also checks Android's system ClipboardManager for image URIs copied from other apps
 */
object ImageClipboard {
    @Volatile
    private var cachedBitmap: Bitmap? = null

    fun copy(context: Context, bitmap: Bitmap) {
        cachedBitmap = bitmap.copy(Bitmap.Config.ARGB_8888, false)
        Toast.makeText(context, "Image copied — tap Paste Image in AI chat", Toast.LENGTH_SHORT).show()
    }

    fun hasImage(context: Context): Boolean {
        if (cachedBitmap != null) return true
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return false
        val clip = cm.primaryClip ?: return false
        if (clip.itemCount <= 0) return false
        val uri = clip.getItemAt(0)?.uri ?: return false
        val mime = context.contentResolver.getType(uri).orEmpty()
        return mime.startsWith("image/")
    }

    fun paste(context: Context): Bitmap? {
        cachedBitmap?.let { return it }
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
        val clip = cm.primaryClip ?: return null
        if (clip.itemCount <= 0) return null
        val uri = clip.getItemAt(0)?.uri ?: return null
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
        }.getOrNull()
    }
}
