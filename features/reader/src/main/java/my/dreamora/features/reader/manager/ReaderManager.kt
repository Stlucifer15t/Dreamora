package my.dreamora.features.reader.manager

import my.dreamora.features.reader.ui.ReaderViewHandlersActions
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
internal class ReaderManager @Inject constructor(
    private val readerSessionProvider: ReaderSessionProvider,
    private val readerViewHandlersActions: ReaderViewHandlersActions
) {
    var session: ReaderSession? = null
        private set

    fun initiateOrGetSession(
        bookUrl: String,
        chapterUrl: String,
        returnToNarration: Boolean = false,
    ): ReaderSession {
        Timber.d("ReaderStart: initiateOrGetSession bookUrl=$bookUrl chapterUrl=$chapterUrl")
        val currentSession = session
        if (currentSession != null && bookUrl == currentSession.bookUrl &&
            (chapterUrl == currentSession.currentChapter.chapterUrl ||
                (returnToNarration && currentSession.readerTextToSpeech.isActive.value))
        ) {
            Timber.d("ReaderStart: reusing session")
            readerViewHandlersActions.introScrollToCurrentChapter = true
            return currentSession
        }

        currentSession?.close()
        readerViewHandlersActions.introScrollToCurrentChapter = false

        Timber.d("ReaderStart: creating new session initialChapterUrl=$chapterUrl")
        val newSession = readerSessionProvider.create(
            bookUrl = bookUrl,
            initialChapterUrl = chapterUrl,
        )
        session = newSession
        newSession.init()

        return newSession
    }

    fun close() {
        Timber.d("ReaderManager.close")
        session?.close()
        session = null
    }

    fun closeNarrationIfDetached(reader: ReaderSession) {
        if (session === reader && readerViewHandlersActions.listView == null) close()
    }

    fun detachSession() {
        Timber.d("ReaderManager.detachSession")
        readerViewHandlersActions.invalidate()
    }
}
