package app.circleselect.engine

import app.circleselect.core.models.ModelPacks
import app.circleselect.core.ocr.OcrEngine
import app.circleselect.core.sam.SamModel

/**
 * The model sessions. Text recognition stays loaded once opened (about 15 MB) so the
 * next capture reads text right away; the cutout model (about 45 MB) is opened per
 * capture and closed with it.
 */
class Engines(private val models: ModelManager) {
    private var ocr: OcrEngine? = null

    @Synchronized
    fun ocr(): OcrEngine? {
        ocr?.let { return it }
        if (!models.isReady(ModelPacks.TEXT)) return null
        val p = ModelPacks.TEXT
        return OcrEngine(models.file(p, "det.onnx").path, models.file(p, "rec.onnx").path).also { ocr = it }
    }

    fun openSam(): SamModel? {
        if (!models.isReady(ModelPacks.CUTOUT)) return null
        val p = ModelPacks.CUTOUT
        return SamModel(models.file(p, "encoder.onnx").path, models.file(p, "decoder.onnx").path)
    }
}
