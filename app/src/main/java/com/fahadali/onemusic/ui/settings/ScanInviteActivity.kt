package com.fahadali.onemusic.ui.settings

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.util.Log
import android.util.Size
import android.view.View
import android.widget.TextView
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContract
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.camera.view.PreviewView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.party.PartyInvite
import com.fahadali.onemusic.ui.common.Haptics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.concurrent.Executors

/**
 * The camera over the whole screen, for the QR code of a session to join: it closes by itself with the invitation it finds. Any other QR
 * code is said to be none, and it looks on. The pictures stay in memory and are gone with the next one. Whoever opens it has the
 * permission for the camera already.
 */
class ScanInviteActivity : AppCompatActivity() {

    /** Where the pictures are read, one at a time; those that come meanwhile are left out. */
    private val reading = Executors.newSingleThreadExecutor()
    private val reader = QrReader()
    private lateinit var screen: PreviewView
    private lateinit var guide: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        setContentView(R.layout.activity_scan_invite)
        screen = findViewById(R.id.scan_camera)
        guide = findViewById(R.id.scan_guide)
        findViewById<View>(R.id.scan_back).setOnClickListener { finish() }
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.scan_over)) { over, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            over.updatePadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        lifecycleScope.launch { open() }
    }

    private suspend fun open() {
        try {
            val provider = ProcessCameraProvider.awaitInstance(this)
            val preview = Preview.Builder().build().apply { surfaceProvider = screen.surfaceProvider }
            val pictures = ImageAnalysis.Builder()
                .setResolutionSelector(
                    ResolutionSelector.Builder()
                        .setResolutionStrategy(ResolutionStrategy(PICTURE, ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)).build(),
                )
                .build()
            pictures.setAnalyzer(reading, ::look)
            val back = provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)
            provider.bindToLifecycle(this, if (back) CameraSelector.DEFAULT_BACK_CAMERA else CameraSelector.DEFAULT_FRONT_CAMERA, preview, pictures)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // No camera, or another app or the phone's owner keeps it.
            Log.w("ScanInvite", "no camera", e)
            say(R.string.listen_together_scan_failed)
        }
    }

    /** On [reading]. */
    private fun look(picture: ImageProxy) {
        val text = picture.use {
            val plane = it.planes[0]
            val light = ByteArray(plane.buffer.remaining()).also(plane.buffer::get)
            // The last line may end with the picture instead of the stride.
            val whole = if (light.size >= plane.rowStride * it.height) light else light.copyOf(plane.rowStride * it.height)
            reader.read(whole, plane.rowStride, it.width, it.height)
        } ?: return
        runOnUiThread { found(text) }
    }

    internal fun found(text: String) {
        if (isFinishing || isDestroyed) return
        if (PartyInvite.read(text) == null) return say(R.string.listen_together_scan_other)
        Haptics.tick(guide)
        setResult(RESULT_OK, Intent().putExtra(EXTRA_LINK, text))
        finish()
    }

    private fun say(@StringRes words: Int) {
        if (guide.text != getText(words)) guide.setText(words)
    }

    override fun onDestroy() {
        super.onDestroy()
        reading.shutdown()
    }

    /** Null when it was closed without one. */
    object Contract : ActivityResultContract<Unit, PartyInvite?>() {
        override fun createIntent(context: Context, input: Unit) = Intent(context, ScanInviteActivity::class.java)

        override fun parseResult(resultCode: Int, intent: Intent?): PartyInvite? =
            intent?.takeIf { resultCode == RESULT_OK }?.getStringExtra(EXTRA_LINK)?.let(PartyInvite::read)
    }

    companion object {
        internal const val EXTRA_LINK = "com.fahadali.onemusic.extra.INVITE_LINK"

        /** Enough for a code that takes up a small part of the picture, and quick to read. */
        private val PICTURE = Size(1280, 720)
    }
}
