package com.silversmile.silvalauncher

import android.app.SearchManager
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import android.webkit.MimeTypeMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class SettingShortcut(
    val title: String,
    val keywords: List<String>,
    val action: String
)

data class FileSearchResult(
    val name: String,
    val pathOrUri: Uri,
    val isDirectory: Boolean,
    val mimeType: String
)

object UniversalSearchEngine {

    private val settingsCatalog = listOf(
        SettingShortcut("Wi-Fi & Internet", listOf("wifi", "wi-fi", "network", "internet"), Settings.ACTION_WIFI_SETTINGS),
        SettingShortcut("Bluetooth", listOf("bluetooth", "bt", "pair", "devices"), Settings.ACTION_BLUETOOTH_SETTINGS),
        SettingShortcut("Display & Brightness", listOf("display", "screen", "brightness", "wallpaper", "font"), Settings.ACTION_DISPLAY_SETTINGS),
        SettingShortcut("Sound & Volume", listOf("sound", "volume", "audio", "ringtone"), Settings.ACTION_SOUND_SETTINGS),
        SettingShortcut("Battery & Power", listOf("battery", "power", "charging", "saver"), Settings.ACTION_BATTERY_SAVER_SETTINGS),
        SettingShortcut("Storage & Files", listOf("storage", "space", "memory", "disk"), Settings.ACTION_INTERNAL_STORAGE_SETTINGS),
        SettingShortcut("Apps & Notifications", listOf("apps", "applications", "uninstall", "permissions"), Settings.ACTION_APPLICATION_SETTINGS),
        SettingShortcut("Date & Time", listOf("date", "time", "clock", "timezone"), Settings.ACTION_DATE_SETTINGS),
        SettingShortcut("Security & Lock Screen", listOf("security", "password", "pin", "lock"), Settings.ACTION_SECURITY_SETTINGS),
        SettingShortcut("Developer Options", listOf("developer", "adb", "usb", "debugging", "freeform"), Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS),
        SettingShortcut("About Device", listOf("about", "version", "android", "build", "device"), Settings.ACTION_DEVICE_INFO_SETTINGS)
    )

    fun searchSettings(query: String): List<SettingShortcut> {
        val q = query.trim().lowercase()
        if (q.length < 2) return emptyList()
        return settingsCatalog.filter { item ->
            item.title.lowercase().contains(q) || item.keywords.any { it.contains(q) }
        }
    }

    fun openSetting(context: Context, shortcut: SettingShortcut) {
        runCatching {
            context.startActivity(Intent(shortcut.action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure {
            context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    suspend fun searchFilesAndFolders(context: Context, query: String): List<FileSearchResult> =
        withContext(Dispatchers.IO) {
            val q = query.trim()
            if (q.length < 2) return@withContext emptyList()

            val results = mutableListOf<FileSearchResult>()

            val roots = listOfNotNull(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS),
                Environment.getExternalStorageDirectory()
            ).distinct()

            for (root in roots) {
                if (!root.exists() || !root.canRead()) continue
                root.listFiles()?.forEach { child ->
                    if (results.size >= 12) return@forEach
                    if (child.name.contains(q, ignoreCase = true)) {
                        val ext = child.extension.lowercase()
                        val mime = if (child.isDirectory) "resource/folder"
                        else MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*"
                        results.add(
                            FileSearchResult(
                                name = child.name,
                                pathOrUri = Uri.fromFile(child),
                                isDirectory = child.isDirectory,
                                mimeType = mime
                            )
                        )
                    }
                }
            }

            if (results.size < 8) {
                val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
                } else {
                    MediaStore.Files.getContentUri("external")
                }
                val projection = arrayOf(
                    MediaStore.Files.FileColumns._ID,
                    MediaStore.Files.FileColumns.DISPLAY_NAME,
                    MediaStore.Files.FileColumns.MIME_TYPE
                )
                runCatching {
                    context.contentResolver.query(
                        collection,
                        projection,
                        "${MediaStore.Files.FileColumns.DISPLAY_NAME} LIKE ?",
                        arrayOf("%$q%"),
                        "${MediaStore.Files.FileColumns.DATE_MODIFIED} DESC"
                    )?.use { cursor ->
                        val idCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
                        val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)
                        val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MIME_TYPE)
                        while (cursor.moveToNext() && results.size < 12) {
                            val id = cursor.getLong(idCol)
                            val name = cursor.getString(nameCol) ?: continue
                            if (results.any { it.name == name }) continue
                            val mime = cursor.getString(mimeCol) ?: "*/*"
                            val contentUri = ContentUris.withAppendedId(collection, id)
                            results.add(
                                FileSearchResult(
                                    name = name,
                                    pathOrUri = contentUri,
                                    isDirectory = false,
                                    mimeType = mime
                                )
                            )
                        }
                    }
                }
            }

            results
        }

    fun openFileOrFolder(context: Context, item: FileSearchResult) {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(item.pathOrUri, item.mimeType)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching {
            context.startActivity(Intent.createChooser(intent, "Open ${item.name}").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    suspend fun askGeminiInline(apiKey: String, question: String): String = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) {
            return@withContext "Tap 'Set Gemini Key' in Quick Settings to save your API key for inline answers, or tap 'Open in Gemini / Assistant'."
        }
        runCatching {
            val url = URL(
                "https://generativelanguage.googleapis.com/v1beta/models/gemini-4-neon:generateContent?key=$apiKey"
            )
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                setRequestProperty("Content-Type", "application/json")
                connectTimeout = 10_000
                readTimeout = 15_000
                doOutput = true
            }

            val payload = JSONObject().put(
                "contents",
                JSONArray().put(
                    JSONObject().put(
                        "parts",
                        JSONArray().put(
                            JSONObject().put(
                                "text",
                                "Answer concisely in 2-4 sentences for a desktop launcher quick-answer card: $question"
                            )
                        )
                    )
                )
            )

            conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }

            val responseText = conn.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(responseText)
            json.getJSONArray("candidates")
                .getJSONObject(0)
                .getJSONObject("content")
                .getJSONArray("parts")
                .getJSONObject(0)
                .getString("text")
                .trim()
        }.getOrElse { err ->
            "Could not fetch inline answer (${err.localizedMessage ?: "network error"})."
        }
    }

    fun handoffToAssistantOrGemini(context: Context, query: String) {
        val geminiIntent = context.packageManager.getLaunchIntentForPackage("com.google.android.apps.bard")
        if (geminiIntent != null) {
            geminiIntent.apply {
                action = Intent.ACTION_SEND
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, query)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching {
                context.startActivity(geminiIntent)
                return
            }
        }

        val webSearchIntent = Intent(Intent.ACTION_WEB_SEARCH).apply {
            putExtra(SearchManager.QUERY, query)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching {
            context.startActivity(webSearchIntent)
        }.onFailure {
            context.startActivity(
                Intent(Intent.ACTION_ASSIST).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}
