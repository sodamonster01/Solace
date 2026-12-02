package com.vaehl.solace

import android.app.Application

class SolaceApplication : Application() {

    lateinit var db: SolaceDatabase
        private set

    lateinit var modelManager: ModelManager
        private set

    lateinit var engine: SolaceEngine
        private set

    lateinit var voice: VoiceEngine
        private set

    lateinit var vault: ObsidianVaultBridge
        private set

    lateinit var embedder: SemanticEmbedder
        private set

    lateinit var paintEngine: PaintEngine
        private set

    lateinit var webSearch: WebSearchEngine
        private set

    lateinit var knowledgeBase: KnowledgeBase
        private set

    lateinit var telemetry: TelemetryMonitor
        private set

    override fun onCreate() {
        super.onCreate()
        db = SolaceDatabase(applicationContext)
        modelManager = ModelManager(applicationContext)
        engine = SolaceEngine(applicationContext)
        voice = VoiceEngine(applicationContext)
        vault = ObsidianVaultBridge(applicationContext)
        embedder = SemanticEmbedder(applicationContext)
        paintEngine = PaintEngine(applicationContext)
        webSearch = WebSearchEngine()
        knowledgeBase = KnowledgeBase(applicationContext)
        telemetry = TelemetryMonitor(applicationContext)
    }
}
