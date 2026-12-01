// Modified for the independent BiBi Keyboard Privacy edition.
package com.brycewg.asrkb.ime

import android.app.Application
import android.content.Context
import android.text.Selection
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.ExtractedText
import android.view.inputmethod.ExtractedTextRequest
import androidx.test.core.app.ApplicationProvider
import com.brycewg.asrkb.store.debug.DebugLogManager
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class InputConnectionHelperStreamingPreviewTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val helper = InputConnectionHelper()
    private val prefix = "existing field "

    @Test fun previewsAndFinalUseOnlyReportedComposingRangeEvenWithDiagnostics() {
        val editor = Editor(context, prefix)
        val session = DictationTextSession(helper)
        DebugLogManager.start(context)
        try {
            session.begin(1, editor, prefix.length, prefix.length)
            session.update(1, editor, "draft")
            session.onSelectionChanged(prefix.length + 5, prefix.length + 5, prefix.length, prefix.length + 5)
            assertEquals(DictationTextSession.Delivery.ACCEPTED, session.complete(1, editor, "final"))
            assertEquals(prefix + "final", editor.editable.toString())
            assertTrue(editor.requests.isEmpty())
        } finally {
            DebugLogManager.stop()
        }
    }

    @Test fun losingTheComposingRangeDoesNotReadOrOverwriteTheFieldEvenAtTheSameCursor() {
        val editor = Editor(context, prefix)
        val session = DictationTextSession(helper)
        session.begin(1, editor, prefix.length, prefix.length)
        session.update(1, editor, "raw")
        session.enterAi(1)
        editor.finishComposingText()
        editor.editable!!.replace(prefix.length, prefix.length + 3, "new")
        session.onSelectionChanged(prefix.length + 3, prefix.length + 3, -1, -1)
        assertEquals(DictationTextSession.Delivery.SKIPPED, session.complete(1, editor, "processed"))
        assertEquals(prefix + "new", editor.editable.toString())
        assertFalse(session.resumeForRetry(2, editor))
        assertTrue(editor.requests.isEmpty())
    }

    @Test fun missingSelectionAndDelayedCallbacksNeedNoEditorReadsForPolishOrContinuousDictation() {
        val editor = Editor(context, prefix)
        val session = DictationTextSession(helper)
        session.begin(1, editor, -1, -1)
        session.update(1, editor, "raw")
        session.enterAi(1)
        session.update(1, editor, "polishing")
        assertEquals(DictationTextSession.Delivery.ACCEPTED, session.complete(1, editor, "polished"))
        session.continueAfterDelivery(editor)
        assertEquals(DictationTextSession.Delivery.ACCEPTED, session.complete(1, editor, " next"))
        assertEquals(prefix + "polished next", editor.editable.toString())
        assertTrue(editor.requests.isEmpty())
    }

    @Test fun reassignedComposingRangeCannotOverwriteAnEarlierPartOfTheField() {
        val editor = Editor(context, prefix)
        val session = DictationTextSession(helper)
        session.begin(1, editor, prefix.length, prefix.length)
        session.update(1, editor, "raw")
        val end = prefix.length + 3
        editor.setComposingRegion(0, end)
        session.onSelectionChanged(end, end, 0, end)
        assertEquals(DictationTextSession.Delivery.SKIPPED, session.complete(1, editor, "final"))
        assertEquals(prefix + "raw", editor.editable.toString())
        assertTrue(editor.requests.isEmpty())
    }

    @Test fun lateInitialSelectionCanBindWithoutExtractingEditorText() {
        val editor = Editor(context, prefix)
        val session = DictationTextSession(helper)
        session.begin(1, editor, -1, -1)
        session.onSelectionChanged(prefix.length, prefix.length, -1, -1)
        session.update(1, editor, "raw")
        val end = prefix.length + 3
        session.onSelectionChanged(end, end, prefix.length, end)
        assertEquals(DictationTextSession.Delivery.ACCEPTED, session.complete(1, editor, "final"))
        assertEquals(prefix + "final", editor.editable.toString())
        assertTrue(editor.requests.isEmpty())
    }

    @Test fun changedEditorCannotReceiveOrDeleteTextFromOldSession() {
        val old = Editor(context, prefix)
        val next = Editor(context, "unrelated")
        val session = DictationTextSession(helper)
        session.begin(1, old, prefix.length, prefix.length)
        session.update(1, old, "draft")
        assertEquals(DictationTextSession.Delivery.SKIPPED, session.complete(1, next, "final"))
        assertEquals("unrelated", next.editable.toString())
        assertTrue(next.requests.isEmpty())
    }

    @Test fun failedWriteLeavesTheLastPreviewAndInvalidatesDelivery() {
        val editor = Editor(context, prefix)
        val session = DictationTextSession(helper)
        session.begin(1, editor, prefix.length, prefix.length)
        session.update(1, editor, "first")
        session.onSelectionChanged(prefix.length + 5, prefix.length + 5, prefix.length, prefix.length + 5)
        editor.rejectCommit = true
        assertEquals(DictationTextSession.Delivery.FAILED, session.complete(1, editor, "second"))
        assertEquals(prefix + "first", editor.editable.toString())
        assertFalse(session.isActive(1))
    }

    @Test fun undoSnapshotsCannotMoveBetweenEditorsOrSurviveRebinding() {
        val old = Editor(context, prefix)
        val next = Editor(context, "another field")
        val undo = UndoManager(helper)
        undo.bind(old)
        assertNotNull(undo.saveSnapshot(old))
        assertEquals(listOf("before:10000", "after:10000"), old.requests)
        assertNull(undo.popAndRestoreSnapshot(next))
        undo.bind(next)
        assertNull(undo.popAndRestoreSnapshot(next))
        undo.bind(null)
        assertNull(undo.saveSnapshot(next))
        assertTrue(next.requests.isEmpty())
    }

    private class Editor(context: Context, initial: String) : BaseInputConnection(View(context), true) {
        val requests = mutableListOf<String>()
        var rejectCommit = false
        init {
            editable!!.append(initial)
            Selection.setSelection(editable, initial.length)
        }
        override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean =
            !rejectCommit && super.commitText(text, newCursorPosition)
        override fun getTextBeforeCursor(n: Int, flags: Int): CharSequence? {
            requests += "before:$n"
            return super.getTextBeforeCursor(n, flags)
        }
        override fun getTextAfterCursor(n: Int, flags: Int): CharSequence? {
            requests += "after:$n"
            return super.getTextAfterCursor(n, flags)
        }
        override fun getSelectedText(flags: Int): CharSequence? {
            requests += "selected"
            return super.getSelectedText(flags)
        }
        override fun getExtractedText(request: ExtractedTextRequest, flags: Int): ExtractedText {
            requests += "selection:${request.hintMaxChars}"
            return ExtractedText().apply {
                selectionStart = Selection.getSelectionStart(editable)
                selectionEnd = Selection.getSelectionEnd(editable)
            }
        }
    }
}
