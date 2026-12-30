package com.xnotes

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.graphics.drawable.GradientDrawable
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.max

/** In-app Camera2 capture UI used by the editor's Insert → Take photo action. */
class CameraCaptureActivity : Activity() {
    private lateinit var preview: TextureView
    private lateinit var shutter: View
    private var camera: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var imageReader: ImageReader? = null
    private var worker: HandlerThread? = null
    private var handler: Handler? = null
    private var outputFile: File? = null
    private var photoDelivered = false
    private var opening = false
    private var previewSize: android.util.Size? = null
    private var sensorOrientation = 0
    private var previewSurface: Surface? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION

        preview = TextureView(this)
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        root.addView(preview, FrameLayout.LayoutParams(-1, -1))
        shutter = shutterButton().apply {
            contentDescription = getString(R.string.camera_capture)
            isEnabled = false
            setOnClickListener { capture() }
        }
        root.addView(shutter, FrameLayout.LayoutParams(dp(82), dp(82), Gravity.END or Gravity.CENTER_VERTICAL).apply {
            marginEnd = dp(18)
        })
        val close = TextView(this).apply {
            text = "×"
            textSize = 34f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            contentDescription = getString(R.string.camera_close)
            background = circle(Color.argb(110, 0, 0, 0))
            setOnClickListener { finish() }
        }
        root.addView(close, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP or Gravity.START).apply {
            topMargin = dp(18)
            marginStart = dp(18)
        })
        setContentView(root)

        startWorker()
        preview.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                configureTransform(width, height)
                openIfReady()
            }
            override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) = configureTransform(width, height)
            override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean = true
            override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
        }
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) openIfReady()
        else requestPermissions(arrayOf(Manifest.permission.CAMERA), REQUEST_CAMERA)
    }

    private fun startWorker() {
        worker = HandlerThread("xnotes-camera").also { it.start() }
        handler = Handler(worker!!.looper)
    }

    private fun openIfReady() {
        if (opening || camera != null || !::preview.isInitialized || !preview.isAvailable ||
            checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return
        opening = true
        try {
            val manager = getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val id = manager.cameraIdList.firstOrNull { key ->
                manager.getCameraCharacteristics(key).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            } ?: manager.cameraIdList.firstOrNull()
            if (id == null) {
                opening = false
                fail(getString(R.string.err_camera_unavailable))
                return
            }
            val chars = manager.getCameraCharacteristics(id)
            sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0
            val streamMap = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            val sizes = streamMap?.getOutputSizes(SurfaceTexture::class.java).orEmpty()
            val swapped = (windowManager.defaultDisplay.rotation == Surface.ROTATION_0 || windowManager.defaultDisplay.rotation == Surface.ROTATION_180) &&
                (sensorOrientation == 90 || sensorOrientation == 270) ||
                (windowManager.defaultDisplay.rotation == Surface.ROTATION_90 || windowManager.defaultDisplay.rotation == Surface.ROTATION_270) &&
                (sensorOrientation == 0 || sensorOrientation == 180)
            val ratio = if (swapped) preview.height.toFloat() / preview.width.coerceAtLeast(1)
                else preview.width.toFloat() / preview.height.coerceAtLeast(1)
            previewSize = sizes.minByOrNull { size ->
                abs(size.width.toFloat() / size.height - ratio) + size.width.toLong() * size.height / 1_000_000f * 0.0005f
            }
            val jpegSizes = streamMap?.getOutputSizes(ImageFormat.JPEG).orEmpty()
            val jpeg = jpegSizes.filter { it.width.toLong() * it.height <= 12_000_000L }
                .maxByOrNull { it.width.toLong() * it.height } ?: jpegSizes.maxByOrNull { it.width.toLong() * it.height }
            if (jpeg == null) {
                opening = false
                fail(getString(R.string.err_camera_unavailable))
                return
            }
            previewSize?.let { preview.surfaceTexture?.setDefaultBufferSize(it.width, it.height) }
            configureTransform(preview.width, preview.height)
            imageReader = ImageReader.newInstance(jpeg.width, jpeg.height, ImageFormat.JPEG, 2).also { reader ->
                reader.setOnImageAvailableListener({ source -> saveImage(source) }, handler)
            }
            manager.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(device: CameraDevice) {
                    opening = false
                    if (isFinishing) { device.close(); return }
                    camera = device
                    createPreviewSession()
                }
                override fun onDisconnected(device: CameraDevice) {
                    device.close()
                    if (camera === device) camera = null
                    opening = false
                    fail(getString(R.string.err_camera_disconnected))
                }
                override fun onError(device: CameraDevice, error: Int) {
                    device.close()
                    if (camera === device) camera = null
                    opening = false
                    fail(getString(R.string.err_camera_unavailable))
                }
            }, handler)
        } catch (_: Exception) {
            opening = false
            fail(getString(R.string.err_camera_unavailable))
        }
    }

    private fun configureTransform(width: Int, height: Int) {
        if (width == 0 || height == 0) return
        val size = previewSize ?: return
        val rotation = windowManager.defaultDisplay.rotation
        val matrix = Matrix()
        val viewRect = RectF(0f, 0f, width.toFloat(), height.toFloat())
        val bufferRect = if (rotation == Surface.ROTATION_90 || rotation == Surface.ROTATION_270)
            RectF(0f, 0f, size.height.toFloat(), size.width.toFloat())
        else RectF(0f, 0f, size.width.toFloat(), size.height.toFloat())
        val centerX = viewRect.centerX()
        val centerY = viewRect.centerY()
        if (rotation == Surface.ROTATION_90 || rotation == Surface.ROTATION_270) {
            bufferRect.offset(centerX - bufferRect.centerX(), centerY - bufferRect.centerY())
            matrix.setRectToRect(viewRect, bufferRect, Matrix.ScaleToFit.FILL)
            val scale = max(height.toFloat() / size.height, width.toFloat() / size.width)
            matrix.postScale(scale, scale, centerX, centerY)
            matrix.postRotate(90f * (rotation - 2), centerX, centerY)
        } else if (rotation == Surface.ROTATION_180) {
            matrix.postRotate(180f, centerX, centerY)
        }
        preview.setTransform(matrix)
    }

    private fun createPreviewSession() {
        val device = camera ?: return
        val texture = preview.surfaceTexture ?: return
        val photoSurface = imageReader?.surface ?: return
        val surface = Surface(texture)
        previewSurface = surface
        try {
            val request = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(surface)
                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
            }
            device.createCaptureSession(listOf(surface, photoSurface), object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(configured: CameraCaptureSession) {
                    if (camera !== device) { configured.close(); return }
                    session = configured
                    try {
                        configured.setRepeatingRequest(request.build(), null, handler)
                        runOnUiThread { shutter.isEnabled = true }
                    } catch (_: Exception) { fail(getString(R.string.err_camera_unavailable)) }
                }
                override fun onConfigureFailed(failed: CameraCaptureSession) = fail(getString(R.string.err_camera_unavailable))
            }, handler)
        } catch (_: Exception) {
            surface.release()
            previewSurface = null
            fail(getString(R.string.err_camera_unavailable))
        }
    }

    private fun capture() {
        val device = camera ?: return
        val activeSession = session ?: return
        val reader = imageReader ?: return
        shutter.isEnabled = false
        try {
            val request = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                addTarget(reader.surface)
                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                set(CaptureRequest.JPEG_ORIENTATION, jpegOrientation())
            }
            outputFile = File(cacheDir, "xnotes-photo-${System.currentTimeMillis()}.jpg")
            activeSession.capture(request.build(), object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureFailed(session: CameraCaptureSession, request: CaptureRequest, failure: android.hardware.camera2.CaptureFailure) {
                    outputFile?.delete()
                    outputFile = null
                    runOnUiThread { shutter.isEnabled = true; Toast.makeText(this@CameraCaptureActivity, getString(R.string.err_camera_capture), Toast.LENGTH_SHORT).show() }
                }
            }, handler)
        } catch (_: Exception) {
            shutter.isEnabled = true
            Toast.makeText(this, getString(R.string.err_camera_capture), Toast.LENGTH_SHORT).show()
        }
    }

    private fun saveImage(reader: ImageReader) {
        val image = try { reader.acquireNextImage() } catch (_: Exception) { null } ?: return
        val file = outputFile
        try {
            val buffer: ByteBuffer = image.planes[0].buffer
            val bytes = ByteArray(buffer.remaining()).also(buffer::get)
            if (file == null || bytes.isEmpty()) throw IllegalStateException("No photo output")
            FileOutputStream(file).use { it.write(bytes) }
            runOnUiThread {
                photoDelivered = true
                setResult(RESULT_OK, android.content.Intent().putExtra(EXTRA_PHOTO_PATH, file.absolutePath))
                finish()
            }
        } catch (_: Exception) {
            file?.delete()
            runOnUiThread {
                shutter.isEnabled = true
                Toast.makeText(this, getString(R.string.err_camera_capture), Toast.LENGTH_SHORT).show()
            }
        } finally { image.close() }
    }

    private fun jpegOrientation(): Int {
        val displayDegrees = when (windowManager.defaultDisplay.rotation) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }
        return (sensorOrientation - displayDegrees + 360) % 360
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQUEST_CAMERA) return
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) openIfReady()
        else {
            Toast.makeText(this, getString(R.string.err_camera_permission), Toast.LENGTH_LONG).show()
            finish()
        }
    }

    private fun fail(message: String) = runOnUiThread {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        if (!isFinishing) finish()
    }

    override fun onResume() {
        super.onResume()
        if (::preview.isInitialized && preview.isAvailable) openIfReady()
    }

    override fun onPause() {
        closeCamera()
        super.onPause()
    }

    private fun closeCamera() {
        try { session?.close() } catch (_: Exception) { }
        session = null
        try { camera?.close() } catch (_: Exception) { }
        camera = null
        try { imageReader?.close() } catch (_: Exception) { }
        imageReader = null
        try { previewSurface?.release() } catch (_: Exception) { }
        previewSurface = null
        opening = false
    }

    override fun onDestroy() {
        closeCamera()
        worker?.quitSafely()
        try { worker?.join() } catch (_: InterruptedException) { Thread.currentThread().interrupt() }
        worker = null
        handler = null
        if (!photoDelivered) outputFile?.delete()
        super.onDestroy()
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()

    private fun shutterButton(): View {
        val outer = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(80, 20, 20, 20))
                setStroke(dp(3), Color.WHITE)
            }
            isClickable = true
            isFocusable = true
        }
        outer.addView(View(this).apply { background = circle(Color.WHITE) }, FrameLayout.LayoutParams(dp(58), dp(58), Gravity.CENTER))
        return outer
    }

    private fun circle(color: Int) = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }

    companion object {
        const val EXTRA_PHOTO_PATH = "com.xnotes.extra.CAMERA_PHOTO_PATH"
        private const val REQUEST_CAMERA = 702
    }
}
