/*
 * Copyright (c) 2026 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filelist

import androidx.lifecycle.LiveData
import androidx.lifecycle.MediatorLiveData
import java8.nio.file.Path
import me.zhanghai.android.files.settings.PathSettings
import me.zhanghai.android.files.settings.SettingLiveData
import me.zhanghai.android.files.settings.Settings
import me.zhanghai.android.files.util.valueCompat

class FileGridSizeLiveData(pathLiveData: LiveData<Path>) : MediatorLiveData<FileGridSize>() {
    private lateinit var pathGridSizeLiveData: SettingLiveData<FileGridSize?>

    private fun loadValue() {
        if (!this::pathGridSizeLiveData.isInitialized) {
            // Not yet initialized.
            return
        }
        val value = pathGridSizeLiveData.value ?: Settings.FILE_LIST_GRID_SIZE.valueCompat
        if (this.value != value) {
            this.value = value
        }
    }

    fun putValue(value: FileGridSize) {
        if (pathGridSizeLiveData.value != null) {
            pathGridSizeLiveData.putValue(value)
        } else {
            Settings.FILE_LIST_GRID_SIZE.putValue(value)
        }
    }

    init {
        addSource(Settings.FILE_LIST_GRID_SIZE) { loadValue() }
        addSource(pathLiveData) { path: Path ->
            if (this::pathGridSizeLiveData.isInitialized) {
                removeSource(pathGridSizeLiveData)
            }
            pathGridSizeLiveData = PathSettings.getFileListGridSize(path)
            addSource(pathGridSizeLiveData) { loadValue() }
        }
    }
}