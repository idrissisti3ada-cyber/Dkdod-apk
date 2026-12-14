package com.example

import android.app.Application
import com.example.data.cloud.CloudLicenseRepository
import com.example.data.cloud.RemoteLicenseWatcher
import com.example.data.preferences.PreferencesRepository
import com.example.service.CodeCaptureEngine
import com.example.service.FloatingBrowserCoordinator
import com.example.service.ScreenOcrProcessor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class AppContainer(application: Application) {
    val preferencesRepository: PreferencesRepository by lazy {
        PreferencesRepository(application)
    }
    val captureEngine: CodeCaptureEngine by lazy {
        CodeCaptureEngine(
            appContext = application,
            preferencesRepository = preferencesRepository
        )
    }
    val cloudLicenseRepository: CloudLicenseRepository by lazy {
        CloudLicenseRepository(
            baseUrl = BuildConfig.SUPABASE_URL,
            apiKey = BuildConfig.SUPABASE_ANON_KEY
        )
    }
    val remoteLicenseWatcher: RemoteLicenseWatcher by lazy {
        RemoteLicenseWatcher(
            appContext = application,
            preferencesRepository = preferencesRepository,
            cloudLicenseRepository = cloudLicenseRepository
        )
    }
}

class MyCodeApp : Application() {
    lateinit var container: AppContainer
        private set

    private val startupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        FloatingBrowserCoordinator.ensureInitialized(this) {
            container.captureEngine.notifyConfirmed()
        }
        startupScope.launch {
            container.preferencesRepository.current()
        }
        container.remoteLicenseWatcher.start()
        ScreenOcrProcessor.warmup()
    }
}
