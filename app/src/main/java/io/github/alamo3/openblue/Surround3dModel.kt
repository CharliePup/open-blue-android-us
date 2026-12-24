package io.github.alamo3.openblue

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.alamo3.openblue.data.SecureStore
import io.github.alamo3.openblue.data.SvmShot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.put

/** The 3D view built from the surround photos. */
class Surround3dModel(
    private val app: Application,
    private val store: SecureStore,
    private val online: Boolean,
    private val scope: CoroutineScope,
    private val say: (String) -> Unit,
) {
    // ------------------------------------------------------- 3D surroundings

    class SurroundResult(val glb: ByteArray, val vehicles: List<io.github.alamo3.openblue.svm3d.Vehicle>)
    data class SurroundState(
        val stage: String? = null,
        val progress: Float = 0f,
        val error: String? = null,
        val needsDownload: Boolean = false,
        val downloadBytes: Long = 0,
        val scene: SurroundResult? = null,
    )

    var surround by mutableStateOf(SurroundState())
        private set
    private var surroundShot: SvmShot? = null
    private var surroundJob: Job? = null
    private val modelStore by lazy { io.github.alamo3.openblue.svm3d.ModelStore(java.io.File(app.filesDir, "models")) }
    // v7: + a full panorama (pano.jpg) for generating a 3D world.
    private fun surroundCache(shot: SvmShot) = java.io.File(app.filesDir, "svm3d/v7_${shot.utcTime ?: "latest"}")

    /** Picks which set of photos the 3D view is for. */
    fun openSurround3d(shot: SvmShot) {
        if (surroundShot !== shot) {
            surroundJob?.cancel()
            surroundShot = shot
            surround = SurroundState()
        }
    }

    /** Loads the saved 3D scene, or builds it (asking to download the models first if needed). */
    fun prepareSurround3d() {
        val shot = surroundShot ?: return
        if (surround.scene != null || surroundJob?.isActive == true) return
        if (!online) return
        surroundJob = scope.launch {
            val cached = withContext(Dispatchers.IO) { runCatching { loadSurround(surroundCache(shot)) }.getOrNull() }
            if (cached != null) {
                surround = SurroundState(scene = cached)
                return@launch
            }
            if (!modelStore.ready) {
                surround = SurroundState(needsDownload = true, downloadBytes = modelStore.missingBytes)
                return@launch
            }
            buildSurround(shot)
        }
    }

    fun downloadSurroundModels() {
        val shot = surroundShot ?: return
        surroundJob?.cancel()
        surroundJob = scope.launch {
            surround = SurroundState(stage = "Downloading the models", progress = 0f)
            try {
                withContext(Dispatchers.IO) {
                    modelStore.download { f -> scope.launch { surround = surround.copy(progress = f * 0.99f) } }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                surround = SurroundState(needsDownload = true, downloadBytes = modelStore.missingBytes, error = "Download failed: ${e.message}")
                say("Couldn't download the 3D models. Check your connection and try again.")
                return@launch
            }
            buildSurround(shot)
        }
    }

    private suspend fun buildSurround(shot: SvmShot) {
        surround = SurroundState(stage = "Reading the photos", progress = 0f)
        try {
            val result = withContext(Dispatchers.Default) {
                val cams = mapOf(
                    "Front" to io.github.alamo3.openblue.svm3d.SvmCalibration.FRONT,
                    "Rear" to io.github.alamo3.openblue.svm3d.SvmCalibration.REAR,
                    "Left" to io.github.alamo3.openblue.svm3d.SvmCalibration.LEFT,
                    "Right" to io.github.alamo3.openblue.svm3d.SvmCalibration.RIGHT,
                )
                val frames = shot.views().mapNotNull { (name, bmp) ->
                    val cam = cams[name] ?: return@mapNotNull null
                    val px = IntArray(bmp.width * bmp.height)
                    bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
                    for (i in px.indices) px[i] = px[i] and 0xFFFFFF
                    io.github.alamo3.openblue.svm3d.Fisheye(cam, bmp.width, bmp.height, px)
                }
                if (frames.size < 4) error("These photos don't have all four camera views.")
                if (frames.any { it.width != io.github.alamo3.openblue.svm3d.SvmCalibration.FRAME_WIDTH || it.height != io.github.alamo3.openblue.svm3d.SvmCalibration.FRAME_HEIGHT }) {
                    error("These photos are a different size from the ones the cameras were calibrated with.")
                }
                val depth = io.github.alamo3.openblue.svm3d.OnnxDepth(modelStore.file(io.github.alamo3.openblue.svm3d.ModelStore.DEPTH))
                val detector = runCatching { io.github.alamo3.openblue.svm3d.OnnxVehicles(modelStore.file(io.github.alamo3.openblue.svm3d.ModelStore.DETECTOR)) }.getOrNull()
                val scene = try {
                    io.github.alamo3.openblue.svm3d.SurroundBuilder.run(frames, depth, detector) { stage, f ->
                        scope.launch { surround = surround.copy(stage = stage, progress = f * 0.8f) }
                    }
                } finally {
                    depth.close(); detector?.close()
                }
                // Paint in the floor and the far surroundings no camera saw (one model at a time, to
                // stay within memory).
                var ground = scene.ground
                var backdrop: io.github.alamo3.openblue.svm3d.Backdrop? = null
                val lama = if (modelStore.has(io.github.alamo3.openblue.svm3d.ModelStore.INPAINT)) {
                    runCatching { io.github.alamo3.openblue.svm3d.OnnxInpaint(modelStore.file(io.github.alamo3.openblue.svm3d.ModelStore.INPAINT)) }
                        .onFailure { android.util.Log.w("OpenBlue", "Inpainting model unavailable", it) }.getOrNull()
                } else null
                try {
                    if (lama != null) {
                        scope.launch { surround = surround.copy(stage = "Painting in the floor the cameras couldn't see", progress = 0.8f) }
                        runCatching {
                            io.github.alamo3.openblue.svm3d.FloorFill.fill(scene, lama) { f ->
                                scope.launch { surround = surround.copy(progress = 0.8f + 0.1f * f) }
                            }
                        }.onSuccess { ground = it }.onFailure { android.util.Log.w("OpenBlue", "Floor fill failed; keeping the plain fill", it) }
                    }
                    scope.launch { surround = surround.copy(stage = "Stitching the far surroundings", progress = 0.9f) }
                    backdrop = runCatching {
                        io.github.alamo3.openblue.svm3d.Backdrop.build(frames, scene.backdropBlocked, lama) { f ->
                            scope.launch { surround = surround.copy(progress = 0.9f + 0.08f * f) }
                        }
                    }.onFailure { android.util.Log.w("OpenBlue", "Backdrop failed", it) }.getOrNull()
                } finally {
                    lama?.close()
                }
                val n = scene.groundSize
                val argb = IntArray(n * n) { ground[it] or (0xFF shl 24) }
                val bmp = Bitmap.createBitmap(argb, n, n, Bitmap.Config.ARGB_8888)
                val jpeg = java.io.ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, 88, it) }.toByteArray()
                val backdropJpeg = backdrop?.let { bd ->
                    val bb = Bitmap.createBitmap(IntArray(bd.rgb.size) { bd.rgb[it] or (0xFF shl 24) }, bd.width, bd.height, Bitmap.Config.ARGB_8888)
                    java.io.ByteArrayOutputStream().also { bb.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
                }
                val glb = io.github.alamo3.openblue.svm3d.SceneGlb.write(scene, jpeg, backdropImage = backdropJpeg)
                val res = SurroundResult(glb, scene.vehicles)
                runCatching { saveSurround(surroundCache(shot), res) }
                // The whole surroundings as one 360° picture, for World Labs (only sent if asked).
                backdrop?.let { bd ->
                    runCatching {
                        val pano = io.github.alamo3.openblue.svm3d.Panorama.compose(frames, bd, ground, scene.groundSize, scene.groundExtent)
                        val pb = Bitmap.createBitmap(IntArray(pano.size) { pano[it] or (0xFF shl 24) }, io.github.alamo3.openblue.svm3d.Panorama.WIDTH, io.github.alamo3.openblue.svm3d.Panorama.HEIGHT, Bitmap.Config.ARGB_8888)
                        java.io.FileOutputStream(panoFile(shot)).use { pb.compress(Bitmap.CompressFormat.JPEG, 90, it) }
                    }.onFailure { android.util.Log.w("OpenBlue", "Panorama failed", it) }
                }
                res
            }
            surround = SurroundState(scene = result)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            android.util.Log.e("OpenBlue", "3D build failed", e)
            surround = SurroundState(stage = "Couldn't build the 3D view", error = e.message ?: e.javaClass.simpleName)
        } catch (e: OutOfMemoryError) {
            surround = SurroundState(stage = "Couldn't build the 3D view", error = "The phone ran out of memory.")
        }
    }

    private fun saveSurround(base: java.io.File, r: SurroundResult) {
        base.parentFile?.mkdirs()
        base.parentFile?.listFiles { f -> !f.name.startsWith("v7_") }?.forEach { it.delete() }  // older formats
        java.io.File(base.path + ".glb").writeBytes(r.glb)
        java.io.File(base.path + ".txt").writeText(r.vehicles.joinToString("\n") { "${it.x} ${it.y} ${it.heading} ${it.length} ${it.height} ${it.kind}" })
    }

    private fun loadSurround(base: java.io.File): SurroundResult? {
        val g = java.io.File(base.path + ".glb"); val t = java.io.File(base.path + ".txt")
        if (!g.exists() || !t.exists()) return null
        val vs = t.readLines().filter { it.isNotBlank() }.map { l ->
            val p = l.split(" ")
            io.github.alamo3.openblue.svm3d.Vehicle(p[0].toDouble(), p[1].toDouble(), p[2].toDouble(), p[3].toDouble(), p[4].toDouble(), p[5])
        }
        return SurroundResult(g.readBytes(), vs)
    }

    // ------------------------------------------------------- 3D world from World Labs (experiment)

    private fun panoFile(shot: SvmShot) = java.io.File(surroundCache(shot).path + ".pano.jpg")
    private fun worldKey(shot: SvmShot) = surroundCache(shot).name

    var worldLabsKeySet by mutableStateOf(online && store.worldLabsKey != null)
        private set

    fun changeWorldLabsKey(key: String?) {
        if (!online) return
        store.worldLabsKey = key
        worldLabsKeySet = store.worldLabsKey != null
    }

    /** The generation for the photos in the 3D view, if one was asked for. */
    var worldJob by mutableStateOf<io.github.alamo3.openblue.work.WorldJob?>(null)
        private set

    /** True when the 3D view's photos have a panorama to send. */
    val canMakeWorld: Boolean get() = surroundShot?.let { online && panoFile(it).exists() } == true

    fun refreshWorldJob() {
        val shot = surroundShot ?: return
        if (!online) return
        worldJob = io.github.alamo3.openblue.work.WorldJobs.get(app, worldKey(shot))
    }

    /** Sends the panorama to World Labs (billed to the user's key) and follows it in the background. */
    fun makeWorld() {
        val shot = surroundShot ?: return
        if (!online || store.worldLabsKey == null) return
        val f = panoFile(shot)
        if (!f.exists()) { say("Open the 3D view once more so it can make the panorama."); return }
        val key = worldKey(shot)
        val job = io.github.alamo3.openblue.work.WorldJob("sending")
        io.github.alamo3.openblue.work.WorldJobs.put(app, key, job)
        worldJob = job
        io.github.alamo3.openblue.work.WorldWorker.enqueue(app, key, f.path)
    }

    /** Screenshots: a world being generated, or ready. */
    fun showDemoWorld(job: io.github.alamo3.openblue.work.WorldJob?, keySet: Boolean = true) {
        worldJob = job
        worldLabsKeySet = keySet
    }

    /** Fills the 3D screen's states for screenshots: [stage] null = the download offer. */
    fun showDemoSurround(stage: String?) {
        surround = if (stage == null) SurroundState(needsDownload = true, downloadBytes = io.github.alamo3.openblue.svm3d.ModelStore.TOTAL_BYTES) else SurroundState(stage = stage, progress = 0.42f)
    }
}
