package tachiyomi.data.sync

import app.cash.sqldelight.async.coroutines.synchronous
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import tachiyomi.data.Database
import java.io.Closeable
import java.io.File
import java.util.Properties

/** Runs plain SQL on a database with the app's schema. */
class TestDatabase private constructor(url: String) : Closeable {

    val driver = JdbcSqliteDriver(url, Properties().apply { setProperty("foreign_keys", "true") })

    fun execute(sql: String) {
        driver.execute(null, sql, 0).value
    }

    fun rows(sql: String): List<List<String?>> = driver.executeQuery(
        identifier = null,
        sql = sql,
        mapper = { cursor ->
            val columnCount = (cursor as app.cash.sqldelight.driver.jdbc.JdbcCursor).resultSet.metaData.columnCount
            val rows = buildList {
                while (cursor.next().value) add(List(columnCount) { cursor.getString(it) })
            }
            QueryResult.Value(rows)
        },
        parameters = 0,
    ).value

    fun string(sql: String): String? = rows(sql).single().single()

    fun long(sql: String): Long? = string(sql)?.toLong()

    fun insertManga(id: Long, favoriteAt: Long? = null, notes: String = "") = execute(
        """
        INSERT INTO manga(
            id, source_id, remote_url, remote_title, remote_status, remote_update_strategy, remote_memo,
            remote_alt_titles, remote_external_links, remote_extra_info, remote_trackers, remote_stats,
            user_favorite_at, user_notes, user_reader_flags, user_chapter_flags, state_chapter_fetch_interval,
            state_initialized
        )
        VALUES ($id, 7, '/manga/$id', 'Manga $id', 0, 0, x'7B7D', '[]', '[]', '[]', '{}', '{}', $favoriteAt, '$notes', 0, 0, 0, 1)
        """,
    )

    fun insertChapter(id: Long, mangaId: Long, read: Boolean = false) = execute(
        """
        INSERT INTO chapter(
            id, manga_id, remote_url, remote_name, remote_scanlators, remote_order, remote_memo, remote_content_access,
            remote_stats, remote_has_music, user_read, user_bookmark, user_last_page_read, state_date_fetch
        )
        VALUES ($id, $mangaId, '/chapter/$id', 'Chapter $id', '[]', $id, x'7B7D', 0, '{}', 0, $read, 0, 0, 0)
        """,
    )

    override fun close() = driver.close()

    companion object {
        /** The schema of the last version of Mihon this fork was based on, before the sync tables. */
        const val VERSION_BEFORE_SYNC = 23L

        fun create(): TestDatabase = TestDatabase(JdbcSqliteDriver.IN_MEMORY).apply {
            Database.Schema.synchronous().create(driver).value
        }

        fun createBeforeSync(directory: File): TestDatabase {
            val file = File("src/main/sqldelight/$VERSION_BEFORE_SYNC.db").copyTo(File(directory, "test.db"))
            return TestDatabase("jdbc:sqlite:$file")
        }
    }
}
