package app.circleselect

import android.app.Application
import app.circleselect.engine.Engines
import app.circleselect.engine.ModelManager
import app.circleselect.search.SearchPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class CircleSelectApp : Application() {
    /** Outlives screens, so a model download keeps going when you leave the page that started it. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    lateinit var models: ModelManager
        private set
    lateinit var engines: Engines
        private set
    val search by lazy { SearchPrefs(this) }

    override fun onCreate() {
        super.onCreate()
        models = ModelManager(filesDir.resolve("models"), scope)
        engines = Engines(models)
    }
}
