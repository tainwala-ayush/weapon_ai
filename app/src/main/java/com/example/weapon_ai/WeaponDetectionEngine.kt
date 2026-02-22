package com.example.weapon_ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.camera.core.ImageProxy
import org.tensorflow.lite.Interpreter
import org.tensorflow.lite.gpu.CompatibilityList
import org.tensorflow.lite.gpu.GpuDelegate
import org.tensorflow.lite.support.common.FileUtil
import org.tensorflow.lite.support.common.ops.NormalizeOp
import org.tensorflow.lite.support.image.ImageProcessor
import org.tensorflow.lite.support.image.TensorImage
import org.tensorflow.lite.support.image.ops.ResizeOp
import java.nio.MappedByteBuffer
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class WeaponDetectionEngine(
    private val context: Context,
    private val listener: DetectionListener
) {

    interface DetectionListener {
        fun onDetectionResult(results: List<DetectionResult>, confidence: Float)
    }

    private var interpreter: Interpreter? = null
    private val detectorExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    // YOLO specific parameters
    private val modelPath = "weapon.tflite"
    private val inputSize = 640
    private val confidenceThreshold = 0.20f
    private val iouThreshold = 0.5f

    init {
        loadModel()
    }

    private fun loadModel() {
        detectorExecutor.execute {
            try {
                val model: MappedByteBuffer = FileUtil.loadMappedFile(context, modelPath)
                val options = Interpreter.Options()
                
                val compatList = CompatibilityList()
                if (compatList.isDelegateSupportedOnThisDevice) {
                    val gpuDelegate = GpuDelegate(compatList.bestOptionsForThisDevice)
                    options.addDelegate(gpuDelegate)
                }
                
                options.setNumThreads(4)
                interpreter = Interpreter(model, options)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun analyzeImage(imageProxy: ImageProxy) {
        val currInterpreter = interpreter
        if (currInterpreter == null) {
            imageProxy.close()
            return
        }

        detectorExecutor.execute {
            val bitmap = try {
                imageProxy.toBitmap()
            } catch (e: Exception) {
                imageProxy.close()
                return@execute
            }
            
            val rotationDegrees = imageProxy.imageInfo.rotationDegrees
            val rotatedBitmap = if (rotationDegrees != 0) {
                val matrix = Matrix().apply { postRotate(rotationDegrees.toFloat()) }
                Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            } else {
                bitmap
            }

            val results = runInference(rotatedBitmap)
            val maxConfidence = results.maxOfOrNull { it.confidence } ?: 0f
            
            mainHandler.post {
                listener.onDetectionResult(results, maxConfidence)
            }
            imageProxy.close()
        }
    }

    /**
     * Public method to analyze a static Bitmap (e.g., from gallery)
     */
    fun analyzeBitmap(bitmap: Bitmap) {
        Log.d("WEAPON_DEBUG", "Gallery image received. Bitmap loaded width=${bitmap.width} height=${bitmap.height}")
        detectorExecutor.execute {
            try {
                Log.d("WEAPON_DEBUG", "Executor thread started for gallery image")
                val results = runInference(bitmap)
                val maxConfidence = results.maxOfOrNull { it.confidence } ?: 0f
                
                Log.d("WEAPON_DEBUG", "Inference sequence complete. Results found: ${results.size}")
                
                Log.d("WEAPON_DEBUG", "Posting results to main thread. Before listener.onDetectionResult()")
                // Ensure UI updates occur on the main thread
                mainHandler.post {
                    Log.d("WEAPON_DEBUG", "Main thread: calling listener.onDetectionResult(confidence=$maxConfidence)")
                    listener.onDetectionResult(results, maxConfidence)
                }
            } catch (e: Exception) {
                Log.e("WEAPON_DEBUG", "analyzeBitmap critical failure in executor", e)
                mainHandler.post {
                    listener.onDetectionResult(emptyList(), 0f)
                }
            }
        }
    }

    private fun runInference(bitmap: Bitmap): List<DetectionResult> {
        Log.d("WEAPON_DEBUG", "runInference: Checking interpreter status")
        if (interpreter == null) {
            Log.e("WEAPON_DEBUG", "runInference: Interpreter is NULL - cannot proceed")
            return emptyList()
        }
        val currInterpreter = interpreter!!
        Log.d("WEAPON_DEBUG", "runInference: Interpreter is NOT NULL")

        Log.d("WEAPON_DEBUG", "Starting preprocessing")
        // 1. Pre-process the image
        val imageProcessor = ImageProcessor.Builder()
            .add(ResizeOp(inputSize, inputSize, ResizeOp.ResizeMethod.BILINEAR))
            .add(NormalizeOp(0f, 255f))
            .build()

        var tensorImage = TensorImage(currInterpreter.getInputTensor(0).dataType())
        tensorImage.load(bitmap)
        tensorImage = imageProcessor.process(tensorImage)
        Log.d("WEAPON_DEBUG", "Preprocessing finished")

        // 2. Prepare output buffer
        val outputShape = currInterpreter.getOutputTensor(0).shape()
        val numDetections = outputShape[1] // 8400
        val elementsPerDetection = outputShape[2] // 5
        
        val outputBuffer = java.nio.FloatBuffer.allocate(numDetections * elementsPerDetection)
        
        Log.d("WEAPON_DEBUG", "Starting inference (interpreter.run)")
        try {
            currInterpreter.run(tensorImage.buffer, outputBuffer)
            Log.d("WEAPON_DEBUG", "Inference finished")
        } catch (e: Exception) {
            Log.e("WEAPON_DEBUG", "Inference failed (interpreter.run)", e)
            throw e
        }
        outputBuffer.rewind()

        // 3. Extract and filter detections
        Log.d("WEAPON_DEBUG", "Reading output tensor. Output tensor size=${numDetections * elementsPerDetection}")
        val detections = mutableListOf<DetectionResult>()
        val outputArray = FloatArray(numDetections * elementsPerDetection)
        outputBuffer.get(outputArray)
        Log.d("WEAPON_DEBUG", "Output tensor data read into array. Array size=${outputArray.size}")

        for (i in 0 until numDetections) {
            val offset = i * elementsPerDetection
            val confidence = outputArray[offset + 4]
            
            if (confidence > confidenceThreshold) {
                val xCenter = outputArray[offset + 0]
                val yCenter = outputArray[offset + 1]
                val width = outputArray[offset + 2]
                val height = outputArray[offset + 3]

                val left = (xCenter - width / 2f) / inputSize
                val top = (yCenter - height / 2f) / inputSize
                val right = (xCenter + width / 2f) / inputSize
                val bottom = (yCenter + height / 2f) / inputSize

                detections.add(
                    DetectionResult(
                        boundingBox = RectF(
                            left.coerceIn(0f, 1f),
                            top.coerceIn(0f, 1f),
                            right.coerceIn(0f, 1f),
                            bottom.coerceIn(0f, 1f)
                        ),
                        className = "Weapon",
                        confidence = confidence
                    )
                )
            }
        }

        return applyNMS(detections)
    }

    private fun applyNMS(detections: List<DetectionResult>): List<DetectionResult> {
        val sorted = detections.sortedByDescending { it.confidence }.toMutableList()
        val selected = mutableListOf<DetectionResult>()

        while (sorted.isNotEmpty()) {
            val first = sorted.removeAt(0)
            selected.add(first)

            val iterator = sorted.iterator()
            while (iterator.hasNext()) {
                val next = iterator.next()
                if (calculateIoU(first.boundingBox, next.boundingBox) > iouThreshold) {
                    iterator.remove()
                }
            }
        }
        return selected
    }

    private fun calculateIoU(rect1: RectF, rect2: RectF): Float {
        val intersection = RectF()
        if (!intersection.setIntersect(rect1, rect2)) return 0f
        val intersectionArea = intersection.width() * intersection.height()
        val unionArea = (rect1.width() * rect1.height()) + 
                        (rect2.width() * rect2.height()) - intersectionArea
        return intersectionArea / unionArea
    }

    fun shutdown() {
        detectorExecutor.execute {
            interpreter?.close()
            interpreter = null
        }
        detectorExecutor.shutdown()
    }
}
