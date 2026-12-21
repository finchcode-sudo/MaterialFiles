/*
 * Copyright (c) 2026 finchcode-sudo
 * All Rights Reserved.
 */

package me.zhanghai.android.files.video

import android.content.ContentUris
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.widget.SearchView
import androidx.appcompat.widget.Toolbar
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java8.nio.file.Paths
import me.zhanghai.android.files.R
import me.zhanghai.android.files.app.AppActivity
import me.zhanghai.android.files.file.asFileSize
import me.zhanghai.android.files.file.fileProviderUri
import me.zhanghai.android.files.util.startActivitySafe
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

/**
 * Lists every folder that contains videos (media library plus a scan of the storage, so files the
 * media library never indexed are found too); opening a folder lists its videos with thumbnail,
 * resolution, duration, size and date.
 */
class VideoBrowserActivity : AppActivity() {
    private class Video(
        val id: Long,
        val path: String,
        val folder: String,
        val name: String,
        val size: Long,
        val duration: Long,
        val width: Int,
        val height: Int,
        val modified: Long
    )

    private class Row(
        val title: String,
        val line2: String,
        val line3: String,
        val video: Video?,
        val onClick: () -> Unit
    )

    private lateinit var toolbar: Toolbar
    private lateinit var breadcrumbText: TextView
    private lateinit var recyclerView: RecyclerView
    private lateinit var emptyView: TextView
    private lateinit var backCallback: OnBackPressedCallback
    private val adapter = RowAdapter()
    private val thumbnailExecutor = Executors.newFixedThreadPool(2)
    private var videos: List<Video> = emptyList()
    private var loaded = false
    private var currentFolder: String? = null
    private var query = ""
    private var loadGeneration = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContentView(R.layout.video_browser_activity)
        toolbar = findViewById(R.id.toolbar)
        breadcrumbText = findViewById(R.id.breadcrumbText)
        recyclerView = findViewById(R.id.recyclerView)
        emptyView = findViewById(R.id.emptyView)
        toolbar.setNavigationOnClickListener { finish() }
        toolbar.inflateMenu(R.menu.video_browser)
        toolbar.setOnMenuItemClickListener { item ->
            if (item.itemId == R.id.action_refresh) {
                loadVideos()
                true
            } else {
                false
            }
        }
        val searchView = toolbar.menu.findItem(R.id.action_search).actionView as SearchView
        searchView.setOnQueryTextListener(object : SearchView.OnQueryTextListener {
            override fun onQueryTextSubmit(text: String): Boolean = true

            override fun onQueryTextChange(text: String): Boolean {
                query = text
                render(false)
                return true
            }
        })
        breadcrumbText.setOnClickListener {
            if (currentFolder != null) {
                showFolders()
            }
        }
        recyclerView.layoutManager = LinearLayoutManager(this)
        recyclerView.adapter = adapter
        backCallback = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() {
                showFolders()
            }
        }
        onBackPressedDispatcher.addCallback(this, backCallback)
        render(true)
        loadVideos()
    }

    override fun onDestroy() {
        super.onDestroy()

        thumbnailExecutor.shutdownNow()
    }

    private fun loadVideos() {
        val generation = ++loadGeneration
        loaded = false
        Thread {
            val result = mutableListOf<Video>()
            queryMediaStore(result)
            // Show the media library results right away, then add what only a scan finds.
            runOnUiThread {
                if (!isDestroyed && generation == loadGeneration) {
                    videos = result.toList()
                    render(false)
                }
            }
            scanStorage(result.mapTo(HashSet()) { it.path }, result)
            runOnUiThread {
                if (!isDestroyed && generation == loadGeneration) {
                    videos = result
                    loaded = true
                    render(false)
                }
            }
        }.start()
    }

    private fun queryMediaStore(out: MutableList<Video>) {
        val projection = arrayOf(
            MediaStore.Video.Media._ID, MediaStore.Video.Media.DATA,
            MediaStore.Video.Media.DISPLAY_NAME, MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.DURATION, MediaStore.Video.Media.WIDTH,
            MediaStore.Video.Media.HEIGHT, MediaStore.Video.Media.DATE_MODIFIED
        )
        try {
            contentResolver.query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI, projection, null, null,
                MediaStore.Video.Media.DATE_MODIFIED + " DESC"
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    val data = cursor.getString(1) ?: continue
                    val file = File(data)
                    out.add(
                        Video(
                            cursor.getLong(0), data, file.parent ?: continue,
                            cursor.getString(2) ?: file.name, cursor.getLong(3),
                            cursor.getLong(4), cursor.getInt(5), cursor.getInt(6),
                            cursor.getLong(7)
                        )
                    )
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    // Finds video files that the media library does not know (for example in folders with a
    // .nomedia file or that were never scanned).
    private fun scanStorage(known: Set<String>, out: MutableList<Video>) {
        val root = Environment.getExternalStorageDirectory()
        val stack = ArrayDeque<Pair<File, Int>>()
        stack.add(Pair(root, 0))
        while (stack.isNotEmpty()) {
            val (dir, depth) = stack.removeLast()
            val children = dir.listFiles() ?: continue
            for (child in children) {
                val name = child.name
                if (child.isDirectory) {
                    if (name.startsWith(".") || depth >= MAX_SCAN_DEPTH ||
                        (depth == 0 && name == "Android")) {
                        continue
                    }
                    stack.add(Pair(child, depth + 1))
                } else if (name.substringAfterLast('.', "").lowercase() in VIDEO_EXTENSIONS &&
                    child.path !in known) {
                    out.add(createVideo(child) ?: continue)
                }
            }
        }
    }

    private fun createVideo(file: File): Video? {
        val folder = file.parent ?: return null
        var width = 0
        var height = 0
        var duration = 0L
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.path)
            width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?.toIntOrNull() ?: 0
            height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toIntOrNull() ?: 0
            duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0
        } catch (e: Exception) {
            // Keep the file listed even if its metadata cannot be read.
        } finally {
            try {
                retriever.release()
            } catch (e: Exception) {
                // Ignored.
            }
        }
        return Video(
            -1, file.path, folder, file.name, file.length(), duration, width, height,
            file.lastModified() / 1000
        )
    }

    private fun showFolders() {
        currentFolder = null
        backCallback.isEnabled = false
        render(true)
    }

    private fun showVideos(folder: String) {
        currentFolder = folder
        backCallback.isEnabled = true
        render(true)
    }

    private fun render(scrollToTop: Boolean) {
        val folder = currentFolder
        val rootTitle = getString(R.string.video_browser_title)
        val rows: List<Row>
        if (folder == null) {
            rows = videos.groupBy { it.folder }.entries
                .map { entry -> entry to entry.value.maxOf { it.modified } }
                .sortedByDescending { it.second }
                .map { (entry, latest) ->
                    Row(
                        File(entry.key).name, entry.key,
                        getString(R.string.video_browser_item_count, entry.value.size) + "  " +
                            formatDate(latest),
                        null
                    ) { showVideos(entry.key) }
                }
            toolbar.title = rootTitle
            toolbar.subtitle = getString(R.string.video_browser_folder_count, rows.size)
            breadcrumbText.text = rootTitle
        } else {
            rows = videos.filter { it.folder == folder }.sortedByDescending { it.modified }
                .map { video ->
                    val resolution = if (video.width > 0 && video.height > 0) {
                        "${video.width}×${video.height}   "
                    } else {
                        ""
                    }
                    Row(
                        video.name, resolution + formatDuration(video.duration),
                        video.size.asFileSize().formatHumanReadable(this) + "   " +
                            formatDate(video.modified),
                        video
                    ) { openVideo(video) }
                }
            toolbar.title = File(folder).name
            toolbar.subtitle = getString(R.string.video_browser_file_count, rows.size)
            breadcrumbText.text = rootTitle + "  ›  " + File(folder).name
        }
        val filtered = if (query.isEmpty()) {
            rows
        } else {
            rows.filter {
                it.title.contains(query, ignoreCase = true) ||
                    it.line2.contains(query, ignoreCase = true)
            }
        }
        adapter.rows = filtered
        adapter.notifyDataSetChanged()
        if (scrollToTop) {
            recyclerView.scrollToPosition(0)
        }
        emptyView.visibility = if (loaded && filtered.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun openVideo(video: Video) {
        val uri = if (video.id >= 0) {
            ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, video.id)
        } else {
            Paths.get(video.path).fileProviderUri
        }
        startActivitySafe(
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, "video/*")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        )
    }

    private fun formatDate(seconds: Long): String =
        DateFormat.getDateTimeInstance(DateFormat.LONG, DateFormat.MEDIUM)
            .format(Date(seconds * 1000))

    private fun formatDuration(millis: Long): String {
        val totalSeconds = millis / 1000
        val hours = totalSeconds / 3600
        val minutes = totalSeconds % 3600 / 60
        val seconds = totalSeconds % 60
        return when {
            hours > 0 -> "${hours}h ${minutes}m"
            minutes > 0 -> "${minutes}m ${seconds}s"
            else -> "${seconds}s"
        }
    }

    private fun loadThumbnail(imageView: ImageView, video: Video) {
        try {
            thumbnailExecutor.execute {
                val bitmap = createThumbnail(video) ?: return@execute
                imageView.post {
                    if (imageView.tag === video) {
                        imageView.setPadding(0, 0, 0, 0)
                        imageView.scaleType = ImageView.ScaleType.CENTER_CROP
                        imageView.setImageBitmap(bitmap)
                    }
                }
            }
        } catch (e: RejectedExecutionException) {
            // The activity is being destroyed.
        }
    }

    private fun createThumbnail(video: Video): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(video.path)
            val frame = retriever.getFrameAtTime(1_000_000L) ?: retriever.getFrameAtTime(0L)
            frame?.let {
                val scale = THUMBNAIL_SIZE.toFloat() / maxOf(it.width, it.height)
                if (scale < 1f) {
                    Bitmap.createScaledBitmap(
                        it, (it.width * scale).toInt().coerceAtLeast(1),
                        (it.height * scale).toInt().coerceAtLeast(1), true
                    )
                } else {
                    it
                }
            }
        } catch (e: Exception) {
            null
        } finally {
            try {
                retriever.release()
            } catch (e: Exception) {
                // Ignored.
            }
        }
    }

    private inner class RowAdapter : RecyclerView.Adapter<RowAdapter.ViewHolder>() {
        var rows: List<Row> = emptyList()

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder =
            ViewHolder(
                LayoutInflater.from(parent.context)
                    .inflate(R.layout.video_browser_item, parent, false)
            )

        override fun getItemCount(): Int = rows.size

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val row = rows[position]
            holder.titleText.text = row.title
            holder.line2Text.text = row.line2
            holder.line3Text.text = row.line3
            holder.itemView.setOnClickListener { row.onClick() }
            val imageView = holder.thumbnailImage
            val video = row.video
            imageView.tag = video
            val padding = (12 * resources.displayMetrics.density).toInt()
            imageView.setPadding(padding, padding, padding, padding)
            imageView.scaleType = ImageView.ScaleType.FIT_CENTER
            imageView.setImageResource(
                if (video == null) R.drawable.file_directory_icon else R.drawable.file_video_icon
            )
            if (video != null) {
                loadThumbnail(imageView, video)
            }
        }

        inner class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
            val thumbnailImage: ImageView = itemView.findViewById(R.id.thumbnailImage)
            val titleText: TextView = itemView.findViewById(R.id.titleText)
            val line2Text: TextView = itemView.findViewById(R.id.line2Text)
            val line3Text: TextView = itemView.findViewById(R.id.line3Text)
        }
    }

    companion object {
        private const val THUMBNAIL_SIZE = 192
        private const val MAX_SCAN_DEPTH = 12
        private val VIDEO_EXTENSIONS = setOf(
            "mp4", "mkv", "avi", "mov", "wmv", "flv", "webm", "3gp", "m4v", "ts", "mpg", "mpeg",
            "rmvb", "rm", "vob", "f4v", "mts", "m2ts"
        )
    }
}
