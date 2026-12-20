/*
 * Copyright (c) 2026 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filelist

import androidx.lifecycle.LiveData
import androidx.lifecycle.MediatorLiveData
import java8.nio.file.Path
import me.zhanghai.android.files.settings.SettingLiveData
import me.zhanghai.android.files.util.valueCompat

class FileGridSizeLiveData(
    pathLiveData: LiveData<Path>,
    private val defaultGridSizeLiveData: SettingLiveData<FileGridSize>,
    private val pathGridSizeLiveDataProvider: (Path) -> SettingLiveData<FileGridSize?>
) : MediatorLiveData<FileGridSize>() {
    private lateinit var pathGridSizeLiveData: SettingLiveData<FileGridSize?>

    private fun loadValue() {
        if (!this::pathGridSizeLiveData.isInitialized) {
            // Not yet initialized.
            return
        }
        val value = pathGridSizeLiveData.value ?: defaultGridSizeLiveData.valueCompat
        if (this.value != value) {
            this.value = value
        }
    }

    fun putValue(value: FileGridSize) {
        if (pathGridSizeLiveData.value != null) {
            pathGridSizeLiveData.putValue(value)
        } else {
            defaultGridSizeLiveData.putValue(value)
        }
    }

    init {
        addSource(defaultGridSizeLiveData) { loadValue() }
        addSource(pathLiveData) { path: Path ->
            if (this::pathGridSizeLiveData.isInitialized) {
                removeSource(pathGridSizeLiveData)
            }
            pathGridSizeLiveData = pathGridSizeLiveDataProvider(path)
            addSource(pathGridSizeLiveData) { loadValue() }
        }
    }
}