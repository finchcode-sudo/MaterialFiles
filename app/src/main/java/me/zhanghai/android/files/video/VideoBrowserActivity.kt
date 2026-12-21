/*
 * Copyright (c) 2026 finchcode-sudo
 * All Rights Reserved.
 */

package me.zhanghai.android.files.video

import android.content.ContentUris
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.util.Size
import android.view.LayoutInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.widget.Toolbar
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import me.zhanghai.android.files.R
import me.zhanghai.android.files.app.AppActivity
import me.zhanghai.android.files.file.asFileSize
import me.zhanghai.android.files.util.startActivitySafe
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.Executors

/**
 * Lists every folder that contains videos (from the media library); opening a folder lists its
 * videos with thumbnail, resolution, duration, size and date.
 */
class VideoBrowserActivity : AppActivity() {
    private class Video(
        val id: Long,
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
        val videoId: Long?,
        val onClick: () -> Unit
    )

    private lateinit var toolbar: Toolbar
    private lateinit var recyclerView: RecyclerView
    private lateinit var emptyView: TextView
    private val adapter = RowAdapter()
    private val thumbnailExecutor = Executors.newFixedThreadPool(2)
    private var videos: List<Video> = emptyList()
    private var loaded = false
    private var currentFolder: String? = null
    private lateinit var backCallback: OnBackPressedCallback

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContentView(R.layout.video_browser_activity)
        toolbar = findViewById(R.id.toolbar)
        recyclerView = findViewById(R.id.recyclerView)
        emptyView = findViewById(R.id.emptyView)
        setSupportActionBar(toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        recyclerView.layoutManager = LinearLayoutManager(this)
        recyclerView.adapter = adapter
        backCallback = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() {
                showFolders()
            }
        }
        onBackPressedDispatcher.addCallback(this, backCallback)
        showRows(getString(R.string.video_browser_title), "", emptyList())
        loadVideos()
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home && currentFolder != null) {
            showFolders()
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    override fun onDestroy() {
        super.onDestroy()

        thumbnailExecutor.shutdownNow()
    }

    private fun loadVideos() {
        Thread {
            val result = mutableListOf<Video>()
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
                        result.add(
                            Video(
                                cursor.getLong(0), file.parent ?: continue,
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
            runOnUiThread {
                if (isDestroyed) {
                    return@runOnUiThread
                }
                videos = result
                loaded = true
                showFolders()
            }
        }.start()
    }

    private fun showFolders() {
        currentFolder = null
        backCallback.isEnabled = false
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        val folders = videos.groupBy { it.folder }
        val rows = folders.entries
            .sortedByDescending { entry -> entry.value.maxOf { it.modified } }
            .map { entry ->
                val latest = entry.value.maxOf { it.modified }
                Row(
                    File(entry.key).name, entry.key,
                    getString(R.string.video_browser_item_count, entry.value.size) + "  " +
                        formatDate(latest),
                    null
                ) { showVideos(entry.key) }
            }
        showRows(
            getString(R.string.video_browser_title),
            getString(R.string.video_browser_folder_count, rows.size), rows
        )
    }

    private fun showVideos(folder: String) {
        currentFolder = folder
        backCallback.isEnabled = true
        val rows = videos.filter { it.folder == folder }.map { video ->
            val resolution =
                if (video.width > 0 && video.height > 0) "${video.width}×${video.height}   " else ""
            Row(
                video.name, resolution + formatDuration(video.duration),
                video.size.asFileSize().formatHumanReadable(this) + "   " +
                    formatDate(video.modified),
                video.id
            ) { openVideo(video.id) }
        }
        showRows(
            File(folder).name, getString(R.string.video_browser_file_count, rows.size), rows
        )
    }

    private fun showRows(title: String, subtitle: String, rows: List<Row>) {
        toolbar.title = title
        toolbar.subtitle = subtitle.ifEmpty { null }
        adapter.rows = rows
        adapter.notifyDataSetChanged()
        recyclerView.scrollToPosition(0)
        emptyView.visibility = if (loaded && rows.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun openVideo(id: Long) {
        val uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id)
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

    private fun loadThumbnail(imageView: ImageView, id: Long) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return
        }
        val uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id)
        try {
            thumbnailExecutor.execute {
                val bitmap = try {
                    contentResolver.loadThumbnail(uri, Size(192, 192), null)
                } catch (e: Exception) {
                    null
                } ?: return@execute
                imageView.post {
                    if (imageView.tag == id) {
                        imageView.setPadding(0, 0, 0, 0)
                        imageView.scaleType = ImageView.ScaleType.CENTER_CROP
                        imageView.setImageBitmap(bitmap)
                    }
                }
            }
        } catch (e: java.util.concurrent.RejectedExecutionException) {
            // The activity is being destroyed.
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
            val videoId = row.videoId
            imageView.tag = videoId
            val padding = (12 * resources.displayMetrics.density).toInt()
            imageView.setPadding(padding, padding, padding, padding)
            imageView.scaleType = ImageView.ScaleType.FIT_CENTER
            imageView.setImageResource(
                if (videoId == null) R.drawable.file_directory_icon else R.drawable.file_video_icon
            )
            if (videoId != null) {
                loadThumbnail(imageView, videoId)
            }
        }

        inner class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
            val thumbnailImage: ImageView = itemView.findViewById(R.id.thumbnailImage)
            val titleText: TextView = itemView.findViewById(R.id.titleText)
            val line2Text: TextView = itemView.findViewById(R.id.line2Text)
            val line3Text: TextView = itemView.findViewById(R.id.line3Text)
        }
    }
}
