package os.rovian.defender.privacy

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.FaceDetector
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.util.Range
import android.util.Size
import android.view.Surface
import androidx.core.content.ContextCompat

/**
 * Looks for a second face near your screen with the front camera, a few times a second, and says when someone else is
 * looking: two faces in two of the last three checks. Frames stay in memory for the check and are dropped straight
 * after: nothing is saved or sent anywhere. Uses Android's own face finder, so it works offline on Android 8 and up.
 *
 * The camera closes when [stop] is called, when another app takes it (it opens again once that app lets go), and
 * whenever Privacy Screen turns off.
 */
class OnlookerWatch(
    private val ctx: Context,
    /** Called on the main thread: true when someone else is looking, false once they've gone. */
    private val onOnlooker: (Boolean) -> Unit,
    /** The screen's current rotation in degrees (0, 90, 180, 270), to stand faces upright before looking. */
    private val displayDegrees: () -> Int,
) {
    private val cm = ctx.getSystemService(CameraManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var thread: HandlerThread? = null
    private var bg: Handler? = null
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    private var cameraId: String? = null
    private var sensorDegrees = 270
    private var running = false
    private var waitingForCamera = false
    private var lastCheck = 0L
    private val recent = ArrayDeque<Boolean>()
    @Volatile private var onlooker = false
    private var checks = 0

    val isRunning get() = running

    fun hasPermission() = ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private val availability = object : CameraManager.AvailabilityCallback() {
        override fun onCameraAvailable(id: String) {
            if (id == cameraId && waitingForCamera && running) { waitingForCamera = false; main.postDelayed({ if (running) open() }, 800) }
        }
    }

    /** Starts watching. Does nothing without the camera permission or a front camera. */
    fun start() {
        if (running || !hasPermission()) return
        val id = frontCamera() ?: return
        cameraId = id
        running = true
        thread = HandlerThread("onlooker-watch").also { it.start(); bg = Handler(it.looper) }
        runCatching { cm.registerAvailabilityCallback(availability, main) }
        open()
    }

    /** Stops watching and lets go of the camera. */
    fun stop() {
        if (!running) return
        running = false
        waitingForCamera = false
        runCatching { cm.unregisterAvailabilityCallback(availability) }
        closeCamera()
        thread?.quitSafely(); thread = null; bg = null
        synchronized(recent) { recent.clear() }
        if (onlooker) { onlooker = false; onOnlooker(false) }
    }

    private fun frontCamera(): String? = runCatching {
        cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT }
    }.getOrNull()

    @SuppressLint("MissingPermission")
    private fun open() {
        val id = cameraId ?: return; val h = bg ?: return
        if (!hasPermission()) { stop(); return }
        val chars = runCatching { cm.getCameraCharacteristics(id) }.getOrNull() ?: return
        sensorDegrees = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 270
        val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return
        val size = smallest(map.getOutputSizes(ImageFormat.YUV_420_888) ?: return) ?: return
        val fps = chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)?.minByOrNull { it.upper * 100 + it.lower }
        val r = ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 2)
        reader = r
        r.setOnImageAvailableListener({ ir -> onFrame(ir) }, h)
        try {
            cm.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(d: CameraDevice) {
                    if (!running) { d.close(); return }
                    device = d
                    @Suppress("DEPRECATION")
                    d.createCaptureSession(listOf(r.surface), object : CameraCaptureSession.StateCallback() {
                        override fun onConfigured(s: CameraCaptureSession) {
                            if (!running) { s.close(); return }
                            session = s
                            runCatching {
                                val req = d.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                                    addTarget(r.surface)
                                    fps?.let { set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, Range(it.lower, it.upper)) }
                                }
                                s.setRepeatingRequest(req.build(), null, h)
                                Log.i(TAG, "Watching for onlookers: front camera ${size.width}x${size.height}")
                            }.onFailure { closeCamera() }
                        }
                        override fun onConfigureFailed(s: CameraCaptureSession) { closeCamera() }
                    }, h)
                }
                override fun onDisconnected(d: CameraDevice) {
                    // Another app took the camera: let go, and open it again when it's free.
                    d.close(); if (device === d) device = null
                    waitingForCamera = true
                    main.post { closeCamera(); if (onlooker) { onlooker = false; onOnlooker(false) } }
                }
                override fun onError(d: CameraDevice, error: Int) {
                    d.close(); if (device === d) device = null
                    waitingForCamera = error == ERROR_CAMERA_IN_USE || error == ERROR_MAX_CAMERAS_IN_USE
                    main.post { closeCamera() }
                }
            }, h)
        } catch (e: Exception) {
            waitingForCamera = true
            closeCamera()
        }
    }

    private fun closeCamera() {
        runCatching { session?.close() }; session = null
        runCatching { device?.close() }; device = null
        runCatching { reader?.close() }; reader = null
    }

    /** The smallest size that still shows a face well enough: about 320 × 240. */
    private fun smallest(sizes: Array<Size>): Size? =
        sizes.filter { maxOf(it.width, it.height) >= 320 && minOf(it.width, it.height) >= 240 }.minByOrNull { it.width * it.height }
            ?: sizes.maxByOrNull { it.width * it.height }

    private fun onFrame(ir: ImageReader) {
        val img = runCatching { ir.acquireLatestImage() }.getOrNull() ?: return
        try {
            val now = SystemClock.elapsedRealtime()
            if (now - lastCheck < CHECK_EVERY_MS) return
            lastCheck = now
            val plane = img.planes[0]
            val faces = countFaces(plane.buffer, plane.rowStride, plane.pixelStride, img.width, img.height)
            record(faces)
        } catch (_: Exception) {
        } finally {
            img.close()
        }
    }

    /** Builds a small grey picture from the camera's brightness channel, stands it upright, and counts faces. */
    private fun countFaces(buf: java.nio.ByteBuffer, rowStride: Int, pixelStride: Int, w: Int, h: Int): Int {
        val step = maxOf(1, maxOf(w, h) / 240)
        val sw = (w / step) and 1.inv(); val sh = h / step
        if (sw < 40 || sh < 40) return 0
        val px = IntArray(sw * sh)
        for (y in 0 until sh) {
            val row = y * step * rowStride
            for (x in 0 until sw) {
                val v = buf.get(row + x * step * pixelStride).toInt() and 0xFF
                px[y * sw + x] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
            }
        }
        var bmp = Bitmap.createBitmap(px, sw, sh, Bitmap.Config.RGB_565)
        val turn = (sensorDegrees + displayDegrees()) % 360   // front camera: sensor plus screen rotation
        if (turn != 0) {
            val r = Bitmap.createBitmap(bmp, 0, 0, sw, sh, Matrix().apply { postRotate(turn.toFloat()) }, false)
            bmp.recycle(); bmp = r
        }
        if (bmp.width % 2 != 0) { val e = Bitmap.createBitmap(bmp, 0, 0, bmp.width - 1, bmp.height); bmp.recycle(); bmp = e }
        if (bmp.config != Bitmap.Config.RGB_565) { val c = bmp.copy(Bitmap.Config.RGB_565, false); bmp.recycle(); bmp = c }
        val found = arrayOfNulls<FaceDetector.Face>(MAX_FACES)
        val n = runCatching { FaceDetector(bmp.width, bmp.height, MAX_FACES).findFaces(bmp, found) }.getOrDefault(0)
        val minEyes = bmp.width * 0.045f
        val count = (0 until n).count { i -> found[i]?.let { it.confidence() >= FaceDetector.Face.CONFIDENCE_THRESHOLD && it.eyesDistance() >= minEyes } == true }
        bmp.recycle()
        return count
    }

    private fun record(faces: Int) {
        val seen = synchronized(recent) {
            recent.addLast(faces >= 2)
            while (recent.size > 3) recent.removeFirst()
            recent.count { it } >= 2
        }
        if (++checks % 40 == 1) Log.d(TAG, "Onlooker check: $faces face(s)")
        if (seen != onlooker) {
            onlooker = seen
            Log.i(TAG, if (seen) "Someone else is looking" else "Onlooker gone")
            main.post { onOnlooker(seen) }
        }
    }

    companion object {
        private const val TAG = "PrivacyScreen"
        private const val CHECK_EVERY_MS = 400L
        private const val MAX_FACES = 4
    }
}
