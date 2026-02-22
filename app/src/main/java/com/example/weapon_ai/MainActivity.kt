package com.example.weapon_ai

import android.Manifest
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.util.Log
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.AnticipateInterpolator
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.animation.doOnEnd
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.example.weapon_ai.databinding.ActivityMainBinding
import java.text.SimpleDateFormat
import java.util.Locale

class MainActivity : AppCompatActivity(), WeaponDetectionEngine.DetectionListener {

    private lateinit var viewBinding: ActivityMainBinding
    private lateinit var cameraManager: CameraManager
    private lateinit var detectionEngine: WeaponDetectionEngine
    private var isMonitoring = false

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        viewBinding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(viewBinding.root)

        detectionEngine = WeaponDetectionEngine(this, this)
        cameraManager = CameraManager(this, viewBinding.viewFinder, this, detectionEngine)
        setupButtons()
        startCustomSplashAnimation()

        if (allPermissionsGranted()) {
            cameraManager.startCamera()
        } else {
            requestPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun startCustomSplashAnimation() {
        val title = viewBinding.splashTitle
        val overlay = viewBinding.splashOverlay
        overlay.visibility = View.VISIBLE

        val titleFade = ObjectAnimator.ofFloat(title, View.ALPHA, 0f, 1f)
        val titleScaleX = ObjectAnimator.ofFloat(title, View.SCALE_X, 0.8f, 1.0f)
        val titleScaleY = ObjectAnimator.ofFloat(title, View.SCALE_Y, 0.8f, 1.0f)

        AnimatorSet().apply {
            playTogether(titleFade, titleScaleX, titleScaleY)
            duration = 1000
            interpolator = AccelerateDecelerateInterpolator()
            start()
        }

        viewBinding.main.postDelayed({
            val slideUp = ObjectAnimator.ofFloat(overlay, View.TRANSLATION_Y, 0f, -overlay.height.toFloat())
            slideUp.duration = 700
            slideUp.interpolator = AnticipateInterpolator()
            slideUp.doOnEnd {
                overlay.visibility = View.GONE
            }
            slideUp.start()
        }, 2500)
    }

    private fun setupButtons() {
        viewBinding.btnStart.setOnClickListener {
            if (!isMonitoring) {
                isMonitoring = true
                updateStatusUI("ACTIVE MONITORING", R.color.status_green)
                logEvent("System Initialized. Scanning...")
            }
        }

        viewBinding.btnStop.setOnClickListener {
            if (isMonitoring) {
                isMonitoring = false
                updateStatusUI("SYSTEM IDLE", R.color.text_secondary)
                viewBinding.confidenceLabel.text = "CONFIDENCE: 0%"
                viewBinding.overlay.setResults(emptyList())
                logEvent("Monitoring Terminated.")
            }
        }

        viewBinding.btnSwitch.setOnClickListener {
            cameraManager.switchCamera()
            logEvent("Switching optical input...")
        }

        viewBinding.btnUpload.setOnClickListener {
            Log.d("WEAPON_DEBUG", "UPLOAD BUTTON CLICKED")
            Log.d("WEAPON_DEBUG", "Launching image picker")
            pickImageLauncher.launch("image/*")
        }
    }

    private val pickImageLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        Log.d("WEAPON_DEBUG", "Picker callback fired")
        if (uri != null) {
            Log.d("WEAPON_DEBUG", "URI received: $uri")
            val bitmap = loadBitmapFromUri(uri)
            if (bitmap != null) {
                Log.d("WEAPON_DEBUG", "Bitmap loaded successfully")
                // Automatically start monitoring if we're picking a photo
                if (!isMonitoring) {
                    isMonitoring = true
                    updateStatusUI("ANALYZING PHOTO", R.color.status_green)
                }
                logEvent("Processing external image...")
                detectionEngine.analyzeBitmap(bitmap)
            } else {
                Log.e("WEAPON_DEBUG", "Bitmap loading failed")
            }
        } else {
            Log.d("WEAPON_DEBUG", "Picker callback fired but URI was null")
        }
    }

    private fun loadBitmapFromUri(uri: Uri): Bitmap? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val source = ImageDecoder.createSource(contentResolver, uri)
                ImageDecoder.decodeBitmap(source) { decoder, _, _ ->
                    decoder.isMutableRequired = true
                }
            } else {
                MediaStore.Images.Media.getBitmap(contentResolver, uri)
            }
        } catch (e: Exception) {
            Log.e("WEAPON_DEBUG", "Exception in loadBitmapFromUri", e)
            e.printStackTrace()
            null
        }
    }

    override fun onDetectionResult(results: List<DetectionResult>, confidence: Float) {
        if (!isMonitoring) return

        runOnUiThread {
            viewBinding.overlay.setResults(results)
            viewBinding.confidenceLabel.text = "CONFIDENCE: ${(confidence * 100).toInt()}%"

            if (results.isNotEmpty()) {
                updateStatusUI("THREAT DETECTED", R.color.status_red)
                val timestamp = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(java.util.Date())
                viewBinding.lastDetectionTime.text = "LAST DETECTION: $timestamp"
                logEvent("ALERT: Weapon confirmed at ${(confidence * 100).toInt()}%")
                
                // Visual alert - flash the status indicator
                flashStatusIndicator()
            } else {
                // If it was a photo analysis, we might want to stay in a different state,
                // but for now, we'll keep the "ACTIVE MONITORING" logic
                if (viewBinding.statusText.text == "ANALYZING PHOTO") {
                     // Keep the text or revert
                } else {
                    updateStatusUI("ACTIVE MONITORING", R.color.status_green)
                }
            }
        }
    }

    private fun updateStatusUI(status: String, colorRes: Int) {
        val color = ContextCompat.getColor(this, colorRes)
        viewBinding.statusText.text = status
        viewBinding.statusText.setTextColor(color)
        viewBinding.statusIndicator.backgroundTintList = ColorStateList.valueOf(color)
    }

    private fun flashStatusIndicator() {
        val flash = ObjectAnimator.ofFloat(viewBinding.statusIndicator, View.ALPHA, 1f, 0.2f, 1f)
        flash.duration = 200
        flash.repeatCount = 2
        flash.start()
    }

    private fun logEvent(message: String) {
        val timestamp = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(java.util.Date())
        viewBinding.logSummary.text = "[$timestamp] $message"
    }

    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted: Boolean ->
        if (isGranted) cameraManager.startCamera()
        else finish()
    }

    private fun allPermissionsGranted() = ContextCompat.checkSelfPermission(
        baseContext, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    override fun onDestroy() {
        super.onDestroy()
        cameraManager.shutdown()
        detectionEngine.shutdown()
    }
}
