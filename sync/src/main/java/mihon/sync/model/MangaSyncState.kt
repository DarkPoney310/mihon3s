package mihon.sync.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber

/** A manga with everything the user did to it, and the little needed to show it before its source is refreshed. */
data class MangaSyncState(
    val sourceId: Long,
    val url: String,
    val title: String,
    val cover: String?,
    val author: String?,
    val sourceName: String,
    val sourceLang: String,
    /** Epoch milliseconds, or null when the manga isn't in the library. */
    val favoriteAt: Stamped<Long?>,
    /** Sync IDs of the categories. */
    val categories: Stamped<Set<String>>,
    val user: Stamped<MangaUserFields>,
    val excludedScanlators: Stamped<Set<String>>,
    /** By tracker ID, null when the manga was unlinked from the tracker. */
    val tracks: Map<Long, Stamped<TrackSyncState?>>,
    /** By chapter URL, only those with a user state. */
    val chapters: Map<String, ChapterSyncState>,
) {
    fun stamps(): List<Stamp> = buildList {
        add(favoriteAt.at)
        add(categories.at)
        add(user.at)
        add(excludedScanlators.at)
        tracks.values.mapTo(this) { it.at }
        chapters.values.forEach { chapter ->
            listOfNotNull(chapter.read, chapter.bookmark, chapter.lastPageRead).mapTo(this) { it.at }
        }
    }

    fun withoutHistoryBefore(millis: Long): MangaSyncState = copy(
        chapters = chapters
            .mapValues { (_, chapter) ->
                if (chapter.history != null &&
                    chapter.history.readAt < millis
                ) {
                    chapter.copy(history = null)
                } else {
                    chapter
                }
            }
            .filterValues { it.hasUserState },
    )

    /** Ignores what comes from the source, which can differ between devices. */
    fun hasSameUserState(other: MangaSyncState): Boolean = withoutSourceFields() == other.withoutSourceFields()

    private fun withoutSourceFields() = copy(
        title = "",
        cover = null,
        author = null,
        sourceName = "",
        sourceLang = "",
        chapters = chapters.mapValues { it.value.withoutSourceFields() },
    )
}

data class MangaUserFields(val notes: String, val readerFlags: Long, val chapterFlags: Long)

/** The fields the user never touched are null. */
data class ChapterSyncState(
    val name: String,
    val number: String?,
    val order: Long,
    val read: Stamped<Boolean>?,
    val bookmark: Stamped<Boolean>?,
    val lastPageRead: Stamped<Int>?,
    val history: HistorySyncState?,
    /** The user cleared the history of what was read up to then, in epoch milliseconds. */
    val historyClearedUntil: Long? = null,
) {
    /** Ignores what comes from the source, which can differ between devices. */
    fun hasSameUserState(other: ChapterSyncState): Boolean = withoutSourceFields() == other.withoutSourceFields()

    internal fun withoutSourceFields() = copy(name = "", number = null, order = 0)

    internal val hasUserState: Boolean
        get() = read != null || bookmark != null || lastPageRead != null || history != null ||
            historyClearedUntil != null
}

data class HistorySyncState(val readAt: Long, val readDurationMs: Long)

@Serializable
data class TrackSyncState(
    @ProtoNumber(1) val remoteId: Long,
    @ProtoNumber(2) val remoteUrl: String,
    @ProtoNumber(3) val libraryId: Long? = null,
    @ProtoNumber(4) val title: String,
    @ProtoNumber(5) val lastChapterRead: Double,
    @ProtoNumber(6) val totalChapters: Long,
    @ProtoNumber(7) val status: Long,
    @ProtoNumber(8) val score: Double,
    @ProtoNumber(9) val startDate: Long? = null,
    @ProtoNumber(10) val finishDate: Long? = null,
    @ProtoNumber(11) val private: Boolean,
)
