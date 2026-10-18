package com.dyra.calories

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.zip.GZIPInputStream

/**
 * Офлайн-база магазинных товаров — выгрузка Open Food Facts по России
 * (лицензия ODbL). Собирается в GitHub Actions (tools/build_off_db.py) и
 * скачивается в приложении по кнопке; без неё всё работает, просто меньше товаров.
 */
object StoreFoods {

    private const val DB_NAME = "off_ru.db"
    private const val BASE_URL =
        "https://github.com/dyra4eck/calories/releases/download/food-db/"
    private const val DB_URL = BASE_URL + "off_ru.db.gz"
    private const val META_URL = BASE_URL + "off_ru.meta.json"
    private const val USER_AGENT = "CaloriesApp (https://github.com/dyra4eck/calories)"

    /** Сведения о базе: число товаров, размер архива в байтах, дата сборки. */
    data class Info(val count: Int, val sizeBytes: Long, val built: String)

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private val lock = Any()
    private var db: SQLiteDatabase? = null

    @Volatile
    private var cancelled = false

    private fun file(context: Context): File = context.getDatabasePath(DB_NAME)

    fun isInstalled(context: Context): Boolean = file(context).exists()

    private fun openDatabase(path: String): SQLiteDatabase =
        SQLiteDatabase.openDatabase(
            path,
            null,
            SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS
        )

    private fun open(context: Context): SQLiteDatabase? {
        synchronized(lock) {
            db?.takeIf { it.isOpen }?.let { return it }
            val path = file(context)
            if (!path.exists()) return null
            db = try {
                openDatabase(path.path)
            } catch (e: Exception) {
                null
            }
            return db
        }
    }

    private fun close() {
        synchronized(lock) {
            db?.close()
            db = null
        }
    }

    private fun Cursor.toProduct() = Product(
        name = getString(1),
        kcal100 = getDouble(2),
        protein100 = getDouble(3),
        fat100 = getDouble(4),
        carbs100 = getDouble(5),
        barcode = getString(0)
    )

    /** Товары, в нормализованном названии которых есть все фрагменты. Вызывать не на главном потоке. */
    fun search(context: Context, fragments: List<String>, limit: Int = 300): List<Product> {
        if (fragments.isEmpty()) return emptyList()
        val database = open(context) ?: return emptyList()
        val where = fragments.joinToString(" AND ") { "instr(s, ?) > 0" }
        return try {
            database.rawQuery(
                "SELECT code, name, kcal, p, f, c FROM products WHERE $where LIMIT $limit",
                fragments.toTypedArray()
            ).use { cursor ->
                val list = mutableListOf<Product>()
                while (cursor.moveToNext()) list.add(cursor.toProduct())
                list
            }
        } catch (e: Exception) {
            // База могла закрыться при обновлении — просто без магазинных результатов
            emptyList()
        }
    }

    fun byBarcode(context: Context, code: String): Product? {
        val database = open(context) ?: return null
        return try {
            database.rawQuery(
                "SELECT code, name, kcal, p, f, c FROM products WHERE code = ? LIMIT 1",
                arrayOf(code)
            ).use { cursor -> if (cursor.moveToFirst()) cursor.toProduct() else null }
        } catch (e: Exception) {
            null
        }
    }

    /** Сведения об установленной базе (из её таблицы meta). */
    fun installedInfo(context: Context): Info? {
        val database = open(context) ?: return null
        return try {
            val meta = mutableMapOf<String, String>()
            database.rawQuery("SELECT key, value FROM meta", null).use { cursor ->
                while (cursor.moveToNext()) meta[cursor.getString(0)] = cursor.getString(1)
            }
            Info(
                count = meta["count"]?.toIntOrNull() ?: 0,
                sizeBytes = file(context).length(),
                built = meta["built"] ?: ""
            )
        } catch (e: Exception) {
            null
        }
    }

    /** Сведения о свежей базе на сервере; null — нет сети или базы ещё нет. */
    fun fetchRemoteInfo(callback: (Info?) -> Unit) {
        executor.execute {
            val info = try {
                val json = JSONObject(fetchText(META_URL))
                Info(json.getInt("count"), json.getLong("size"), json.optString("built"))
            } catch (e: Exception) {
                null
            }
            mainHandler.post { callback(info) }
        }
    }

    fun cancelDownload() {
        cancelled = true
    }

    /**
     * Скачать и распаковать базу. onProgress — проценты (0..100), onDone — успех.
     * Старая база заменяется только после успешной загрузки и проверки новой.
     */
    fun download(context: Context, onProgress: (Int) -> Unit, onDone: (Boolean) -> Unit) {
        val appContext = context.applicationContext
        cancelled = false
        executor.execute {
            val target = file(appContext)
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, "$DB_NAME.download")
            val ok = try {
                val connection = connect(DB_URL)
                try {
                    val total = connection.contentLengthLong
                    var lastPercent = -1
                    val counting = CountingStream(connection.inputStream) { read ->
                        if (total > 0) {
                            val percent = (read * 100 / total).toInt()
                            if (percent != lastPercent) {
                                lastPercent = percent
                                mainHandler.post { onProgress(percent) }
                            }
                        }
                    }
                    GZIPInputStream(counting, 64 * 1024).use { input ->
                        tmp.outputStream().use { output ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                if (cancelled) throw IOException("cancelled")
                                val n = input.read(buffer)
                                if (n < 0) break
                                output.write(buffer, 0, n)
                            }
                        }
                    }
                } finally {
                    connection.disconnect()
                }
                // Проверяем, что скачанное — рабочая база с товарами
                val valid = openDatabase(tmp.path).use { check ->
                    check.rawQuery("SELECT count(*) FROM products", null).use {
                        it.moveToFirst() && it.getInt(0) > 0
                    }
                }
                if (!valid) throw IOException("empty database")
                close()
                target.delete()
                if (!tmp.renameTo(target)) throw IOException("rename failed")
                true
            } catch (e: Exception) {
                tmp.delete()
                false
            }
            mainHandler.post { onDone(ok) }
        }
    }

    fun delete(context: Context) {
        close()
        file(context).delete()
    }

    private fun connect(url: String): HttpURLConnection {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 15000
        connection.readTimeout = 30000
        connection.instanceFollowRedirects = true
        connection.setRequestProperty("User-Agent", USER_AGENT)
        if (connection.responseCode != 200) {
            connection.disconnect()
            throw IOException("HTTP ${connection.responseCode}")
        }
        return connection
    }

    private fun fetchText(url: String): String {
        val connection = connect(url)
        try {
            return connection.inputStream.bufferedReader().readText()
        } finally {
            connection.disconnect()
        }
    }

    /** Поток, сообщающий, сколько байт уже прочитано (для прогресса загрузки). */
    private class CountingStream(
        input: InputStream,
        private val onRead: (Long) -> Unit
    ) : FilterInputStream(input) {
        private var count = 0L

        override fun read(): Int {
            val b = super.read()
            if (b >= 0) onRead(++count)
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = super.read(b, off, len)
            if (n > 0) {
                count += n
                onRead(count)
            }
            return n
        }
    }
}
