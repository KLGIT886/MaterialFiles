/*
 * Copyright (c) 2026 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.video

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.View
import androidx.core.view.WindowCompat
import androidx.fragment.app.commit
import java8.nio.file.Path
import me.zhanghai.android.files.app.AppActivity
import me.zhanghai.android.files.file.MimeType
import me.zhanghai.android.files.file.fileProviderUri
import me.zhanghai.android.files.util.extraPath
import me.zhanghai.android.files.util.putArgs

class VideoPlayerActivity : AppActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT

        // Calls ensureSubDecor().
        findViewById<View>(android.R.id.content)
        if (savedInstanceState == null) {
            val fragment = VideoPlayerFragment()
                .putArgs(VideoPlayerFragment.Args(intent))
            supportFragmentManager.commit { add(android.R.id.content, fragment) }
        }
    }

    companion object {
        fun createIntent(context: Context, path: Path, mimeType: MimeType): Intent =
            Intent(context, VideoPlayerActivity::class.java)
                .setAction(Intent.ACTION_VIEW)
                .setDataAndType(path.fileProviderUri, mimeType.value)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                .apply { extraPath = path }
    }
}