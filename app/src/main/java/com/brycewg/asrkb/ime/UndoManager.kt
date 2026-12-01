// Modified for the independent BiBi Keyboard Privacy edition.
package com.brycewg.asrkb.ime

import android.view.inputmethod.InputConnection

internal class UndoManager(
    private val inputHelper: InputConnectionHelper,
    private val maxSnapshots: Int = 3
) {
    private val snapshots = ArrayDeque<UndoSnapshot>(maxSnapshots)
    private var editor: InputConnection? = null

    fun bind(ic: InputConnection?) {
        snapshots.clear()
        editor = ic
    }

    fun owns(ic: InputConnection): Boolean = editor === ic

    fun saveSnapshot(ic: InputConnection, force: Boolean = false): UndoSnapshot? {
        if (!owns(ic)) return null
        val snapshot = inputHelper.captureUndoSnapshot(ic) ?: return null
        if (force || snapshots.lastOrNull() != snapshot) {
            if (snapshots.size == maxSnapshots) snapshots.removeFirst()
            snapshots.addLast(snapshot)
        }
        return snapshot
    }

    fun popAndRestoreSnapshot(ic: InputConnection): Int? {
        if (!owns(ic)) return null
        val snapshot = snapshots.lastOrNull() ?: return null
        if (!inputHelper.restoreSnapshot(ic, snapshot)) return null
        snapshots.removeLast()
        return snapshots.size
    }
}
