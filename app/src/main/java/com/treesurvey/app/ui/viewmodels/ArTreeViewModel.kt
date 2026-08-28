package com.treesurvey.app.ui.viewmodels

import android.content.Context
import android.graphics.PointF
import android.graphics.RectF
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.treesurvey.app.data.db.MeasurementEntity
import com.treesurvey.app.data.repository.LocalRepository
import com.treesurvey.app.domain.ArTreeTracker
import com.treesurvey.app.domain.CalibrationRepository
import com.treesurvey.app.domain.YoloTreeDetector
import com.treesurvey.app.domain.model.MeasurementMode
import com.treesurvey.app.network.TelemetryStore
import com.treesurvey.app.network.model.TelemetryFrame
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.util.UUID

class ArTreeViewModel(
    private val telemetryStore: TelemetryStore,
    private val localRepository: LocalRepository,
    private val calibrationRepo: CalibrationRepository
) : ViewModel() {

    val telemetry: StateFlow<TelemetryFrame> = telemetryStore.latest
        .stateIn(viewModelScope, SharingStarted.Eagerly, TelemetryFrame.EMPTY)

    // Current target mode (Trunk DBH vs Main Branch)
    private val _targetMode = MutableStateFlow(ArTreeTracker.TargetMode.TRUNK_DBH)
    val targetMode: StateFlow<ArTreeTracker.TargetMode> = _targetMode.asStateFlow()

    // 3D Wireframe rendering enabled
    private val _show3dMesh = MutableStateFlow(true)
    val show3dMesh: StateFlow<Boolean> = _show3dMesh.asStateFlow()

    // YOLO Vision Detector Overlay enabled
    private val _showYoloVision = MutableStateFlow(true)
    val showYoloVision: StateFlow<Boolean> = _showYoloVision.asStateFlow()

    // Real-time YOLO detections
    private val _yoloResult = MutableStateFlow<YoloTreeDetector.YoloFrameResult?>(null)
    val yoloResult: StateFlow<YoloTreeDetector.YoloFrameResult?> = _yoloResult.asStateFlow()

    // Manual distance slider (when telemetry laser is not available)
    private val _manualDistanceM = MutableStateFlow(3.5f)
    val manualDistanceM: StateFlow<Float> = _manualDistanceM.asStateFlow()

    // Interactive Caliper screen coordinates
    private val _startPoint = MutableStateFlow(PointF(540f, 1350f))
    val startPoint: StateFlow<PointF> = _startPoint.asStateFlow()

    private val _endPoint = MutableStateFlow(PointF(540f, 600f))
    val endPoint: StateFlow<PointF> = _endPoint.asStateFlow()

    private val _caliperWidthPx = MutableStateFlow(180f)
    val caliperWidthPx: StateFlow<Float> = _caliperWidthPx.asStateFlow()

    // Live AR measurement result
    private val _measurement = MutableStateFlow<ArTreeTracker.ArMeasurement?>(null)
    val measurement: StateFlow<ArTreeTracker.ArMeasurement?> = _measurement.asStateFlow()

    // Saved state feedback
    private val _isSaved = MutableStateFlow(false)
    val isSaved: StateFlow<Boolean> = _isSaved.asStateFlow()

    init {
        // Initial simulated YOLO baseline frame — two-stage nested detection
        val defaultFx = 1080f * 0.85f   // Estimated focal length for 1080px-wide frame
        val defaultDistM = 3.5f

        val trunkBox = YoloTreeDetector.DetectionBox(
            id = "TRUNK-01",
            label = YoloTreeDetector.ClassLabel.TREE_TRUNK,
            confidence = 0.95f,
            rect = RectF(0.25f, 0.12f, 0.75f, 0.88f),
            angleDeg = 0.0f,
            contourPolyline = listOf(
                PointF(0.25f, 0.88f), PointF(0.27f, 0.50f), PointF(0.25f, 0.12f),
                PointF(0.75f, 0.12f), PointF(0.73f, 0.50f), PointF(0.75f, 0.88f)
            ),
            keypoints = listOf(
                PointF(0.50f, 0.88f),  // Root base
                PointF(0.50f, 0.50f),  // DBH band
                PointF(0.50f, 0.25f),  // Upper stem
                PointF(0.50f, 0.12f)   // Crown base
            ),
            widthFraction = 0.50f,
            widthPx = 0.50f * 1080f,
            heightPx = 0.76f * 1920f
        )
        val branchBox = YoloTreeDetector.DetectionBox(
            id = "BRANCH-01",
            label = YoloTreeDetector.ClassLabel.MAIN_BRANCH,
            confidence = 0.89f,
            rect = RectF(0.38f, 0.22f, 0.86f, 0.58f),
            angleDeg = 36.5f,
            contourPolyline = listOf(
                PointF(0.40f, 0.55f), PointF(0.45f, 0.48f), PointF(0.78f, 0.25f),
                PointF(0.85f, 0.32f), PointF(0.52f, 0.58f)
            ),
            keypoints = listOf(
                PointF(0.40f, 0.55f),   // Fork junction
                PointF(0.62f, 0.40f),   // Mid-limb
                PointF(0.82f, 0.28f)    // Branch tip
            ),
            widthFraction = 0.18f,
            widthPx = 0.18f * 1080f,
            heightPx = 0.36f * 1920f
        )
        _yoloResult.value = YoloTreeDetector.YoloFrameResult(
            treeBox = trunkBox,
            branchBox = branchBox,
            detections = listOf(trunkBox, branchBox),
            trunkDiameter = YoloTreeDetector.computeDiameter(trunkBox.widthPx, defaultDistM, defaultFx, trunkBox.confidence),
            branchDiameter = YoloTreeDetector.computeDiameter(branchBox.widthPx, defaultDistM, defaultFx, branchBox.confidence),
            inferenceTimeMs = 14,
            fps = 48.5f
        )
        recompute()
    }

    fun setTargetMode(mode: ArTreeTracker.TargetMode) {
        _targetMode.value = mode
        if (mode == ArTreeTracker.TargetMode.MAIN_BRANCH) {
            // Stage 2: Auto-lock caliper to detected branch box
            val branch = _yoloResult.value?.branchBox
            if (branch != null) {
                autoLockYoloTarget(branch, 1080f, 1920f)
            } else {
                _startPoint.value = PointF(400f, 1100f)
                _endPoint.value = PointF(750f, 650f)
                _caliperWidthPx.value = 110f
            }
        } else {
            // Stage 1: Auto-lock caliper to detected trunk box
            val trunk = _yoloResult.value?.treeBox
            if (trunk != null) {
                autoLockYoloTarget(trunk, 1080f, 1920f)
            } else {
                _startPoint.value = PointF(540f, 1350f)
                _endPoint.value = PointF(540f, 600f)
                _caliperWidthPx.value = 180f
            }
        }
        recompute()
    }

    fun toggle3dMesh() {
        _show3dMesh.value = !_show3dMesh.value
    }

    fun toggleYoloVision() {
        _showYoloVision.value = !_showYoloVision.value
    }

    fun updateDistance(distanceM: Float) {
        _manualDistanceM.value = distanceM.coerceIn(0.5f, 25.0f)
        recompute()
    }

    fun updateAnchorStart(x: Float, y: Float) {
        _startPoint.value = PointF(x, y)
        recompute()
    }

    fun updateAnchorEnd(x: Float, y: Float) {
        _endPoint.value = PointF(x, y)
        recompute()
    }

    fun updateCaliperWidth(widthPx: Float) {
        _caliperWidthPx.value = widthPx.coerceIn(20f, 800f)
        recompute()
    }

    /**
     * Snap AR tracking caliper directly to the detected YOLO bounding box.
     */
    fun autoLockYoloTarget(box: YoloTreeDetector.DetectionBox, screenW: Float, screenH: Float) {
        val rect = box.rect
        if (box.label == YoloTreeDetector.ClassLabel.MAIN_BRANCH) {
            _targetMode.value = ArTreeTracker.TargetMode.MAIN_BRANCH
            val kps = box.keypoints
            if (kps.size >= 2) {
                _startPoint.value = PointF(kps[0].x * screenW, kps[0].y * screenH)
                _endPoint.value = PointF(kps.last().x * screenW, kps.last().y * screenH)
            } else {
                _startPoint.value = PointF(rect.left * screenW, rect.bottom * screenH)
                _endPoint.value = PointF(rect.right * screenW, rect.top * screenH)
            }
            _caliperWidthPx.value = (box.widthFraction * screenW).coerceIn(40f, 400f)
        } else {
            _targetMode.value = ArTreeTracker.TargetMode.TRUNK_DBH
            _startPoint.value = PointF(rect.centerX() * screenW, rect.bottom * screenH)
            _endPoint.value = PointF(rect.centerX() * screenW, rect.top * screenH)
            _caliperWidthPx.value = (rect.width() * screenW).coerceIn(60f, 600f)
        }
        recompute()
    }

    private fun recompute() {
        val tel = telemetry.value
        val range = if (tel.rangeValid && tel.rangeM > 0) tel.rangeM else _manualDistanceM.value
        val cal = calibrationRepo.get()
        val fx = if (cal.fx > 0) cal.fx * 0.55f else 1550f

        val res = ArTreeTracker.computeArTracking(
            pStart = _startPoint.value,
            pEnd = _endPoint.value,
            caliperWidthPx = _caliperWidthPx.value,
            estimatedRangeM = range,
            phoneFocalLengthPx = fx,
            targetMode = _targetMode.value
        )
        _measurement.value = res
    }

    fun saveMeasurement(deviceSerial: String = "PHONE-YOLO-AR") {
        val m = _measurement.value ?: return
        val id = UUID.randomUUID().toString()

        viewModelScope.launch {
            localRepository.saveMeasurement(
                MeasurementEntity(
                    measurementId = id,
                    sessionId = "session-yolo-v2",
                    deviceSerial = deviceSerial,
                    mode = MeasurementMode.DBH,
                    timestampMs = System.currentTimeMillis(),
                    calibrationId = "YOLO-V8-TREE",
                    firmwareVersion = "2.0.0",
                    modelVersion = "YOLOv8-Tree-Seg",
                    rangeM = m.estimatedDistanceM,
                    rangeQuality = m.confidencePercent / 100f,
                    pitchDeg = m.branchAngleDeg,
                    rollDeg = 0f,
                    batteryPercent = 95,
                    jpegPath = "",
                    derivedValueCm = m.diameterCm,
                    confidencePercent = m.confidencePercent,
                    qualityFlags = if (m.targetMode == ArTreeTracker.TargetMode.MAIN_BRANCH) 0x10 else 0,
                    accepted = true
                )
            )
            _isSaved.value = true
        }
    }

    fun resetSaved() {
        _isSaved.value = false
    }

    companion object {
        fun factory(context: Context) = object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                @Suppress("UNCHECKED_CAST")
                return ArTreeViewModel(
                    TelemetryStore.instance,
                    LocalRepository.getInstance(context),
                    CalibrationRepository.instance
                ) as T
            }
        }
    }
}
