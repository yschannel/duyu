package app.ferry.importer

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * 从系统文件选择器给的 content:// 地址读出 PDF，交给 [DocumentImporter] 导入默认课程。
 * 文件超过 [maxBytes] 就不读完（防止大文件撑爆内存）；页数上限由解析器检查。
 */
class ContentPdfImport(
    private val resolver: ContentResolver,
    private val course: DefaultCourse,
    private val importer: DocumentImporter,
    private val ioDispatcher: CoroutineDispatcher,
    private val maxBytes: Int = MAX_BYTES
) : ImportPdf {
    override suspend fun import(uri: String): ImportOutcome {
        val parsed = Uri.parse(uri)
        return when (val read = withContext(ioDispatcher) { read(parsed) }) {
            is Read.Bytes -> {
                val name = withContext(ioDispatcher) { displayName(parsed) }
                importer.import(read.bytes, name, course.get().id)
            }
            Read.TooLarge -> ImportOutcome.TooLarge
            Read.Failed -> ImportOutcome.ReadFailed
        }
    }

    private sealed interface Read {
        class Bytes(val bytes: ByteArray) : Read

        data object TooLarge : Read

        data object Failed : Read
    }

    private fun read(uri: Uri): Read = try {
        resolver.openInputStream(uri)?.use(::readCapped) ?: Read.Failed
    } catch (@Suppress("SwallowedException") e: IOException) {
        // 异常消息里可能有文件路径，不往外传
        Read.Failed
    } catch (@Suppress("SwallowedException") e: SecurityException) {
        Read.Failed
    }

    /** 最多读 maxBytes + 1 字节（InputStream.readNBytes 要 API 33，minSdk 是 26）。 */
    private fun readCapped(input: InputStream): Read {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(BUFFER_SIZE)
        while (out.size() <= maxBytes) {
            val n = input.read(buffer, 0, minOf(buffer.size, maxBytes + 1 - out.size()))
            if (n < 0) break
            out.write(buffer, 0, n)
        }
        return if (out.size() > maxBytes) Read.TooLarge else Read.Bytes(out.toByteArray())
    }

    /** 选择器给的显示名；取不到时为空串（标题回退见 documentTitle）。 */
    private fun displayName(uri: Uri): String = try {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0).orEmpty() else ""
        }.orEmpty()
    } catch (@Suppress("SwallowedException") e: SecurityException) {
        ""
    }

    companion object {
        /** 50 页以内的教材章节远小于这个值。 */
        const val MAX_BYTES = 64 * 1024 * 1024
        private const val BUFFER_SIZE = 64 * 1024
    }
}
