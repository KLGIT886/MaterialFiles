/*
 * Copyright (c) 2019 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 */

package me.zhanghai.android.files.settings

import androidx.core.content.res.ResourcesCompat
import java8.nio.file.Path
import me.zhanghai.android.files.R
import me.zhanghai.android.files.filelist.FileGridSize
import me.zhanghai.android.files.filelist.FileSortOptions
import me.zhanghai.android.files.filelist.FileViewType

object PathSettings {
    private const val NAME_SUFFIX = "path"

    @Suppress("UNCHECKED_CAST")
    fun getFileListViewType(path: Path): SettingLiveData<FileViewType?> =
        EnumSettingLiveData(
            NAME_SUFFIX, R.string.pref_key_file_list_view_type, path.toString(),
            ResourcesCompat.ID_NULL, FileViewType::class.java
        ) as SettingLiveData<FileViewType?>

    @Suppress("UNCHECKED_CAST")
    fun getFileListGridSize(path: Path): SettingLiveData<FileGridSize?> =
        EnumSettingLiveData(
            NAME_SUFFIX, R.string.pref_key_file_list_grid_size, path.toString(),
            ResourcesCompat.ID_NULL, FileGridSize::class.java
        ) as SettingLiveData<FileGridSize?>

    @Suppress("UNCHECKED_CAST")
    fun getFileListFolderGridSize(path: Path): SettingLiveData<FileGridSize?> =
        EnumSettingLiveData(
            NAME_SUFFIX, R.string.pref_key_file_list_folder_grid_size, path.toString(),
            ResourcesCompat.ID_NULL, FileGridSize::class.java
        ) as SettingLiveData<FileGridSize?>

    fun getFileListSortOptions(path: Path): SettingLiveData<FileSortOptions?> =
        ParcelValueSettingLiveData(
            NAME_SUFFIX, R.string.pref_key_file_list_sort_options, path.toString(), null
        )
}
