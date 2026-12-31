package app.ordernow.core.menu

import app.ordernow.core.model.Catalog
import app.ordernow.core.model.Item
import app.ordernow.core.model.Options
import app.ordernow.core.model.Photo
import app.ordernow.core.model.PhotoLayer

/** 고른 것에 맞는 사진. 뒤에서 앞으로 겹쳐 그린다. 계약의 photo.mjs 를 옮긴 것이다 */
fun Catalog.photoLayers(item: Item, options: Options): List<Photo> {
    val layers = item.photoWhen.find { met(it.`when`, options, item) }?.layers
        ?: listOfNotNull(item.photoId?.let { PhotoLayer(photoId = it) })
    return layers.mapNotNull { layer ->
        val id = layer.photoId ?: groups.first { it.groupId == layer.groupId }.let { g ->
            (g.options.find { it.optionId in options[g.groupId].orEmpty() } ?: g.options.first()).photoId
        }
        photos.find { it.photoId == id }
    }
}
