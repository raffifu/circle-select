package app.circleselect.engine

import app.circleselect.core.models.ModelDownloader
import app.circleselect.core.models.ModelPack
import app.circleselect.core.models.ModelPacks
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

sealed interface ModelState {
    data object Missing : ModelState
    data class Downloading(val done: Long, val total: Long) : ModelState
    data object Ready : ModelState
    data object Failed : ModelState
}

/** Keeps track of the two model packs and downloads them on request, one job per pack. */
class ModelManager(val root: File, private val scope: CoroutineScope) {
    private val states = mapOf(
        ModelPacks.TEXT.id to MutableStateFlow(initial(ModelPacks.TEXT)),
        ModelPacks.CUTOUT.id to MutableStateFlow(initial(ModelPacks.CUTOUT)),
    )
    private val jobs = HashMap<String, Job>()

    val text: StateFlow<ModelState> get() = state(ModelPacks.TEXT)
    val cutout: StateFlow<ModelState> get() = state(ModelPacks.CUTOUT)

    fun state(pack: ModelPack): StateFlow<ModelState> = states.getValue(pack.id).asStateFlow()

    fun isReady(pack: ModelPack) = pack.isReady(root)

    fun file(pack: ModelPack, name: String): File = pack.file(root, name)

    @Synchronized
    fun download(pack: ModelPack) {
        if (jobs[pack.id]?.isActive == true) return
        val flow = states.getValue(pack.id)
        jobs[pack.id] = scope.launch {
            flow.value = ModelState.Downloading(0, pack.downloadBytes)
            flow.value = try {
                ModelDownloader.download(pack, root, { done, total -> flow.value = ModelState.Downloading(done, total) })
                ModelState.Ready
            } catch (e: Exception) {
                android.util.Log.w("CircleSelect", "download of ${pack.id} failed", e)
                ModelState.Failed
            }
        }
    }

    private fun initial(pack: ModelPack): ModelState = if (pack.isReady(root)) ModelState.Ready else ModelState.Missing
}
