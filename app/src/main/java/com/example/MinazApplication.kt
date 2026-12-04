package com.example

import android.app.Application
import com.example.ai.AiErrorAnalyzer
import com.example.core.database.MinazDatabase
import com.example.data.repository.MinazRepository
import com.example.domain.validator.EnvironmentValidator
import com.example.engine.BuildOrchestrator
import com.example.feature.apkdelivery.SigningManager
import com.example.feature.projectimport.ProjectImporter
import com.example.feature.projectscan.ProjectScanner
import com.example.feature.requirements.RequirementsAnalyzer
import com.example.toolchain.ToolchainManager

class AppContainer(application: Application) {
    val database: MinazDatabase by lazy { MinazDatabase.getInstance(application) }
    val repository: MinazRepository by lazy { MinazRepository(application, database) }
    val projectImporter: ProjectImporter by lazy { ProjectImporter(application, repository) }
    val projectScanner: ProjectScanner by lazy { ProjectScanner() }
    val requirementsAnalyzer: RequirementsAnalyzer by lazy { RequirementsAnalyzer() }
    val toolchainManager: ToolchainManager by lazy { ToolchainManager(application, repository) }
    val environmentValidator: EnvironmentValidator by lazy { EnvironmentValidator(application) }
    val buildOrchestrator: BuildOrchestrator by lazy { BuildOrchestrator(application, repository) }
    val aiErrorAnalyzer: AiErrorAnalyzer by lazy { AiErrorAnalyzer() }
    val signingManager: SigningManager by lazy { SigningManager(application) }
}

/**
 * Application class holding lazy dependency container.
 * App Check initialization is intentionally NOT performed here — it runs in MainActivity.onCreate()
 * with the launch Intent so debug tokens are preserved.
 */
class MinazApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
