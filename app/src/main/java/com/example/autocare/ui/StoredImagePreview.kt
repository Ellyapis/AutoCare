package com.example.autocare.ui

import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.example.autocare.R
import com.example.autocare.databinding.DialogStoredImageBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun Fragment.showStoredImage(uri: Uri, title: Int) {
    val resolver = requireContext().contentResolver
    viewLifecycleOwner.lifecycleScope.launch {
        val bitmap = withContext(Dispatchers.IO) {
            runCatching {
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
                options.inJustDecodeBounds = false
                options.inSampleSize = 1
                while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > 2048) {
                    options.inSampleSize *= 2
                }
                resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
            }.getOrNull()
        }
        if (bitmap == null) {
            Toast.makeText(requireContext(), R.string.document_generic_error, Toast.LENGTH_LONG).show()
            return@launch
        }
        val preview = DialogStoredImageBinding.inflate(layoutInflater)
        preview.root.setImageBitmap(bitmap)
        MaterialAlertDialogBuilder(requireContext()).setTitle(title).setView(preview.root)
            .setPositiveButton(android.R.string.ok, null).show()
    }
}
