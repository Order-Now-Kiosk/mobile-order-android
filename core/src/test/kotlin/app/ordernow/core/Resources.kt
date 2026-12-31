package app.ordernow.core

import app.ordernow.core.model.Catalog
import app.ordernow.core.net.json

fun resource(path: String): String = checkNotNull(object {}.javaClass.getResource("/$path")) { path }.readText()

fun seed(store: String): Catalog = json.decodeFromString(resource("seed/$store.json"))
