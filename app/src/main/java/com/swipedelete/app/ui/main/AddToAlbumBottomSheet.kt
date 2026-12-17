package com.swipedelete.app.ui.main

import android.app.Activity
import android.app.Dialog
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.OvershootInterpolator
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.lifecycle.lifecycleScope
import com.bumptech.glide.Glide
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.swipedelete.app.R
import com.swipedelete.app.databinding.BottomSheetAddToAlbumBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class AlbumEntry(
    val name: String,
    val path: String,
    val count: Int,
    val coverUri: android.net.Uri? = null
)

class AddToAlbumBottomSheet : BottomSheetDialogFragment() {

    private var _binding: BottomSheetAddToAlbumBinding? = null
    private val binding get() = _binding!!

    private var mediaUri: Uri? = null
    private var isCopyMode = true

    // Holds the dest file path while waiting for system delete confirmation
    private var pendingMoveDestUri: Uri? = null
    private var transferring = false

    private val albums = mutableListOf<AlbumEntry>()
    private val visible = mutableListOf<AlbumEntry>()
    private lateinit var adapter: AlbumPickerAdapter

    /** Android 11+ system delete permission dialog launcher */
    private val deleteRequestLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q) mediaUri?.let { fallbackDelete(it) }
            else showSuccess("taşındı")
        } else {
            rollbackCopy()
            context?.let { Toast.makeText(it, "Taşıma iptal edildi", Toast.LENGTH_SHORT).show() }
        }
    }

    companion object {
        fun newInstance(uri: Uri): AddToAlbumBottomSheet {
            return AddToAlbumBottomSheet().apply {
                arguments = Bundle().apply { putString("uri", uri.toString()) }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mediaUri = arguments?.getString("uri")?.let { Uri.parse(it) }
        pendingMoveDestUri = savedInstanceState?.getString("pending_copy")?.let(Uri::parse)
        isCopyMode = savedInstanceState?.getBoolean("copy_mode", true) ?: true
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = BottomSheetAddToAlbumBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val dialog = super.onCreateDialog(savedInstanceState) as BottomSheetDialog
        dialog.setOnShowListener {
            val sheet = dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            sheet?.let {
                val behavior = BottomSheetBehavior.from(it)
                behavior.state = BottomSheetBehavior.STATE_EXPANDED
                behavior.skipCollapsed = true
            }
        }
        return dialog
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        adapter = AlbumPickerAdapter(visible) { album -> onAlbumSelected(album) }
        binding.rvAlbums.layoutManager = LinearLayoutManager(requireContext())
        binding.rvAlbums.adapter = adapter

        binding.etAlbumSearch.doAfterTextChanged { applyFilter(it?.toString().orEmpty()) }

        setupModeTabs()

        binding.btnNewFolder.setOnClickListener { v ->
            v.animate().scaleX(0.88f).scaleY(0.88f).setDuration(80).withEndAction {
                v.animate().scaleX(1f).scaleY(1f).setDuration(150)
                    .setInterpolator(OvershootInterpolator(2f)).start()
            }.start()
            showNewFolderDialog()
        }

        loadAlbums()
    }

    private fun setupModeTabs() {
        fun setActive(active: TextView, inactive: TextView) {
            active.setBackgroundResource(R.drawable.bg_chip_active)
            active.setTextColor(requireContext().getColor(R.color.on_primary))
            inactive.setBackgroundResource(android.R.color.transparent)
            inactive.setTextColor(requireContext().getColor(R.color.on_surface_variant))
        }
        binding.tabCopy.setOnClickListener { isCopyMode = true; setActive(binding.tabCopy, binding.tabMove) }
        binding.tabMove.setOnClickListener { isCopyMode = false; setActive(binding.tabMove, binding.tabCopy) }
    }

    private fun applyFilter(query: String) {
        val q = query.trim().lowercase()
        visible.clear()
        visible.addAll(if (q.isEmpty()) albums else albums.filter { it.name.lowercase().contains(q) })
        if (::adapter.isInitialized) adapter.notifyDataSetChanged()
    }

    private fun loadAlbums() {
        val ctx = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val loaded = withContext(Dispatchers.IO) {
                    val grouped = linkedMapOf<String, AlbumEntry>()
                    for (video in listOf(false, true)) {
                        if (!com.swipedelete.app.utils.PermissionHelper.canReadMedia(ctx, video)) continue
                        val collection = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                        val pathColumn = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) MediaStore.MediaColumns.RELATIVE_PATH else MediaStore.MediaColumns.DATA
                        ctx.contentResolver.query(collection,
                            arrayOf(MediaStore.MediaColumns._ID, MediaStore.Images.Media.BUCKET_DISPLAY_NAME, pathColumn),
                            null, null, "${MediaStore.MediaColumns.DATE_ADDED} DESC")?.use { cursor ->
                            while (cursor.moveToNext()) {
                                val path = cursor.getString(2) ?: continue
                                val folder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) path else File(path).parent ?: continue
                                val previous = grouped[folder]
                                grouped[folder] = AlbumEntry(cursor.getString(1).orEmpty(), folder,
                                    (previous?.count ?: 0) + 1,
                                    previous?.coverUri ?: android.content.ContentUris.withAppendedId(collection, cursor.getLong(0)))
                            }
                        }
                    }
                    grouped.values.sortedBy { it.name }
                }
                albums.clear()
                albums.addAll(loaded)
                applyFilter(binding.etAlbumSearch.text?.toString().orEmpty())
            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (_: Exception) { Toast.makeText(ctx, R.string.operation_failed, Toast.LENGTH_LONG).show() }
        }
    }

    private fun onAlbumSelected(album: AlbumEntry) = transferTo(album.path)

    private fun transferTo(path: String) {
        if (transferring) return
        val source = mediaUri ?: return
        transferring = true
        viewLifecycleOwner.lifecycleScope.launch {
            val copy = withContext(Dispatchers.IO) { copyToAlbum(source, path) }
            if (copy == null) {
                transferring = false
                Toast.makeText(requireContext(), "Kopyalama başarısız", Toast.LENGTH_SHORT).show()
            } else if (isCopyMode) showSuccess("kopyalandı")
            else {
                pendingMoveDestUri = copy
                deleteSourceForMove(source)
            }
        }
    }

    /** Stream through MediaStore on Android 10+; raw paths are only used on legacy Android. */
    private fun copyToAlbum(source: Uri, path: String): Uri? {
        val resolver = requireContext().applicationContext.contentResolver
        var destination: Uri? = null
        return try {
            val mime = resolver.getType(source) ?: "image/jpeg"
            var name = "siftly_${System.currentTimeMillis()}"
            resolver.query(source, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) name = it.getString(0) ?: name
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val collection = if (mime.startsWith("video/")) MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                    else MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                destination = resolver.insert(collection, android.content.ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                    put(MediaStore.MediaColumns.MIME_TYPE, mime)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, path)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }) ?: return null
            } else {
                val folder = File(path)
                if (!folder.isDirectory && !folder.mkdirs()) return null
                var target = File(folder, name)
                if (target.exists()) target = File(folder, "${System.currentTimeMillis()}_$name")
                destination = Uri.fromFile(target)
            }
            val target = requireNotNull(destination)
            val input = resolver.openInputStream(source) ?: error("Source unavailable")
            input.use { from ->
                val output = if (target.scheme == "file") java.io.FileOutputStream(File(requireNotNull(target.path)))
                    else resolver.openOutputStream(target) ?: error("Destination unavailable")
                output.use { to -> from.copyTo(to) }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                check(resolver.update(target, android.content.ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }, null, null) > 0)
            } else MediaScannerConnection.scanFile(requireContext(), arrayOf(requireNotNull(target.path)), arrayOf(mime), null)
            target
        } catch (error: Exception) {
            destination?.let { target ->
                runCatching { if (target.scheme == "file") File(requireNotNull(target.path)).delete() else resolver.delete(target, null, null) }
            }
            if (error is kotlinx.coroutines.CancellationException) throw error
            null
        }
    }

    private fun deleteSourceForMove(source: Uri) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val request = MediaStore.createDeleteRequest(requireContext().contentResolver, listOf(source))
                deleteRequestLauncher.launch(IntentSenderRequest.Builder(request.intentSender).build())
            } catch (_: Exception) { rollbackCopy() }
        } else fallbackDelete(source)
    }

    private fun fallbackDelete(source: Uri) {
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val deleted = withContext(Dispatchers.IO) { requireContext().contentResolver.delete(source, null, null) }
                if (deleted > 0) showSuccess("taşındı") else rollbackCopy()
            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (error: SecurityException) {
                if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q && error is android.app.RecoverableSecurityException) {
                    deleteRequestLauncher.launch(IntentSenderRequest.Builder(error.userAction.actionIntent.intentSender).build())
                } else rollbackCopy()
            } catch (_: Exception) { rollbackCopy() }
        }
    }

    private fun rollbackCopy() {
        val target = pendingMoveDestUri
        pendingMoveDestUri = null
        transferring = false
        if (target == null) return
        val resolver = requireContext().applicationContext.contentResolver
        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
            runCatching { if (target.scheme == "file") File(requireNotNull(target.path)).delete() else resolver.delete(target, null, null) }
        }
    }

    private fun showSuccess(@Suppress("UNUSED_PARAMETER") msg: String) {
        pendingMoveDestUri = null
        transferring = false
        if (isAdded) dismiss()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("pending_copy", pendingMoveDestUri?.toString())
        outState.putBoolean("copy_mode", isCopyMode)
        super.onSaveInstanceState(outState)
    }

    private fun showNewFolderDialog() {
        val editText = EditText(requireContext()).apply {
            hint = "Klasör adı"
            setTextColor(requireContext().getColor(android.R.color.white))
            setHintTextColor(0x66FFFFFF)
            setPadding(48, 32, 48, 32)
        }
        AlertDialog.Builder(requireContext())
            .setTitle("Yeni Klasör")
            .setView(editText)
            .setPositiveButton("Oluştur") { _, _ ->
                val name = editText.text.toString().trim()
                if (name.isBlank()) return@setPositiveButton
                createFolderAndTransfer(name)
            }
            .setNegativeButton("İptal", null)
            .show()
    }

    private fun createFolderAndTransfer(name: String) {
        if (name == "." || name == ".." || name.any { it == '/' || it == '\\' || it.isISOControl() }) {
            Toast.makeText(requireContext(), "Geçerli bir klasör adı girin", Toast.LENGTH_SHORT).show()
            return
        }
        val video = mediaUri?.let { requireContext().contentResolver.getType(it)?.startsWith("video/") } == true
        val root = if (video) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES
        val path = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) "$root/$name/"
            else File(Environment.getExternalStoragePublicDirectory(root), name).absolutePath
        transferTo(path)
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}

class AlbumPickerAdapter(
    private val items: List<AlbumEntry>,
    private val onClick: (AlbumEntry) -> Unit
) : RecyclerView.Adapter<AlbumPickerAdapter.VH>() {

    inner class VH(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val cover: ImageView = itemView.findViewById<ImageView>(R.id.iv_cover).apply { clipToOutline = true }
        val tvName: TextView = itemView.findViewById(R.id.tv_album_name)
        val tvCount: TextView = itemView.findViewById(R.id.tv_album_count)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_album_picker, parent, false)
        return VH(v)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        holder.tvName.text = item.name
        holder.tvCount.text = "${item.count} öğe"
        holder.cover.visibility = View.VISIBLE
        val request = Glide.with(holder.cover).load(item.coverUri).centerCrop()
        if (item.coverUri == null) request.placeholder(R.drawable.bg_album_cover)
        request.into(holder.cover)
        holder.itemView.setOnClickListener { v ->
            v.animate().scaleX(0.94f).scaleY(0.94f).setDuration(70).withEndAction {
                v.animate().scaleX(1f).scaleY(1f).setDuration(180)
                    .setInterpolator(OvershootInterpolator(1.8f)).start()
                onClick(item)
            }.start()
        }
    }

    override fun getItemCount() = items.size
}
