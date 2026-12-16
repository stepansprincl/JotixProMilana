package com.jottix.app

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jottix.app.ui.gallery.GalleryScreen
import com.jottix.app.ui.studio.StudioScreen
import com.jottix.app.ui.studio.StudioViewModel
import com.jottix.app.ui.theme.JottixTheme
import com.jottix.app.ui.theme.isDarkStudioTheme

class MainActivity : ComponentActivity() {

    private val studioViewModel: StudioViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            val uiState by studioViewModel.uiState.collectAsStateWithLifecycle()
            val darkTheme = isDarkStudioTheme(uiState.settings.themeMode)

            LaunchedEffect(darkTheme) {
                enableEdgeToEdge(
                    statusBarStyle = if (darkTheme) {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    },
                    navigationBarStyle = if (darkTheme) {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    },
                )
            }

            JottixTheme(themeMode = uiState.settings.themeMode) {
                if (uiState.activeProject == null) {
                    GalleryScreen(
                        projects = uiState.projects,
                        themeMode = uiState.settings.themeMode,
                        onToggleTheme = { studioViewModel.toggleThemeMode() },
                        onOpenProject = { studioViewModel.openProject(it) },
                        onCreateProject = { title, w, h, dpi, bgColor, bgVisible ->
                            studioViewModel.createAndOpenProject(title, w, h, dpi, bgColor, bgVisible)
                        },
                        onRenameProject = { id, newTitle -> studioViewModel.renameProject(id, newTitle) },
                        onDuplicateProject = { studioViewModel.duplicateProject(it) },
                        onDeleteProject = { studioViewModel.deleteProject(it) },
                    )
                } else {
                    StudioScreen(
                        uiState = uiState,
                        viewModel = studioViewModel,
                    )
                }
            }
        }
    }

    override fun onPause() {
        super.onPause()
        studioViewModel.saveNowIfDirty(silent = true)
    }
}
