package com.xnotes.platform

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import com.xnotes.EditorActivity
import com.xnotes.R
import com.xnotes.ui.IncomingNoteIntent

/**
 * Publishes dynamic launcher shortcuts (long-press the app icon, pin to the home screen, or bind
 * from compatible launchers/shortcut tools) using [Context.getPackageName] so every build variant
 * and switched icon alias resolves cleanly without hardcoded package IDs.
 */
object AppShortcuts {

    private const val ID_NEW_NOTE = "new_note"
    private const val ID_CAMERA_NOTE = "camera_note"
    private const val ID_TEXT_NOTE = "text_note"

    fun publish(context: Context) {
        val app = context.applicationContext
        val manager = app.getSystemService(ShortcutManager::class.java) ?: return
        val pkg = app.packageName
        val editorClass = EditorActivity::class.java.name

        fun editorIntent(action: String, stylus: Boolean? = null): Intent = Intent(action).apply {
            setClassName(pkg, editorClass)
            if (stylus != null) putExtra(IncomingNoteIntent.EXTRA_USE_STYLUS_MODE, stylus)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }

        val shortcuts = listOf(
            ShortcutInfo.Builder(app, ID_NEW_NOTE)
                .setShortLabel(app.getString(R.string.shortcut_new_note_short))
                .setLongLabel(app.getString(R.string.shortcut_new_note_long))
                .setIcon(Icon.createWithResource(app, R.drawable.ic_shortcut_new_note))
                .setIntent(editorIntent(IncomingNoteIntent.ACTION_CREATE_NOTE, stylus = true))
                .setRank(0)
                .build(),
            ShortcutInfo.Builder(app, ID_CAMERA_NOTE)
                .setShortLabel(app.getString(R.string.shortcut_camera_note_short))
                .setLongLabel(app.getString(R.string.shortcut_camera_note_long))
                .setIcon(Icon.createWithResource(app, R.drawable.ic_shortcut_camera))
                .setIntent(editorIntent(IncomingNoteIntent.ACTION_CAMERA_NOTE))
                .setRank(1)
                .build(),
            ShortcutInfo.Builder(app, ID_TEXT_NOTE)
                .setShortLabel(app.getString(R.string.shortcut_text_note_short))
                .setLongLabel(app.getString(R.string.shortcut_text_note_long))
                .setIcon(Icon.createWithResource(app, R.drawable.ic_shortcut_text_note))
                .setIntent(editorIntent(IncomingNoteIntent.ACTION_CREATE_NOTE, stylus = false))
                .setRank(2)
                .build(),
        )
        runCatching { manager.dynamicShortcuts = shortcuts }
    }
}
