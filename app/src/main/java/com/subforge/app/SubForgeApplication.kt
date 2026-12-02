package com.subforge.app

import android.app.Application
import com.subforge.app.data.db.SubForgeDatabase
import com.subforge.app.data.repository.ModelManager
import com.subforge.app.data.repository.SettingsRepository
import com.subforge.app.engine.asr.SherpaOnnxAsrEngine
import com.subforge.app.engine.media.VideoExporter
import com.subforge.app.engine.pipeline.SubtitlePipelineOrchestrator
import com.subforge.app.engine.translate.SubtitleTranslator

class SubForgeApplication : Application() {

    lateinit var database: SubForgeDatabase
        private set
    lateinit var settingsRepository: SettingsRepository
        private set
    lateinit var modelManager: ModelManager
        private set
    lateinit var orchestrator: SubtitlePipelineOrchestrator
        private set

    override fun onCreate() {
        super.onCreate()
        database = SubForgeDatabase.getInstance(this)
        settingsRepository = SettingsRepository(this)
        modelManager = ModelManager(this, database.dao())
        orchestrator = SubtitlePipelineOrchestrator(
            context = this,
            dao = database.dao(),
            modelManager = modelManager,
            settingsRepository = settingsRepository,
            asrEngine = SherpaOnnxAsrEngine(),
            translator = SubtitleTranslator(),
            videoExporter = VideoExporter(this)
        )
    }
}
