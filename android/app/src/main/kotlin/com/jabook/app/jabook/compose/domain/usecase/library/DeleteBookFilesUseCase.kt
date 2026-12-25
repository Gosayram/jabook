// Copyright 2026 Jabook Contributors
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
// You may obtain a copy of the License at
//
//     http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.

package com.jabook.app.jabook.compose.domain.usecase.library

import com.jabook.app.jabook.compose.core.di.AppDispatchers
import com.jabook.app.jabook.compose.data.local.dao.ChaptersDao
import com.jabook.app.jabook.compose.data.local.dao.ScanPathDao
import com.jabook.app.jabook.compose.data.local.scanner.MimeTypeValidationPolicy
import com.jabook.app.jabook.compose.data.torrent.TorrentDownloadDao
import com.jabook.app.jabook.compose.data.torrent.TorrentManager
import com.jabook.app.jabook.compose.data.torrent.TorrentState
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

/**
 * Deletes a book's audio files from the device. Irreversible: call only after the user confirmed it.
 *
 * Only the chapter files themselves are deleted, never a folder with its contents, and a file that another
 * book also uses is kept.
 */
public class DeleteBookFilesUseCase
    @Inject
    constructor(
        private val chaptersDao: ChaptersDao,
        private val scanPathDao: ScanPathDao,
        private val torrentDownloadDao: TorrentDownloadDao,
        private val torrentManager: TorrentManager,
        private val dispatchers: AppDispatchers,
    ) {
        /** @return true when none of the book's own files is left on the device */
        public suspend operator fun invoke(bookId: String): Boolean =
            withContext(dispatchers.io) {
                val files = chaptersDao.getFilesUsedOnlyByBook(bookId).map { File(it.removePrefix("file://")) }
                if (files.any { !it.isAbsolute || !MimeTypeValidationPolicy.isExtensionSupported(it.name) }) {
                    return@withContext false
                }

                stopTorrentsWith(files.toSet())
                files.forEach { it.delete() }
                removeEmptyFolders(files)
                files.none { it.exists() }
            }

        /** A torrent that still seeds or downloads these files would report errors or fetch them again. */
        private suspend fun stopTorrentsWith(files: Set<File>) {
            torrentDownloadDao
                .getAll()
                .filter { row -> row.files.any { File(row.savePath, it.path) in files } }
                .forEach { row ->
                    torrentManager.removeTorrent(row.hash, deleteFiles = false)
                    // Without a live session removeTorrent leaves the row active, and the next start would restore it.
                    torrentDownloadDao.updateState(row.hash, TorrentState.STOPPED)
                }
        }

        /** Removes the book's folder once empty, but never a library folder itself. */
        private suspend fun removeEmptyFolders(files: List<File>) {
            val libraryFolders = scanPathDao.getAllPathsList().map { File(it.path) }
            files
                .mapNotNull { it.parentFile }
                .distinct()
                .filter { folder -> libraryFolders.any { folder != it && folder.startsWith(it) } }
                .forEach { it.delete() } // delete() does nothing to a folder that still has files
        }
    }
