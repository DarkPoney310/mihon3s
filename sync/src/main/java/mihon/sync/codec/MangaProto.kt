package mihon.sync.codec

import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber
import mihon.sync.model.ChapterSyncState
import mihon.sync.model.HistorySyncState
import mihon.sync.model.MangaSyncState
import mihon.sync.model.MangaUserFields
import mihon.sync.model.Stamp
import mihon.sync.model.Stamped
import mihon.sync.model.TrackSyncState

/**
 * Compact stored form of [MangaSyncState]. A stamp is one number, see [StampPacker]. Stored data outlives the app's
 * version, so a field's number and type can't change and new fields need a default.
 */
@Serializable
internal class MangaProto(
    @ProtoNumber(1) val sourceId: Long,
    @ProtoNumber(2) val url: String,
    @ProtoNumber(3) val title: String,
    @ProtoNumber(4) val cover: String? = null,
    @ProtoNumber(5) val author: String? = null,
    @ProtoNumber(6) val sourceName: String,
    @ProtoNumber(7) val sourceLang: String,
    @ProtoNumber(8) val baseMillis: Long,
    @ProtoNumber(9) val deviceIds: List<String>,
    @ProtoNumber(10) val favoriteAt: Long? = null,
    @ProtoNumber(11) val favoriteStamp: Long,
    @ProtoNumber(12) val categories: List<String> = emptyList(),
    @ProtoNumber(13) val categoriesStamp: Long,
    @ProtoNumber(14) val notes: String,
    @ProtoNumber(15) val readerFlags: Long,
    @ProtoNumber(16) val chapterFlags: Long,
    @ProtoNumber(17) val userStamp: Long,
    @ProtoNumber(18) val excludedScanlators: List<String> = emptyList(),
    @ProtoNumber(19) val excludedScanlatorsStamp: Long,
    @ProtoNumber(20) val tracks: List<TrackProto> = emptyList(),
    @ProtoNumber(21) val chapters: List<ChapterProto> = emptyList(),
)

@Serializable
internal class TrackProto(
    @ProtoNumber(1) val trackerId: Long,
    @ProtoNumber(2) val track: TrackSyncState,
    @ProtoNumber(3) val stamp: Long,
)

@Serializable
internal class ChapterProto(
    @ProtoNumber(1) val url: String,
    @ProtoNumber(2) val name: String,
    @ProtoNumber(3) val number: String? = null,
    @ProtoNumber(4) val order: Long,
    @ProtoNumber(5) val read: Boolean = false,
    @ProtoNumber(6) val readStamp: Long? = null,
    @ProtoNumber(7) val bookmark: Boolean = false,
    @ProtoNumber(8) val bookmarkStamp: Long? = null,
    @ProtoNumber(9) val lastPageRead: Int = 0,
    @ProtoNumber(10) val lastPageReadStamp: Long? = null,
    /** Relative to [MangaProto.baseMillis]. */
    @ProtoNumber(11) val historyReadAt: Long? = null,
    @ProtoNumber(12) val historyReadDurationMs: Long = 0,
)

/** Packs a stamp into one small number: its distance to the oldest one, and the index of its device. */
private class StampPacker(val baseMillis: Long, val deviceIds: List<String>) {

    private val indices = deviceIds.withIndex().associate { (index, deviceId) -> deviceId to index }

    fun pack(stamp: Stamp): Long =
        (stamp.millis - baseMillis) * deviceIds.size + indices.getValue(stamp.deviceId)

    fun unpack(packed: Long): Stamp = Stamp(
        millis = baseMillis + packed / deviceIds.size,
        deviceId = deviceIds[(packed % deviceIds.size).toInt()],
    )
}

private fun MangaSyncState.stamps(): List<Stamp> = buildList {
    add(favoriteAt.at)
    add(categories.at)
    add(user.at)
    add(excludedScanlators.at)
    tracks.values.mapTo(this) { it.at }
    chapters.values.forEach { chapter ->
        listOfNotNull(chapter.read, chapter.bookmark, chapter.lastPageRead).mapTo(this) { it.at }
    }
}

internal fun MangaSyncState.toProto(): MangaProto {
    val stamps = stamps()
    val packer = StampPacker(
        baseMillis = stamps.minOf { it.millis },
        deviceIds = stamps.map { it.deviceId }.distinct().sorted(),
    )
    return MangaProto(
        sourceId = sourceId,
        url = url,
        title = title,
        cover = cover,
        author = author,
        sourceName = sourceName,
        sourceLang = sourceLang,
        baseMillis = packer.baseMillis,
        deviceIds = packer.deviceIds,
        favoriteAt = favoriteAt.value,
        favoriteStamp = packer.pack(favoriteAt.at),
        categories = categories.value.sorted(),
        categoriesStamp = packer.pack(categories.at),
        notes = user.value.notes,
        readerFlags = user.value.readerFlags,
        chapterFlags = user.value.chapterFlags,
        userStamp = packer.pack(user.at),
        excludedScanlators = excludedScanlators.value.sorted(),
        excludedScanlatorsStamp = packer.pack(excludedScanlators.at),
        tracks = tracks.map { (trackerId, track) -> TrackProto(trackerId, track.value, packer.pack(track.at)) },
        chapters = chapters.map { (url, chapter) -> chapter.toProto(url, packer) },
    )
}

private fun ChapterSyncState.toProto(url: String, packer: StampPacker) = ChapterProto(
    url = url,
    name = name,
    number = number,
    order = order,
    read = read?.value ?: false,
    readStamp = read?.let { packer.pack(it.at) },
    bookmark = bookmark?.value ?: false,
    bookmarkStamp = bookmark?.let { packer.pack(it.at) },
    lastPageRead = lastPageRead?.value ?: 0,
    lastPageReadStamp = lastPageRead?.let { packer.pack(it.at) },
    historyReadAt = history?.let { it.readAt - packer.baseMillis },
    historyReadDurationMs = history?.readDurationMs ?: 0,
)

internal fun MangaProto.toState(): MangaSyncState {
    val packer = StampPacker(baseMillis, deviceIds)
    return MangaSyncState(
        sourceId = sourceId,
        url = url,
        title = title,
        cover = cover,
        author = author,
        sourceName = sourceName,
        sourceLang = sourceLang,
        favoriteAt = Stamped(favoriteAt, packer.unpack(favoriteStamp)),
        categories = Stamped(categories.toSet(), packer.unpack(categoriesStamp)),
        user = Stamped(MangaUserFields(notes, readerFlags, chapterFlags), packer.unpack(userStamp)),
        excludedScanlators = Stamped(excludedScanlators.toSet(), packer.unpack(excludedScanlatorsStamp)),
        tracks = tracks.associate { it.trackerId to Stamped(it.track, packer.unpack(it.stamp)) },
        chapters = chapters.associate { it.url to it.toState(packer) },
    )
}

private fun ChapterProto.toState(packer: StampPacker) = ChapterSyncState(
    name = name,
    number = number,
    order = order,
    read = readStamp?.let { Stamped(read, packer.unpack(it)) },
    bookmark = bookmarkStamp?.let { Stamped(bookmark, packer.unpack(it)) },
    lastPageRead = lastPageReadStamp?.let { Stamped(lastPageRead, packer.unpack(it)) },
    history = historyReadAt?.let { HistorySyncState(packer.baseMillis + it, historyReadDurationMs) },
)
