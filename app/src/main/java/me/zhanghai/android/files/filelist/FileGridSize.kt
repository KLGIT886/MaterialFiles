/*
 * Copyright (c) 2026 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filelist

/**
 * Grid thumbnail sizes modeled after the icon sizes of Windows 11 File Explorer, with the large
 * steps widened to fit phone screens.
 *
 * The preview box follows the thumbnail aspect ratio within the maximum square of the selected
 * size, so that both portrait and landscape images are shown in full without letterboxing or
 * cropping.
 */
enum class FileGridSize(
    val thumbnailSizeDp: Int,
    val thumbnailIconSizeDp: Int
) {
    SMALL(48, 24),
    MEDIUM(96, 40),
    LARGE(160, 64),
    EXTRA_LARGE(320, 112);

    companion object {
        const val ITEM_SPACING_DP = 16
    }
}