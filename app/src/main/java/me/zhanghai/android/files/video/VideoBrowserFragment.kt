/*
 * Copyright (c) 2026 finchcode-sudo
 * All Rights Reserved.
 */

package me.zhanghai.android.files.video

import android.content.ContentUris
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.fragment.app.commit
import androidx.lifecycle.LifecycleOwner
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.widget.PopupMenu
import androidx.appcompat.widget.SearchView
import me.zhanghai.android.files.terminal.Terminal
import androidx.appcompat.widget.Toolbar
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java8.nio.file.Path
import java8.nio.file.Paths
import me.zhanghai.android.files.R
import androidx.fragment.app.Fragment
import android.content.Context
import android.widget.Toast
import me.zhanghai.android.files.file.loadFileItem
import me.zhanghai.android.files.filelist.FileItemSet
import me.zhanghai.android.files.filelist.fileItemSetOf
import me.zhanghai.android.files.file.asFileSize
import me.zhanghai.android.files.file.fileProviderUri
import me.zhanghai.android.files.filelist.BreadcrumbData
import me.zhanghai.android.files.filelist.BreadcrumbLayout
import me.zhanghai.android.files.filelist.FileListActivity
import me.zhanghai.android.files.filelist.FileListFragment
import me.zhanghai.android.files.filelist.PasteState
import me.zhanghai.android.files.provider.archive.isArchivePath
import me.zhanghai.android.files.compat.getDescriptionCompat
import me.zhanghai.android.files.app.storageManager
import me.zhanghai.android.files.navigation.NavigationFragment
import me.zhanghai.android.files.ui.CheckableForegroundLinearLayout
import me.zhanghai.android.files.ui.OverlayToolbarActionMode
import me.zhanghai.android.files.ui.ToolbarActionMode
import android.view.MenuItem
import androidx.appcompat.app.AlertDialog
import me.zhanghai.android.files.settings.Settings
import me.zhanghai.android.files.app.clipboardManager
import me.zhanghai.android.files.util.copyText
import me.zhanghai.android.files.util.valueCompat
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
class VideoBrowserFragment : Fragment(), NavigationFragment.Listener {
    internal class Video(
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
        val key: String,
        val members: List<Video>,
        val sortName: String,
        val sortSize: Long,
        val sortModified: Long,
        val title: String,
        val description: String,
        val video: Video?,
        val onClick: () -> Unit
    )

    private lateinit var toolbar: Toolbar
    private lateinit var breadcrumbLayout: BreadcrumbLayout
    private lateinit var drawerLayout: DrawerLayout
    private lateinit var navigationFragment: NavigationFragment
    private lateinit var recyclerView: RecyclerView
    private lateinit var emptyView: TextView
    private lateinit var backCallback: OnBackPressedCallback
    private lateinit var drawerBackCallback: OnBackPressedCallback
    private val adapter = RowAdapter()
    private val thumbnailExecutor = Executors.newFixedThreadPool(2)
    private var videos: List<Video> = emptyList()
    private var loaded = false
    private var currentFolder: String? = null
    private var query = ""
    private var loadGeneration = 0
    private val selectedKeys = LinkedHashSet<String>()
    private lateinit var actionMode: OverlayToolbarActionMode
    private lateinit var appContext: Context
    private var resumedOnce = false
    private lateinit var pasteToolbar: Toolbar
    private lateinit var swipeRefreshLayout: androidx.swiperefreshlayout.widget.SwipeRefreshLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        appContext = requireContext().applicationContext
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.video_browser_activity, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        toolbar = view.findViewById(R.id.toolbar)
        breadcrumbLayout = view.findViewById(R.id.breadcrumbLayout)
        drawerLayout = view.findViewById(R.id.drawerLayout)
        recyclerView = view.findViewById(R.id.recyclerView)
        emptyView = view.findViewById(R.id.emptyView)
        toolbar.setNavigationOnClickListener { drawerLayout.openDrawer(GravityCompat.START) }
        toolbar.inflateMenu(R.menu.video_browser)
        toolbar.setOnMenuItemClickListener { item -> onToolbarMenuItemClicked(item) }
        toolbar.menu.findItem(R.id.action_view_list).isChecked = !viewGrid
        toolbar.menu.findItem(R.id.action_view_grid).isChecked = viewGrid
        toolbar.menu.findItem(R.id.action_sort_by_name).isChecked = sortBy == SORT_NAME
        toolbar.menu.findItem(R.id.action_sort_by_type).isChecked = sortBy == SORT_TYPE
        toolbar.menu.findItem(R.id.action_sort_by_size).isChecked = sortBy == SORT_SIZE
        toolbar.menu.findItem(R.id.action_sort_by_last_modified).isChecked =
            sortBy == SORT_MODIFIED
        toolbar.menu.findItem(R.id.action_sort_order_ascending).isChecked = sortAscending
        toolbar.menu.findItem(R.id.action_sort_directories_first).isChecked = sortDirectoriesFirst
        val searchView = toolbar.menu.findItem(R.id.action_search).actionView as SearchView
        searchView.setOnQueryTextListener(object : SearchView.OnQueryTextListener {
            override fun onQueryTextSubmit(text: String): Boolean = true

            override fun onQueryTextChange(text: String): Boolean {
                query = text
                render(false)
                return true
            }
        })
        breadcrumbLayout.setListener(object : BreadcrumbLayout.Listener {
            override fun navigateTo(path: Path) {
                if (path == BREADCRUMB_ROOT_PATH) {
                    showFolders()
                } else if (path.toString() != currentFolder) {
                    showVideos(path.toString())
                }
            }

            override fun copyPath(path: Path) {
                clipboardManager.copyText(path.toString(), requireContext())
            }

            override fun openInNewTask(path: Path) {
                // Not applicable to the video list.
            }
        })
        val existingNavigation =
            childFragmentManager.findFragmentById(R.id.navigationFragment) as? NavigationFragment
        navigationFragment = existingNavigation ?: NavigationFragment().also {
            childFragmentManager.commit { add(R.id.navigationFragment, it) }
        }
        navigationFragment.listener = this
        actionMode = OverlayToolbarActionMode(
            view.findViewById<Toolbar>(R.id.overlayToolbar), toolbar as ViewGroup
        )
        actionMode.setNavigationIcon(
            R.drawable.close_icon_control_normal_24dp, R.string.close
        )
        recyclerView.layoutManager = GridLayoutManager(
            requireContext(),
            if (viewGrid) (resources.configuration.screenWidthDp / 180).coerceAtLeast(2) else 1
        )
        swipeRefreshLayout = view.findViewById(R.id.swipeRefreshLayout)
        swipeRefreshLayout.setOnRefreshListener { loadVideos() }
        recyclerView.adapter = adapter
        val dispatcher = requireActivity().onBackPressedDispatcher
        backCallback = object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val folder = currentFolder
                if (folder != null) {
                    val parent = parentFolder(folder)
                    if (parent != null) showVideos(parent) else showFolders()
                } else {
                    (requireActivity() as FileListActivity).closeVideoBrowser()
                }
            }
        }
        dispatcher.addCallback(viewLifecycleOwner, backCallback)
        drawerBackCallback = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() {
                drawerLayout.closeDrawer(GravityCompat.START)
            }
        }
        dispatcher.addCallback(viewLifecycleOwner, drawerBackCallback)
        dispatcher.addCallback(viewLifecycleOwner, actionMode.onBackPressedCallback)
        drawerLayout.addDrawerListener(object : DrawerLayout.SimpleDrawerListener() {
            override fun onDrawerOpened(drawerView: View) {
                drawerBackCallback.isEnabled = true
            }

            override fun onDrawerClosed(drawerView: View) {
                drawerBackCallback.isEnabled = false
            }
        })
        pasteToolbar = view.findViewById(R.id.pasteToolbar)
        pasteToolbar.inflateMenu(R.menu.file_list_paste)
        val fileList = (requireActivity() as FileListActivity).fileListFragment()
        pasteToolbar.setNavigationOnClickListener { fileList.clearPasteExternal() }
        pasteToolbar.setOnMenuItemClickListener { item ->
            if (item.itemId == R.id.action_paste) {
                fileList.pasteExternal(Paths.get(currentFolder ?: rootDirectory()))
                view.postDelayed({ if (this.view != null) loadVideos() }, 2000)
                true
            } else {
                false
            }
        }
        fileList.pasteStateLiveData.observe(viewLifecycleOwner) { updatePasteBar(it) }
        // Show the previous result on the very first frame, so switching here is instant.
        videos = lastVideos
        loaded = lastVideos.isNotEmpty()
        render(true)
        loadVideos()
        // Come in with the drawer open and slide it shut, like a folder switch in the file list.
        if (savedInstanceState == null) {
            drawerLayout.openDrawer(GravityCompat.START, false)
            drawerLayout.post { drawerLayout.closeDrawer(GravityCompat.START) }
        }
    }

    override val currentPath: Path
        get() = Paths.get(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES).path
        )

    override fun navigateTo(path: Path) {
        openInFileList(path)
    }

    override fun navigateToRoot(path: Path) {
        openInFileList(path)
    }

    override fun navigateToDefaultRoot() {
        openInFileList(Settings.FILE_LIST_DEFAULT_DIRECTORY.valueCompat)
    }

    override fun observeCurrentPath(owner: LifecycleOwner, observer: (Path) -> Unit) {
        observer(currentPath)
    }

    override fun closeNavigationDrawer() {
        drawerLayout.closeDrawer(GravityCompat.START)
    }

    override fun openVideoBrowser() {
        closeNavigationDrawer()
    }

    private fun openInFileList(path: Path) {
        (requireActivity() as FileListActivity).showFileList(path)
    }

    override fun onResume() {
        super.onResume()

        if (resumedOnce && loaded) {
            loadVideos()
        }
        resumedOnce = true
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
            val known = result.mapTo(HashSet()) { it.path }
            // Videos only a scan can find are cached, so they show up instantly every time.
            val cached = loadExtrasCache()
            val cachedByPath = HashMap<String, Video>()
            for (video in cached) {
                if (video.path !in known && File(video.path).isFile) {
                    cachedByPath[video.path] = video
                }
            }
            val hasCache = cachedByPath.isNotEmpty() || cachedExtras != null
            val first = result + cachedByPath.values
            activity?.runOnUiThread {
                if (view != null && generation == loadGeneration) {
                    videos = first
                    if (hasCache) {
                        loaded = true
                    }
                    render(false)
                }
            }
            val extras = mutableListOf<Video>()
            scanStorage(known, cachedByPath, extras)
            saveExtrasCache(extras)
            val all = result + extras
            activity?.runOnUiThread {
                if (view != null && generation == loadGeneration) {
                    videos = all
                    loaded = true
                    render(false)
                }
            }
        }.start()
    }

    private fun cacheFile() = File(appContext.cacheDir, "video_browser_extras.tsv")

    private fun loadExtrasCache(): List<Video> {
        cachedExtras?.let { return it }
        val list = mutableListOf<Video>()
        try {
            val file = cacheFile()
            if (!file.isFile) {
                return list
            }
            file.forEachLine { line ->
                val p = line.split('\t')
                if (p.size == 6) {
                    val f = File(p[0])
                    val folder = f.parent ?: return@forEachLine
                    list.add(
                        Video(
                            -1, p[0], folder, f.name, p[1].toLong(), p[2].toLong(),
                            p[3].toInt(), p[4].toInt(), p[5].toLong()
                        )
                    )
                }
            }
            cachedExtras = list
        } catch (e: Exception) {
            list.clear()
        }
        return list
    }

    private fun saveExtrasCache(extras: List<Video>) {
        cachedExtras = extras
        try {
            cacheFile().bufferedWriter().use { writer ->
                for (v in extras) {
                    if (v.path.contains('\t') || v.path.contains('\n')) {
                        continue
                    }
                    writer.write(
                        "${v.path}\t${v.size}\t${v.duration}\t${v.width}\t${v.height}\t${v.modified}\n"
                    )
                }
            }
        } catch (e: Exception) {
            // Cache is best effort.
        }
    }

    private fun queryMediaStore(out: MutableList<Video>) {
        val projection = arrayOf(
            MediaStore.Video.Media._ID, MediaStore.Video.Media.DATA,
            MediaStore.Video.Media.DISPLAY_NAME, MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.DURATION, MediaStore.Video.Media.WIDTH,
            MediaStore.Video.Media.HEIGHT, MediaStore.Video.Media.DATE_MODIFIED
        )
        try {
            appContext.contentResolver.query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI, projection, null, null,
                MediaStore.Video.Media.DATE_MODIFIED + " DESC"
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    val data = cursor.getString(1) ?: continue
                    val file = File(data)
                    if (!file.exists()) {
                        continue
                    }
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
    private fun scanStorage(
        known: Set<String>, cached: Map<String, Video>, out: MutableList<Video>
    ) {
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
                    val old = cached[child.path]
                    if (old != null && old.size == child.length() &&
                        old.modified == child.lastModified() / 1000) {
                        out.add(old)
                    } else {
                        out.add(createVideo(child) ?: continue)
                    }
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

    private fun rootDirectory(): String = Environment.getExternalStorageDirectory().path

    private fun currentDirectory(): String = currentFolder ?: rootDirectory()

    private fun applyViewType() {
        val layoutManager = recyclerView.layoutManager as GridLayoutManager
        layoutManager.spanCount =
            if (viewGrid) (resources.configuration.screenWidthDp / 180).coerceAtLeast(2) else 1
        recyclerView.adapter = adapter
    }

    private fun sortRows(list: List<Row>): List<Row> {
        val comparator: Comparator<Row> = when (sortBy) {
            SORT_NAME -> Comparator { a, b -> a.sortName.compareTo(b.sortName, true) }
            SORT_TYPE -> Comparator { a, b ->
                a.sortName.substringAfterLast('.', "")
                    .compareTo(b.sortName.substringAfterLast('.', ""), true)
            }
            SORT_SIZE -> Comparator { a, b -> a.sortSize.compareTo(b.sortSize) }
            else -> Comparator { a, b -> a.sortModified.compareTo(b.sortModified) }
        }
        val sorted = list.sortedWith(comparator)
        return if (sortAscending) sorted else sorted.reversed()
    }

    private fun onToolbarMenuItemClicked(item: MenuItem): Boolean {
        val fileList = (requireActivity() as FileListActivity).fileListFragment()
        val directory = currentDirectory()
        return when (item.itemId) {
            R.id.action_new -> {
                val anchor = toolbar.findViewById<View>(R.id.action_new)
                if (anchor != null) {
                    PopupMenu(anchor.context, anchor).apply {
                        inflate(R.menu.file_list_speed_dial)
                        setOnMenuItemClickListener { menuItem ->
                            when (menuItem.itemId) {
                                R.id.action_create_file ->
                                    fileList.showCreateFileExternal(Paths.get(directory))
                                R.id.action_create_directory ->
                                    fileList.showCreateDirectoryExternal(Paths.get(directory))
                            }
                            true
                        }
                        show()
                    }
                }
                true
            }
            R.id.action_view_list -> {
                item.isChecked = true
                viewGrid = false
                applyViewType()
                true
            }
            R.id.action_view_grid -> {
                item.isChecked = true
                viewGrid = true
                applyViewType()
                true
            }
            R.id.action_sort_by_name -> {
                item.isChecked = true
                sortBy = SORT_NAME
                render(false)
                true
            }
            R.id.action_sort_by_type -> {
                item.isChecked = true
                sortBy = SORT_TYPE
                render(false)
                true
            }
            R.id.action_sort_by_size -> {
                item.isChecked = true
                sortBy = SORT_SIZE
                render(false)
                true
            }
            R.id.action_sort_by_last_modified -> {
                item.isChecked = true
                sortBy = SORT_MODIFIED
                render(false)
                true
            }
            R.id.action_sort_order_ascending -> {
                sortAscending = !sortAscending
                item.isChecked = sortAscending
                render(false)
                true
            }
            R.id.action_sort_directories_first -> {
                sortDirectoriesFirst = !sortDirectoriesFirst
                item.isChecked = sortDirectoriesFirst
                render(false)
                true
            }
            R.id.action_new_task -> {
                fileList.openInNewTask(Paths.get(directory))
                true
            }
            R.id.action_navigate_up -> {
                val folder = currentFolder
                if (folder != null) {
                    val parent = parentFolder(folder)
                    if (parent != null) showVideos(parent) else showFolders()
                }
                true
            }
            R.id.action_refresh -> {
                loadVideos()
                true
            }
            R.id.action_select_all -> {
                adapter.rows.forEach { selectedKeys.add(it.key) }
                updateActionMode()
                adapter.notifyDataSetChanged()
                true
            }
            R.id.action_copy_path -> {
                fileList.copyPath(Paths.get(directory))
                true
            }
            R.id.action_open_in_terminal -> {
                Terminal.open(directory, requireContext())
                true
            }
            R.id.action_add_bookmark -> {
                fileList.addBookmarkExternal(Paths.get(directory))
                true
            }
            R.id.action_create_shortcut -> {
                fileList.createShortcutExternal(Paths.get(directory))
                true
            }
            else -> false
        }
    }

    private fun updatePasteBar(pasteState: PasteState) {
        val files = pasteState.files
        if (files.isEmpty()) {
            pasteToolbar.visibility = View.GONE
            return
        }
        val allArchive = files.all { it.path.isArchivePath }
        pasteToolbar.title = getString(
            if (pasteState.copy) {
                if (allArchive) {
                    R.string.file_list_paste_extract_title_format
                } else {
                    R.string.file_list_paste_copy_title_format
                }
            } else {
                R.string.file_list_paste_move_title_format
            }, files.size
        )
        pasteToolbar.menu.findItem(R.id.action_paste)?.setTitle(
            if (allArchive) R.string.file_list_paste_action_extract_here else R.string.paste
        )
        pasteToolbar.visibility = View.VISIBLE
    }

    private fun parentFolder(folder: String): String? {
        val root = Environment.getExternalStorageDirectory().path
        val parent = File(folder).parent ?: return null
        return if (parent != root && parent.startsWith("$root/")) parent else null
    }

    private fun showFolders() {
        clearSelection()
        currentFolder = null
        render(true)
    }

    private fun showVideos(folder: String) {
        clearSelection()
        currentFolder = folder
        render(true)
    }

    private fun render(scrollToTop: Boolean) {
        lastVideos = videos
        if (loaded) {
            swipeRefreshLayout.isRefreshing = false
        }
        val folder = currentFolder
        val rootTitle = getString(R.string.video_browser_title)
        val storageName = storageName()
        val root = Environment.getExternalStorageDirectory().path
        val dir = folder ?: root
        // Group by the next path segment below dir, so folders nest like in the file list.
        val direct = mutableListOf<Video>()
        val children = LinkedHashMap<String, MutableList<Video>>()
        for (video in videos) {
            when {
                video.folder == dir -> direct.add(video)
                video.folder.startsWith("$dir/") -> {
                    val next = video.folder.removePrefix("$dir/").substringBefore('/')
                    children.getOrPut("$dir/$next") { mutableListOf() }.add(video)
                }
                folder == null -> children.getOrPut(video.folder) { mutableListOf() }.add(video)
            }
        }
        val folderRows = children.entries
            .map { entry -> entry to entry.value.maxOf { it.modified } }
            .map { (entry, latest) ->
                Row(
                    entry.key, entry.value,
                    File(entry.key).name, entry.value.sumOf { it.size }, latest,
                    getString(
                        R.string.video_browser_folder_title, File(entry.key).name,
                        entry.value.size
                    ),
                    formatDate(latest) + "   " +
                        entry.value.sumOf { it.size }.asFileSize()
                            .formatHumanReadable(requireContext()),
                    null
                ) { showVideos(entry.key) }
            }
        val videoRows = direct
            .map { video ->
                val resolution = if (video.width > 0 && video.height > 0) {
                    "${video.width}×${video.height}   "
                } else {
                    ""
                }
                Row(
                    video.path, listOf(video),
                    video.name, video.size, video.modified,
                    video.name,
                    resolution + formatDuration(video.duration) + "\n" +
                        video.size.asFileSize().formatHumanReadable(requireContext()) + "   " +
                        formatDate(video.modified),
                    video
                ) { openVideo(video) }
            }
        val sortedFolderRows = sortRows(folderRows)
        val sortedVideoRows = sortRows(videoRows)
        val rows: List<Row> = if (sortDirectoriesFirst) {
            sortedFolderRows + sortedVideoRows
        } else {
            sortRows(folderRows + videoRows)
        }
        toolbar.title = if (folder == null) rootTitle else File(folder).name
        toolbar.subtitle = when {
            videoRows.isEmpty() -> getString(R.string.video_browser_folder_count, folderRows.size)
            folderRows.isEmpty() -> getString(R.string.video_browser_file_count, videoRows.size)
            else -> getString(
                R.string.video_browser_mixed_count, folderRows.size, videoRows.size
            )
        }
        breadcrumbLayout.setData(
            if (folder == null) {
                BreadcrumbData(listOf(BREADCRUMB_ROOT_PATH), listOf({ _ -> storageName }), 0)
            } else {
                breadcrumbDataFor(folder, storageName)
            }
        )
        val filtered = if (query.isEmpty()) {
            rows
        } else {
            rows.filter {
                it.title.contains(query, ignoreCase = true) ||
                    it.description.contains(query, ignoreCase = true)
            }
        }
        adapter.rows = filtered
        adapter.notifyDataSetChanged()
        if (scrollToTop) {
            recyclerView.scrollToPosition(0)
        }
        emptyView.visibility = if (loaded && filtered.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun storageName(): String =
        try {
            storageManager.primaryStorageVolume.getDescriptionCompat(requireContext())
        } catch (e: Throwable) {
            getString(R.string.video_browser_storage_name)
        }

    private fun breadcrumbDataFor(folder: String, storageName: String): BreadcrumbData {
        val root = Environment.getExternalStorageDirectory().path
        val paths = mutableListOf(BREADCRUMB_ROOT_PATH)
        val names = mutableListOf<(android.content.Context) -> String>({ _ -> storageName })
        if (folder == root || folder.startsWith("$root/")) {
            var current = root
            for (segment in folder.removePrefix(root).split('/').filter { it.isNotEmpty() }) {
                current = "$current/$segment"
                paths.add(Paths.get(current))
                names.add { _ -> segment }
            }
        } else {
            paths.add(Paths.get(folder))
            names.add { _ -> File(folder).name }
        }
        return BreadcrumbData(paths, names, paths.size - 1)
    }

    private fun clearSelection() {
        selectedKeys.clear()
        if (actionMode.isActive) {
            actionMode.finish(false)
        }
    }

    private fun toggleSelection(row: Row) {
        if (!selectedKeys.remove(row.key)) {
            selectedKeys.add(row.key)
        }
        updateActionMode()
        adapter.notifyDataSetChanged()
    }

    private fun updateActionMode() {
        if (selectedKeys.isEmpty()) {
            if (actionMode.isActive) {
                actionMode.finish()
            }
            return
        }
        actionMode.title = getString(R.string.file_list_select_title_format, selectedKeys.size)
        actionMode.setMenuResource(R.menu.video_browser_select)
        actionMode.menu.findItem(R.id.action_encrypt)?.isVisible =
            adapter.rows.none { it.key in selectedKeys && it.video == null }
        if (!actionMode.isActive) {
            actionMode.start(object : ToolbarActionMode.Callback {
                override fun onToolbarActionModeMenuItemClicked(
                    toolbarActionMode: ToolbarActionMode,
                    item: MenuItem
                ): Boolean = onSelectionMenuItemClicked(item)

                override fun onToolbarActionModeFinished(toolbarActionMode: ToolbarActionMode) {
                    selectedKeys.clear()
                    adapter.notifyDataSetChanged()
                }
            })
        }
    }

    private fun selectedVideos(): List<Video> =
        adapter.rows.filter { it.key in selectedKeys }.flatMap { it.members }.distinctBy { it.path }

    private fun onSelectionMenuItemClicked(item: MenuItem): Boolean =
        when (item.itemId) {
            R.id.action_select_all -> {
                adapter.rows.forEach { selectedKeys.add(it.key) }
                updateActionMode()
                adapter.notifyDataSetChanged()
                true
            }
            R.id.action_share -> {
                shareVideos(selectedVideos())
                true
            }
            R.id.action_cut -> {
                withSelectedFileItems { fileList, files ->
                    fileList.cutExternal(files)
                    toastPasteHint()
                }
                true
            }
            R.id.action_copy -> {
                withSelectedFileItems { fileList, files ->
                    fileList.copyExternal(files)
                    toastPasteHint()
                }
                true
            }
            R.id.action_archive -> {
                withSelectedFileItems { fileList, files -> fileList.archiveExternal(files) }
                true
            }
            R.id.action_encrypt -> {
                withSelectedFileItems { fileList, files -> fileList.encryptExternal(files) }
                true
            }
            R.id.action_delete -> {
                withSelectedFileItems { fileList, files -> fileList.deleteExternal(files) }
                true
            }
            else -> false
        }

    private fun videoUri(video: Video): Uri =
        if (video.id >= 0) {
            ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, video.id)
        } else {
            Paths.get(video.path).fileProviderUri
        }

    private fun shareVideos(list: List<Video>) {
        if (list.isEmpty()) {
            return
        }
        val uris = ArrayList(list.map { videoUri(it) })
        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(
                Intent.EXTRA_STREAM, uris
            )
        }
        intent.setType("video/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivitySafe(Intent.createChooser(intent, getString(R.string.share)))
    }

    fun onFilesDeleted(paths: List<String>) {
        clearSelection()
        videos = videos.filter { video ->
            paths.none { video.path == it || video.path.startsWith("$it/") }
        }
        saveExtrasCache(
            (cachedExtras ?: emptyList()).filter { video ->
                paths.none { video.path == it || video.path.startsWith("$it/") }
            }
        )
        var target = currentFolder
        while (target != null &&
            videos.none { it.folder == target || it.folder.startsWith("$target/") }) {
            target = parentFolder(target)
        }
        if (target != currentFolder) {
            if (target == null) showFolders() else showVideos(target)
        } else {
            render(false)
        }
        view?.postDelayed({ if (view != null) loadVideos() }, 2000)
    }

    private fun withSelectedFileItems(action: (FileListFragment, FileItemSet) -> Unit) {
        val keys = selectedKeys.toList()
        Thread {
            val set = fileItemSetOf()
            for (key in keys) {
                try {
                    set.add(Paths.get(key).loadFileItem())
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
            activity?.runOnUiThread {
                val host = activity as? FileListActivity
                if (view == null || host == null || set.isEmpty()) {
                    return@runOnUiThread
                }
                clearSelection()
                action(host.fileListFragment(), set)
            }
        }.start()
    }

    private fun showItemActions(key: String) {
        Thread {
            val item = try {
                Paths.get(key).loadFileItem()
            } catch (e: Exception) {
                return@Thread
            }
            activity?.runOnUiThread {
                val host = activity as? FileListActivity
                if (view != null && host != null) {
                    host.fileListFragment().showFileItemActions(item)
                }
            }
        }.start()
    }

    private fun toastPasteHint() {
        Toast.makeText(requireContext(), R.string.video_browser_paste_hint, Toast.LENGTH_SHORT)
            .show()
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

    private fun loadThumbnail(holder: RowAdapter.ViewHolder, video: Video) {
        try {
            thumbnailExecutor.execute {
                val bitmap = createThumbnail(video) ?: return@execute
                holder.thumbnailImage.post {
                    if (holder.thumbnailImage.tag === video) {
                        holder.thumbnailImage.setImageBitmap(bitmap)
                        holder.thumbnailImage.visibility = View.VISIBLE
                        holder.iconImage.visibility = if (viewGrid) View.VISIBLE else View.GONE
                        holder.thumbnailIconImage?.visibility = View.GONE
                    }
                }
            }
        } catch (e: RejectedExecutionException) {
            // The activity is being destroyed.
        }
    }

    private fun thumbnailKey(video: Video): String = video.path + "|" + video.modified

    private fun createThumbnail(video: Video): Bitmap? {
        val bitmap = createThumbnailUncached(video)
        if (bitmap != null) {
            thumbnailCache.put(thumbnailKey(video), bitmap)
        }
        return bitmap
    }

    private fun createThumbnailUncached(video: Video): Bitmap? {
        if (video.id >= 0 && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            try {
                return appContext.contentResolver.loadThumbnail(
                    ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, video.id),
                    android.util.Size(THUMBNAIL_SIZE, THUMBNAIL_SIZE), null
                )
            } catch (e: Exception) {
                // Fall back to reading a frame.
            }
        }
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

        override fun getItemViewType(position: Int): Int = if (viewGrid) 1 else 0

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder =
            ViewHolder(
                LayoutInflater.from(parent.context).inflate(
                    if (viewType == 1) R.layout.file_item_grid else R.layout.file_item_list,
                    parent, false
                )
            )

        override fun getItemCount(): Int = rows.size

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val row = rows[position]
            holder.nameText.text = row.title
            holder.descriptionText?.text = row.description
            holder.itemLayout.isChecked = row.key in selectedKeys
            holder.itemView.setOnClickListener {
                if (selectedKeys.isEmpty()) row.onClick() else toggleSelection(row)
            }
            holder.itemView.setOnLongClickListener {
                if (selectedKeys.isEmpty()) showItemActions(row.key) else toggleSelection(row)
                true
            }
            holder.iconLayout.setOnClickListener { toggleSelection(row) }
            holder.menuButton.setOnClickListener { showItemActions(row.key) }
            val video = row.video
            holder.thumbnailImage.tag = video
            holder.thumbnailImage.visibility = View.GONE
            holder.directoryThumbnailImage?.visibility =
                if (video == null) View.VISIBLE else View.GONE
            holder.thumbnailOutlineView?.visibility =
                if (video == null) View.GONE else View.VISIBLE
            holder.iconImage.visibility = View.VISIBLE
            holder.iconImage.setImageResource(
                if (video == null) R.drawable.file_directory_icon else R.drawable.file_video_icon
            )
            holder.thumbnailIconImage?.apply {
                if (video == null) {
                    visibility = View.GONE
                } else {
                    visibility = View.VISIBLE
                    setImageResource(R.drawable.file_video_icon)
                }
            }
            if (video != null) {
                val cached = thumbnailCache.get(thumbnailKey(video))
                if (cached != null) {
                    holder.thumbnailImage.setImageBitmap(cached)
                    holder.thumbnailImage.visibility = View.VISIBLE
                    holder.iconImage.visibility = if (viewGrid) View.VISIBLE else View.GONE
                    holder.thumbnailIconImage?.visibility = View.GONE
                } else {
                    loadThumbnail(holder, video)
                }
            }
        }

        inner class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
            val itemLayout: CheckableForegroundLinearLayout =
                itemView as CheckableForegroundLinearLayout
            val iconLayout: View = itemView.findViewById(R.id.iconLayout)
            val iconImage: ImageView = itemView.findViewById(R.id.iconImage)
            val thumbnailImage: ImageView = itemView.findViewById(R.id.thumbnailImage)
            val nameText: TextView = itemView.findViewById(R.id.nameText)
            val descriptionText: TextView? = itemView.findViewById(R.id.descriptionText)
            val directoryThumbnailImage: ImageView? =
                itemView.findViewById(R.id.directoryThumbnailImage)
            val thumbnailOutlineView: View? = itemView.findViewById(R.id.thumbnailOutlineView)
            val thumbnailIconImage: ImageView? = itemView.findViewById(R.id.thumbnailIconImage)
            val menuButton: View = itemView.findViewById(R.id.menuButton)

            init {
                itemView.findViewById<View>(R.id.appIconBadgeImage).visibility = View.GONE
                itemView.findViewById<View>(R.id.badgeImage).visibility = View.GONE
            }
        }
    }

    companion object {
        private const val THUMBNAIL_SIZE = 192
        private const val SORT_NAME = 0
        private const val SORT_TYPE = 1
        private const val SORT_SIZE = 2
        private const val SORT_MODIFIED = 3
        private var viewGrid = false
        private var sortBy = SORT_MODIFIED
        private var sortAscending = false
        private var sortDirectoriesFirst = true
        private val thumbnailCache = android.util.LruCache<String, Bitmap>(400)
        private var cachedExtras: List<Video>? = null
        private var lastVideos: List<Video> = emptyList()
        private val BREADCRUMB_ROOT_PATH: Path = Paths.get("/")
        private const val MAX_SCAN_DEPTH = 12
        private val VIDEO_EXTENSIONS = setOf(
            "mp4", "mkv", "avi", "mov", "wmv", "flv", "webm", "3gp", "m4v", "ts", "mpg", "mpeg",
            "rmvb", "rm", "vob", "f4v", "mts", "m2ts"
        )
    }
}
