/*
 * Copyright (c) 2019 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 *
 * UI ported from ZipXtract (GPL-3.0) CreateArchiveDialogFragment.
 */
package me.zhanghai.android.files.filelist

import android.app.Dialog
import android.os.Bundle
import android.widget.ArrayAdapter
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import kotlinx.parcelize.Parcelize
import me.zhanghai.android.files.R
import me.zhanghai.android.files.filejob.ArchiveBatch
import me.zhanghai.android.files.util.ParcelableArgs
import me.zhanghai.android.files.util.args
import me.zhanghai.android.files.util.layoutInflater
import me.zhanghai.android.files.util.putArgs
import me.zhanghai.android.files.util.show
import me.zhanghai.android.libarchive.Archive

class CreateArchiveDialogFragment : androidx.fragment.app.DialogFragment() {
    private val args by args<Args>()

    private val listener: Listener
        get() = requireParentFragment() as Listener

    private val formatOptions = linkedMapOf(
        "ZIP" to Archive.FORMAT_ZIP,
        "7Z" to Archive.FORMAT_7ZIP,
        "TAR" to Archive.FORMAT_TAR,
        "TAR.GZ" to Archive.FORMAT_TAR,
        "TAR.XZ" to Archive.FORMAT_TAR,
        "TAR.ZSTD" to Archive.FORMAT_TAR
    )
    private val filterForFormat = linkedMapOf(
        "ZIP" to Archive.FILTER_NONE,
        "7Z" to Archive.FILTER_NONE,
        "TAR" to Archive.FILTER_NONE,
        "TAR.GZ" to Archive.FILTER_GZIP,
        "TAR.XZ" to Archive.FILTER_XZ,
        "TAR.ZSTD" to Archive.FILTER_ZSTD
    )
    private val compressionOptions = listOf(
        "不压缩", "最快", "快速", "标准", "最大", "极限"
    )
    // ZIP can only encrypt content; 7z can also encrypt the file names (header).
    private fun encryptionOptionsFor(format: String): List<String> = when (format) {
        "ZIP" -> listOf("无", "AES-256")
        "7Z" -> listOf("无", "AES-256", "AES-256（含文件名）")
        else -> listOf("无")
    }
    private val splitOptions = linkedMapOf(
        "不分卷" to 0L,
        "10 MB" to 10L * 1024 * 1024,
        "50 MB" to 50L * 1024 * 1024,
        "100 MB" to 100L * 1024 * 1024,
        "500 MB" to 500L * 1024 * 1024,
        "1 GB" to 1024L * 1024 * 1024
    )

    private lateinit var nameEdit: android.widget.EditText
    private lateinit var deleteSourceCheck: android.widget.CheckBox
    private lateinit var separateCheck: android.widget.CheckBox
    private lateinit var nameLayout: com.google.android.material.textfield.TextInputLayout
    private lateinit var formatAuto: MaterialAutoCompleteTextView
    private lateinit var compressionAuto: MaterialAutoCompleteTextView
    private lateinit var encryptionAuto: MaterialAutoCompleteTextView
    private lateinit var passwordLayout: com.google.android.material.textfield.TextInputLayout
    private lateinit var passwordEdit: android.widget.EditText
    private lateinit var splitAuto: MaterialAutoCompleteTextView
    private lateinit var compressionLayout: com.google.android.material.textfield.TextInputLayout
    private lateinit var encryptionLayout: com.google.android.material.textfield.TextInputLayout
    private lateinit var moreButton: android.view.View

    // The user's own compression choice. Plain TAR locks the field to "不压缩", and this keeps
    // the choice so it comes back (and is what gets saved) when switching to another format.
    private var lastCompression = "快速"

    // 7z solid mode, toggled from the overflow menu in the dialog title. libarchive always writes
    // solid 7z, so turning it off makes the job use 7-Zip-JBinding.
    private var solid = false

    private fun createTitleView(context: android.content.Context): android.view.View {
        solid = context.getSharedPreferences(PREFERENCES_NAME, 0).getBoolean(KEY_SOLID, false)
        val titleView = context.layoutInflater.inflate(
            R.layout.dialog_create_archive_title, null, false
        )
        moreButton = titleView.findViewById(R.id.moreButton)
        moreButton.setOnClickListener { anchor ->
            val menu = android.widget.PopupMenu(context, anchor)
            menu.menu.add(R.string.file_create_archive_solid).apply {
                isCheckable = true
                isChecked = solid
            }
            menu.setOnMenuItemClickListener { item ->
                solid = !solid
                item.isChecked = solid
                true
            }
            menu.show()
        }
        return titleView
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val context = requireContext()
        val root = context.layoutInflater.inflate(R.layout.dialog_create_archive, null, false)

        nameLayout = root.findViewById(R.id.nameLayout)
        nameEdit = root.findViewById(R.id.nameEditText)
        formatAuto = root.findViewById(R.id.formatAutoComplete)
        compressionAuto = root.findViewById(R.id.compressionMethodAutoComplete)
        compressionLayout = root.findViewById(R.id.compressionMethodDropdown)
        encryptionAuto = root.findViewById(R.id.encryptionAutoComplete)
        encryptionLayout = root.findViewById(R.id.encryptionDropdown)
        passwordLayout = root.findViewById(R.id.passwordLayout)
        passwordEdit = root.findViewById(R.id.passwordEditText)
        splitAuto = root.findViewById(R.id.splitAutoComplete)
        deleteSourceCheck = root.findViewById(R.id.deleteSourceCheckBox)
        separateCheck = root.findViewById(R.id.separateArchiveCheckBox)
        deleteSourceCheck.isChecked = false
        separateCheck.isChecked = false
        separateCheck.isVisible = args.files.size > 1
        separateCheck.setOnCheckedChangeListener { _, isChecked ->
            nameLayout.isVisible = !isChecked
        }

        val dialog = MaterialAlertDialogBuilder(context, R.style.MaterialDialog)
            .setCustomTitle(createTitleView(context))
            .setView(root)
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()

        initDropdowns(context)
        initDefaultName()
        return dialog
    }

    override fun onStart() {
        super.onStart()
        val dialog = dialog as? androidx.appcompat.app.AlertDialog ?: return
        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE)
            .setOnClickListener { onConfirm() }
        dialog.getButton(android.content.DialogInterface.BUTTON_NEGATIVE)
            .setOnClickListener { dismiss() }
    }

    private fun initDropdowns(context: android.content.Context) {
        formatAuto.setAdapter(
            ArrayAdapter(context, android.R.layout.simple_list_item_1, formatOptions.keys.toList())
        )
        val preferences = requireContext().getSharedPreferences(PREFERENCES_NAME, 0)
        formatAuto.setText(
            preferences.getString(KEY_FORMAT, null)?.takeIf { it in formatOptions } ?: "ZIP", false
        )
        compressionAuto.setAdapter(
            ArrayAdapter(context, android.R.layout.simple_list_item_1, compressionOptions)
        )
        lastCompression =
            preferences.getString(KEY_COMPRESSION, null)?.takeIf { it in compressionOptions }
                ?: "快速"
        compressionAuto.setText(lastCompression, false)
        compressionAuto.setOnItemClickListener { _, _, _, _ ->
            lastCompression = compressionAuto.text.toString()
        }
        // refreshEncryptionOptions() maps any non-"无" text to the format's encrypted option.
        encryptionAuto.setText(
            if (preferences.getBoolean(KEY_ENCRYPTED, false)) "AES-256" else "无", false
        )
        refreshEncryptionOptions()
        splitAuto.setAdapter(
            ArrayAdapter(context, android.R.layout.simple_list_item_1, splitOptions.keys.toList())
        )
        splitAuto.setText(
            preferences.getString(KEY_SPLIT, null)?.takeIf { it in splitOptions } ?: "不分卷",
            false
        )
        encryptionAuto.setOnItemClickListener { _, _, _, _ -> updatePasswordVisibility() }
        formatAuto.setOnItemClickListener { _, _, _, _ ->
            refreshEncryptionOptions()
            refreshCompressionOptions()
            refreshMoreButton()
            applyExtension(formatAuto.text.toString())
        }
        refreshCompressionOptions()
        refreshMoreButton()
    }

    // A locked dropdown is greyed out and loses its arrow, so it reads as a fixed value.
    private fun setDropdownLocked(
        layout: com.google.android.material.textfield.TextInputLayout,
        autoComplete: MaterialAutoCompleteTextView,
        locked: Boolean
    ) {
        layout.isEnabled = !locked
        autoComplete.isEnabled = !locked
        layout.endIconMode = if (locked) {
            com.google.android.material.textfield.TextInputLayout.END_ICON_NONE
        } else {
            com.google.android.material.textfield.TextInputLayout.END_ICON_DROPDOWN_MENU
        }
    }

    // Plain TAR does not compress at all, so its compression method is fixed to "不压缩".
    private fun refreshCompressionOptions() {
        val locked = formatAuto.text.toString().ifBlank { "ZIP" } == "TAR"
        compressionAuto.setText(if (locked) compressionOptions.first() else lastCompression, false)
        setDropdownLocked(compressionLayout, compressionAuto, locked)
    }

    // 7z solid mode is the only thing in the title menu, and it only applies to 7Z.
    private fun refreshMoreButton() {
        moreButton.visibility = if (formatAuto.text.toString() == "7Z") {
            android.view.View.VISIBLE
        } else {
            android.view.View.INVISIBLE
        }
    }

    // Offer only the encryption options the selected format supports, keeping an "encrypted"
    // choice (and the typed password) when switching between formats that both support it.
    private fun refreshEncryptionOptions() {
        val options = encryptionOptionsFor(formatAuto.text.toString().ifBlank { "ZIP" })
        val current = encryptionAuto.text.toString()
        encryptionAuto.setAdapter(
            ArrayAdapter(requireContext(), android.R.layout.simple_list_item_1, options)
        )
        encryptionAuto.setText(
            when {
                current in options -> current
                current != "无" && options.size > 1 -> options[1]
                else -> "无"
            },
            false
        )
        // Formats without encryption (the whole TAR family) show a fixed "无".
        setDropdownLocked(encryptionLayout, encryptionAuto, options.size == 1)
        updatePasswordVisibility()
    }

    private fun updatePasswordVisibility() {
        val hasEncryption = encryptionAuto.text.toString() != "无"
        passwordLayout.visibility =
            if (hasEncryption) android.view.View.VISIBLE else android.view.View.GONE
        passwordLayout.isEnabled = hasEncryption
        if (!hasEncryption) {
            passwordEdit.text?.clear()
        }
    }

    private fun initDefaultName() {
        val files = args.files
        val baseName = if (files.size == 1) {
            files.single().path.fileName.toString().substringBeforeLast('.')
        } else {
            files.first().path.parent?.fileName?.toString() ?: "archive"
        }
        nameEdit.setText("$baseName.zip")
        applyExtension(formatAuto.text.toString())
    }

    private fun applyExtension(format: String) {
        val current = nameEdit.text?.toString().orEmpty()
        if (current.isBlank()) return
        val base = stripArchiveExtension(current)
        val ext = when (format) {
            "ZIP" -> "zip"
            "7Z" -> "7z"
            "TAR" -> "tar"
            "TAR.GZ" -> "tar.gz"
            "TAR.XZ" -> "tar.xz"
            "TAR.ZSTD" -> "tar.zst"
            else -> "zip"
        }
        nameEdit.setText("$base.$ext")
    }

    private fun onConfirm() {
        val formatLabel = formatAuto.text.toString().ifBlank { "ZIP" }
        nameLayout.error = null
        passwordLayout.error = null
        val baseName = stripArchiveExtension(nameEdit.text?.toString().orEmpty().trim())
        val separate = separateCheck.isChecked && args.files.size > 1
        if (!separate && baseName.isEmpty()) {
            nameLayout.error = getString(R.string.file_name_error_empty)
            return
        }
        val name = "$baseName." + when (formatLabel) {
            "ZIP" -> "zip"
            "7Z" -> "7z"
            "TAR" -> "tar"
            "TAR.GZ" -> "tar.gz"
            "TAR.XZ" -> "tar.xz"
            "TAR.ZSTD" -> "tar.zst"
            else -> "zip"
        }
        val splitSize = splitOptions[splitAuto.text.toString()] ?: 0L
        if (!separate && (listener.hasFileWithName(name) ||
            (splitSize > 0L && (1..MAX_SPLIT_VOLUMES_TO_CHECK).any {
                listener.hasFileWithName("$name.%03d".format(it))
            }))) {
            nameLayout.error = getString(R.string.file_name_error_already_exists)
            return
        }
        val format = formatOptions[formatLabel] ?: Archive.FORMAT_ZIP
        val filter = filterForFormat[formatLabel] ?: Archive.FILTER_NONE
        val encryptionLabel = encryptionAuto.text.toString()
        val encryptFileNames = encryptionLabel == "AES-256（含文件名）" && formatLabel == "7Z"
        val password = if (encryptionLabel != "无") {
            val enteredPassword = passwordEdit.text?.toString().orEmpty()
            if (enteredPassword.isEmpty()) {
                passwordLayout.error = getString(R.string.file_create_archive_password_required)
                return
            }
            enteredPassword
        } else {
            null
        }
        val compressionLevel =
            compressionOptions.indexOf(compressionAuto.text.toString()).takeIf { it >= 0 } ?: 2
        requireContext().getSharedPreferences(PREFERENCES_NAME, 0).edit()
            .putString(KEY_FORMAT, formatLabel)
            .putString(KEY_COMPRESSION, lastCompression)
            .putString(KEY_SPLIT, splitAuto.text.toString())
            .putBoolean(KEY_ENCRYPTED, encryptionLabel != "无")
            .putBoolean(KEY_SOLID, solid)
            .apply()
        val deleteSources = deleteSourceCheck.isChecked
        if (separate) {
            val extension = name.removePrefix(baseName)
            val batch = ArchiveBatch(args.files.size)
            for (file in args.files.toList()) {
                val fileName = file.path.fileName.toString()
                val single = fileItemSetOf(file)
                val fileBase = fileName.substringBeforeLast('.', fileName).ifEmpty { fileName }
                listener.archive(
                    single, fileBase + extension,
                    format, filter, password, splitSize, compressionLevel, encryptFileNames, solid,
                    deleteSources, batch
                )
            }
        } else {
            listener.archive(
                args.files, name, format, filter, password, splitSize, compressionLevel,
                encryptFileNames, solid, deleteSources, null
            )
        }
        dismiss()
    }

    companion object {
        private const val MAX_SPLIT_VOLUMES_TO_CHECK = 200
        private const val PREFERENCES_NAME = "create_archive"
        private const val KEY_FORMAT = "format"
        private const val KEY_COMPRESSION = "compression"
        private const val KEY_SPLIT = "split"
        private const val KEY_ENCRYPTED = "encrypted"
        private const val KEY_SOLID = "solid"

        private val archiveExtensions =
            listOf(".tar.gz", ".tar.xz", ".tar.zst", ".zip", ".7z", ".tar")

        /** Strips only a known archive extension, so names like "v1.2.3" stay intact. */
        private fun stripArchiveExtension(name: String): String {
            val lowerName = name.lowercase()
            val extension = archiveExtensions.firstOrNull { lowerName.endsWith(it) }
                ?: return name
            return name.dropLast(extension.length)
        }

        fun show(files: FileItemSet, fragment: Fragment) {
            CreateArchiveDialogFragment().putArgs(Args(files)).show(fragment)
        }
    }

    @Parcelize
    class Args(val files: FileItemSet) : ParcelableArgs

    interface Listener : FileNameDialogFragment.Listener {
        fun archive(
            files: FileItemSet,
            name: String,
            format: Int,
            filter: Int,
            password: String?,
            splitSize: Long,
            compressionLevel: Int,
            encryptFileNames: Boolean,
            sevenZipSolid: Boolean,
            deleteSources: Boolean,
            batch: ArchiveBatch?
        )
    }
}
