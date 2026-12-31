package com.fahadali.onemusic.ui.library.edit

import android.content.pm.PackageManager
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.core.os.bundleOf
import androidx.core.view.isVisible
import androidx.fragment.app.FragmentManager
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.common.ThemeColors
import com.fahadali.onemusic.ui.oneui95.OneSheet
import dev.oneuiproject.oneui.R as OuiR

/** Where a song's picture comes from, as One UI 9.5's music app asks it: Gallery, Camera and Remove side by side in a low sheet. */
class PictureSheet : OneSheet(R.layout.sheet_picture) {

    interface Listener {
        fun onGallery()
        fun onCamera()
        fun onRemovePicture()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val page = activity as? Listener ?: return dismissAllowingStateLoss()
        way(R.id.picture_gallery, OuiR.drawable.ic_oui_image_outline, R.string.edit_song_gallery) { page.onGallery() }
        way(R.id.picture_camera, OuiR.drawable.ic_oui_camera_outline, R.string.edit_song_camera) { page.onCamera() }
            .isVisible = requireContext().packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
        way(R.id.picture_remove, OuiR.drawable.ic_oui_delete_outline, R.string.edit_song_remove) { page.onRemovePicture() }
            .isVisible = requireArguments().getBoolean(ARG_REMOVABLE)
    }

    private fun way(id: Int, @DrawableRes icon: Int, @StringRes name: Int, go: () -> Unit): ViewGroup = requireView().findViewById<ViewGroup>(id).apply {
        findViewById<ImageView>(R.id.picture_icon).setImageResource(icon)
        findViewById<TextView>(R.id.picture_name).setText(name)
        background = ThemeColors.roundedRipple(context, RADIUS_DP)
        setOnClickListener {
            dismiss()
            go()
        }
    }

    companion object {
        private const val TAG = "picture"
        private const val ARG_REMOVABLE = "removable"
        private const val RADIUS_DP = 18f

        /** [removable]: there is a picture to take away. The activity hears the answer ([Listener]). */
        fun show(manager: FragmentManager, removable: Boolean) {
            if (manager.isStateSaved || manager.findFragmentByTag(TAG) != null) return
            PictureSheet().apply { arguments = bundleOf(ARG_REMOVABLE to removable) }.show(manager, TAG)
        }
    }
}
