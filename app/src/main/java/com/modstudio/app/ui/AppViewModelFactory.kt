package com.modstudio.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.modstudio.app.AppContainer
import com.modstudio.app.ui.apk.ApkManagerViewModel
import com.modstudio.app.ui.editor.AssistantViewModel
import com.modstudio.app.ui.editor.EditorViewModel
import com.modstudio.app.ui.mod.ModViewModel
import com.modstudio.app.ui.mod.PatchLabViewModel
import com.modstudio.app.ui.settings.SettingsViewModel
import com.modstudio.app.ui.studio.StudioViewModel

class AppViewModelFactory(private val container: AppContainer) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = when {
        modelClass.isAssignableFrom(ApkManagerViewModel::class.java) -> ApkManagerViewModel(container)
        modelClass.isAssignableFrom(EditorViewModel::class.java) -> EditorViewModel(container)
        modelClass.isAssignableFrom(AssistantViewModel::class.java) -> AssistantViewModel(container)
        modelClass.isAssignableFrom(StudioViewModel::class.java) -> StudioViewModel(container)
        modelClass.isAssignableFrom(SettingsViewModel::class.java) -> SettingsViewModel(container)
        modelClass.isAssignableFrom(ModViewModel::class.java) -> ModViewModel(container)
        modelClass.isAssignableFrom(PatchLabViewModel::class.java) -> PatchLabViewModel(container)
        else -> throw IllegalArgumentException("ViewModel không được hỗ trợ: ${modelClass.name}")
    } as T
}
