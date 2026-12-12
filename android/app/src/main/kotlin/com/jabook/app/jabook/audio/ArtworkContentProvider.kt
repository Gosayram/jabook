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

package com.jabook.app.jabook.audio

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileNotFoundException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Serves book covers to media browsers in other processes (Android Auto, AAOS, Wear), which
 * can't open `file://` artwork URIs. Exported but read-only, and it only serves files the app
 * registered through [uriFor], under unguessable tokens: no path ever reaches the URI, so it
 * can't be used to read arbitrary storage.
 *
 * shortcut: tokens live in memory, so URIs from before a process restart 404 until the host
 * browses again (Auto re-browses on connect); persist the map if that turns out to matter.
 */
public class ArtworkContentProvider : ContentProvider() {
    public companion object {
        private val tokenByPath = ConcurrentHashMap<String, String>()
        private val fileByToken = ConcurrentHashMap<String, File>()

        /** content:// URI for [file], stable for the process lifetime. */
        public fun uriFor(
            context: Context,
            file: File,
        ): Uri {
            val path = file.absolutePath
            val token = tokenByPath.getOrPut(path) { UUID.randomUUID().toString() }
            fileByToken[token] = file
            return Uri
                .Builder()
                .scheme("content")
                .authority("${context.packageName}.artwork")
                .appendPath(token)
                .build()
        }

        internal fun fileFor(token: String?): File? = token?.let { fileByToken[it] }
    }

    override fun onCreate(): Boolean = true

    override fun openFile(
        uri: Uri,
        mode: String,
    ): ParcelFileDescriptor {
        if (mode != "r") throw SecurityException("read-only")
        val file = fileFor(uri.lastPathSegment)?.takeIf { it.isFile } ?: throw FileNotFoundException(uri.toString())
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri): String = "image/*"

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun insert(
        uri: Uri,
        values: ContentValues?,
    ): Uri? = null

    override fun delete(
        uri: Uri,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0
}
