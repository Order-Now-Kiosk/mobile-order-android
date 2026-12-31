package app.ordernow.mobile.store

import android.util.AtomicFile
import app.ordernow.core.model.Catalog
import app.ordernow.core.net.json
import app.ordernow.core.order.CatalogBox
import app.ordernow.core.order.Saved
import app.ordernow.core.order.SavedBox
import java.io.File
import java.io.IOException
import kotlinx.serialization.SerializationException

/** 담은 메뉴와 주문을 파일 하나에 둔다. 쓰다가 꺼져도 앞의 것이 남는다 */
class FileBox(file: File) : SavedBox {
    private val file = AtomicFile(file)

    override fun load(): Saved? = file.readOrNull()?.let { decode(it) }

    override fun save(saved: Saved) = file.replace(json.encodeToString(saved))
}

/** 한 번 받은 메뉴판. 매장마다 마지막 것 하나만 둔다 */
class FileShelf(private val folder: File) : CatalogBox {
    private fun file(storeId: String) = AtomicFile(File(folder, "catalog-$storeId.json"))

    override fun load(storeId: String, version: Int): Catalog? =
        file(storeId).readOrNull()?.let { decode<Catalog>(it) }?.takeIf { it.catalogVersion == version }

    override fun save(catalog: Catalog) = file(catalog.storeId).replace(json.encodeToString(catalog))
}

private inline fun <reified T> decode(text: String): T? = try {
    json.decodeFromString<T>(text)
} catch (e: SerializationException) {
    null
}

private fun AtomicFile.readOrNull(): String? = try {
    readFully().decodeToString()
} catch (e: IOException) {
    null
}

private fun AtomicFile.replace(text: String) {
    baseFile.parentFile?.mkdirs()
    val out = startWrite()
    try {
        out.write(text.toByteArray())
        finishWrite(out)
    } catch (e: IOException) {
        failWrite(out)
    }
}
