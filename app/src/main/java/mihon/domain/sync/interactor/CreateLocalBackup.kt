package mihon.domain.sync.interactor

import dev.zacsweers.metro.Inject
import eu.kanade.tachiyomi.data.backup.create.BackupCreator
import eu.kanade.tachiyomi.data.backup.create.BackupOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import tachiyomi.domain.storage.service.StorageManager

/** Saves this device next to its automatic backups, before its data gets replaced. */
@Inject
class CreateLocalBackup(
    private val backupCreatorFactory: BackupCreator.Factory,
    private val storageManager: StorageManager,
) {

    suspend fun await() = withContext(Dispatchers.IO) {
        val directory = checkNotNull(storageManager.getAutomaticBackupsDirectory()) { "No storage location" }
        val _ = backupCreatorFactory.create(isAutoBackup = true).backup(directory.uri, BackupOptions())
    }
}
