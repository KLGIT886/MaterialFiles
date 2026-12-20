/*
 * Copyright (c) 2019 Hai Zhang <dreaming.in.code.zh@gmail.com>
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

class FileViewSortPathSpecificLiveData(pathLiveData: LiveData<Path>) : MediatorLiveData<Boolean>() {
    private lateinit var pathViewTypeLiveData: SettingLiveData<FileViewType?>
    private lateinit var pathGridSizeLiveData: SettingLiveData<FileGridSize?>
    private lateinit var pathFolderGridSizeLiveData: SettingLiveData<FileGridSize?>
    private lateinit var pathSortOptionsLiveData: SettingLiveData<FileSortOptions?>

    private fun loadValue() {
        val value = pathViewTypeLiveData.value != null || pathGridSizeLiveData.value != null ||
            pathFolderGridSizeLiveData.value != null || pathSortOptionsLiveData.value != null
        if (this.value != value) {
            this.value = value
        }
    }

    fun putValue(value: Boolean) {
        if (value) {
            if (pathViewTypeLiveData.value == null) {
                pathViewTypeLiveData.putValue(Settings.FILE_LIST_VIEW_TYPE.valueCompat)
            }
            if (pathGridSizeLiveData.value == null) {
                pathGridSizeLiveData.putValue(Settings.FILE_LIST_GRID_SIZE.valueCompat)
            }
            if (pathFolderGridSizeLiveData.value == null) {
                pathFolderGridSizeLiveData.putValue(
                    Settings.FILE_LIST_FOLDER_GRID_SIZE.valueCompat
                )
            }
            if (pathSortOptionsLiveData.value == null) {
                pathSortOptionsLiveData.putValue(Settings.FILE_LIST_SORT_OPTIONS.valueCompat)
            }
        } else {
            if (pathViewTypeLiveData.value != null) {
                pathViewTypeLiveData.putValue(null)
            }
            if (pathGridSizeLiveData.value != null) {
                pathGridSizeLiveData.putValue(null)
            }
            if (pathFolderGridSizeLiveData.value != null) {
                pathFolderGridSizeLiveData.putValue(null)
            }
            if (pathSortOptionsLiveData.value != null) {
                pathSortOptionsLiveData.putValue(null)
            }
        }
    }

    init {
        addSource(pathLiveData) { path: Path ->
            if (this::pathViewTypeLiveData.isInitialized) {
                removeSource(pathViewTypeLiveData)
            }
            if (this::pathGridSizeLiveData.isInitialized) {
                removeSource(pathGridSizeLiveData)
            }
            if (this::pathFolderGridSizeLiveData.isInitialized) {
                removeSource(pathFolderGridSizeLiveData)
            }
            if (this::pathSortOptionsLiveData.isInitialized) {
                removeSource(pathSortOptionsLiveData)
            }
            pathViewTypeLiveData = PathSettings.getFileListViewType(path)
            pathGridSizeLiveData = PathSettings.getFileListGridSize(path)
            pathFolderGridSizeLiveData = PathSettings.getFileListFolderGridSize(path)
            pathSortOptionsLiveData = PathSettings.getFileListSortOptions(path)
            addSource(pathViewTypeLiveData) { loadValue() }
            addSource(pathGridSizeLiveData) { loadValue() }
            addSource(pathFolderGridSizeLiveData) { loadValue() }
            addSource(pathSortOptionsLiveData) { loadValue() }
        }
    }
}