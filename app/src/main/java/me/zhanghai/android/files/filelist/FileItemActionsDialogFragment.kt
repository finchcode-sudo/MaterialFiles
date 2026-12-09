/*
 * New feature: bottom sheet action dialog for file list items.
 */
package me.zhanghai.android.files.filelist

import android.app.Dialog
import android.os.Bundle
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.fragment.app.Fragment
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import kotlinx.parcelize.Parcelize
import me.zhanghai.android.files.R
import me.zhanghai.android.files.file.FileItem
import me.zhanghai.android.files.file.fileSize
import me.zhanghai.android.files.file.formatShort
import me.zhanghai.android.files.provider.archive.isArchivePath
import me.zhanghai.android.files.util.ParcelableArgs
import me.zhanghai.android.files.util.args
import me.zhanghai.android.files.util.layoutInflater
import me.zhanghai.android.files.util.putArgs
import me.zhanghai.android.files.util.show

class FileItemActionsDialogFragment : BottomSheetDialogFragment() {
    private val args by args<Args>()

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val dialog = super.onCreateDialog(savedInstanceState) as BottomSheetDialog
        val context = requireContext()
        val root = context.layoutInflater
            .inflate(R.layout.dialog_file_item_actions, null, false) as ViewGroup
        val titleText = root.findViewById<TextView>(R.id.titleText)
        val subtitleText = root.findViewById<TextView>(R.id.subtitleText)
        val container = root.findViewById<LinearLayout>(R.id.actionContainer)

        val file = args.file
        titleText.text = file.name
        subtitleText.text = buildSubtitle(file)

        for (action in buildActions(file)) {
            val row = context.layoutInflater
                .inflate(R.layout.dialog_file_item_action_row, container, false)
            row.findViewById<ImageView>(R.id.actionIcon)
                .setImageResource(action.iconRes)
            row.findViewById<TextView>(R.id.actionText).setText(action.titleRes)
            row.setOnClickListener {
                dismiss()
                performAction(action.id, file)
            }
            container.addView(row)
        }

        dialog.setContentView(root)
        dialog.window?.setLayout(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        )
        dialog.behavior.state =
            com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
        return dialog
    }

    private fun buildSubtitle(file: FileItem): String {
        val context = requireContext()
        if (file.attributes.isDirectory) {
            return context.getString(R.string.file_properties_basic_type)
        }
        val time = file.attributes.lastModifiedTime().toInstant().formatShort(context)
        val size = file.attributes.fileSize.formatHumanReadable(context)
        return time + "    " + size
    }

    private enum class ActionId {
        OPEN_WITH,
        MOVE,
        COPY,
        RENAME,
        DELETE,
        EXTRACT,
        ARCHIVE,
        SHARE,
        COPY_PATH,
        BOOKMARK,
        SHORTCUT,
        INFO
    }

    private class Action(
        val id: ActionId,
        @StringRes val titleRes: Int,
        @DrawableRes val iconRes: Int
    )

    private fun buildActions(file: FileItem): List<Action> {
        val actions = mutableListOf<Action>()
        val path = file.path
        val isReadOnly = path.fileSystem.isReadOnly
        val isArchivePath = path.isArchivePath
        actions += Action(
            ActionId.OPEN_WITH, R.string.file_item_action_open_with,
            R.drawable.open_with_icon_control_normal_24dp
        )
        if (!isReadOnly) {
            actions += Action(
                ActionId.MOVE, R.string.file_item_action_move,
                R.drawable.move_icon_control_normal_24dp
            )
        }
        actions += Action(
            ActionId.COPY, R.string.copy, R.drawable.copy_icon_control_normal_24dp
        )
        if (!isReadOnly) {
            actions += Action(
                ActionId.RENAME, R.string.rename, R.drawable.edit_icon
            )
            actions += Action(
                ActionId.DELETE, R.string.delete, R.drawable.delete_icon_control_normal_24dp
            )
        }
        if (file.isArchiveFile) {
            actions += Action(
                ActionId.EXTRACT, R.string.file_item_action_extract,
                R.drawable.extract_icon_control_normal_24dp
            )
        }
        if (!isArchivePath) {
            actions += Action(
                ActionId.ARCHIVE, R.string.file_item_action_archive,
                R.drawable.file_archive_icon
            )
        }
        actions += Action(
            ActionId.SHARE, R.string.share, R.drawable.share_icon_control_normal_24dp
        )
        actions += Action(
            ActionId.COPY_PATH, R.string.file_item_action_copy_path,
            R.drawable.copy_path_icon_control_normal_24dp
        )
        if (file.attributes.isDirectory) {
            actions += Action(
                ActionId.BOOKMARK, R.string.file_item_action_add_bookmark,
                R.drawable.bookmark_icon_control_normal_24dp
            )
        }
        actions += Action(
            ActionId.SHORTCUT, R.string.file_item_action_create_shortcut,
            R.drawable.shortcut_icon_control_normal_24dp
        )
        actions += Action(
            ActionId.INFO, R.string.file_item_action_properties,
            R.drawable.information_icon_white_24dp
        )
        return actions
    }

    private fun performAction(id: ActionId, file: FileItem) {
        val listener = requireParentFragment() as Listener
        when (id) {
            ActionId.OPEN_WITH -> listener.openFileWith(file)
            ActionId.MOVE -> listener.moveFile(file)
            ActionId.COPY -> listener.copyFile(file)
            ActionId.RENAME -> listener.showRenameFileDialog(file)
            ActionId.DELETE -> listener.confirmDeleteFile(file)
            ActionId.EXTRACT -> listener.extractFile(file)
            ActionId.ARCHIVE -> listener.showCreateArchiveDialog(file)
            ActionId.SHARE -> listener.shareFile(file)
            ActionId.COPY_PATH -> listener.copyPath(file)
            ActionId.BOOKMARK -> listener.addBookmark(file)
            ActionId.SHORTCUT -> listener.createShortcut(file)
            ActionId.INFO -> listener.showPropertiesDialog(file)
        }
    }

    companion object {
        fun show(file: FileItem, fragment: Fragment) {
            FileItemActionsDialogFragment().putArgs(Args(file)).show(fragment)
        }
    }

    @Parcelize
    class Args(val file: FileItem) : ParcelableArgs

    interface Listener {
        fun openFileWith(file: FileItem)
        fun moveFile(file: FileItem)
        fun copyFile(file: FileItem)
        fun confirmDeleteFile(file: FileItem)
        fun showRenameFileDialog(file: FileItem)
        fun extractFile(file: FileItem)
        fun showCreateArchiveDialog(file: FileItem)
        fun shareFile(file: FileItem)
        fun copyPath(file: FileItem)
        fun addBookmark(file: FileItem)
        fun createShortcut(file: FileItem)
        fun showPropertiesDialog(file: FileItem)
    }
}
