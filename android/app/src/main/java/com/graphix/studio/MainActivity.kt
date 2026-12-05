package com.graphix.studio

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.core.content.IntentCompat
import com.graphix.studio.ui.GraphixTheme
import com.graphix.studio.ui.editor.EditorScreen
import com.graphix.studio.ui.editor.EditorViewModel
import com.graphix.studio.ui.home.EngineErrorScreen
import com.graphix.studio.ui.home.HomeScreen
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {
    private val vm: EditorViewModel by viewModels()
    private var pendingUri by mutableStateOf<Uri?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) pendingUri = incomingUri(intent)
        val initError = (application as GraphixApp).engineInitError
        setContent {
            GraphixTheme {
                if (initError != null) {
                    EngineErrorScreen(initError)
                    return@GraphixTheme
                }
                val scope = rememberCoroutineScope()
                LaunchedEffect(pendingUri) {
                    pendingUri?.let { uri ->
                        pendingUri = null
                        vm.open(uri)
                    }
                }
                if (vm.hasDocument) {
                    EditorScreen(vm, onClose = { scope.launch { vm.closeDocument() } })
                } else {
                    HomeScreen(vm)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        incomingUri(intent)?.let { pendingUri = it }
    }

    private fun incomingUri(intent: Intent?): Uri? = when (intent?.action) {
        Intent.ACTION_VIEW, Intent.ACTION_EDIT -> intent.data
        Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
        else -> null
    }

    override fun onStop() {
        super.onStop()
        // Leaving the app: write a recovery copy right away (Android may kill a stopped app).
        if (vm.hasDocument && vm.dirtySinceSave) {
            kotlinx.coroutines.MainScope().launch { vm.files.autosave(vm.slot) }
        }
    }
}
